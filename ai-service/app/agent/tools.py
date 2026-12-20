import time
import uuid
from dataclasses import dataclass
from decimal import Decimal
from typing import Protocol

import httpx
import jwt

from app.config import Settings


class ToolError(Exception):
    def __init__(self, status: int, code: str, message: str = ""):
        super().__init__(f"{status} {code} {message}".strip())
        self.status, self.code, self.message = status, code, message


@dataclass(frozen=True)
class OrderInfo:
    order_number: str
    customer_id: str
    item_summary: str
    amount: Decimal
    refunded_amount: Decimal
    status: str

    @property
    def refundable_amount(self) -> Decimal:
        return self.amount - self.refunded_amount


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
        return {"Authorization": f"Bearer {self._token()}", "X-Correlation-Id": str(uuid.uuid4()), **(extra or {})}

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
        return OrderInfo(o["orderNumber"], o["customerId"], o["itemSummary"], Decimal(str(o["amount"])),
                         Decimal(str(o["refundedAmount"])), o["status"])

    def create_refund(self, order_number: str, amount: Decimal, reason: str, idempotency_key: str) -> RefundInfo:
        r = self._client.post(f"/api/tools/orders/{order_number}/refunds",
                              json={"amount": str(amount), "reason": reason},
                              headers=self._headers({"Idempotency-Key": idempotency_key}))
        if r.status_code not in (200, 201):
            self._raise(r)
        b = r.json()
        return RefundInfo(b["id"], b["orderNumber"], Decimal(str(b["amount"])),
                          r.headers.get("Idempotent-Replayed") == "true")
