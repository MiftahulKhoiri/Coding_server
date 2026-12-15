"""Cache prompt llama.cpp di AI Agent (1.29): anggaran konteks dari ctx sebenarnya, pemangkasan berhisteresis yang
dibekukan di riwayat (prefix stabil), instruksi peran di akhir riwayat, opsi llama.cpp (id_slot, cache_prompt,
return_progress), pembungkus <tool_response> untuk templat Qwen3.5, progres baca konteks, dan statistik cache."""
import asyncio
import json

import httpx
import pytest

from backend.services import agent_service as ag
from backend.services import ai_providers
from backend.services.agent_service import AgentService, unwrap_tool_response, wrap_tool_responses
from backend.services.context_snapshot import compact_marks, label_for
from backend.tests.test_characterization_ask import AI, OPTS, Harness, Prov, msgs

OK = [("delta", "ok")]


@pytest.fixture()
def real(client):
    AgentService._ctx_tokens.clear()
    AgentService._server_info.clear()
    AgentService._server_probed.clear()
    yield client.app.state.services
    AgentService._ctx_tokens.clear()
    AgentService._server_info.clear()
    AgentService._server_probed.clear()


def task_state():
    return {"_role_note": None, "_compaction": None}


def ask_task(h, messages, task, role="executor"):
    h.live["_target_path"] = None
    h.live["_history"] = messages
    h.live["_task"] = task
    return asyncio.run(h.ag._ask_model_live("t1", messages, ("cid", "m"), role, h.live))


# ---------- A1: anggaran & pemangkasan berhisteresis ----------
def test_budget_follows_real_ctx_not_fixed_48k(real):
    from types import SimpleNamespace
    h = Harness(real, AI(Prov(), OPTS))
    preset = {"ctx": None}
    svc = SimpleNamespace(ai=h.ai, llama_ctx=SimpleNamespace(ctx_for=lambda model: preset["ctx"]))
    h.ag._svc_ref = lambda: svc
    assert h.ag._budget("m", 3000) == ag.CONTEXT_BUDGET  # tidak diketahui: fallback aman
    AgentService._server_info["m"] = {"n_ctx": 24576}
    assert h.ag._budget("m", 3000) == (24576 - 3000 - 256) * ag.CHARS_PER_TOKEN > 48_000
    preset["ctx"] = 16384  # nilai terkecil yang diketahui dipakai
    assert h.ag._budget("m", 3000) == (16384 - 3000 - 256) * ag.CHARS_PER_TOKEN
    AgentService._ctx_tokens["m"] = 8192
    assert h.ag._n_ctx("m") == 8192


def test_hysteresis_compaction_is_frozen_and_prefix_stays_stable(real, monkeypatch):
    """Dulu riwayat dipangkas ulang dari awal setiap langkah → prefix berubah tiap langkah (cache hilang)."""
    monkeypatch.setattr(AgentService, "_n_ctx", lambda self, model: 8192)
    budget = (8192 - 3000 - 256) * ag.CHARS_PER_TOKEN  # 14 808 karakter
    prov = Prov(*[OK] * 6)
    h = Harness(real, AI(prov, OPTS))
    task = task_state()
    history = msgs(5, big=1400)  # ±14,3 rb karakter: > 85 % anggaran
    assert ag._chars(history) > budget * ag.COMPACT_TRIGGER
    ask_task(h, history, task)
    kind, ev = next(e for e in h.events if e[0] == "context_compact")
    assert ev["chars_before"] > budget * ag.COMPACT_TRIGGER and ev["chars_after"] <= budget * ag.COMPACT_TARGET
    assert ev["dropped"] + ev["shrunk"] > 0 and ev["tokens_freed"] > 0
    assert ag._chars(history) == ev["chars_after"]  # dibekukan di riwayat task (diubah di tempat)
    assert history[0]["content"] == "SYS" and history[1]["content"].startswith("Proyek:")  # system & tugas utuh
    assert task["_compaction"]["count"] == 1
    first = prov.calls[0]["messages"]
    # langkah-langkah berikutnya hanya menambah di belakang: prefix sama persis, tidak dipangkas lagi
    for i in range(3):
        history += [{"role": "assistant", "content": f"jawab lagi {i}"},
                    {"role": "user", "content": f"[hasil tool read_file]\nbaru {i} " + "c" * 600}]
        ask_task(h, history, task)
        sent = prov.calls[-1]["messages"]
        assert sent[:len(first)] == first
    assert sum(1 for e in h.events if e[0] == "context_compact") == 1
    snap = h.ag.contexts.render("t1")
    assert snap["meta"]["compaction"]["count"] == 1


