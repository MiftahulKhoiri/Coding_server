"""Tes karakterisasi AgentService._ask_model_live (refactor tanpa ubah perilaku).

Mengunci: pesan / temperature / max_tokens / extra di SETIAP percobaan ke penyedia (termasuk percobaan ulang setelah
konteks terlampaui atau batas token per menit), urutan status task, event context_trim, isi live, statistik, snapshot
konteks, early-stop setelah tool call lengkap, dan error akhir."""
import asyncio
from types import SimpleNamespace

import pytest

from backend.core.exceptions import AppError
from backend.services import agent_service as ag
from backend.services import ai_providers
from backend.services.agent_service import AgentService
from backend.services.model_profiles import ModelProfiles

CALL = '```json\n{"thought": "baca", "tool": "read_file", "args": {"path": "a.py"}}\n```'
CTX_ERR = "request (9000 tokens) exceeds the available context size (8192 tokens), try increasing it"


class Prov:
    """Penyedia palsu: tiap item skrip = list (kind, teks), Exception, ("NOTE", teks, potongan), ("SLOW", dtk)."""

    def __init__(self, *script, stats=None):
        self.script = list(script)
        self.calls: list[dict] = []
        self.last_stats = stats or {}

    async def stream_chat(self, model, messages, temperature, max_tokens, extra=None):
        self.calls.append({"model": model, "messages": [dict(m) for m in messages], "temperature": temperature,
                           "max_tokens": max_tokens, "extra": extra})
        item = self.script.pop(0)
        if isinstance(item, BaseException):
            raise item
        if isinstance(item, tuple) and item[0] == "SLOW":
            await asyncio.sleep(item[1])
            return
        if isinstance(item, tuple) and item[0] == "NOTE":
            ai_providers.rate_limit_note.get()(item[1])
            item = item[2]
        for kind, text in item:
            yield kind, text


class Profiles:
    def __init__(self, opts):
        self.opts = opts
        self.presets: list[str] = []

    def request_options(self, row, model, preset):
        self.presets.append(preset)
        return self.opts

    with_prompt_extra = staticmethod(ModelProfiles.with_prompt_extra)


class AI:
    def __init__(self, prov, opts=None, conf=None, role_prompt=""):
        self.prov = prov
        self.profiles = Profiles(opts)
        self.conf = conf or {}
        self._rp = role_prompt
        self.log: list[tuple] = []

    async def acquire(self, cid, model, on_status=None):
        self.log.append(("acquire", cid, model))
        on_status("Memuat model … 3 dtk")
        return {"name": "konek", "location": "local"}, self.prov

    def settings(self):
        return self.conf

    def role_prompt(self, role):
        return self._rp

    def hold(self, cid, model):
        self.log.append(("hold", cid, model))

    def release(self, cid, model):
        self.log.append(("release", cid, model))

    def touch(self, cid, model):
        pass


class Harness:
    def __init__(self, real, ai):
        self.ag = AgentService(real.settings, real.db, lambda: SimpleNamespace(ai=ai))
        self.ai = ai
        self.ops: list[str] = []
        self.events: list[tuple[str, dict]] = []
        self.ag._update = lambda tid, **f: self.ops.append(f["current_op"]) if "current_op" in f else None
        self.ag._event = lambda tid, kind, data: self.events.append((kind, data))
        self.live = {"phase": "loading", "started": 0.0, "tokens": 0, "reasoning_tokens": 0, "first_token_s": None,
                     "tps": None, "text": "", "approx_prompt_tokens": 0, "_target_path": None}

    def ask(self, messages, role="executor", target_path=None, history=None):
        self.live["_target_path"] = target_path
        self.live["_history"] = history if history is not None else messages
        return asyncio.run(self.ag._ask_model_live("t1", messages, ("cid", "m"), role, self.live))


@pytest.fixture()
def real(client):
    AgentService._ctx_tokens.clear()
    yield client.app.state.services
    AgentService._ctx_tokens.clear()


def msgs(n_steps=0, big=0):
    out = [{"role": "system", "content": "SYS"}, {"role": "user", "content": "Proyek: p\n\nTUGAS:\nt"}]
    for i in range(n_steps):
        out += [{"role": "assistant", "content": f"jawab {i} " + "a" * big},
                {"role": "user", "content": f"[hasil tool read_file]\n{i} " + "b" * big}]
    return out


