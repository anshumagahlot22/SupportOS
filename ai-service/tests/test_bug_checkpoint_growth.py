"""Bug round 10 (resource leaks): the Redis checkpointer kept every intermediate checkpoint of
every message for 7 days, about 100 KB per short chat, with no memory limit on Redis. Only the
latest checkpoint is needed (to remember the order from earlier in the chat, or to resume an
approval), so finished turns now prune the older ones."""
import uuid

import redis

from tests.test_agent import ME, chat, tools  # noqa: F401  (fixture)


def checkpoint_keys(redis_url: str, thread: str) -> int:
    r = redis.Redis.from_url(redis_url)
    return sum(1 for k in r.scan_iter("checkpoint*", count=1000) if thread.encode() in k)


def test_a_long_chat_keeps_only_the_latest_checkpoint(client, tools, settings):  # noqa: F811
    conv = str(uuid.uuid4())
    chat(client, "Where is ORD-1001?", conversationId=conv, messageId="m0")
    after_one = checkpoint_keys(settings.redis_url, conv)
    for i in range(1, 6):
        chat(client, "Any update on it?", conversationId=conv, messageId=f"m{i}")
    after_six = checkpoint_keys(settings.redis_url, conv)
    assert after_six <= after_one, (after_one, after_six)

    # the chat still remembers the order from the first message
    out = chat(client, "Is it delivered yet?", conversationId=conv, messageId="m9")
    assert "ORD-1001" in out["reply"], out


def test_a_paused_approval_survives_pruning(client, tools):  # noqa: F811
    conv = str(uuid.uuid4())
    chat(client, "Where is ORD-1001?", conversationId=conv, messageId="a")
    out = chat(client, "Refund ₹3,000 for ORD-1001 please", conversationId=conv, messageId="b")
    assert out["pendingApproval"] is not None
    again = chat(client, "hello?", conversationId=conv, messageId="c")
    assert again["escalationReason"] == "AWAITING_APPROVAL"