def test_compaction_step_snapshot_marks_dropped_and_shrunk(real, monkeypatch):
    monkeypatch.setattr(AgentService, "_n_ctx", lambda self, model: 8192)
    prov = Prov(OK)
    h = Harness(real, AI(prov, OPTS))
    history = msgs(8, big=1500)
    n_before = len(history)
    ask_task(h, history, task_state())
    snap = h.ag.contexts.render("t1")
    meta = snap["meta"]
    assert meta["history_messages"] == n_before and meta["dropped"] > 0
    assert [m["content"] for m in snap["messages"] if not m["dropped"]] == \
        [m["content"] for m in prov.calls[0]["messages"]]


# ---------- A2: instruksi peran di akhir riwayat ----------
def test_role_note_appended_only_when_role_changes(real):
    ai = AI(Prov(), OPTS)
    texts = {"planner": "Rencanakan.", "executor": "Kerjakan.", "reviewer": "Tinjau."}
    ai.role_prompt = lambda role: texts.get(role, "")
    h = Harness(real, ai)
    task, m = task_state(), msgs()
    assert h.ag._ensure_role_note(task, m, "planner") and m[-1]["content"] == "[peran] Peran sekarang: Perencana\nRencanakan."
    assert not h.ag._ensure_role_note(task, m, "planner") and len(m) == 3
    m.append({"role": "assistant", "content": "x"})
    assert h.ag._ensure_role_note(task, m, "executor") and m[-1]["content"].endswith("Kerjakan.")
    texts["executor"] = "Prompt kustom baru."  # pengguna mengganti prompt peran di tengah task
    assert h.ag._ensure_role_note(task, m, "executor") and m[-1]["content"].endswith("Prompt kustom baru.")
    assert label_for(m[-1], len(m) - 1, len(m)) == "Instruksi peran · Pelaksana"
    assert m[0]["content"] == "SYS"  # system prompt tidak pernah berubah


# ---------- A3/A4/B5: opsi llama.cpp ----------
class LlamaProv(Prov):
    def __init__(self, *script, info=None, stats=None):
        super().__init__(*script, stats=stats)
        self.info = info or {}
        self.info_calls = 0

    async def server_info(self, model):
        self.info_calls += 1
        return self.info

    async def stream_chat(self, model, messages, temperature, max_tokens, extra=None):
        if self.script and isinstance(self.script[0], tuple) and self.script[0][0] == "PROGRESS":
            note = ai_providers.prompt_progress_note.get()
            for p in self.script.pop(0)[1]:
                note(p)
        async for x in super().stream_chat(model, messages, temperature, max_tokens, extra):
            yield x


INFO = {"llama_cpp": True, "total_slots": 4, "n_ctx": 24576, "tool_response_wrap": True}


