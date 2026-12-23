import logging
import re
from importlib import resources

from psycopg_pool import ConnectionPool

from app.config import Settings

log = logging.getLogger(__name__)

_MIGRATION_NAME = re.compile(r"^V(\d+)__.+\.sql$")


def create_pool(settings: Settings) -> ConnectionPool:
    pool = ConnectionPool(settings.database_url, min_size=1, max_size=settings.db_pool_max, open=False,
                          kwargs={"autocommit": False})
    pool.open(wait=True, timeout=30)
    return pool


def migrate(pool: ConnectionPool, settings: Settings) -> list[int]:
    """Applies new SQL files from app/migrations in version order (a tiny Flyway).

    A Postgres advisory lock makes it safe when several instances start at once.
    """
    files = sorted(
        ((int(m.group(1)), f.name) for f in resources.files("app.migrations").iterdir()
         if (m := _MIGRATION_NAME.match(f.name))),
    )
    applied_now: list[int] = []
    with pool.connection() as conn:
        conn.execute("SELECT pg_advisory_xact_lock(727274)")
        conn.execute("""
            CREATE TABLE IF NOT EXISTS schema_migrations (
                version    INT PRIMARY KEY,
                name       TEXT NOT NULL,
                applied_at TIMESTAMPTZ NOT NULL DEFAULT now())""")
        done = {row[0] for row in conn.execute("SELECT version FROM schema_migrations")}
        for version, name in files:
            if version in done:
                continue
            sql = resources.files("app.migrations").joinpath(name).read_text()
            conn.execute(sql.replace("{dim}", str(settings.embedding_dim)))
            conn.execute("INSERT INTO schema_migrations (version, name) VALUES (%s, %s)", (version, name))
            applied_now.append(version)
            log.info("Applied migration %s", name)
        dim = conn.execute("""
            SELECT atttypmod FROM pg_attribute
            WHERE attrelid = 'kb_chunks'::regclass AND attname = 'embedding'""").fetchone()[0]
        if dim != settings.embedding_dim:
            raise RuntimeError(f"kb_chunks.embedding has {dim} dimensions but EMBEDDING_DIM is "
                               f"{settings.embedding_dim}; re-create ai_db or change EMBEDDING_DIM")
    return applied_now
