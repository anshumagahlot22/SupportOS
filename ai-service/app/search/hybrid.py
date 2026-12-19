from dataclasses import dataclass, field
from uuid import UUID

from psycopg_pool import ConnectionPool

from app.kb.embeddings import Embedder, to_pgvector

RRF_K = 60  # standard constant from the Reciprocal Rank Fusion paper


@dataclass
class Candidate:
    chunk_id: UUID
    document_id: UUID
    title: str
    heading: str | None
    content: str
    vector_rank: int | None = None
    keyword_rank: int | None = None
    vector_score: float | None = None
    rrf_score: float = 0.0
    relevance: float = 0.0
    extra: dict = field(default_factory=dict)


class HybridSearcher:
    """Vector search (meaning) plus Postgres full-text search (exact words), fused with RRF.

    Vector search finds paraphrases ("money back" -> refund); keyword search finds exact
    terms vectors blur (order numbers, product names). RRF merges the two ranked lists using
    only ranks, so the two very different score scales never have to be compared.
    """

    def __init__(self, pool: ConnectionPool, embedder: Embedder):
        self._pool = pool
        self._embedder = embedder

    def search(self, query: str, limit: int) -> list[Candidate]:
        query_vector = to_pgvector(self._embedder.embed_query(query))
        by_id: dict[UUID, Candidate] = {}
        with self._pool.connection() as conn:
            vector_rows = conn.execute("""
                SELECT c.id, c.document_id, d.title, c.heading, c.content,
                       1 - (c.embedding <=> %(q)s::vector) AS similarity
                FROM kb_chunks c JOIN kb_documents d ON d.id = c.document_id
                ORDER BY c.embedding <=> %(q)s::vector
                LIMIT %(n)s""", {"q": query_vector, "n": limit}).fetchall()
            # plainto_tsquery ANDs every word; OR them instead so a long question still matches
            keyword_rows = conn.execute("""
                WITH q AS (
                    SELECT nullif(replace(plainto_tsquery('english', %(text)s)::text, '&', '|'), '')::tsquery AS query)
                SELECT c.id, c.document_id, d.title, c.heading, c.content
                FROM kb_chunks c JOIN kb_documents d ON d.id = c.document_id, q
                WHERE q.query IS NOT NULL AND c.tsv @@ q.query
                ORDER BY ts_rank_cd(c.tsv, q.query) DESC
                LIMIT %(n)s""", {"text": query, "n": limit}).fetchall()

        for rank, (cid, did, title, heading, content, similarity) in enumerate(vector_rows, start=1):
            c = by_id.setdefault(cid, Candidate(cid, did, title, heading, content))
            c.vector_rank, c.vector_score = rank, float(similarity)
            c.rrf_score += 1.0 / (RRF_K + rank)
        for rank, (cid, did, title, heading, content) in enumerate(keyword_rows, start=1):
            c = by_id.setdefault(cid, Candidate(cid, did, title, heading, content))
            c.keyword_rank = rank
            c.rrf_score += 1.0 / (RRF_K + rank)
        return sorted(by_id.values(), key=lambda c: c.rrf_score, reverse=True)[:limit]
