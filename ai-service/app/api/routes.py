import json
from pathlib import PurePath
from uuid import UUID, uuid4

from fastapi import APIRouter, Depends, File, Form, Query, Request, Response, UploadFile, status
from fastapi.responses import StreamingResponse

from app.agent.tools import acting_as
from app.api.schemas import (AgentAction, AgentChatIn, AgentChatOut, AnswerIn, ApprovalDecisionIn,
                             ApprovalDecisionOut, ApprovalOut, PendingApproval, SuggestIn, SuggestOut, FeedbackIn, GapOut, AnswerStatsOut, AnswerOut, CitationOut, DocumentIn, DocumentOut, IngestOut,
                             SearchHit, SearchIn)
from app.conversations import question_for
from app.errors import ApiException
from app.kb.repository import DocumentRow
from app.security import CurrentUser, Role, current_user, require_roles

router = APIRouter(prefix="/api/ai")
MAX_UPLOAD_BYTES = 2 * 1024 * 1024


def _doc(row: DocumentRow) -> DocumentOut:
    return DocumentOut(id=row.id, title=row.title, source=row.source, version=row.version,
                       chunk_count=row.chunk_count, updated_at=row.updated_at)


def _snippet(text: str, limit: int = 240) -> str:
    return text if len(text) <= limit else text[:limit].rsplit(" ", 1)[0] + "…"


@router.post("/kb/documents", status_code=status.HTTP_201_CREATED, response_model=IngestOut, response_model_by_alias=True)
def ingest_document(body: DocumentIn, request: Request, response: Response,
                    _: CurrentUser = Depends(require_roles(Role.ADMIN))):
    result = request.app.state.ingest.ingest(body.title, body.source or body.title, body.content)
    if result.status != "unchanged":
        request.app.state.answers.clear_cache()  # cached answers may cite the old text
    if result.status != "created":
        response.status_code = status.HTTP_200_OK
    return IngestOut(status=result.status, document=_doc(result.document))


@router.post("/kb/documents/upload", status_code=status.HTTP_201_CREATED, response_model=IngestOut, response_model_by_alias=True)
def upload_document(request: Request, response: Response, file: UploadFile = File(...),
                    title: str | None = Form(default=None),
                    _: CurrentUser = Depends(require_roles(Role.ADMIN))):
    name = PurePath(file.filename or "document.md").name
    if not name.lower().endswith((".md", ".markdown", ".txt")):
        raise ApiException(415, "UNSUPPORTED_FILE", "Upload a .md or .txt file")
    data = file.file.read(MAX_UPLOAD_BYTES + 1)
    if len(data) > MAX_UPLOAD_BYTES:
        raise ApiException(413, "FILE_TOO_LARGE", "Files up to 2 MB are accepted")
    try:
        content = data.decode("utf-8")
    except UnicodeDecodeError:
        raise ApiException(400, "INVALID_ENCODING", "File must be UTF-8 text")
    result = request.app.state.ingest.ingest(title or PurePath(name).stem.replace("-", " ").title(), name, content)
    if result.status != "unchanged":
        request.app.state.answers.clear_cache()
    if result.status != "created":
        response.status_code = status.HTTP_200_OK
    return IngestOut(status=result.status, document=_doc(result.document))


@router.get("/kb/documents", response_model=list[DocumentOut], response_model_by_alias=True)
def list_documents(request: Request, _: CurrentUser = Depends(require_roles(Role.AGENT, Role.ADMIN))):
    return [_doc(r) for r in request.app.state.repo.list_documents()]


@router.delete("/kb/documents/{document_id}", status_code=status.HTTP_204_NO_CONTENT)
def delete_document(document_id: UUID, request: Request, _: CurrentUser = Depends(require_roles(Role.ADMIN))):
    if not request.app.state.repo.delete_document(document_id):
        raise ApiException(404, "NOT_FOUND", "Document not found")
    request.app.state.answers.clear_cache()
    return Response(status_code=status.HTTP_204_NO_CONTENT)


