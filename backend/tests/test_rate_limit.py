"""Batas pemakaian penyedia online (HTTP 429): tunggu sesuai permintaan penyedia lalu coba lagi."""
import asyncio
import json

import httpx
import pytest

from backend.core.exceptions import AppError
from backend.services import ai_providers
from backend.services.ai_providers import OpenAIProvider, RateLimited

GROQ_429 = {"error": {"message": "Rate limit reached for model `qwen` on input tokens per minute (ITPM): "
                                 "Limit 7000, Used 6418, Requested 1410. Please try again in 0.02s."}}


def _sse(text: str) -> bytes:
    return (f"data: {json.dumps({'choices': [{'delta': {'content': text}}]})}\n\ndata: [DONE]\n\n").encode()


@pytest.fixture()
def fast(monkeypatch):
    monkeypatch.setattr(ai_providers, "RATE_MIN_WAIT", 0.0)
    monkeypatch.setattr(ai_providers, "RATE_PAD", 0.0)


def _provider(monkeypatch, responses: list):
    calls = []

    async def handler(request: httpx.Request) -> httpx.Response:
        calls.append(request)
        return responses.pop(0)

    monkeypatch.setattr(ai_providers, "http_client",
                        lambda timeout=30.0: httpx.AsyncClient(transport=httpx.MockTransport(handler), timeout=timeout))
    return OpenAIProvider("https://api.groq.com/openai", "k"), calls


async def _collect(prov):
    return [x async for x in prov.stream_chat("qwen", [{"role": "user", "content": "hai"}], 0.2, 100)]


def test_429_waits_then_retries(monkeypatch, fast):
    prov, calls = _provider(monkeypatch, [httpx.Response(429, json=GROQ_429), httpx.Response(429, json=GROQ_429),
                                          httpx.Response(200, content=_sse("halo"),
                                                         headers={"content-type": "text/event-stream"})])
    notes = []
    tok = ai_providers.rate_limit_note.set(notes.append)
    try:
        out = asyncio.run(_collect(prov))
    finally:
        ai_providers.rate_limit_note.reset(tok)
    assert out == [("delta", "halo")] and len(calls) == 3
    assert len(notes) == 2 and "menunggu" in notes[0] and "(1/4)" in notes[0]


def test_429_gives_up_after_max_retries(monkeypatch, fast):
    prov, calls = _provider(monkeypatch, [httpx.Response(429, json=GROQ_429) for _ in range(10)])
    with pytest.raises(RateLimited):
        asyncio.run(_collect(prov))
    assert len(calls) == ai_providers.RATE_RETRIES + 1


def test_429_request_larger_than_limit_is_not_retried(monkeypatch, fast):
    big = {"error": {"message": "Request too large: Limit 7000, Used 0, Requested 9000. Please try again in 1s."}}
    prov, calls = _provider(monkeypatch, [httpx.Response(429, json=big), httpx.Response(200, content=_sse("x"))])
    with pytest.raises(RateLimited) as ei:
        asyncio.run(_collect(prov))
    assert len(calls) == 1 and "menunggu tidak menolong" in ei.value.message


def test_other_errors_are_not_retried(monkeypatch, fast):
    prov, calls = _provider(monkeypatch, [httpx.Response(500, json={"error": {"message": "boom"}}),
                                          httpx.Response(200, content=_sse("x"))])
    with pytest.raises(AppError) as ei:
        asyncio.run(_collect(prov))
    assert len(calls) == 1 and not isinstance(ei.value, RateLimited)


def test_retry_after_parsing():
    r = httpx.Response(429, headers={"retry-after": "12"})
    assert ai_providers._retry_after(r, "") == 12.0
    r = httpx.Response(429)
    assert ai_providers._retry_after(r, "Please try again in 7.097142857s.") == pytest.approx(7.097, 0.01)
    assert ai_providers._retry_after(r, "try again in 450ms") == pytest.approx(0.45)
    assert ai_providers._retry_after(r, '{"retryDelay": "21s"}') == 21.0
    assert ai_providers._retry_after(r, "tanpa info") is None
