import logging
import re
from dataclasses import dataclass
from typing import Protocol

import httpx

from app.config import Settings

log = logging.getLogger(__name__)


class LlmUnavailable(Exception):
    """Every configured provider failed."""


class ChatModel(Protocol):
    name: str

    def complete(self, messages: list[dict], *, max_tokens: int = 512, json_mode: bool = False) -> str: ...


class OpenAICompatibleChat:
    """Groq and Ollama both serve the OpenAI chat-completions API, so one client covers both."""

    def __init__(self, name: str, base_url: str, model: str, api_key: str = "", timeout: float = 30.0):
        self.name = name
        self._model = model
        headers = {"Authorization": f"Bearer {api_key}"} if api_key else {}
        self._client = httpx.Client(base_url=base_url.rstrip("/"), headers=headers, timeout=timeout)

    def complete(self, messages: list[dict], *, max_tokens: int = 512, json_mode: bool = False) -> str:
        body = {"model": self._model, "messages": messages, "temperature": 0, "max_tokens": max_tokens}
        if json_mode:
            body["response_format"] = {"type": "json_object"}
        response = self._client.post("/chat/completions", json=body)
        response.raise_for_status()
        return response.json()["choices"][0]["message"]["content"] or ""


class FallbackChat:
    """Tries each provider in order (Groq first, then local Ollama) and returns the first answer."""

    def __init__(self, providers: list[ChatModel]):
        if not providers:
            raise ValueError("at least one LLM provider is needed")
        self._providers = providers
        self.name = "+".join(p.name for p in providers)
        self.last_provider: str | None = None

    def complete(self, messages: list[dict], *, max_tokens: int = 512, json_mode: bool = False) -> str:
        errors = []
        for provider in self._providers:
            try:
                text = provider.complete(messages, max_tokens=max_tokens, json_mode=json_mode)
                self.last_provider = provider.name
                return text
            except (httpx.HTTPError, KeyError, ValueError) as e:
                log.warning("LLM provider %s failed: %s", provider.name, type(e).__name__)
                errors.append(f"{provider.name}: {type(e).__name__}")
        raise LlmUnavailable("; ".join(errors))


@dataclass
class FakeChat:
    """Deterministic stand-in for tests and offline demos: echoes the first sentence of source [1]."""

    name: str = "fake"
    delay_ms: int = 0  # imitate a hosted model's latency in benchmarks

    def complete(self, messages: list[dict], *, max_tokens: int = 512, json_mode: bool = False) -> str:
        if self.delay_ms:
            import time
            time.sleep(self.delay_ms / 1000)
        prompt = messages[-1]["content"]
        match = re.search(r"\[1\][^\n]*\n(.+?)(?:\n\[2\]|\nQuestion:)", prompt, re.S)
        if not match:
            return "NOT_IN_SOURCES"
        first_sentence = re.split(r"(?<=[.!?])\s", match.group(1).strip())[0]
        return f"{first_sentence} [1]"


def create_chat(settings: Settings) -> ChatModel:
    if settings.llm_provider == "fake":
        return FakeChat(delay_ms=settings.fake_llm_delay_ms)
    groq = OpenAICompatibleChat("groq", settings.groq_base_url, settings.groq_model,
                                settings.groq_api_key, settings.llm_timeout_seconds)
    ollama = OpenAICompatibleChat("ollama", settings.ollama_base_url.rstrip("/") + "/v1",
                                  settings.ollama_model, timeout=settings.llm_timeout_seconds)
    if settings.llm_provider == "ollama":
        return FallbackChat([ollama])
    providers: list[ChatModel] = [groq] if settings.groq_api_key else []
    if settings.llm_fallback_enabled or not providers:
        providers.append(ollama)
    return FallbackChat(providers)