@router.post("/search", response_model=list[SearchHit], response_model_by_alias=True)
def search(body: SearchIn, request: Request, _: CurrentUser = Depends(require_roles(Role.AGENT, Role.ADMIN))):
    state = request.app.state
    candidates = state.searcher.search(body.query, state.settings.search_candidates)
    ranked = state.reranker.rerank(body.query, candidates, body.limit)
    return [SearchHit(chunk_id=c.chunk_id, document_id=c.document_id, title=c.title, heading=c.heading,
                      snippet=_snippet(c.content), vector_rank=c.vector_rank, keyword_rank=c.keyword_rank,
                      rrf_score=round(c.rrf_score, 5), relevance=c.relevance) for c in ranked]


def _citations(citations) -> list[CitationOut]:
    return [CitationOut(marker=c.marker, chunk_id=c.candidate.chunk_id, document_id=c.candidate.document_id,
                        title=c.candidate.title, heading=c.candidate.heading,
                        snippet=_snippet(c.candidate.content), relevance=c.candidate.relevance)
            for c in citations]


@router.post("/answer", response_model=AnswerOut, response_model_by_alias=True)
def answer(body: AnswerIn, request: Request, _: CurrentUser = Depends(current_user)):
    result = request.app.state.answers.answer(body.question)
    return AnswerOut(
        answer=result.answer,
        citations=_citations(result.citations),
        confidence=result.confidence, needs_human=result.needs_human, mode=result.mode,
        provider=result.provider, latency_ms=result.latency_ms, signals=result.signals)


def _actions(state) -> list[AgentAction]:
    return [AgentAction(tool=a["tool"], status=a["status"],
                        detail={k: v for k, v in a.items() if k not in ("tool", "status")})
            for a in state.get("actions") or []]


def _agent_out(state, public_conversation_id: str) -> AgentChatOut:
    c = state.get("classification")
    pending = state.get("pending_approval")
    return AgentChatOut(
        conversation_id=public_conversation_id, reply=state.get("reply") or "",
        intent=c.intent if c else "other", sentiment=c.sentiment if c else "neutral",
        classified_by=c.source if c else "none", needs_human=bool(state.get("needs_human")),
        escalation_reason=state.get("escalation_reason"), actions=_actions(state),
        citations=_citations(state.get("citations") or []), confidence=state.get("confidence"),
        trace=state.get("trace") or [],
        pending_approval=PendingApproval(approval_id=pending["approvalId"], order_number=pending["orderNumber"],
                                         amount=pending["amount"], reason=pending["reason"]) if pending else None)


def _conversation(body: AgentChatIn, user: CurrentUser) -> tuple[str, str]:
    """(public id, checkpoint thread id). The thread id is namespaced by user, so one customer can
    never continue, or resume, another customer's conversation by guessing its id."""
    public = body.conversation_id or str(uuid4())
    return public, f"{user.user_id}:{public}"


@router.post("/agent/chat", response_model=AgentChatOut, response_model_by_alias=True)
def agent_chat(body: AgentChatIn, request: Request, user: CurrentUser = Depends(current_user)):
    """One customer message through the agent graph. Refunds run as the agent's own identity."""
    public, thread = _conversation(body, user)
    state = request.app.state.agent.run(
        body.message, str(user.user_id), is_staff=user.role in (Role.AGENT, Role.ADMIN),
        conversation_id=thread, message_id=body.message_id or "")
    return _agent_out(state, public)


@router.post("/agent/stream")
def agent_stream(body: AgentChatIn, request: Request, user: CurrentUser = Depends(current_user)):
    """Same as /agent/chat, as server-sent events: a `step` event per graph node, then `reply`."""
    agent = request.app.state.agent
    public, thread = _conversation(body, user)

    def events():
        for kind, payload in agent.stream(body.message, str(user.user_id),
                                          is_staff=user.role in (Role.AGENT, Role.ADMIN),
                                          conversation_id=thread,
                                          message_id=body.message_id or ""):
            if kind == "step":
                yield f"event: step\ndata: {json.dumps(payload)}\n\n"
            else:
                yield f"event: reply\ndata: {_agent_out(payload, public).model_dump_json(by_alias=True)}\n\n"
        yield "event: done\ndata: {}\n\n"

    return StreamingResponse(events(), media_type="text/event-stream",
                             headers={"Cache-Control": "no-cache", "X-Accel-Buffering": "no"})


def _approval_out(a) -> ApprovalOut:
    return ApprovalOut(id=a.id, conversation_id=a.conversation_id, customer_id=a.customer_id,
                       order_number=a.order_number, amount=f"{a.amount:.2f}", reason=a.reason, status=a.status,
                       requested_at=a.requested_at, decided_by=a.decided_by, decided_at=a.decided_at,
                       note=a.note, refund_id=a.refund_id)


