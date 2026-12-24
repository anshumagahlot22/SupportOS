"""Day 8, round 2: offline answer quality, answer log, thumbs and the knowledge-gap report."""
import uuid

from app.llm.client import FallbackChat
from app.rag.answer import best_passage
from app.search.hybrid import Candidate
from tests.conftest import auth, ingest_seed_docs, token
from tests.test_bug_feedback_ownership import StubConversations
from tests.test_api import DownChat

RETURNS = Candidate(uuid.uuid4(), uuid.uuid4(), "Refunds and returns", "Refunds and returns > Return window",
                    "Most items can be returned within 10 days of delivery. Electronics such as earbuds, chargers "
                    "and smart watches have a 7-day return window. Items must be unused.")


def test_offline_answer_quotes_the_sentence_about_earbuds_not_the_first_one():
    RETURNS.relevance = 0.8
    text, source = best_passage("How many days do I have to return earbuds?", [RETURNS])
    assert "7-day" in text and "10 days" not in text and source is RETURNS


def test_offline_answer_adds_a_second_sentence_when_it_covers_more_of_the_question():
    shipping = Candidate(uuid.uuid4(), uuid.uuid4(), "Shipping", "Shipping > Changing the address",
                         "The delivery address can be changed from My Orders until the order is shipped. "
                         "After it ships, the address cannot be changed.")
    shipping.relevance = 0.7
    text, _ = best_passage("Can I change my delivery address after the order ships?", [shipping])
    assert text.startswith("The delivery address") and "cannot be changed" in text


def test_extractive_answer_through_the_api_is_about_earbuds(client):
    ingest_seed_docs(client)
    client.app.state.answers._chat = FallbackChat([DownChat()])
    body = client.post("/api/ai/answer", headers=auth("CUSTOMER"),
                       json={"question": "How many days do I have to return earbuds?"}).json()
    assert body["mode"] == "extractive" and "7-day" in body["answer"]


def test_handovers_and_thumbs_down_show_up_in_the_gap_report(client):
    ingest_seed_docs(client)
    for _ in range(2):
        client.post("/api/ai/answer", headers=auth("CUSTOMER"), json={"question": "Do you sell gift wrapping?"})
    client.post("/api/ai/answer", headers=auth("CUSTOMER"), json={"question": "do you sell gift wrapping"})
    owner = token("CUSTOMER")
    client.app.state.conversations = StubConversations(owner)
    r = client.post("/api/ai/feedback", headers={"Authorization": f"Bearer {owner}"},
                    json={"messageId": "m2", "conversationId": "c-1", "helpful": False})
    assert r.status_code == 204
    gaps = client.get("/api/ai/kb/gaps", headers=auth("ADMIN")).json()
    assert gaps[0]["question"].lower().startswith("do you sell gift wrapping") and gaps[0]["handovers"] == 3
    assert any(g["question"] == "Can I return a shirt?" and g["thumbsDown"] == 1 for g in gaps)


def test_a_second_vote_replaces_the_first(client):
    owner = token("CUSTOMER")
    client.app.state.conversations = StubConversations(owner)
    headers = {"Authorization": f"Bearer {owner}"}
    vote = {"messageId": "m2", "conversationId": "c-1"}
    client.post("/api/ai/feedback", headers=headers, json={**vote, "helpful": False})
    client.post("/api/ai/feedback", headers=headers, json={**vote, "helpful": True})
    stats = client.get("/api/ai/stats", headers=auth("ADMIN")).json()
    assert stats["votes"] == 1 and stats["helpfulVotes"] == 1


def test_only_admins_see_gaps_and_only_customers_vote(client):
    assert client.get("/api/ai/kb/gaps", headers=auth("AGENT")).status_code == 403
    assert client.post("/api/ai/feedback", headers=auth("AGENT"), json={
        "messageId": "m", "conversationId": "c", "helpful": True}).status_code == 403
