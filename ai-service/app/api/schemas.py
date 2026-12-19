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
