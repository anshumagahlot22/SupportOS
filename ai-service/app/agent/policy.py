from dataclasses import dataclass
from decimal import Decimal
from typing import Literal

from app.agent.tools import OrderInfo

REFUNDABLE_STATUSES = {"DELIVERED", "PARTIALLY_REFUNDED"}


@dataclass(frozen=True)
class PolicyDecision:
    outcome: Literal["allow", "needs_approval", "deny"]
    code: str
    reason: str


def check_order_access(order: OrderInfo | None, customer_id: str, is_staff: bool) -> PolicyDecision:
    # "Not found" and "someone else's order" look the same to a customer, so order numbers can't be probed
    if order is None or (not is_staff and order.customer_id != customer_id):
        return PolicyDecision("deny", "ORDER_NOT_FOUND", "No order with that number on this account")
    return PolicyDecision("allow", "OK", "")


def check_refund(order: OrderInfo, amount: Decimal, auto_limit: Decimal) -> PolicyDecision:
    """Runs in code after the model has decided, so no prompt can talk its way past it."""
    if order.status not in REFUNDABLE_STATUSES:
        return PolicyDecision("deny", "NOT_DELIVERED",
                              f"Refunds start after delivery; this order is {order.status.lower().replace('_', ' ')}")
    if amount <= 0:
        return PolicyDecision("deny", "INVALID_AMOUNT", "Refund amount must be more than zero")
    if amount > order.refundable_amount:
        return PolicyDecision("deny", "EXCEEDS_ORDER",
                              f"Only ₹{order.refundable_amount:,.2f} of this order can still be refunded")
    if amount > auto_limit:
        return PolicyDecision("needs_approval", "OVER_AUTO_LIMIT",
                              f"Refunds above ₹{auto_limit:,.0f} need a support agent's approval")
    # The limit is per order, not per request: otherwise asking for the money in pieces under
    # the limit gets any amount back with no person involved.
    if order.refunded_amount + amount > auto_limit:
        return PolicyDecision("needs_approval", "OVER_AUTO_LIMIT_TOTAL",
                              f"Refunds on one order above ₹{auto_limit:,.0f} in total need a support agent's approval")
    return PolicyDecision("allow", "OK", "")
