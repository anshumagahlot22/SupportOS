import hashlib
import math
from typing import Protocol

import httpx

from app.config import Settings
from app.kb.text import terms


class Embedder(Protocol):
    dim: int

    def embed_documents(self, texts: list[str]) -> list[list[float]]: ...

    def embed_query(self, text: str) -> list[float]: ...


class HashEmbedder:
    """Offline embedder: feature hashing of word unigrams and bigrams, L2-normalised.

    It only captures word overlap, not meaning, so it is for tests and offline development.
    Real use goes through Ollama (nomic-embed-text). Same output size, so the schema is shared.
    """

    def __init__(self, dim: int):
        self.dim = dim

    def _vector(self, text: str) -> list[float]:
        vec = [0.0] * self.dim
        words = terms(text)
        features = words + [f"{a}_{b}" for a, b in zip(words, words[1:])]
        for feature in features:
            digest = hashlib.blake2b(feature.encode(), digest_size=8).digest()
            index = int.from_bytes(digest[:4], "little") % self.dim
            sign = 1.0 if digest[4] & 1 else -1.0
            vec[index] += sign
        norm = math.sqrt(sum(v * v for v in vec)) or 1.0
        return [v / norm for v in vec]

    def embed_documents(self, texts: list[str]) -> list[list[float]]:
        return [self._vector(t) for t in texts]

    def embed_query(self, text: str) -> list[float]:
        return self._vector(text)


class OllamaEmbedder:
    """nomic-embed-text expects task prefixes for documents and queries."""

    def __init__(self, base_url: str, model: str, dim: int, timeout: float = 60.0):
        self.dim = dim
        self._model = model
        self._client = httpx.Client(base_url=base_url, timeout=timeout)

    def _embed(self, inputs: list[str]) -> list[list[float]]:
        response = self._client.post("/api/embed", json={"model": self._model, "input": inputs})
        response.raise_for_status()
        vectors = response.json()["embeddings"]
        if vectors and len(vectors[0]) != self.dim:
            raise ValueError(f"{self._model} returned {len(vectors[0])} dimensions, EMBEDDING_DIM is {self.dim}")
        return vectors

    def embed_documents(self, texts: list[str]) -> list[list[float]]:
        out: list[list[float]] = []
        for start in range(0, len(texts), 32):
            out.extend(self._embed([f"search_document: {t}" for t in texts[start:start + 32]]))
        return out

    def embed_query(self, text: str) -> list[float]:
        return self._embed([f"search_query: {text}"])[0]


def create_embedder(settings: Settings) -> Embedder:
    if settings.embedding_provider == "hash":
        return HashEmbedder(settings.embedding_dim)
    return OllamaEmbedder(settings.ollama_base_url, settings.ollama_embed_model, settings.embedding_dim)


def to_pgvector(vector: list[float]) -> str:
    return "[" + ",".join(f"{v:.6f}" for v in vector) + "]"