def test_llama_cpp_slot_cache_progress_and_wrap(real):
    prov = LlamaProv(("PROGRESS", [{"total": 8000, "cache": 2000, "processed": 4000, "time_ms": 10}]), OK, OK,
                     info=INFO)
    h = Harness(real, AI(prov, OPTS))
    m = msgs(2)
    ask_task(h, m, task_state())
    c = prov.calls[0]
    assert c["extra"] == {"top_k": 20, "cache_prompt": True, "return_progress": True, "id_slot": 3}
    assert [x["content"] for x in c["messages"][:2]] == ["SYS\n\nAturan khusus model ini:\nSelalu JSON.",
                                                         m[1]["content"]]
    users = [x["content"] for x in c["messages"][2:] if x["role"] == "user"]
    assert users and all(u.startswith("<tool_response>\n[hasil tool") and u.endswith("\n</tool_response>") for u in users)
    assert m[3]["content"].startswith("[hasil tool")  # riwayat task sendiri tidak dibungkus
    assert "Memproses konteks 50% (8.000 token, cache 2.000)" in h.ops
    assert h.live["prompt_progress"] == {"percent": 50, "total": 8000, "processed": 4000, "cache": 2000}
    # snapshot: label & penandaan tetap benar walau isi terkirim dibungkus
    snap = h.ag.contexts.render("t1")
    assert "Hasil tool · read_file" in [x["label"] for x in snap["messages"]]
    assert snap["meta"]["compacted"] == 0
    # langkah berikutnya: slot sama, info server tidak diminta ulang
    ask_task(h, m + [{"role": "assistant", "content": "a"}, {"role": "user", "content": "[hasil tool x]\nb"}],
             task_state())
    assert prov.calls[1]["extra"]["id_slot"] == 3 and prov.info_calls == 1


def test_no_llama_options_for_other_servers(real):
    prov = LlamaProv(OK, info={})
    h = Harness(real, AI(prov, OPTS))
    ask_task(h, msgs(1), task_state())
    assert prov.calls[0]["extra"] == {"top_k": 20}
    assert prov.calls[0]["messages"][3]["content"].startswith("[hasil tool")


def test_slots_differ_for_concurrent_tasks(real):
    h = Harness(real, AI(Prov(), OPTS))
    h.ag._tasks = {"a": object(), "b": object()}
    assert h.ag._slot_for("a", 4) == 3 and h.ag._slot_for("b", 4) == 2 and h.ag._slot_for("a", 4) == 3
    assert h.ag._slot_for("c", 1) == 0


def test_wrap_roundtrip_and_marks():
    hist = [{"role": "system", "content": "S"}, {"role": "user", "content": "Proyek: p\n\nTUGAS:\nt"},
            {"role": "assistant", "content": "a"}, {"role": "user", "content": "[hasil tool x]\ny"}]
    sent = wrap_tool_responses(hist)
    assert sent[1] == hist[1] and sent[3]["content"] == "<tool_response>\n[hasil tool x]\ny\n</tool_response>"
    assert wrap_tool_responses(sent) == sent and unwrap_tool_response(sent[3]["content"]) == hist[3]["content"]
    assert compact_marks(hist, sent) == ([], {})


# ---------- B3: statistik ----------
def test_model_stats_cache_context_and_fallback_tps():
    class P:
        last_stats = {"prompt_tokens": 120, "cache_tokens": 7880, "completion_tokens": 40, "gen_tps": 5.0,
                      "prompt_ms": 15000.4, "gen_ms": 8000.2}

    row = {"name": "k", "location": "local"}
    st = AgentService._model_stats(P, row, "executor", 0.2, "x" * 160, 0, 30.0, 20.0)
    assert (st["context_tokens"], st["cache_tokens"], st["prompt_tokens"]) == (8000, 7880, 120)
    assert (st["prompt_ms"], st["gen_ms"], st["tps"]) == (15000, 8000, 5.0)

    class Q:  # stream diputus lebih awal: tanpa statistik server → (jawaban + pikiran) / waktu setelah token pertama
        last_stats = {}

    st = AgentService._model_stats(Q, row, "executor", 0.2, "x" * 400, 100, 30.0, 20.0)
    assert st["tps"] == round((100 + 100) / 10.0, 2) and st["context_tokens"] is None


