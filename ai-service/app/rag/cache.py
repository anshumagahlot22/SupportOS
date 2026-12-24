import json
import logging
import uuid

from app.config import Settings
from app.kb.embeddings import Embedder
from app.search.hybrid import Candidate

log = logging.getLogger(__name__)


class AnswerCache:
    """Semantic cache for knowledge-base answers, in Redis with vector search (redisvl).

    A new question is embedded once; if a cached question is close enough (cosine distance under
    the threshold), its answer comes back without retrieval, re-ranking or an LLM call. Only
    confident answers are stored, and the whole cache is cleared whenever the knowledge base
    changes, so a cached answer never outlives the document it cites.
    """

    def __init__(self, settings: Settings, embedder: Embedder):
        from redisvl.extensions.cache.llm import SemanticCache
        from redisvl.utils.vectorize import CustomTextVectorizer

        import redis

        dim = settings.embedding_dim
        self._embedder = embedder
        self._redis = redis.Redis.from_url(settings.redis_url)
        # outside the cache's own key prefix, which clear() deletes
        self._generation_key = "supportos:answer_cache_generation"
        # Vectors are always passed in explicitly; this vectorizer only tells redisvl the size.
        sizing = CustomTextVectorizer(embed=lambda _text: [0.0] * dim)
        self._cache = SemanticCache(name="supportos_answers", redis_url=settings.redis_url,
                                    distance_threshold=settings.answer_cache_distance,
                                    ttl=settings.answer_cache_ttl_seconds, vectorizer=sizing)

    def generation(self) -> int:
        try:
            return int(self._redis.get(self._generation_key) or 0)
        except Exception as e:
            log.warning("Answer cache generation read failed: %s", type(e).__name__)
            return -1  # unknown: put() will refuse to store

    def get(self, question: str):
        """Returns (answer dict, query vector, generation). put() reuses the last two on a miss."""
        generation = self.generation()
        vector = self._embedder.embed_query(question)
        try:
            hits = self._cache.check(vector=vector, num_results=1, return_fields=["response", "metadata"])
        except Exception as e:  # a cache must never break answering
            log.warning("Answer cache read failed: %s", type(e).__name__)
            return None, vector, generation
        if not hits:
            return None, vector, generation
        data = json.loads(hits[0]["response"])
        data["distance"] = float(hits[0].get("vector_distance", 0.0))
        return data, vector, generation

    def put(self, question: str, vector: list[float], answer: str, confidence: float,
            citations: list[tuple[int, Candidate]], generation: int) -> bool:
        """Stores the answer unless the knowledge base changed since get(). True if stored."""
        if generation < 0 or self.generation() != generation:
            return False
        payload = {
            "answer": answer,
            "confidence": confidence,
            "citations": [{"marker": m, "chunk_id": str(c.chunk_id), "document_id": str(c.document_id),
                           "title": c.title, "heading": c.heading, "content": c.content, "relevance": c.relevance}
                          for m, c in citations],
        }
        try:
            self._cache.store(prompt=question, response=json.dumps(payload), vector=vector)
            return True
        except Exception as e:
            log.warning("Answer cache write failed: %s", type(e).__name__)
            return False

    def clear(self) -> None:
        try:
            self._redis.incr(self._generation_key)  # first, so an answer in flight can't be stored after
            self._cache.clear()
        except Exception as e:
            log.warning("Answer cache clear failed: %s", type(e).__name__)

    @staticmethod
    def citations_from(data: dict) -> list[tuple[int, Candidate]]:
        out = []
        for c in data["citations"]:
            cand = Candidate(uuid.UUID(c["chunk_id"]), uuid.UUID(c["document_id"]), c["title"], c["heading"], c["content"])
            cand.relevance = c["relevance"]
            out.append((c["marker"], cand))
        return out
