"""Bug round 6 (agent graph): greetings and thanks were sent to the knowledge-base search,
found nothing, and were handed to a human as LOW_CONFIDENCE, so "Hi" or "thanks" put a
ticket in the agents' queue."""
import pytest

from tests.conftest import ingest_seed_docs
from tests.test_agent import chat, tools  # noqa: F401  (fixture)


@pytest.mark.parametrize("text", ["Hi there", "hello!", "Thanks, that's all", "thank you so much", "ok great"])
def test_small_talk_gets_a_reply_and_stays_with_the_assistant(client, tools, text):  # noqa: F811
    ingest_seed_docs(client)
    out = chat(client, text)
    assert out["needsHuman"] is False, out
    assert "support agent" not in out["reply"]


@pytest.mark.parametrize("text", ["hi, my earbuds arrived broken", "thanks but where is my refund for ORD-1001?"])
def test_a_greeting_with_a_real_question_still_gets_handled_as_the_question(client, tools, text):  # noqa: F811
    ingest_seed_docs(client)
    out = chat(client, text)
    assert out["intent"] != "small_talk" and "small_talk" not in out["trace"], out
