import time
import uuid
from pathlib import Path

import jwt
import pytest
from fastapi.testclient import TestClient
from testcontainers.postgres import PostgresContainer

from app.config import Settings
from app.main import create_app

SECRET = "test-secret-test-secret-test-secret-1234"
KB_DIR = Path(__file__).resolve().parents[1] / "data" / "kb"


@pytest.fixture(scope="session")
def postgres():
    with PostgresContainer("pgvector/pgvector:pg16", username="supportos", password="supportos",
                           dbname="ai_db", driver=None) as pg:
        yield pg


@pytest.fixture(scope="session")
def settings(postgres) -> Settings:
    return Settings(
        db_host=postgres.get_container_host_ip(), db_port=int(postgres.get_exposed_port(5432)),
        ai_db_name="ai_db", postgres_user="supportos", postgres_password="supportos",
        jwt_secret=SECRET, llm_provider="fake", embedding_provider="hash", embedding_dim=768,
        reranker="lexical", chunk_size=500, chunk_overlap=80)


@pytest.fixture(scope="session")
def app_client(settings):
    app = create_app(settings)
    with TestClient(app) as client:
        yield client


@pytest.fixture
def client(app_client):
    """Empty knowledge base and the default fake LLM for every test."""
    state = app_client.app.state
    with state.pool.connection() as conn:
        conn.execute("TRUNCATE kb_documents CASCADE")
    original_chat = state.answers._chat
    yield app_client
    state.answers._chat = original_chat


def token(role: str, expires_in: int = 300) -> str:
    now = int(time.time())
    return jwt.encode({"iss": "supportos-auth", "sub": str(uuid.uuid4()), "email": f"{role.lower()}@example.com",
                       "role": role, "iat": now, "exp": now + expires_in}, SECRET, algorithm="HS256")


def auth(role: str) -> dict:
    return {"Authorization": f"Bearer {token(role)}"}


def ingest_seed_docs(client) -> None:
    for path in sorted(KB_DIR.glob("*.md")):
        text = path.read_text(encoding="utf-8")
        title = text.splitlines()[0].lstrip("# ").strip()
        r = client.post("/api/ai/kb/documents", headers=auth("ADMIN"),
                        json={"title": title, "source": path.name, "content": text})
        assert r.status_code == 201, r.text
