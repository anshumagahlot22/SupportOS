import httpx

from app.llm.client import FallbackChat
from tests.conftest import auth, ingest_seed_docs, token


class ScriptedChat:
    name = "scripted"

    def __init__(self, reply: str):
        self.reply = reply

    def complete(self, messages, **kwargs):
        return self.reply


class DownChat:
    name = "groq"

    def complete(self, messages, **kwargs):
        raise httpx.ConnectError("groq unreachable")


def test_ingest_is_idempotent_and_versions_changes(client):
    doc = {"title": "Gift cards", "source": "gift-cards.md",
           "content": "# Gift cards\n\nGift cards are valid for one year and cannot be refunded."}
    first = client.post("/api/ai/kb/documents", headers=auth("ADMIN"), json=doc)
    assert first.status_code == 201 and first.json()["status"] == "created"

    again = client.post("/api/ai/kb/documents", headers=auth("ADMIN"), json=doc)
    assert again.status_code == 200 and again.json()["status"] == "unchanged"
    assert again.json()["document"]["version"] == 1

    doc["content"] = "# Gift cards\n\nGift cards are valid for two years and cannot be refunded."
    changed = client.post("/api/ai/kb/documents", headers=auth("ADMIN"), json=doc)
    assert changed.json()["status"] == "updated" and changed.json()["document"]["version"] == 2


def test_reingest_leaves_no_stale_chunks(client):
    doc = {"title": "Gift cards", "source": "gift-cards.md",
           "content": "# Gift cards\n\nGift cards are valid for one year."}
    client.post("/api/ai/kb/documents", headers=auth("ADMIN"), json=doc)
    doc["content"] = "# Gift cards\n\nGift cards are valid for two years."
    client.post("/api/ai/kb/documents", headers=auth("ADMIN"), json=doc)

    hits = client.post("/api/ai/search", headers=auth("AGENT"), json={"query": "gift card valid year", "limit": 10}).json()
    assert [h["snippet"] for h in hits] == ["Gift cards are valid for two years."]


def test_hybrid_search_ranks_the_right_section_first(client):
    ingest_seed_docs(client)
    hits = client.post("/api/ai/search", headers=auth("AGENT"),
                       json={"query": "When does my UPI refund arrive?", "limit": 3}).json()
    assert hits[0]["title"] == "Refunds and returns"
    assert hits[0]["heading"] == "Refunds and returns > Refund timelines"
    assert hits[0]["vectorRank"] is not None and hits[0]["keywordRank"] is not None


def test_llm_reranker_reorders_candidates(client):
    ingest_seed_docs(client)
    state = client.app.state
    candidates = state.searcher.search("Is delivery free?", 5)
    target = next(i for i, c in enumerate(candidates) if c.heading and c.heading.endswith("Delivery charges"))
    scores = [{"id": i, "score": 10 if i == target else 1} for i in range(len(candidates))]
    from app.search.rerank import LlmReranker
    import json
    ranked = LlmReranker(ScriptedChat(json.dumps({"scores": scores}))).rerank("Is delivery free?", candidates, 2)
    assert ranked[0].heading == "Shipping and delivery > Delivery charges" and ranked[0].relevance == 1.0


def test_keyword_search_finds_exact_terms(client):
    ingest_seed_docs(client)
    hits = client.post("/api/ai/search", headers=auth("AGENT"), json={"query": "RRN ARN", "limit": 3}).json()
    assert hits[0]["heading"] == "Refunds and returns > Refund timelines"
    assert hits[0]["keywordRank"] == 1


def test_answer_has_valid_citations_and_confidence(client):
    ingest_seed_docs(client)
    r = client.post("/api/ai/answer", headers=auth("CUSTOMER"),
                    json={"question": "How many days do I have to return earbuds?"})
    assert r.status_code == 200, r.text
    body = r.json()
    assert body["mode"] == "generated" and body["provider"] == "fake"
    assert "[1]" in body["answer"]
    assert body["citations"][0]["marker"] == 1
    assert body["citations"][0]["title"] == "Refunds and returns"
    assert 0 < body["confidence"] <= 1


def test_off_topic_question_goes_to_a_human_without_calling_the_llm(client):
    ingest_seed_docs(client)
    client.app.state.answers._chat = DownChat()  # would fail if called
    body = client.post("/api/ai/answer", headers=auth("CUSTOMER"),
                       json={"question": "Who won the cricket world cup?"}).json()
    assert body["needsHuman"] is True and body["mode"] == "none"
    assert body["citations"] == [] and body["confidence"] == 0.0


