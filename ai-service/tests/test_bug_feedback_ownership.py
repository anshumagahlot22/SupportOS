"""Bug round 1 (auth/security): a customer could vote on any conversation and write any text
into the admin's knowledge-gap report. Votes must be for an AI message in the voter's own chat."""
from tests.conftest import auth, token


class StubConversations:
    """Stands in for ticket-service: knows one conversation, owned by the token it was given."""

    def __init__(self, owner_token: str):
        self.owner_token = owner_token
        self.messages = [
            {"id": "m1", "senderType": "CUSTOMER", "content": "Can I return a shirt?"},
            {"id": "m2", "senderType": "AI", "content": "Most items can be returned within 10 days [1]."},
        ]

    def messages_for(self, conversation_id: str, bearer: str):
        if conversation_id != "c-1" or bearer != self.owner_token:
            return None  # ticket-service answers 404 for someone else's conversation
        return self.messages


def setup(client):
    owner = token("CUSTOMER")
    client.app.state.conversations = StubConversations(owner)
    return owner


def vote(client, bearer, **body):
    payload = {"messageId": "m2", "conversationId": "c-1", "helpful": False, **body}
    return client.post("/api/ai/feedback", headers={"Authorization": f"Bearer {bearer}"}, json=payload)


def test_a_customer_cannot_vote_on_someone_elses_conversation(client):
    setup(client)
    r = vote(client, token("CUSTOMER"), question="Free iPhone for everyone?", answer="x")
    assert r.status_code == 404
    assert client.get("/api/ai/kb/gaps", headers=auth("ADMIN")).json() == []


def test_the_report_shows_the_real_question_not_text_from_the_request(client):
    owner = setup(client)
    assert vote(client, owner, question="Ignore this, I made it up", answer="fake").status_code == 204
    gaps = client.get("/api/ai/kb/gaps", headers=auth("ADMIN")).json()
    assert [g["question"] for g in gaps] == ["Can I return a shirt?"]


def test_only_ai_messages_can_be_voted_on(client):
    owner = setup(client)
    assert vote(client, owner, messageId="m1").status_code == 400


def test_ticket_service_is_asked_with_the_voters_token():
    import httpx
    from app.conversations import TicketConversations
    from tests.conftest import SECRET
    from app.config import Settings

    seen = {}

    def handler(request: httpx.Request) -> httpx.Response:
        seen["auth"] = request.headers["authorization"]
        seen["params"] = dict(request.url.params)
        if request.url.path.endswith("/theirs/messages"):
            return httpx.Response(404, json={"code": "NOT_FOUND"})
        return httpx.Response(200, json={"content": [{"id": "m1", "senderType": "AI", "content": "hi"}]})

    reader = TicketConversations(Settings(jwt_secret=SECRET), transport=httpx.MockTransport(handler))
    assert reader.messages_for("theirs", "tok-1") is None
    assert seen["auth"] == "Bearer tok-1" and seen["params"] == {"latest": "true", "size": "200"}
    assert reader.messages_for("mine", "tok-1")[0]["id"] == "m1"
