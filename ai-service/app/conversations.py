import logging

import httpx

from app.config import Settings
from app.errors import ApiException

log = logging.getLogger(__name__)


class TicketConversations:
    """Reads a chat from ticket-service *with the caller's own token*, so ticket-service decides
    whether the caller may see it. Used to check a vote before it is stored."""

    def __init__(self, settings: Settings, transport: httpx.BaseTransport | None = None):
        self._client = httpx.Client(base_url=settings.ticket_service_url, timeout=5.0, transport=transport)

    def messages_for(self, conversation_id: str, bearer: str) -> list[dict] | None:
        """The newest messages, oldest first; None when the conversation isn't the caller's."""
        try:
            r = self._client.get(f"/api/conversations/{conversation_id}/messages",
                                 params={"latest": "true", "size": 200},
                                 headers={"Authorization": f"Bearer {bearer}"})
        except httpx.HTTPError as e:
            log.warning("ticket-service unreachable: %s", type(e).__name__)
            raise ApiException(503, "TICKETS_UNAVAILABLE", "Could not check the conversation, try again")
        if r.status_code in (400, 403, 404):
            return None
        if r.status_code != 200:
            raise ApiException(503, "TICKETS_UNAVAILABLE", "Could not check the conversation, try again")
        return r.json()["content"]


def question_for(messages: list[dict], message_id: str) -> tuple[str, str] | None:
    """(customer question, AI answer) for an AI message: the customer's last message before it."""
    for i, m in enumerate(messages):
        if m["id"] == message_id:
            if m["senderType"] != "AI":
                return None
            asked = next((p["content"] for p in reversed(messages[:i]) if p["senderType"] == "CUSTOMER"), None)
            return (asked, m["content"]) if asked else None
    return None