# ---------- penyedia: /props, cache_n, progres ----------
def _mock(monkeypatch, handler):
    monkeypatch.setattr(ai_providers, "http_client",
                        lambda timeout=30.0: httpx.AsyncClient(transport=httpx.MockTransport(handler), timeout=timeout))


def test_provider_server_info_from_props(monkeypatch):
    tpl = "{%- set ns = namespace(last_query_index=0) %}<tool_response>"

    def handler(req):
        if req.url.path == "/props":
            assert req.url.params["model"] == "q"
            return httpx.Response(200, json={"default_generation_settings": {"n_ctx": 24576}, "total_slots": 4,
                                             "chat_template": tpl})
        return httpx.Response(404)

    _mock(monkeypatch, handler)
    p = ai_providers.make_provider("llama_router", "http://x.test")
    assert asyncio.run(p.server_info("q")) == {"n_ctx": 24576, "total_slots": 4, "llama_cpp": True,
                                               "tool_response_wrap": True}


def test_provider_server_info_online_context_length(monkeypatch):
    def handler(req):
        if req.url.path == "/v1/models":
            return httpx.Response(200, json={"data": [{"id": "big", "context_length": 131072}]})
        return httpx.Response(404, json={"error": "no"})

    _mock(monkeypatch, handler)
    p = ai_providers.make_provider("openai", "https://api.example.com")
    assert asyncio.run(p.server_info("big")) == {"n_ctx": 131072}


def test_provider_cache_stats_and_progress(monkeypatch):
    chunks = [{"prompt_progress": {"total": 100, "cache": 40, "processed": 70, "time_ms": 5}},
              {"choices": [{"delta": {"content": "hai"}}]},
              {"choices": [{"delta": {}}], "timings": {"prompt_n": 60, "cache_n": 40, "predicted_n": 2,
                                                      "prompt_ms": 900.0, "predicted_ms": 100.0,
                                                      "predicted_per_second": 20.0}}]
    body = "".join(f"data: {json.dumps(c)}\n\n" for c in chunks) + "data: [DONE]\n\n"
    _mock(monkeypatch, lambda req: httpx.Response(200, headers={"content-type": "text/event-stream"},
                                                  content=body.encode()))
    seen = []
    p = ai_providers.make_provider("llama_router", "http://x.test")

    async def run():
        tok = ai_providers.prompt_progress_note.set(seen.append)
        try:
            return [x async for x in p.stream_chat("q", [{"role": "user", "content": "x"}], 0.2, 10)]
        finally:
            ai_providers.prompt_progress_note.reset(tok)

    assert asyncio.run(run()) == [("delta", "hai")]
    assert seen == [chunks[0]["prompt_progress"]]
    assert p.last_stats["cache_tokens"] == 40 and p.last_stats["prompt_tokens"] == 60
    assert p.last_stats["prompt_ms"] == 900.0 and p.last_stats["gen_ms"] == 100.0


# ---------- A5: update_plan bentuk delta ----------
def _plan_call(task, **args):
    from types import SimpleNamespace

    from backend.services import agent_tools
    ctx = SimpleNamespace(task=task)
    clean = agent_tools.TOOLS["update_plan"].validate(args)
    return asyncio.run(agent_tools.TOOLS["update_plan"].handler(ctx, clean))


