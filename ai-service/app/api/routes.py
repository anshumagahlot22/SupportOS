from pathlib import PurePath
from uuid import UUID

from fastapi import APIRouter, Depends, File, Form, Request, Response, UploadFile, status

from app.api.schemas import (AgentAction, AgentChatIn, AgentChatOut, AnswerIn, AnswerOut, CitationOut, DocumentIn, DocumentOut, IngestOut,
                             SearchHit, SearchIn)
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


@router.post("/agent/chat", response_model=AgentChatOut, response_model_by_alias=True)
def agent_chat(body: AgentChatIn, request: Request, user: CurrentUser = Depends(current_user)):
    """One customer message through the agent graph. Refunds run as the agent's own identity."""
    state = request.app.state.agent.run(
        body.message, str(user.user_id), is_staff=user.role in (Role.AGENT, Role.ADMIN),
        conversation_id=body.conversation_id or "", message_id=body.message_id or "")
    c = state.get("classification")
    return AgentChatOut(
        reply=state["reply"], intent=c.intent if c else "other", sentiment=c.sentiment if c else "neutral",
        classified_by=c.source if c else "none", needs_human=state.get("needs_human", False),
        escalation_reason=state.get("escalation_reason"),
        actions=[AgentAction(tool=a["tool"], status=a["status"],
                             detail={k: v for k, v in a.items() if k not in ("tool", "status")})
                 for a in state.get("actions", [])],
        citations=_citations(state.get("citations", [])), confidence=state.get("confidence"),
        trace=state.get("trace", []))