@router.get("/agent/approvals", response_model=list[ApprovalOut], response_model_by_alias=True)
def pending_approvals(request: Request, _: CurrentUser = Depends(require_roles(Role.AGENT, Role.ADMIN))):
    return [_approval_out(a) for a in request.app.state.approvals.list_pending()]


@router.post("/agent/approvals/{approval_id}", response_model=ApprovalDecisionOut, response_model_by_alias=True)
def decide_approval(approval_id: UUID, body: ApprovalDecisionIn, request: Request,
                    user: CurrentUser = Depends(require_roles(Role.AGENT, Role.ADMIN))):
    state_ = request.app.state
    decided = state_.approvals.decide(approval_id, body.approved, user.user_id, body.note)
    if decided is None:
        if state_.approvals.get(approval_id) is None:
            raise ApiException(404, "NOT_FOUND", "Approval not found")
        raise ApiException(409, "ALREADY_DECIDED", "Someone already decided this approval")
    # The refund runs under the approver's own token: tools-api applies their limit and audits their name
    with acting_as(request.headers["Authorization"][7:]):
        result = state_.agent.resume(decided.conversation_id, body.approved, str(user.user_id), body.note)
    refund = next((a for a in result.get("actions") or [] if a["tool"] == "create_refund"), None)
    if body.approved:
        ok = refund is not None and refund["status"] in ("ok", "replayed")
        state_.approvals.record_outcome(decided.id, "EXECUTED" if ok else "FAILED",
                                        refund.get("refundId") if ok else None)
    return ApprovalDecisionOut(approval=_approval_out(state_.approvals.get(decided.id)),
                               customer_reply=result.get("reply") or "", actions=_actions(result))


@router.post("/agent/suggest", response_model=SuggestOut, response_model_by_alias=True)
def suggest_reply(body: SuggestIn, request: Request, _: CurrentUser = Depends(require_roles(Role.AGENT, Role.ADMIN))):
    """A draft reply for the agent console. The agent edits and sends it; nothing is sent from here."""
    s = request.app.state.suggest.suggest([{"senderType": m.sender_type, "content": m.content} for m in body.messages])
    return SuggestOut(suggestion=s.text, citations=_citations(s.citations), mode=s.mode)


@router.post("/feedback", status_code=status.HTTP_204_NO_CONTENT)
def answer_feedback(body: FeedbackIn, request: Request, user: CurrentUser = Depends(require_roles(Role.CUSTOMER))):
    """Thumbs up or down on an AI chat message, from the customer who got it.

    The conversation is read from ticket-service with the voter's own token, so a vote on someone
    else's chat is refused there, and the stored question and answer are the real ones.
    """
    bearer = request.headers.get("authorization", "").removeprefix("Bearer ").strip()
    messages = request.app.state.conversations.messages_for(body.conversation_id, bearer)
    if messages is None:
        raise ApiException(404, "NOT_FOUND", "Conversation not found")
    pair = question_for(messages, body.message_id)
    if pair is None:
        raise ApiException(400, "NOT_AN_AI_ANSWER", "Only answers from the assistant can be rated")
    question, answer = pair
    request.app.state.quality.record_feedback(body.message_id, str(user.user_id), body.conversation_id,
                                              question, answer, body.helpful)


@router.get("/kb/gaps", response_model=list[GapOut], response_model_by_alias=True)
def knowledge_gaps(request: Request, days: int = Query(30, ge=1, le=365),
                   _: CurrentUser = Depends(require_roles(Role.ADMIN))):
    """Questions the knowledge base did not answer well, most frequent first."""
    return [GapOut(question=g.question, times=g.times, handovers=g.handovers, thumbs_down=g.thumbs_down,
                   last_asked=g.last_asked, closest_section=g.closest_section)
            for g in request.app.state.quality.gaps(days)]


@router.get("/stats", response_model=AnswerStatsOut, response_model_by_alias=True)
def answer_stats(request: Request, days: int = Query(30, ge=1, le=365),
                 _: CurrentUser = Depends(require_roles(Role.ADMIN))):
    q = request.app.state.quality
    up, votes = q.csat(days)
    return AnswerStatsOut(**q.answer_stats(days), helpful_votes=up, votes=votes)
