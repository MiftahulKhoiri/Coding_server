"""Snapshot konteks asli (layar "Membaca konteks"): label, penanda _compact, batas ukuran, Uji Model."""
import asyncio

from backend.services import model_bench as mb
from backend.services.agent_service import REVIEW_PROMPT, AgentService, continuation_prompt
from backend.services.ai_fallback import CONTINUE_PROMPT
from backend.services.context_snapshot import ContextStore, compact_marks, label_for


def _m(role, content):
    return {"role": role, "content": content}


def test_labels_agent_messages():
    msgs = [_m("system", "S\n\nPERANMU SAAT INI: Perencana\nx\n\nAturan khusus model ini:\ny"),
            _m("user", "Proyek: a (bahasa utama: python)\nAuto-apply: ya\nBatas langkah: 3\n\nTUGAS:\nhalo"),
            _m("assistant", "```json\n{}\n```"), _m("user", "[hasil tool run_file]\nok"),
            _m("user", "[hasil tool] FORMAT SALAH: balas…"), _m("user", REVIEW_PROMPT),
            _m("user", "[cek diff] Sebelum task"), _m("user", continuation_prompt("a.py")), _m("user", "lain")]
    got = [label_for(m, i, len(msgs)) for i, m in enumerate(msgs)]
    assert got == ["System + prompt peran + aturan model", "Tugas", "Jawaban model", "Hasil tool · run_file",
                   "Hasil tool · format salah", "Instruksi peninjau", "Cek diff (semua perubahan)", "Minta isi file",
                   "Pesan pengguna"]


def test_labels_chat_and_bench():
    msgs = [_m("system", "Kamu asisten"), _m("user", "dulu"), _m("assistant", "jawab"), _m("user", CONTINUE_PROMPT),
            _m("user", "### File: a.py\n```\nx\n```\n\n---\n\nApa ini?")]
    assert [label_for(m, i, len(msgs), "chat") for i, m in enumerate(msgs)] == [
        "System", "Riwayat · pengguna", "Riwayat · jawaban AI", "Minta lanjutkan", "Pertanyaan + konteks file"]
    assert label_for(_m("user", "tinjau kode"), 1, 2, "bench") == "Soal kasus"
    assert label_for(_m("system", "Konteks file proyek:\n\nx"), 1, 3, "chat") == "System · konteks file proyek"


def test_compact_marks_follow_real_compact():
    big = "x = 1\n" * 1500
    hist = [_m("system", "S" * 2000), _m("user", "Proyek: p\n\nTUGAS:\nt")]
    for i in range(8):
        hist += [_m("assistant", f"langkah {i} " + big), _m("user", f"[hasil tool read_file]\n{i} " + big)]
    sent = AgentService._compact(hist, budget=20_000)
    store = ContextStore("agent")
    store.put("t", sent, {"model": "m"}, history=hist)
    hist.append(_m("user", "ditambah setelah snapshot"))  # riwayat yang berubah tidak mengubah snapshot
    out = store.render("t")
    live = [m for m in out["messages"] if not m["dropped"]]
    assert [m["content"] for m in live] == [m["content"] for m in sent]
    dropped = [m for m in out["messages"] if m["dropped"]]
    k = 18 - len(sent)
    assert k > 0 and out["meta"]["dropped"] == len(dropped) == k
    assert all(m["content"] == "" and m["original_chars"] > 0 and m["compacted"] for m in dropped)
    assert [m["history_index"] for m in dropped] == list(range(2, 2 + k))
    shrunk = [m for m in live if m["compacted"]]
    assert all(m["original_chars"] > m["chars"] for m in shrunk)
    assert not live[0]["compacted"] and not live[1]["compacted"]
    # urutan: system, tugas, penanda pesan yang dibuang, lalu pesan terkirim sisanya
    assert [m["dropped"] for m in out["messages"][:2 + k + 1]] == [False, False] + [True] * k + [False]


def test_compact_marks_none_when_not_compacted_or_mismatch():
    msgs = [_m("system", "s"), _m("user", "t"), _m("assistant", "a")]
    assert compact_marks(msgs, list(msgs)) == ([], {})
    assert compact_marks(None, msgs) == ([], {})
    assert compact_marks(msgs[:2], msgs) == ([], {})  # terkirim lebih banyak dari riwayat: tidak menandai
    assert compact_marks(msgs, [msgs[0], msgs[1], _m("user", "beda")]) == ([], {})


def test_render_limits_total_size_with_marker():
    store = ContextStore("agent")
    store.put("t", [_m("system", "a" * 100), _m("user", "b" * 100), _m("user", "c" * 100)], {})
    out = store.render("t", limit=150)
    c = [m["content"] for m in out["messages"]]
    assert c == ["a" * 100, "b" * 50, ""] and out["meta"]["truncated"]
    assert [m.get("truncated", False) for m in out["messages"]] == [False, True, True]
    assert out["messages"][1]["chars"] == 100 and out["meta"]["total_chars"] == 300


def test_store_lru_and_rev():
    store = ContextStore("chat", max_keys=2)
    r1 = store.put(1, [_m("user", "a")], {})
    r2 = store.put(2, [_m("user", "b")], {})
    r3 = store.put(3, [_m("user", "c")], {})
    assert r1 < r2 < r3 and store.rev(1) is None and store.rev("3") == r3
    store.drop(3)
    assert store.render(3) is None


class _RecProv:
    def __init__(self, *answers):
        self.answers = list(answers)
        self.sent = []
        self.last_stats = {}

    async def stream_chat(self, model, messages, temperature, max_tokens, extra=None):
        self.sent.append(list(messages))
        yield "delta", self.answers.pop(0)


def test_bench_case_snapshot_equals_sent(client, monkeypatch):
    b = client.app.state.services.bench
    monkeypatch.setattr(b, "_log", lambda *a, **k: None)
    case = next(c for c in mb.CASES if c.id == "langkah_pertama")
    prov = _RecProv('```json\n{"tool": "read_file", "args": {"path": "calc.py"}}\n```')
    opts = {"temperature": 0.3, "max_tokens": 777, "extra": {"top_k": 20}, "prompt_extra": "pakai JSON"}
    try:
        asyncio.run(b._run_case("ctxrun", case, prov, "cid", "m", opts))
        out = b.contexts.render("ctxrun")
        assert [(m["role"], m["content"]) for m in out["messages"]] == [(m["role"], m["content"]) for m in prov.sent[-1]]
        assert out["messages"][0]["label"] == "System + aturan model"
        meta = out["meta"]
        assert (meta["kind"], meta["model"], meta["case_id"], meta["temperature"], meta["max_tokens"]) == (
            "bench", "m", "langkah_pertama", 0.3, 777) and meta["extra"] == {"top_k": 20}
        assert b._live["ctxrun"]["context_rev"] == meta["rev"]
    finally:
        b._live.pop("ctxrun", None)
        b.contexts.drop("ctxrun")
