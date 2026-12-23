from datetime import datetime
from uuid import UUID

from pydantic import BaseModel, ConfigDict, Field
from pydantic.alias_generators import to_camel


class CamelModel(BaseModel):
    model_config = ConfigDict(alias_generator=to_camel, populate_by_name=True)


class DocumentIn(CamelModel):
    title: str = Field(min_length=1, max_length=300)
    source: str | None = Field(default=None, max_length=500, description="Stable id, e.g. a file path. Defaults to the title.")
    content: str = Field(min_length=1, max_length=500_000)


class DocumentOut(CamelModel):
    id: UUID
    title: str
    source: str
    version: int
    chunk_count: int
    updated_at: datetime


class IngestOut(CamelModel):
    status: str
    document: DocumentOut


class SearchIn(CamelModel):
    query: str = Field(min_length=1, max_length=1000)
    limit: int = Field(default=5, ge=1, le=20)


class SearchHit(CamelModel):
    chunk_id: UUID
    document_id: UUID
    title: str
    heading: str | None
    snippet: str
    vector_rank: int | None
    keyword_rank: int | None
    rrf_score: float
    relevance: float


class AnswerIn(CamelModel):
    question: str = Field(min_length=1, max_length=1000)


class CitationOut(CamelModel):
    marker: int
    chunk_id: UUID
    document_id: UUID
    title: str
    heading: str | None
    snippet: str
    relevance: float


class AnswerOut(CamelModel):
    answer: str
    citations: list[CitationOut]
    confidence: float
    needs_human: bool
    mode: str
    provider: str | None
    latency_ms: int
    signals: dict


class AgentChatIn(CamelModel):
    message: str = Field(min_length=1, max_length=2000)
    conversation_id: str | None = Field(default=None, max_length=100)
    message_id: str | None = Field(default=None, max_length=100,
                                   description="Send the same id when retrying a message, so a refund is never paid twice")


class AgentAction(CamelModel):
    tool: str
    status: str
    detail: dict


class PendingApproval(CamelModel):
    approval_id: UUID
    order_number: str
    amount: str
    reason: str


class AgentChatOut(CamelModel):
    conversation_id: str
    reply: str
    intent: str
    sentiment: str
    classified_by: str
    needs_human: bool
    escalation_reason: str | None
    actions: list[AgentAction]
    citations: list[CitationOut]
    confidence: float | None
    trace: list[str]
    pending_approval: PendingApproval | None = None


class ApprovalOut(CamelModel):
    id: UUID
    conversation_id: str
    customer_id: UUID
    order_number: str
    amount: str
    reason: str
    status: str
    requested_at: datetime
    decided_by: UUID | None
    decided_at: datetime | None
    note: str | None
    refund_id: str | None


class ApprovalDecisionIn(CamelModel):
    approved: bool
    note: str | None = Field(default=None, max_length=500)


class ApprovalDecisionOut(CamelModel):
    approval: ApprovalOut
    customer_reply: str = Field(description="What the agent tells the customer; the agent console posts it to the chat")
    actions: list[AgentAction]


class SuggestMessage(CamelModel):
    sender_type: str = Field(pattern="^(CUSTOMER|AGENT|AI|SYSTEM)$")
    content: str = Field(max_length=4000)


class SuggestIn(CamelModel):
    messages: list[SuggestMessage] = Field(max_length=50)


class SuggestOut(CamelModel):
    suggestion: str
    citations: list[CitationOut]
    mode: str


class FeedbackIn(CamelModel):
    message_id: str = Field(min_length=1, max_length=100)
    conversation_id: str = Field(min_length=1, max_length=100)
    question: str = Field(min_length=1, max_length=2000)
    answer: str = Field(min_length=1, max_length=4000)
    helpful: bool


class GapOut(CamelModel):
    question: str
    times: int
    handovers: int
    thumbs_down: int
    last_asked: datetime
    closest_section: str | None


class AnswerStatsOut(CamelModel):
    answers: int
    answered_without_human: int
    p95_latency_ms: int
    helpful_votes: int
    votes: int
