"""Day 8, round 1: semantic answer cache and suggested replies."""
from tests.conftest import auth, ingest_seed_docs
from tests.test_api import DownChat, ScriptedChat
from app.llm.client import FallbackChat

Q = "How many days do I have to return earbuds?"


def ask(client, question=Q):
    r = client.post("/api/ai/answer", headers=auth("CUSTOMER"), json={"question": question})
    assert r.status_code == 200, r.text
    return r.json()


CONFIDENT = ScriptedChat("Electronics such as earbuds have a 7-day return window [1].")


def test_repeated_question_is_served_from_the_cache(client):
    ingest_seed_docs(client)
    client.app.state.answers._chat = CONFIDENT
    first = ask(client)
    second = ask(client)
    assert first["signals"]["cache"] == "miss" and first["needsHuman"] is False
    assert second["signals"]["cache"] == "hit" and second["provider"] == "cache"
    assert second["answer"] == first["answer"] and second["citations"][0]["title"] == first["citations"][0]["title"]


def test_knowledge_base_change_clears_the_cache(client):
    ingest_seed_docs(client)
    client.app.state.answers._chat = CONFIDENT
    ask(client)
    assert ask(client)["signals"]["cache"] == "hit"
    client.post("/api/ai/kb/documents", headers=auth("ADMIN"),
                json={"title": "Gift cards", "source": "gift-cards.md", "content": "# Gift cards\n\nValid for a year."})
    assert ask(client)["signals"]["cache"] == "miss"


def test_answers_flagged_for_a_human_are_not_cached(client):
    ingest_seed_docs(client)
    client.app.state.answers._chat = FallbackChat([DownChat()])  # extractive, needs a human
    ask(client)
    assert ask(client)["signals"].get("cache") == "miss"


def test_suggested_reply_cites_the_knowledge_base(client):
    ingest_seed_docs(client)
    r = client.post("/api/ai/agent/suggest", headers=auth("AGENT"), json={"messages": [
        {"senderType": "CUSTOMER", "content": "Hi"},
        {"senderType": "AI", "content": "Hello! How can I help?"},
        {"senderType": "CUSTOMER", "content": Q},
    ]})
    assert r.status_code == 200, r.text
    body = r.json()
    assert body["mode"] == "generated" and "[1]" in body["suggestion"]
    assert body["citations"][0]["title"] == "Refunds and returns"


def test_suggestion_without_a_customer_question_is_a_greeting(client):
    body = client.post("/api/ai/agent/suggest", headers=auth("AGENT"), json={"messages": []}).json()
    assert body["mode"] == "holding" and body["citations"] == []


def test_suggestion_falls_back_when_the_llm_is_down(client):
    ingest_seed_docs(client)
    client.app.state.suggest._chat = FallbackChat([DownChat()])
    try:
        body = client.post("/api/ai/agent/suggest", headers=auth("AGENT"),
                           json={"messages": [{"senderType": "CUSTOMER", "content": Q}]}).json()
    finally:
        client.app.state.suggest._chat = client.app.state.answers._chat
    assert body["mode"] == "extractive" and len(body["citations"]) == 1


def test_customers_cannot_ask_for_suggestions(client):
    r = client.post("/api/ai/agent/suggest", headers=auth("CUSTOMER"), json={"messages": []})
    assert r.status_code == 403
