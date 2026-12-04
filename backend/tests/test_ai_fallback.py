"""Ganti model ONLINE otomatis saat kuota habis (AI Chat & API), lalu lanjut dengan model cadangan."""
import json

import httpx
import pytest

from backend.core.exceptions import AppError
from backend.services import ai_providers
from backend.services.ai_fallback import cooldown_seconds, is_quota_error

CALLS: list[str] = []


def sse(events):
    return "".join(f"data: {e if isinstance(e, str) else json.dumps(e)}\n\n" for e in events).encode()


def handler(request: httpx.Request) -> httpx.Response:
    host, path = request.url.host, request.url.path
    if path == "/v1/models":
        return httpx.Response(200, json={"data": [{"id": "m-a"}, {"id": "m-b"}, {"id": "m-c"}]})
    body = json.loads(request.content)
    CALLS.append(f"{host}:{body['model']}")
    if host == "habis.test":  # kuota harian gratis habis
        return httpx.Response(429, json={"error": {"message": "Rate limit reached for model on tokens per day (TPD): "
                                                              "Limit 100000, Used 100000, Requested 50. Please try again in 7m"}})
    if host == "kredit.test":  # OpenRouter: kredit habis
        return httpx.Response(402, json={"error": {"message": "Insufficient credits"}})
    if host == "konteks.test":  # error biasa: BUKAN alasan ganti model
        return httpx.Response(400, json={"error": {"message": "context length exceeded"}})
    return httpx.Response(200, content=sse([{"choices": [{"delta": {"content": f"jawaban {body['model']}"}}]}, "[DONE]"]))


@pytest.fixture(autouse=True)
def fake(monkeypatch):
    monkeypatch.setattr(ai_providers, "http_client",
                        lambda timeout=30.0: httpx.AsyncClient(transport=httpx.MockTransport(handler), timeout=timeout))
    from backend.main import app

    app.state.services.ai.fallback.clear()
    CALLS.clear()
    yield
    app.state.services.ai.fallback.clear()


def conn(client, auth, name, host, location="online"):
    r = client.post("/api/v1/ai/connections", json={"name": name, "kind": "openai", "location": location,
                                                    "base_url": f"http://{host}", "api_key": "k"}, headers=auth)
    assert r.status_code == 201, r.text
    return r.json()["id"]


def test_quota_error_detection():
    rl = ai_providers.RateLimited("Penyedia AI menjawab 429: tokens per day (TPD)", 420)
    assert is_quota_error(rl) and cooldown_seconds(rl) == 3600
    assert cooldown_seconds(ai_providers.RateLimited("Penyedia AI menjawab 429: per minute", 20)) == 35
    assert is_quota_error(AppError("Penyedia AI menjawab 402: Insufficient credits", code="ai_error"))
    assert is_quota_error(AppError("Penyedia AI menjawab 403: Key limit exceeded", code="ai_auth"))
    assert not is_quota_error(AppError("Penyedia AI menjawab 400: context length exceeded", code="ai_error"))
    assert not is_quota_error(AppError("Penyedia AI menjawab 401: Incorrect API key", code="ai_auth"))


