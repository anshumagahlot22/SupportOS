"""Index every .md file in a folder:  python -m app.cli ingest data/kb"""
import sys
from pathlib import Path

from app.config import get_settings
from app.db import create_pool, migrate
from app.kb.embeddings import create_embedder
from app.kb.ingest import IngestService
from app.kb.repository import KnowledgeBaseRepository


def main(argv: list[str]) -> int:
    if len(argv) != 2 or argv[0] != "ingest":
        print(__doc__)
        return 2
    settings = get_settings()
    pool = create_pool(settings)
    try:
        migrate(pool, settings)
        embedder = create_embedder(settings)
        service = IngestService(KnowledgeBaseRepository(pool), embedder, settings)
        changed = False
        for path in sorted(Path(argv[1]).glob("*.md")):
            text = path.read_text(encoding="utf-8")
            first = text.lstrip().splitlines()[0] if text.strip() else path.stem
            title = first.lstrip("# ").strip() if first.startswith("#") else path.stem.replace("-", " ").title()
            result = service.ingest(title, path.name, text)
            changed = changed or result.status != "unchanged"
            print(f"{result.status:9} {path.name} ({result.document.chunk_count} chunks, v{result.document.version})")
        if changed and settings.answer_cache_enabled:
            from app.rag.cache import AnswerCache
            AnswerCache(settings, embedder).clear()  # cached answers may cite the old text
    finally:
        pool.close()
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