OPTS = {"temperature": 0.3, "max_tokens": 3000, "extra": {"top_k": 20}, "prompt_extra": "Selalu JSON."}


def test_profile_options_role_prompt_and_stats(real):
    prov = Prov([("reasoning", "hmm "), ("reasoning", "lagi"), ("delta", CALL)],
                stats={"completion_tokens": 42, "gen_tps": 7.5, "prompt_tokens": 900})
    h = Harness(real, AI(prov, OPTS, role_prompt="Rencanakan dulu."))
    text, model, stats = h.ask(msgs(), role="planner")
    assert (text, model) == (CALL, "m")
    call = prov.calls[0]
    # 1.29: instruksi peran tidak lagi di system prompt (pesan peran ditambahkan _next_call di akhir riwayat)
    assert call["messages"][0]["content"] == "SYS\n\nAturan khusus model ini:\nSelalu JSON."
    assert call["messages"][1:] == msgs()[1:]
    assert (call["temperature"], call["max_tokens"], call["extra"]) == (0.3, 3000, {"top_k": 20})
    assert h.ai.profiles.presets == ["kualitas"]
    assert {k: stats[k] for k in ("tokens", "tps", "prompt_tokens", "connection", "location", "thinking_tokens",
                                  "profile", "temperature")} == {
        "tokens": 42, "tps": 7.5, "prompt_tokens": 900, "connection": "konek", "location": "local",
        "thinking_tokens": 2, "profile": "kualitas", "temperature": 0.3}
    assert h.ops == ["Memuat model … 3 dtk", "Perencana (m) sedang berpikir…", "Perencana (m) sedang menjawab…"]
    assert h.ai.log == [("acquire", "cid", "m"), ("hold", "cid", "m"), ("release", "cid", "m")]
    live = h.live
    assert live["phase"] == "writing" and live["reasoning_tokens"] == 2 and live["text"] == CALL
    assert live["tokens"] == len(CALL) // 4 and live["first_token_s"] is not None
    assert live["approx_prompt_tokens"] == sum(len(m["content"]) for m in call["messages"]) // 4
    assert "stopped_early" not in live
    # snapshot konteks = pesan yang dikirim
    snap = h.ag.contexts.render("t1")
    assert [m["content"] for m in snap["messages"]] == [m["content"] for m in call["messages"]]
    assert snap["meta"]["max_tokens"] == 3000 and live["context_rev"] == snap["meta"]["rev"]


