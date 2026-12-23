"""Offline retrieval and answer evaluation on data/eval/questions.json.

Builds a throwaway database (AI_DB_NAME, default ai_eval), indexes data/kb with the chunk size
given, then asks every question. The LLM is switched off on purpose so the run is repeatable and
needs no API key: answers come from the extractive fallback, which is what customers see when the
model is down.

    python scripts/eval_rag.py --chunk-size 800 --reranker lexical
"""
import argparse
import json
import os
from pathlib import Path

import sys

import psycopg

ROOT = Path(__file__).parents[1]
sys.path.insert(0, str(ROOT))


class _Down:
    name = "down"

    def complete(self, *_a, **_k):
        from app.llm.client import LlmUnavailable
        raise LlmUnavailable("eval runs without an LLM")


def main() -> None:
    p = argparse.ArgumentParser()
    p.add_argument("--chunk-size", type=int, default=800)
    p.add_argument("--chunk-overlap", type=int, default=120)
    p.add_argument("--reranker", choices=["lexical", "none"], default="lexical")
    p.add_argument("--json", action="store_true")
    args = p.parse_args()

    os.environ.setdefault("AI_DB_NAME", "ai_eval")
    os.environ.update(CHUNK_SIZE=str(args.chunk_size), CHUNK_OVERLAP=str(args.chunk_overlap),
                      EMBEDDING_PROVIDER=os.environ.get("EMBEDDING_PROVIDER", "hash"))
    from app.config import Settings
    from app.db import create_pool, migrate
    from app.kb.embeddings import create_embedder
    from app.kb.ingest import IngestService
    from app.kb.repository import KnowledgeBaseRepository
    from app.rag.answer import AnswerService
    from app.search.hybrid import HybridSearcher
    from app.search.rerank import LexicalReranker

    settings = Settings()
    admin = f"postgresql://{settings.postgres_user}:{settings.postgres_password}@{settings.db_host}:{settings.db_port}/postgres"
    with psycopg.connect(admin, autocommit=True) as conn:
        if not conn.execute("SELECT 1 FROM pg_database WHERE datname = %s", (settings.ai_db_name,)).fetchone():
            conn.execute(f'CREATE DATABASE "{settings.ai_db_name}"')
    pool = create_pool(settings)
    migrate(pool, settings)
    with pool.connection() as conn:
        conn.execute("TRUNCATE kb_documents CASCADE")
    embedder = create_embedder(settings)
    ingest = IngestService(KnowledgeBaseRepository(pool), embedder, settings)
    chunks = 0
    for path in sorted((ROOT / "data/kb").glob("*.md")):
        text = path.read_text(encoding="utf-8")
        chunks += ingest.ingest(text.splitlines()[0].lstrip("# "), path.name, text).document.chunk_count

    searcher = HybridSearcher(pool, embedder)

    class _NoRerank:
        def rerank(self, _q, candidates, top_k):
            out = candidates[:top_k]
            best = max((c.rrf_score for c in out), default=1.0) or 1.0
            for c in out:
                c.relevance = round(c.rrf_score / best, 4)
            return out

    reranker = LexicalReranker() if args.reranker == "lexical" else _NoRerank()
    answers = AnswerService(searcher, reranker, _Down(), settings)

    questions = json.loads((ROOT / "data/eval/questions.json").read_text())
    rows, hit1 = [], 0
    hit3 = correct = handover = 0
    in_scope = [q for q in questions if q["heading"]]
    for q in questions:
        sources = reranker.rerank(q["q"], searcher.search(q["q"], settings.search_candidates), settings.rerank_top_k)
        headings = [s.heading for s in sources]
        result = answers.answer(q["q"])
        if q["heading"]:
            h1 = bool(headings) and headings[0] == q["heading"]
            h3 = q["heading"] in headings[:3]
            ok = result.mode != "none" and all(f.lower() in result.answer.lower() for f in q["facts"])
        else:  # out of scope: the right outcome is a handover with no answer
            h1 = h3 = False
            ok = result.mode == "none"
        hit1 += h1
        hit3 += h3
        correct += ok
        handover += result.mode == "none"
        rows.append({"q": q["q"], "top": headings[0] if headings else None, "hit1": h1, "ok": ok,
                     "answer": result.answer[:110]})
    pool.close()
    summary = {
        "chunkSize": args.chunk_size, "reranker": args.reranker, "chunks": chunks,
        "hit@1": f"{hit1}/{len(in_scope)}", "hit@3": f"{hit3}/{len(in_scope)}",
        "correct": f"{correct}/{len(questions)}", "noAnswerHandovers": handover,
    }
    if args.json:
        print(json.dumps({"summary": summary, "rows": rows}, indent=2))
        return
    for r in rows:
        print(f"{'OK ' if r['ok'] else 'BAD'} {'H1' if r['hit1'] else '  '} {r['q'][:52]:52} | {r['answer']}")
    print(summary)


if __name__ == "__main__":
    main()