def test_made_up_citation_is_removed_and_flagged(client):
    ingest_seed_docs(client)
    client.app.state.answers._chat = ScriptedChat("You get your refund in one hour [7].")
    body = client.post("/api/ai/answer", headers=auth("CUSTOMER"),
                       json={"question": "When will my UPI refund arrive?"}).json()
    assert body["answer"] == "You get your refund in one hour."
    assert body["citations"] == [] and body["needsHuman"] is True


def test_model_saying_not_in_sources_hands_over(client):
    ingest_seed_docs(client)
    client.app.state.answers._chat = ScriptedChat("NOT_IN_SOURCES")
    body = client.post("/api/ai/answer", headers=auth("CUSTOMER"),
                       json={"question": "Can I return a refund request for UPI?"}).json()
    assert body["needsHuman"] is True and body["citations"] == []


def test_llm_outage_falls_back_to_extractive_answer(client):
    ingest_seed_docs(client)
    client.app.state.answers._chat = FallbackChat([DownChat()])
    body = client.post("/api/ai/answer", headers=auth("CUSTOMER"),
                       json={"question": "How long does a UPI refund take?"}).json()
    assert body["mode"] == "extractive" and body["needsHuman"] is True
    assert body["signals"]["fallback"] == "llm_unavailable"
    assert len(body["citations"]) == 1 and body["confidence"] <= 0.5


def test_auth_rules(client):
    doc = {"title": "T", "content": "Some text."}
    assert client.post("/api/ai/answer", json={"question": "hi"}).status_code == 401
    assert client.post("/api/ai/kb/documents", headers=auth("CUSTOMER"), json=doc).status_code == 403
    assert client.post("/api/ai/kb/documents", headers=auth("AGENT"), json=doc).status_code == 403
    assert client.post("/api/ai/search", headers=auth("CUSTOMER"), json={"query": "x"}).status_code == 403
    expired = {"Authorization": f"Bearer {token('ADMIN', expires_in=-10)}"}
    r = client.get("/api/ai/kb/documents", headers=expired)
    assert r.status_code == 401 and r.json()["code"] == "UNAUTHORIZED"


def test_upload_markdown_and_reject_other_types(client):
    files = {"file": ("returns-faq.md", b"# Returns FAQ\n\nReturns are free within the window.", "text/markdown")}
    r = client.post("/api/ai/kb/documents/upload", headers=auth("ADMIN"), files=files)
    assert r.status_code == 201 and r.json()["document"]["title"] == "Returns Faq"
    pdf = {"file": ("x.pdf", b"%PDF-1.4", "application/pdf")}
    assert client.post("/api/ai/kb/documents/upload", headers=auth("ADMIN"), files=pdf).status_code == 415


def test_validation_errors_use_the_shared_error_shape(client):
    r = client.post("/api/ai/answer", headers=auth("CUSTOMER"), json={"question": ""})
    assert r.status_code == 400
    assert r.json()["code"] == "VALIDATION_FAILED" and "question" in r.json()["fieldErrors"]


def test_delete_document(client):
    created = client.post("/api/ai/kb/documents", headers=auth("ADMIN"),
                          json={"title": "Temp", "content": "Temporary text."}).json()
    doc_id = created["document"]["id"]
    assert client.delete(f"/api/ai/kb/documents/{doc_id}", headers=auth("ADMIN")).status_code == 204
    assert client.delete(f"/api/ai/kb/documents/{doc_id}", headers=auth("ADMIN")).status_code == 404


def test_accepts_hs512_tokens_from_long_secrets_and_rejects_unsigned(client):
    import time, uuid, jwt
    from tests.conftest import SECRET
    now = int(time.time())
    claims = {"iss": "supportos-auth", "sub": str(uuid.uuid4()), "role": "AGENT", "iat": now, "exp": now + 60}
    hs512 = jwt.encode(claims, SECRET, algorithm="HS512")
    assert client.get("/api/ai/kb/documents", headers={"Authorization": f"Bearer {hs512}"}).status_code == 200
    unsigned = jwt.encode(claims, None, algorithm="none")
    assert client.get("/api/ai/kb/documents", headers={"Authorization": f"Bearer {unsigned}"}).status_code == 401
