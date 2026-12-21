from langgraph.checkpoint.base import BaseCheckpointSaver
from langgraph.checkpoint.memory import InMemorySaver
from langgraph.checkpoint.serde.jsonplus import JsonPlusSerializer

from app.config import Settings

# Types stored in agent state. Listing them keeps checkpoint loading to known classes only.
STATE_TYPES = [
    ("app.agent.classifier", "Classification"),
    ("app.agent.tools", "OrderInfo"),
    ("app.agent.policy", "PolicyDecision"),
    ("app.search.hybrid", "Candidate"),
    ("app.rag.answer", "Citation"),
]


def create_checkpointer(settings: Settings) -> BaseCheckpointSaver:
    """Conversation state per chat (thread_id = conversation id), so a follow-up message and a
    paused approval survive restarts and can be resumed by any ai-service instance."""
    serde = JsonPlusSerializer(allowed_msgpack_modules=STATE_TYPES)
    if settings.checkpointer == "memory":
        return InMemorySaver(serde=serde)
    from langgraph.checkpoint.redis import RedisSaver  # needs Redis 8 (or Redis Stack) for JSON + search
    from langgraph.checkpoint.redis.jsonplus_redis import JsonPlusRedisSerializer

    saver = RedisSaver(settings.redis_url, ttl={"default_ttl": settings.checkpoint_ttl_minutes,
                                                 "refresh_on_read": True})
    saver.serde = JsonPlusRedisSerializer(allowed_msgpack_modules=STATE_TYPES)
    saver.setup()
    return saver
