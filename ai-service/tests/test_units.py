import httpx
import pytest

from app.kb.chunking import chunk_markdown
from app.kb.embeddings import HashEmbedder
from app.llm.client import FallbackChat, LlmUnavailable
from app.rag.answer import confidence_score, validate_citations
from app.search.hybrid import Candidate
from app.search.rerank import LexicalReranker, LlmReranker


def test_chunks_keep_heading_path_and_respect_size():
    text = "# Refunds\n\n## Timelines\n\n" + " ".join(f"Sentence number {i} about refunds." for i in range(60))
    chunks = chunk_markdown(text, size=300, overlap=60)
    assert len(chunks) > 3
    assert all(len(c.content) <= 300 for c in chunks)
    assert {c.heading for c in chunks} == {"Refunds > Timelines"}
    assert [c.index for c in chunks] == list(range(len(chunks)))


def test_chunks_never_cross_headings():
    chunks = chunk_markdown("# A\n\nAlpha text.\n\n# B\n\nBeta text.", size=500, overlap=50)
    assert [(c.heading, c.content) for c in chunks] == [("A", "Alpha text."), ("B", "Beta text.")]


def test_overlap_repeats_end_of_previous_chunk():
    text = " ".join(f"Fact {i} is here." for i in range(40))
    first, second = chunk_markdown(text, size=200, overlap=40)[:2]
    assert second.content.split("\n\n")[0] in first.content


def test_hash_embedder_is_deterministic_and_normalised():
    e = HashEmbedder(768)
    a, b = e.embed_query("refund to UPI"), e.embed_query("refund to UPI")
    assert a == b
    assert abs(sum(v * v for v in a) - 1.0) < 1e-6


def test_invalid_citations_are_removed_and_coverage_measured():
    text, cited, coverage = validate_citations("Refunds take 2 days [1]. Cards take a week [9]. Thanks.", 3)
    assert text == "Refunds take 2 days [1]. Cards take a week. Thanks."
    assert cited == [1]
    assert coverage == pytest.approx(1 / 3)


def test_citation_after_the_full_stop_counts_for_that_sentence():
    text, cited, coverage = validate_citations("Most items can be returned within 10 days. [1] Cards take a week.[2]", 3)
    assert text == "Most items can be returned within 10 days [1]. Cards take a week [2]."
    assert cited == [1, 2] and coverage == 1.0


def test_confidence_rewards_grounded_clear_answers():
    strong = confidence_score(top_relevance=0.9, coverage=1.0, cited_relevance=0.9, margin=0.4)
    weak = confidence_score(top_relevance=0.4, coverage=0.3, cited_relevance=0.4, margin=0.0)
    assert strong > 0.8 > 0.55 > weak


class _Down:
    name = "groq"

    def complete(self, messages, **kwargs):
        raise httpx.ConnectError("down")


class _Up:
    name = "ollama"

    def complete(self, messages, **kwargs):
        return "ok"


def test_fallback_chat_uses_next_provider():
    chat = FallbackChat([_Down(), _Up()])
    assert chat.complete([{"role": "user", "content": "hi"}]) == "ok"
    assert chat.last_provider == "ollama"


def test_fallback_chat_raises_when_all_fail():
    with pytest.raises(LlmUnavailable):
        FallbackChat([_Down()]).complete([{"role": "user", "content": "hi"}])


def _candidate(content: str, heading: str | None = None) -> Candidate:
    import uuid
    return Candidate(uuid.uuid4(), uuid.uuid4(), "Doc", heading, content)


def test_lexical_reranker_prefers_chunk_covering_the_question():
    good = _candidate("UPI refunds arrive in 1 to 2 business days.", "Refund timelines")
    bad = _candidate("Delivery is free above 499 rupees.", "Delivery charges")
    ranked = LexicalReranker().rerank("how long do UPI refunds take", [bad, good], 2)
    assert ranked[0] is good and ranked[0].relevance > ranked[1].relevance


class _BadJson:
    name = "groq"

    def complete(self, messages, **kwargs):
        return "not json"


def test_llm_reranker_falls_back_to_lexical_on_bad_output():
    good = _candidate("UPI refunds arrive in 1 to 2 business days.")
    bad = _candidate("Gift cards cannot be returned.")
    ranked = LlmReranker(_BadJson()).rerank("UPI refund time", [bad, good], 1)
    assert ranked == [good]