def test_update_plan_full_then_delta():
    from backend.services.agent_tools import ToolError
    task = {"_plan": []}
    out = _plan_call(task, steps=[{"id": "1", "description": "baca"}, {"id": "2", "description": "ubah"},
                                  {"id": "3", "description": "uji"}])
    assert out.startswith("Rencana disimpan: 3 langkah")
    out = _plan_call(task, done=[1], status={"2": "in_progress"})
    assert [s["status"] for s in task["_plan"]] == ["done", "in_progress", "pending"]
    assert "1→done" in out and "2→in_progress" in out and "Berikutnya: 2. ubah" in out
    _plan_call(task, add=[{"description": "dokumentasi", "files": ["README.md"]}], done=["2"])
    assert [(s["id"], s["status"]) for s in task["_plan"]] == [("1", "done"), ("2", "done"), ("3", "pending"),
                                                               ("4", "pending")]
    assert task["_plan"][3]["files"] == ["README.md"]
    with pytest.raises(ToolError, match="id 9 tidak ada"):
        _plan_call(task, done=[9])
    with pytest.raises(ToolError, match="Status 'beres'"):
        _plan_call(task, status={"3": "beres"})
    with pytest.raises(ToolError, match="jangan keduanya"):
        _plan_call(task, steps=[{"description": "x"}], done=[1])
    with pytest.raises(ToolError, match="butuh steps"):
        _plan_call(task)
    assert len(task["_plan"]) == 4  # error tidak mengubah rencana
    with pytest.raises(ToolError, match="Belum ada rencana"):
        _plan_call({"_plan": []}, done=[1])
    t2 = {"_plan": []}
    _plan_call(t2, add=[{"description": "pertama"}])
    assert t2["_plan"][0]["id"] == "1"


def test_executor_builtin_prompt_rules():
    from backend.services.agent_prompts import BUILTIN
    text = BUILTIN["executor"]
    assert "read_file TERBARU" in text and "delta" in text and "fungsi yang akan dipanggil" in text


def test_server_info_reprobed_after_llama_server_restart(real, monkeypatch):
    """llama-server dijalankan ulang dengan -np 1: slot lama (3) tidak boleh dipakai lagi."""
    from backend.services import agent_service as mod

    class P:
        total, calls = 4, 0

        async def server_info(self, model):
            P.calls += 1
            return {"llama_cpp": True, "total_slots": P.total} if P.total else {}

    clock = [100.0]
    monkeypatch.setattr(mod.time, "monotonic", lambda: clock[0])
    probe = AgentService._probe_server
    svc = object.__new__(AgentService)
    svc._slots, svc._tasks = {}, {"t": None}
    info = asyncio.run(probe(svc, P(), "np"))
    assert svc._slot_for("t", info["total_slots"]) == 3
    asyncio.run(probe(svc, P(), "np"))
    assert P.calls == 1  # masih segar: tidak ditanyakan lagi
    P.total = 1
    clock[0] += mod.SERVER_INFO_TTL + 1
    info = asyncio.run(probe(svc, P(), "np"))
    assert P.calls == 2 and svc._slot_for("t", info["total_slots"]) == 0
    P.total = 0  # server sedang sibuk/tidak menjawab: info lama tetap dipakai
    clock[0] += mod.SERVER_INFO_TTL + 1
    assert asyncio.run(probe(svc, P(), "np"))["total_slots"] == 1


def test_not_a_repo_is_not_logged_as_info():
    import logging

    from fastapi import FastAPI
    from fastapi.testclient import TestClient

    from backend.core.exceptions import AppError, install_handlers
    from backend.middleware import request_log

    app = FastAPI()
    app.add_middleware(request_log.RequestLogMiddleware)
    install_handlers(app)

    @app.get("/git")
    def git():
        raise AppError("Proyek belum menjadi repository Git", code="not_a_repo")

    @app.get("/lain")
    def lain():
        raise AppError("rusak", code="lain")

    seen = []

    class H(logging.Handler):
        def emit(self, rec):
            seen.append((rec.levelno, rec.getMessage()))

    h = H(level=logging.DEBUG)
    old = request_log.log.level
    request_log.log.addHandler(h)
    request_log.log.setLevel(logging.DEBUG)
    try:
        c = TestClient(app)
        assert c.get("/git").status_code == 400 and c.get("/lain").status_code == 400
    finally:
        request_log.log.removeHandler(h)
        request_log.log.setLevel(old)
    level = {m.split()[2]: lv for lv, m in seen}
    assert level == {"/git": logging.DEBUG, "/lain": logging.INFO}
