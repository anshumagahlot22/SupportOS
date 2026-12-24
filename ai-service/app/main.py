import logging
from contextlib import asynccontextmanager

import anyio

from fastapi import FastAPI, Request
from fastapi.responses import JSONResponse

from app.agent.approvals import ApprovalRepository
from app.agent.checkpoint import create_checkpointer
from app.agent.classifier import IntentClassifier
from app.agent.graph import SupportAgent
from app.agent.tools import ToolsApiClient
from app.api.routes import router
from app.conversations import TicketConversations
from app.config import Settings, get_settings
from app.db import create_pool, migrate
from app.errors import install_error_handlers
from app.kb.embeddings import create_embedder
from app.kb.ingest import IngestService
from app.kb.repository import KnowledgeBaseRepository
from app.llm.client import create_chat
from app.rag.answer import AnswerService
from app.rag.cache import AnswerCache
from app.rag.quality import QualityRepository
from app.rag.suggest import SuggestService
from app.search.hybrid import HybridSearcher
from app.search.rerank import LexicalReranker, LlmReranker

logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(name)s %(message)s")


def wire(app: FastAPI, settings: Settings) -> None:
    pool = create_pool(settings)
    migrate(pool, settings)
    embedder = create_embedder(settings)
    chat = create_chat(settings)
    repo = KnowledgeBaseRepository(pool)
    searcher = HybridSearcher(pool, embedder)
    reranker = LlmReranker(chat) if settings.reranker == "llm" else LexicalReranker()
    s = app.state
    s.settings, s.pool, s.repo, s.searcher, s.reranker, s.chat = settings, pool, repo, searcher, reranker, chat
    s.ingest = IngestService(repo, embedder, settings)
    cache = AnswerCache(settings, embedder) if settings.answer_cache_enabled else None
    s.quality = QualityRepository(pool)
    s.answers = AnswerService(searcher, reranker, chat, settings, cache, s.quality)
    s.suggest = SuggestService(searcher, reranker, chat, settings)
    s.tools = ToolsApiClient(settings)
    s.conversations = TicketConversations(settings)
    s.approvals = ApprovalRepository(pool)
    s.agent = SupportAgent(IntentClassifier(chat), s.tools, s.answers, settings,
                           create_checkpointer(settings), s.approvals)


def create_app(settings: Settings | None = None) -> FastAPI:
    @asynccontextmanager
    async def lifespan(app: FastAPI):
        resolved = settings or get_settings()
        anyio.to_thread.current_default_thread_limiter().total_tokens = resolved.worker_threads
        wire(app, resolved)
        yield
        app.state.pool.close()

    app = FastAPI(title="SupportOS AI service", lifespan=lifespan)
    install_error_handlers(app)
    app.include_router(router)

    @app.get("/health")
    def health(request: Request):
        try:
            with request.app.state.pool.connection() as conn:
                conn.execute("SELECT 1")
            return {"status": "UP"}
        except Exception:
            return JSONResponse({"status": "DOWN"}, status_code=503)

    return app


app = create_app()
