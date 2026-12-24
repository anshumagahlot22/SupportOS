from functools import lru_cache
from typing import Literal

from pydantic import Field
from pydantic_settings import BaseSettings, SettingsConfigDict


class Settings(BaseSettings):
    """All settings come from environment variables (the same .env the Java services use)."""

    model_config = SettingsConfigDict(env_file=None, extra="ignore", case_sensitive=False)

    # Database
    db_host: str = "localhost"
    db_port: int = 5432
    ai_db_name: str = "ai_db"
    postgres_user: str = "supportos"
    postgres_password: str = "supportos"
    db_pool_max: int = 20

    # Auth: same HS256 secret and issuer as auth-service
    jwt_secret: str = Field(min_length=32)
    jwt_issuer: str = "supportos-auth"

    # LLM: Groq by default, Ollama as local fallback (both speak the OpenAI chat API)
    llm_provider: Literal["groq", "ollama", "fake"] = "groq"
    llm_fallback_enabled: bool = True
    llm_timeout_seconds: float = 30.0
    groq_api_key: str = ""
    groq_base_url: str = "https://api.groq.com/openai/v1"
    groq_model: str = "llama-3.3-70b-versatile"
    ollama_base_url: str = "http://localhost:11434"
    ollama_model: str = "llama3.1:8b"

    # Embeddings: Ollama model in real use, a local hashing embedder for tests and offline dev
    embedding_provider: Literal["ollama", "hash"] = "ollama"
    ollama_embed_model: str = "nomic-embed-text"
    embedding_dim: int = 768

    # Retrieval
    chunk_size: int = 800
    chunk_overlap: int = 120
    search_candidates: int = 20
    rerank_top_k: int = 5
    reranker: Literal["llm", "lexical"] = "llm"
    confidence_threshold: float = 0.55
    # Semantic cache for confident knowledge-base answers (Redis vector search)
    answer_cache_enabled: bool = True
    answer_cache_distance: float = 0.08  # cosine distance; 0.08 is about 0.92 similarity
    answer_cache_ttl_seconds: int = 24 * 3600
    fake_llm_delay_ms: int = 0  # only for LLM_PROVIDER=fake: imitate a real model's latency in benchmarks

    # Sync endpoints run in a thread pool. Almost all their time is spent waiting on the LLM, so
    # the default of 40 threads per worker queues requests long before CPU or the DB are busy.
    worker_threads: int = 200

    # Agent
    tools_api_url: str = "http://localhost:8083"
    ticket_service_url: str = "http://localhost:8082"
    agent_user_id: str = "00000000-0000-0000-0000-0000000a1a01"  # identity the agent uses at tools-api
    agent_auto_refund_limit: float = 2000.0  # rupees the agent may refund without a human approving
    agent_max_steps: int = 12  # LangGraph recursion limit, a guard against loops
    redis_url: str = "redis://localhost:6379"
    checkpointer: Literal["redis", "memory"] = "redis"
    checkpoint_ttl_minutes: int = 7 * 24 * 60  # conversation state expires a week after its last use

    @property
    def database_url(self) -> str:
        return (f"host={self.db_host} port={self.db_port} dbname={self.ai_db_name} "
                f"user={self.postgres_user} password={self.postgres_password}")


@lru_cache
def get_settings() -> Settings:
    return Settings()