def test_executor_uses_fast_preset_and_reasoning_only_answer(real):
    prov = Prov([("reasoning", CALL)])
    h = Harness(real, AI(prov, OPTS))
    text, _, stats = h.ask(msgs())
    assert h.ai.profiles.presets == ["cepat"] and stats["profile"] == "cepat"
    assert text == ag.answer_or_reasoning("", CALL) and "read_file" in text  # JSON tool di isi pikiran tetap dipakai
    assert prov.calls[0]["messages"][0]["content"] == "SYS\n\nAturan khusus model ini:\nSelalu JSON."
    assert stats["tokens"] == max(1, len(text) // 4) and h.live["phase"] == "thinking"


@pytest.mark.parametrize("conf,temp,max_tok", [
    ({"temperature": 0.9, "max_tokens": 100}, 0.4, 1024),
    ({"temperature": 0.1, "max_tokens": 9000}, 0.1, 4096),
    ({}, 0.2, 1024),
    ({"temperature": 0, "max_tokens": 2000}, 0.2, 2000),
])
def test_profile_disabled_uses_chat_settings(real, conf, temp, max_tok):
    prov = Prov([("delta", "ok")])
    h = Harness(real, AI(prov, None, conf))
    h.ask(msgs())
    c = prov.calls[0]
    assert (c["temperature"], c["max_tokens"], c["extra"]) == (temp, max_tok, None)
    assert c["messages"] == msgs()


def test_early_stop_after_complete_tool_call(real):
    chunks = [("delta", CALL)] + [("delta", f" karangan {i}") for i in range(20)]
    prov = Prov(chunks)
    h = Harness(real, AI(prov, OPTS))
    text, _, _ = h.ask(msgs())
    assert text == CALL  # sisa karangan dibuang
    assert "stopped_early" not in h.live  # dibersihkan sebelum kembali
    # lanjutan isi file (target_path): tidak dihentikan awal
    prov2 = Prov([("delta", "```py\nx=1\n```")] + [("delta", "\n# lagi")] * 12)
    h2 = Harness(real, AI(prov2, OPTS))
    text2, _, _ = h2.ask(msgs(), target_path="a.py")
    assert text2 == "```py\nx=1\n```" + "\n# lagi" * 12


def test_early_stop_flag_set_during_stream(real):
    seen = {}

    class P(Prov):
        async def stream_chat(self, *a, **k):
            async for x in super().stream_chat(*a, **k):
                yield x
            seen["flag"] = h.live.get("stopped_early")

    chunks = [("delta", CALL)] + [("delta", " x")] * (ag.EARLY_STOP_GRACE_CHUNKS + 1) + [("delta", " y")]
    prov = P(chunks)
    h = Harness(real, AI(prov, OPTS))
    h.ask(msgs())
    assert seen == {}  # generator ditutup (return) sebelum habis
    assert len(prov.calls) == 1


def test_context_overflow_with_size_retries_with_compacted_history(real):
    prov = Prov(AppError(CTX_ERR), [("delta", "ok")])
    h = Harness(real, AI(prov, OPTS))
    m = msgs(6, big=3000)
    text, _, _ = h.ask(m)
    assert text == "ok" and len(prov.calls) == 2
    first, second = prov.calls
    assert first["max_tokens"] == second["max_tokens"] == 3000
    assert AgentService._ctx_tokens["m"] == 8192
    sent = sum(len(x["content"]) for x in first["messages"])
    budget = min(int(sent * 0.7), h.ag._budget("m", 3000))
    assert second["messages"] == AgentService._compact(first["messages"], budget)
    kind, data = h.events[0]
    assert kind == "context_trim" and data == {"model": "m", "n_ctx": 8192, "chars_before": sent,
                                                "chars_after": sum(len(x["content"]) for x in second["messages"])}
    assert h.live["approx_prompt_tokens"] == sum(len(x["content"]) for x in second["messages"]) // 4
    # snapshot = percobaan kedua, riwayat asli tetap jadi acuan penandaan
    snap = h.ag.contexts.render("t1")
    assert [x["content"] for x in snap["messages"] if not x["dropped"]] == [x["content"] for x in second["messages"]]


def test_context_overflow_without_size_estimates_and_keeps_smaller_known(real):
    AgentService._ctx_tokens["m"] = 3000
    prov = Prov(AppError("context length exceeded"), [("delta", "ok")])
    h = Harness(real, AI(prov, OPTS))
    m = msgs(4, big=4000)
    h.ask(m)
    sent = sum(len(x["content"]) for x in prov.calls[0]["messages"])
    assert AgentService._ctx_tokens["m"] == min(3000, max(2048, int(sent / ag.CHARS_PER_TOKEN * 0.8)))
    budget = min(int(sent * 0.7), h.ag._budget("m", 3000))
    assert prov.calls[1]["messages"] == AgentService._compact(prov.calls[0]["messages"], budget)


def test_tpm_limit_lowers_max_tokens_and_trims(real):
    err = ai_providers.RateLimited("Request too large", None, too_large=True, limit_tokens=6000)
    prov = Prov(err, [("delta", "ok")])
    h = Harness(real, AI(prov, OPTS))
    h.ask(msgs(3, big=2000))
    first, second = prov.calls
    assert first["max_tokens"] == 3000 and second["max_tokens"] == min(3000, max(512, int(6000 * 0.85) // 3))
    assert AgentService._ctx_tokens["m"] == int(6000 * 0.85)
    sent = sum(len(x["content"]) for x in first["messages"])
    budget = min(int(sent * 0.7), h.ag._budget("m", second["max_tokens"]))
    assert second["messages"] == AgentService._compact(first["messages"], budget)
    assert h.events[0][1]["n_ctx"] == 5100
    assert h.ag.contexts.render("t1")["meta"]["max_tokens"] == second["max_tokens"]


def test_tpm_limit_small_max_tokens_floor(real):
    err = ai_providers.RateLimited("Request too large", None, too_large=True, limit_tokens=3000)
    prov = Prov(err, [("delta", "ok")])
    h = Harness(real, AI(prov, OPTS))
    h.ask(msgs())
    assert prov.calls[1]["max_tokens"] == max(512, int(3000 * 0.85) // 3)
    assert AgentService._ctx_tokens["m"] == 2550


def test_tpm_limit_too_small_raises_without_retry(real):
    err = ai_providers.RateLimited("Request too large", None, too_large=True, limit_tokens=2000)
    prov = Prov(err)
    h = Harness(real, AI(prov, OPTS))
    with pytest.raises(ai_providers.RateLimited):
        h.ask(msgs())
    assert len(prov.calls) == 1 and h.events == [] and "m" not in AgentService._ctx_tokens
    assert h.ai.log[-1] == ("release", "cid", "m")


def test_rate_limit_not_too_large_is_raised(real):
    err = ai_providers.RateLimited("429", 5.0, too_large=False, limit_tokens=6000)
    prov = Prov(err)
    h = Harness(real, AI(prov, OPTS))
    with pytest.raises(ai_providers.RateLimited):
        h.ask(msgs())
    assert len(prov.calls) == 1


def test_other_error_and_error_after_partial_answer_are_raised(real):
    prov = Prov(AppError("Penyedia AI menjawab 500"))
    h = Harness(real, AI(prov, OPTS))
    with pytest.raises(AppError, match="500"):
        h.ask(msgs())
    assert len(prov.calls) == 1 and h.ai.log[-1] == ("release", "cid", "m")

    class Partial(Prov):
        async def stream_chat(self, *a, **k):
            self.calls.append(a)
            yield "delta", "sebagian"
            raise AppError(CTX_ERR)

    p2 = Partial()
    h2 = Harness(real, AI(p2, OPTS))
    with pytest.raises(AppError, match="exceeds"):
        h2.ask(msgs())
    assert len(p2.calls) == 1 and h2.events == []


def test_second_attempt_failure_is_final_error(real):
    prov = Prov(AppError(CTX_ERR), AppError("request (5000 tokens) exceeds the available context size (4096 tokens)"))
    h = Harness(real, AI(prov, OPTS))
    with pytest.raises(AppError, match="4096"):
        h.ask(msgs(3, big=2000))
    assert len(prov.calls) == 2 and AgentService._ctx_tokens["m"] == 8192
    assert [k for k, _ in h.events] == ["context_trim"] and h.ai.log[-1] == ("release", "cid", "m")


def test_timeout_propagates(real, monkeypatch):
    prov = Prov(("SLOW", 2))
    h = Harness(real, AI(prov, OPTS))
    monkeypatch.setattr(h.ag.s, "agent_model_timeout", 0.1)
    with pytest.raises(asyncio.TimeoutError):
        h.ask(msgs())
    assert h.ai.log[-1] == ("release", "cid", "m")


def test_rate_limit_note_updates_status_then_answering(real):
    prov = Prov(("NOTE", "⏳ Batas penyedia — menunggu 3 dtk", [("delta", "ok")]))
    h = Harness(real, AI(prov, OPTS))
    h.ask(msgs())
    assert h.ops == ["Memuat model … 3 dtk", "Pelaksana (m) sedang berpikir…", "⏳ Batas penyedia — menunggu 3 dtk",
                     "Pelaksana (m) sedang menjawab…"]
    assert ai_providers.rate_limit_note.get() is None  # dikembalikan setelah selesai


def test_history_marks_in_snapshot(real):
    hist = msgs(8, big=3000)
    sent = AgentService._compact(hist, 20_000)
    prov = Prov([("delta", "ok")])
    h = Harness(real, AI(prov, OPTS))
    h.ask(sent, history=hist)
    snap = h.ag.contexts.render("t1")
    assert snap["meta"]["history_messages"] == len(hist)
    assert snap["meta"]["dropped"] + snap["meta"]["messages"] == len(hist)


def test_tps_after_half_second_of_generation(real):
    class Slow(Prov):
        async def stream_chat(self, *a, **k):
            self.calls.append(a)
            yield "delta", "aaaa"
            await asyncio.sleep(0.6)
            yield "delta", "bbbbbbbb"

    h = Harness(real, AI(Slow(), OPTS))
    text, _, stats = h.ask(msgs())
    assert text == "aaaabbbbbbbb" and h.live["tokens"] == 3
    assert h.live["tps"] is not None and 0 < h.live["tps"] <= 3 / 0.5
    assert stats["tps"] == round(3 / max(stats["seconds"], 0.01), 2) or stats["tps"] > 0
