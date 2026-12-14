"""Regresi uji E2E 14 Des 2026: agent model lokal tidak menyelesaikan satu langkah dalam 15 menit karena model
terus menulis (mengarang hasil tool & langkah berikutnya) setelah tool call pertama. Stream kini dihentikan
begitu tool call pertama lengkap."""
from backend.services.agent_service import call_complete, extract_call


def test_simple_call_complete_without_fence():
    t = '{"thought": "lihat", "tool": "list_dir", "args": {"path": "."}}'
    assert call_complete(t)
    assert not call_complete(t[:-1])  # JSON belum lengkap


def test_fenced_json_waits_for_closing_fence():
    t = '```json\n{"thought": "baca", "tool": "read_file", "args": {"path": "a.py"}}\n'
    assert not call_complete(t)
    assert call_complete(t + "```")


def test_write_file_without_content_waits_for_code_block():
    head = '```json\n{"thought": "tulis", "tool": "write_file", "args": {"path": "a.py"}}\n```\n'
    assert not call_complete(head)
    assert not call_complete(head + "```python\nprint(1)\n")
    full = head + "```python\nprint(1)\n```"
    assert call_complete(full)
    call, code = extract_call(full)
    assert call["tool"] == "write_file" and code == "print(1)\n"


def test_write_file_with_inline_content_is_complete():
    assert call_complete('{"tool": "write_file", "args": {"path": "a.py", "content": "print(1)\\n"}}')


def test_edit_file_search_replace_block():
    head = '{"tool": "edit_file", "args": {"path": "a.py"}}\n'
    assert not call_complete(head)
    assert call_complete(head + "```\n<<<<<<< SEARCH\na\n=======\nb\n>>>>>>> REPLACE\n```")


def test_no_tool_is_never_complete():
    assert not call_complete("Saya akan membaca file dulu.")
    assert not call_complete('{"a": 1}')


def test_agent_stream_stopped_after_first_call(client, auth, monkeypatch):
    """Model palsu menulis tool call lalu ribuan token karangan: agent hanya membaca sampai tool call lengkap."""
    import asyncio

    from backend.services import agent_service

    svc = client.app.state.services.agent
    consumed = {"chunks": 0}

    class Prov:
        supports_load = False
        last_stats: dict = {}

        async def stream_chat(self, model, msgs, temp, max_tok, extra):
            self.last_stats = {}
            yield "delta", '{"thought": "lihat", "tool": "list_dir", '
            yield "delta", '"args": {"path": "."}}'
            for _ in range(5000):  # karangan: hasil tool palsu & langkah berikutnya
                consumed["chunks"] += 1
                yield "delta", '\n[hasil tool] ... {"tool": "finish", "args": {}}'
                await asyncio.sleep(0)

    ai = client.app.state.services.ai

    async def fake_acquire(cid, model, on_status=None):
        return {"name": "palsu", "location": "local"}, Prov()

    monkeypatch.setattr(ai, "acquire", fake_acquire)
    monkeypatch.setattr(ai.profiles, "request_options", lambda *a, **k: None)
    monkeypatch.setattr(svc, "_update", lambda *a, **k: None)
    monkeypatch.setattr(svc, "_notify", lambda *a, **k: None)
    live = {"phase": "loading", "started": 0, "tokens": 0, "reasoning_tokens": 0, "first_token_s": None,
            "tps": None, "text": ""}
    text, model, stats = asyncio.run(svc._ask_model_live("t", [{"role": "user", "content": "x"}], ("c", "m"),
                                                         "executor", live))
    assert consumed["chunks"] <= agent_service.EARLY_STOP_GRACE_CHUNKS + 1, consumed  # bukan 5000
    assert agent_service.extract_call(text)[0]["tool"] == "list_dir" and "finish" not in text
    assert stats["tokens"] < 1000