def test_chat_switches_to_backup_and_skips_exhausted_model(client, auth):
    a = conn(client, auth, "Habis", "habis.test")
    k = conn(client, auth, "Kredit", "kredit.test")
    b = conn(client, auth, "Cadangan", "cadangan.test")
    lokal = conn(client, auth, "Lokal", "lokal.test", location="local")

    # cadangan hanya untuk model online
    r = client.put("/api/v1/ai/fallback", json={"enabled": True, "chain": [{"connection_id": lokal, "model": "m-a"}]},
                   headers=auth)
    assert r.status_code == 400 and r.json()["error"]["code"] == "fallback_not_online"
    r = client.put("/api/v1/ai/fallback", json={"enabled": True, "chain": [
        {"connection_id": k, "model": "m-b"}, {"connection_id": b, "model": "m-c"}]}, headers=auth)
    assert r.status_code == 200 and [c["model"] for c in r.json()["chain"]] == ["m-b", "m-c"]

    client.post("/api/v1/ai/apply", json={"connection_id": a, "model": "m-a", "wait": True}, headers=auth)
    r = client.post("/api/v1/ai/chat", json={"messages": [{"role": "user", "content": "hai"}]}, headers=auth)
    assert r.status_code == 200, r.text
    assert r.json()["content"] == "jawaban m-c" and r.json()["model"] == "m-c"
    assert CALLS == ["habis.test:m-a", "kredit.test:m-b", "cadangan.test:m-c"]  # tanpa menunggu/ulang di model habis

    st = client.get("/api/v1/ai/fallback", headers=auth).json()
    assert {e["model"] for e in st["exhausted"]} == {"m-a", "m-b"}
    assert all(e["seconds_left"] > 3000 for e in st["exhausted"])

    # permintaan berikutnya langsung ke model yang masih punya kuota
    CALLS.clear()
    assert client.post("/api/v1/ai/chat", json={"messages": [{"role": "user", "content": "lagi"}]},
                       headers=auth).json()["content"] == "jawaban m-c"
    assert CALLS == ["cadangan.test:m-c"]

    # reset status: model utama dicoba lagi
    assert client.post("/api/v1/ai/fallback/reset", headers=auth).json()["exhausted"] == []
    CALLS.clear()
    client.post("/api/v1/ai/chat", json={"messages": [{"role": "user", "content": "lagi"}]}, headers=auth)
    assert CALLS[0] == "habis.test:m-a"

    # dimatikan: perilaku lama (error kuota diteruskan, tidak pindah model)
    client.put("/api/v1/ai/fallback", json={"enabled": False}, headers=auth)
    client.post("/api/v1/ai/fallback/reset", headers=auth)
    client.post("/api/v1/ai/apply", json={"connection_id": k, "model": "m-b", "wait": True}, headers=auth)
    CALLS.clear()
    r = client.post("/api/v1/ai/chat", json={"messages": [{"role": "user", "content": "hai"}]}, headers=auth)
    assert r.status_code == 502 and CALLS == ["kredit.test:m-b"]
    client.post("/api/v1/ai/unload", headers=auth)


def test_stream_chat_switch_event_and_no_switch_for_normal_errors(client, auth, token):
    a = conn(client, auth, "Habis2", "habis.test")
    b = conn(client, auth, "Cadangan2", "cadangan.test")
    kt = conn(client, auth, "Konteks", "konteks.test")
    client.put("/api/v1/ai/fallback", json={"enabled": True, "chain": [{"connection_id": b, "model": "m-b"}]}, headers=auth)
    client.post("/api/v1/ai/apply", json={"connection_id": a, "model": "m-a", "wait": True}, headers=auth)
    with client.websocket_connect(f"/ws/ai/chat?token={token}") as ws:
        ws.send_json({"type": "send", "content": "halo"})
        events = []
        while True:
            ev = ws.receive_json()
            events.append(ev)
            if ev["type"] in ("done", "error"):
                break
    types = [e["type"] for e in events]
    assert "switch" in types and types[-1] == "done", events
    assert "".join(e["text"] for e in events if e["type"] == "delta") == "jawaban m-b"
    assert any("dilanjutkan oleh" in e.get("text", "") for e in events if e["type"] == "reasoning")

    # error biasa (konteks) tidak memicu ganti model
    client.put("/api/v1/ai/fallback", json={"chain": [{"connection_id": b, "model": "m-b"}]}, headers=auth)
    client.post("/api/v1/ai/apply", json={"connection_id": kt, "model": "m-a", "wait": True}, headers=auth)
    CALLS.clear()
    r = client.post("/api/v1/ai/chat", json={"messages": [{"role": "user", "content": "hai"}]}, headers=auth)
    assert r.status_code == 502 and CALLS == ["konteks.test:m-a"]
    client.put("/api/v1/ai/fallback", json={"enabled": False, "chain": []}, headers=auth)
    client.post("/api/v1/ai/unload", headers=auth)
