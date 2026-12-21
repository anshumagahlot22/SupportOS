import uuid
from dataclasses import dataclass
from datetime import datetime, timezone
from decimal import Decimal

from psycopg_pool import ConnectionPool

_NAMESPACE = uuid.UUID("5b6f0c4e-6a8e-4c43-9e3a-3d1f0f2a7a11")
_COLUMNS = ("id, conversation_id, customer_id, order_number, amount, reason, status, requested_at, "
            "decided_by, decided_at, note, refund_id")


@dataclass(frozen=True)
class Approval:
    id: uuid.UUID
    conversation_id: str
    customer_id: uuid.UUID
    order_number: str
    amount: Decimal
    reason: str
    status: str
    requested_at: datetime
    decided_by: uuid.UUID | None
    decided_at: datetime | None
    note: str | None
    refund_id: str | None


def approval_id(conversation_id: str, message_id: str, order_number: str, amount: Decimal) -> uuid.UUID:
    return uuid.uuid5(_NAMESPACE, f"{conversation_id}|{message_id}|{order_number}|{amount:.2f}")


class ApprovalRepository:
    def __init__(self, pool: ConnectionPool):
        self._pool = pool

    def create_pending(self, id_: uuid.UUID, conversation_id: str, customer_id: str, order_number: str,
                       amount: Decimal, reason: str) -> Approval:
        """Idempotent: LangGraph re-runs an interrupted node from the top when it resumes, so this
        insert runs twice for one request. The derived id makes the second run a no-op."""
        with self._pool.connection() as conn:
            conn.execute(
                "INSERT INTO agent_approvals (id, conversation_id, customer_id, order_number, amount, reason, requested_at) "
                "VALUES (%s, %s, %s, %s, %s, %s, %s) ON CONFLICT (id) DO NOTHING",
                (id_, conversation_id, customer_id, order_number, amount, reason, datetime.now(timezone.utc)))
            return Approval(*conn.execute(f"SELECT {_COLUMNS} FROM agent_approvals WHERE id = %s", (id_,)).fetchone())

    def get(self, id_: uuid.UUID) -> Approval | None:
        with self._pool.connection() as conn:
            row = conn.execute(f"SELECT {_COLUMNS} FROM agent_approvals WHERE id = %s", (id_,)).fetchone()
        return Approval(*row) if row else None

    def list_pending(self) -> list[Approval]:
        with self._pool.connection() as conn:
            rows = conn.execute(f"SELECT {_COLUMNS} FROM agent_approvals WHERE status = 'PENDING' "
                                "ORDER BY requested_at").fetchall()
        return [Approval(*r) for r in rows]

    def decide(self, id_: uuid.UUID, approved: bool, decided_by: uuid.UUID, note: str | None) -> Approval | None:
        """Compare-and-set on status: if two agents press Approve at once, only one UPDATE matches."""
        with self._pool.connection() as conn:
            row = conn.execute(
                f"UPDATE agent_approvals SET status = %s, decided_by = %s, decided_at = %s, note = %s "
                f"WHERE id = %s AND status = 'PENDING' RETURNING {_COLUMNS}",
                ("APPROVED" if approved else "REJECTED", decided_by, datetime.now(timezone.utc), note, id_)).fetchone()
        return Approval(*row) if row else None

    def record_outcome(self, id_: uuid.UUID, status: str, refund_id: str | None) -> None:
        with self._pool.connection() as conn:
            conn.execute("UPDATE agent_approvals SET status = %s, refund_id = %s WHERE id = %s",
                         (status, refund_id, id_))
