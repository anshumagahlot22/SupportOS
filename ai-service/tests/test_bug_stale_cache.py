"""Bug round 5 (RAG answers): a question answered while its document was being replaced stored
the answer from the old text in the cache after the cache had been cleared, so the stale answer
was served for a day. An answer is cached only if the knowledge base didn't change meanwhile."""
from tests.conftest import auth, ingest_seed_docs
from tests.test_api import ScriptedChat

Q = "How many days do I have to return earbuds?"


class UpdateDuringSearch:
    """Wraps the searcher: the first search finds the old text, then an admin replaces the doc."""

    def __init__(self, inner, on_first_search):
        self.inner, self.on_first_search, self.fired = inner, on_first_search, False

    def search(self, query, limit):
        results = self.inner.search(query, limit)
        if not self.fired:
            self.fired = True
            self.on_first_search()
        return results


def test_an_answer_from_text_replaced_mid_question_is_not_cached(client):
    ingest_seed_docs(client)
    answers = client.app.state.answers
    answers._chat = ScriptedChat("Earbuds can be returned within 7 days [1].")
    original = answers._searcher

    def admin_updates_policy():
        r = client.post("/api/ai/kb/documents", headers=auth("ADMIN"), json={
            "title": "Refunds and returns", "source": "refunds-and-returns.md",
            "content": "# Refunds and returns\n\n## Return window\nElectronics such as earbuds have a 3-day return window."})
        assert r.status_code in (200, 201), r.text

    answers._searcher = UpdateDuringSearch(original, admin_updates_policy)
    try:
        first = client.post("/api/ai/answer", headers=auth("CUSTOMER"), json={"question": Q}).json()
    finally:
        answers._searcher = original
    assert first["signals"]["cache"] == "skipped"

    second = client.post("/api/ai/answer", headers=auth("CUSTOMER"), json={"question": Q}).json()
    assert second["signals"]["cache"] == "miss", "the answer built from the replaced text came back from the cache"
