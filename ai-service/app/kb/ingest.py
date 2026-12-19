import hashlib
from dataclasses import dataclass
from typing import Literal

from app.config import Settings
from app.errors import ApiException
from app.kb.chunking import chunk_markdown
from app.kb.embeddings import Embedder
from app.kb.repository import DocumentRow, KnowledgeBaseRepository


@dataclass(frozen=True)
class IngestResult:
    document: DocumentRow
    status: Literal["created", "updated", "unchanged"]


class IngestService:
    def __init__(self, repo: KnowledgeBaseRepository, embedder: Embedder, settings: Settings):
        self._repo = repo
        self._embedder = embedder
        self._settings = settings

    def ingest(self, title: str, source: str, content: str) -> IngestResult:
        normalized = content.replace("\r\n", "\n").strip()
        content_hash = hashlib.sha256(normalized.encode()).hexdigest()
        existing = self._repo.find_by_source(source)
        if existing and existing.content_hash == content_hash and existing.title == title:
            return IngestResult(existing, "unchanged")  # skip re-embedding identical content

        chunks = chunk_markdown(normalized, self._settings.chunk_size, self._settings.chunk_overlap)
        if not chunks:
            raise ApiException(400, "EMPTY_DOCUMENT", "Document has no text to index")
        # Embed before opening the DB transaction: a slow model call must not hold row locks
        texts = [f"{c.heading}\n{c.content}" if c.heading else c.content for c in chunks]
        vectors = self._embedder.embed_documents(texts)
        doc = self._repo.replace_document(title, source, content_hash, chunks, vectors)
        return IngestResult(doc, "updated" if existing else "created")
