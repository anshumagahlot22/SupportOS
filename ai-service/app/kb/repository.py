from dataclasses import dataclass
from datetime import datetime, timezone
from uuid import UUID, uuid4

from psycopg_pool import ConnectionPool

from app.kb.chunking import Chunk
from app.kb.embeddings import to_pgvector


@dataclass(frozen=True)
class DocumentRow:
    id: UUID
    title: str
    source: str
    content_hash: str
    version: int
    chunk_count: int
    updated_at: datetime


class KnowledgeBaseRepository:
    def __init__(self, pool: ConnectionPool):
        self._pool = pool

    def find_by_source(self, source: str) -> DocumentRow | None:
        with self._pool.connection() as conn:
            row = conn.execute(
                "SELECT id, title, source, content_hash, version, chunk_count, updated_at "
                "FROM kb_documents WHERE source = %s", (source,)).fetchone()
        return DocumentRow(*row) if row else None

    def list_documents(self) -> list[DocumentRow]:
        with self._pool.connection() as conn:
            rows = conn.execute(
                "SELECT id, title, source, content_hash, version, chunk_count, updated_at "
                "FROM kb_documents ORDER BY title").fetchall()
        return [DocumentRow(*r) for r in rows]

    def replace_document(self, title: str, source: str, content_hash: str,
                         chunks: list[Chunk], vectors: list[list[float]]) -> DocumentRow:
        """Upserts the document and swaps all its chunks in one transaction.

        Old chunks are deleted in the same commit, so search never returns text from an
        older version of the document (no stale chunks), and never sees a half-written one.
        """
        now = datetime.now(timezone.utc)
        with self._pool.connection() as conn, conn.transaction():
            row = conn.execute("""
                INSERT INTO kb_documents (id, title, source, content_hash, version, chunk_count, created_at, updated_at)
                VALUES (%s, %s, %s, %s, 1, %s, %s, %s)
                ON CONFLICT (source) DO UPDATE
                   SET title = EXCLUDED.title, content_hash = EXCLUDED.content_hash,
                       version = kb_documents.version + 1, chunk_count = EXCLUDED.chunk_count,
                       updated_at = EXCLUDED.updated_at
                RETURNING id, title, source, content_hash, version, chunk_count, updated_at
                """, (uuid4(), title, source, content_hash, len(chunks), now, now)).fetchone()
            doc = DocumentRow(*row)
            conn.execute("DELETE FROM kb_chunks WHERE document_id = %s", (doc.id,))
            with conn.cursor() as cur:
                cur.executemany(
                    "INSERT INTO kb_chunks (id, document_id, chunk_index, heading, content, embedding) "
                    "VALUES (%s, %s, %s, %s, %s, %s::vector)",
                    [(uuid4(), doc.id, c.index, c.heading, c.content, to_pgvector(v))
                     for c, v in zip(chunks, vectors)])
        return doc

    def delete_document(self, document_id: UUID) -> bool:
        with self._pool.connection() as conn:
            return conn.execute("DELETE FROM kb_documents WHERE id = %s", (document_id,)).rowcount == 1
