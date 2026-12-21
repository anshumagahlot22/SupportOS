import time
import uuid
from contextlib import contextmanager
from contextvars import ContextVar
from dataclasses import dataclass
from decimal import Decimal
from typing import Protocol

import httpx
import jwt

from app.config import Settings


# Set while a human approver's decision is being carried out, so tools-api records and limits the
# refund under that person. The token lives only for the request and never enters checkpointed state.
_acting_token: ContextVar[str | None] = ContextVar("acting_token", default=None)


@contextmanager
def acting_as(bearer_token: str):
    reset = _acting_token.set(bearer_token)
    try:
        yield
    finally:
        _acting_token.reset(reset)


class ToolError(Exception):
    def __init__(self, status: int, code: str, message: str = ""):
        super().__init__(f"{status} {code} {message}".strip())
        self.status, self.code, self.message = status, code, message


def to_paise(rupees: Decimal) -> int:
    return int((rupees * 100).quantize(Decimal("1")))


def to_rupees(paise: int) -> Decimal:
    return (Decimal(paise) / 100).quantize(Decimal("0.01"))


@dataclass(frozen=True)
class OrderInfo:
    """Stored in checkpointed agent state, so money is held as integer paise."""
    order_number: str
    customer_id: str
    item_summary: str
    amount_paise: int
    refunded_paise: int
    status: str

    @property
    def amount(self) -> Decimal:
        return to_rupees(self.amount_paise)

    @property
    def refunded_amount(self) -> Decimal:
        return to_rupees(self.refunded_paise)

    @property
    def refundable_amount(self) -> Decimal:
        return to_rupees(self.amount_paise - self.refunded_paise)


@dataclass(frozen=True)
class RefundInfo:
    refund_id: str
    order_number: str
    amount: Decimal
    replayed: bool


class Tools(Protocol):
    def get_order(self, order_number: str) -> OrderInfo | None: ...

    def create_refund(self, order_number: str, amount: Decimal, reason: str, idempotency_key: str) -> RefundInfo: ...


class ToolsApiClient:
    """Calls the Java tools-api. The agent signs a short-lived token for its own service identity
    (role AGENT), so every tool call is audited under the agent, never under the customer."""

    def __init__(self, settings: Settings, transport: httpx.BaseTransport | None = None):
        self._settings = settings
        self._client = httpx.Client(base_url=settings.tools_api_url, timeout=10.0, transport=transport)

    def _token(self) -> str:
        now = int(time.time())
        return jwt.encode({"iss": self._settings.jwt_issuer, "sub": self._settings.agent_user_id,
                           "email": "ai-agent@supportos.local", "role": "AGENT", "iat": now, "exp": now + 60},
                          self._settings.jwt_secret, algorithm="HS256")

    def _headers(self, extra: dict | None = None) -> dict:
        token = _acting_token.get() or self._token()
        return {"Authorization": f"Bearer {token}", "X-Correlation-Id": str(uuid.uuid4()), **(extra or {})}

    @staticmethod
    def _raise(response: httpx.Response) -> None:
        try:
            body = response.json()
        except ValueError:
            body = {}
        raise ToolError(response.status_code, body.get("code", "TOOL_ERROR"), body.get("message", ""))

    def get_order(self, order_number: str) -> OrderInfo | None:
        r = self._client.get(f"/api/tools/orders/{order_number}", headers=self._headers())
        if r.status_code == 404:
            return None
        if r.status_code != 200:
            self._raise(r)
        o = r.json()["order"]
        return OrderInfo(o["orderNumber"], o["customerId"], o["itemSummary"], to_paise(Decimal(str(o["amount"]))),
                         to_paise(Decimal(str(o["refundedAmount"]))), o["status"])

    def create_refund(self, order_number: str, amount: Decimal, reason: str, idempotency_key: str) -> RefundInfo:
        r = self._client.post(f"/api/tools/orders/{order_number}/refunds",
                              json={"amount": str(amount), "reason": reason},
                              headers=self._headers({"Idempotency-Key": idempotency_key}))
        if r.status_code not in (200, 201):
            self._raise(r)
        b = r.json()
        return RefundInfo(b["id"], b["orderNumber"], Decimal(str(b["amount"])),
                          r.headers.get("Idempotent-Replayed") == "true")
