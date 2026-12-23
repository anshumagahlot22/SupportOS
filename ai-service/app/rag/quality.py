import logging
import re
from dataclasses import dataclass
from datetime import datetime, timedelta, timezone

from psycopg_pool import ConnectionPool

log = logging.getLogger(__name__)


@dataclass(frozen=True)
class Gap:
    question: str
    times: int
    handovers: int
    thumbs_down: int
    last_asked: datetime
    closest_section: str | None


def _normalize(question: str) -> str:
    return re.sub(r"\s+", " ", re.sub(r"[^\w\s₹]", " ", question.lower())).strip()


class QualityRepository:
    """Answer log, customer thumbs, and the knowledge-gap report built from them."""

    def __init__(self, pool: ConnectionPool):
        self._pool = pool

    def log_answer(self, question: str, mode: str, confidence: float, needs_human: bool,
                   top_section: str | None, latency_ms: int) -> None:
        try:
            with self._pool.connection() as conn:
                conn.execute("INSERT INTO answer_log (question, mode, confidence, needs_human, top_section, latency_ms) "
                             "VALUES (%s, %s, %s, %s, %s, %s)",
                             (question[:2000], mode, confidence, needs_human, top_section, latency_ms))
        except Exception as e:  # logging must never break answering
            log.warning("Answer log write failed: %s", type(e).__name__)

    def record_feedback(self, message_id: str, user_id: str, conversation_id: str, question: str,
                        answer: str, helpful: bool) -> None:
        """A second vote on the same message replaces the first (people change their minds)."""
        with self._pool.connection() as conn:
            conn.execute(
                "INSERT INTO answer_feedback (message_id, user_id, conversation_id, question, answer, helpful) "
                "VALUES (%s, %s, %s, %s, %s, %s) ON CONFLICT (message_id, user_id) "
                "DO UPDATE SET helpful = EXCLUDED.helpful, created_at = now()",
                (message_id, user_id, conversation_id, question[:2000], answer[:4000], helpful))

    def gaps(self, days: int = 30, limit: int = 50) -> list[Gap]:
        """Questions the knowledge base did not answer well: handed to a human, or voted down.

        Same question in different case or punctuation counts once; the most frequent come first.
        """
        since = datetime.now(timezone.utc) - timedelta(days=days)
        with self._pool.connection() as conn:
            handovers = conn.execute(
                "SELECT question, created_at, top_section FROM answer_log WHERE needs_human AND created_at >= %s",
                (since,)).fetchall()
            downs = conn.execute(
                "SELECT question, created_at FROM answer_feedback WHERE NOT helpful AND created_at >= %s",
                (since,)).fetchall()
        groups: dict[str, dict] = {}

        def bucket(q: str, at: datetime) -> dict:
            g = groups.setdefault(_normalize(q), {"question": q, "handovers": 0, "down": 0, "last": at, "section": None})
            if at >= g["last"]:
                g["last"], g["question"] = at, q
            return g

        for q, at, section in handovers:
            g = bucket(q, at)
            g["handovers"] += 1
            g["section"] = g["section"] or section
        for q, at in downs:
            bucket(q, at)["down"] += 1
        out = [Gap(g["question"], g["handovers"] + g["down"], g["handovers"], g["down"], g["last"], g["section"])
               for g in groups.values()]
        out.sort(key=lambda g: (-g.times, -g.last_asked.timestamp()))
        return out[:limit]

    def csat(self, days: int = 30) -> tuple[int, int]:
        """(helpful votes, all votes) in the window."""
        since = datetime.now(timezone.utc) - timedelta(days=days)
        with self._pool.connection() as conn:
            up, total = conn.execute("SELECT count(*) FILTER (WHERE helpful), count(*) FROM answer_feedback "
                                     "WHERE created_at >= %s", (since,)).fetchone()
        return up, total

    def answer_stats(self, days: int = 30) -> dict:
        since = datetime.now(timezone.utc) - timedelta(days=days)
        with self._pool.connection() as conn:
            total, auto, p95 = conn.execute(
                "SELECT count(*), count(*) FILTER (WHERE NOT needs_human), "
                "coalesce(percentile_disc(0.95) WITHIN GROUP (ORDER BY latency_ms), 0) "
                "FROM answer_log WHERE created_at >= %s", (since,)).fetchone()
        return {"answers": total, "answeredWithoutHuman": auto, "p95LatencyMs": p95}
