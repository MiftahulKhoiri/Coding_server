"""Tes karakterisasi jalur yang jarang terjadi pada fungsi yang dirapikan (refactor tanpa ubah perilaku):
ExecutionService._run, ModelBench._run_case dan FormatService._extra_tool."""
import asyncio
import dataclasses
from pathlib import Path

import pytest

from backend.core.exceptions import AppError
from backend.core.process_manager import StepResult
from backend.engines.base_engine import EngineContext, Step
from backend.services import execution_service as es
from backend.services import model_bench as mb
from backend.services.model_bench import CASES, J


# ---------------- ExecutionService._run ----------------
class _Engine:
    language_id = "uji"

    @staticmethod
    def extra_writable() -> list[Path]:
        return []

    @staticmethod
    def runtime_dirs() -> list[Path]:
        return []


@pytest.fixture()
def exe(client, tmp_path, monkeypatch):
    svc = client.app.state.services
    # salinan Settings tanpa sandbox: tanpa jembatan port (diuji terpisah)
    ex = es.ExecutionService(dataclasses.replace(svc.settings, sandbox="none"), svc.db, svc.registry)
    monkeypatch.setattr(es, "wrap", lambda argv, spec, enabled=True: (list(argv), {}))
    ctx = EngineContext(project_dir=tmp_path, file=tmp_path / "a.c", build_dir=tmp_path / "b",
                        cache_dir=tmp_path / "c", args=[], run_timeout=5, build_timeout=5, memory_mb=256)
    return ex, ctx


def _job(action="run"):
    return es.Job(id="j" + action, project_id="p", user_id=1, action=action, language="uji", file="a.c")


def _steps(tmp_path, n=2, **kw):
    return [Step(phase="build" if i == 0 and n > 1 else "run", argv=[f"x{i}"], timeout=5, cwd=tmp_path, **kw)
            for i in range(n)]


def _run(ex, job, ctx, steps, results, calls=None):
    """Jalankan _run dengan run_step palsu yang mengembalikan ``results`` berurutan."""
    seq = list(results)

    async def fake_run_step(argv, **kw):
        if calls is not None:
            calls.append((argv, kw["memory_limit_mb"], kw["stdin_data"], kw["interactive"]))
        r = seq.pop(0)
        if isinstance(r, BaseException):
            raise r
        return r

    es.run_step, old = fake_run_step, es.run_step
    try:
        asyncio.run(ex._run(job, _Engine(), ctx, steps, "masukan", True))
    finally:
        es.run_step = old
    return job


def _ok(code=0):
    return StepResult(code, "ok", 0.1, "")


def test_exec_run_completed_and_build_memory(exe, tmp_path):
    ex, ctx = exe
    calls = []
    job = _run(ex, _job(), ctx, _steps(tmp_path), [_ok(), _ok()], calls)
    assert job.status == "COMPLETED" and job.exit_code == 0 and job.error == ""
    # langkah build memakai batas RAM build, langkah run memakai batas program; stdin/interaktif hanya langkah run terakhir
    from backend.config import build_memory_limit_mb
    assert calls[0][1:] == (build_memory_limit_mb(ex.s), None, False)
    assert calls[1][1:] == (256, "masukan", True)
    assert [e["phase"] for e in job.events if e["type"] == "phase"] == ["build", "run"]


@pytest.mark.parametrize("result,status,error", [
    (StepResult(None, "timeout", 5, "Waktu habis"), "TIMEOUT", "Waktu habis"),
    (StepResult(None, "cancelled", 1, "Dihentikan"), "CANCELLED", "Dihentikan"),
    (StepResult(None, "memory", 1, "RAM habis"), "FAILED", "RAM habis"),
    (StepResult(None, "error", 1, "Gagal start"), "FAILED", "Gagal start"),
    (StepResult(2, "ok", 1, ""), "FAILED", "Kompilasi/pemeriksaan gagal"),
])
def test_exec_run_step_failures_stop_job(exe, tmp_path, result, status, error):
    ex, ctx = exe
    calls = []
    job = _run(ex, _job(), ctx, _steps(tmp_path), [result], calls)
    assert len(calls) == 1 and job.status == status and job.error == error
    assert f"[{error}]" in job.stderr


def test_exec_run_nonzero_exit_on_run_step_has_no_error(exe, tmp_path):
    ex, ctx = exe
    job = _run(ex, _job(), ctx, _steps(tmp_path, 1), [_ok(3)])
    assert job.status == "FAILED" and job.exit_code == 3 and job.error == "" and job.stderr == ""


def test_exec_run_cancel_before_start_and_between_steps(exe, tmp_path):
    ex, ctx = exe
    job = _job()
    job.handle.cancel_event.set()
    _run(ex, job, ctx, _steps(tmp_path), [])
    assert job.status == "CANCELLED" and job.error == "" and job.start_time is None

    job = _job("build")
    steps = _steps(tmp_path)

    async def fake(argv, **kw):
        job.handle.cancel_event.set()
        return _ok()

    old, es.run_step = es.run_step, fake
    try:
        asyncio.run(ex._run(job, _Engine(), ctx, steps, None, False))
    finally:
        es.run_step = old
    assert job.status == "CANCELLED" and job.error == "Dihentikan oleh pengguna"


def test_exec_run_resolve(exe, tmp_path):
    ex, ctx = exe
    steps = _steps(tmp_path)
    steps[1].resolve = lambda: ["biner-baru"]
    calls = []
    job = _run(ex, _job(), ctx, steps, [_ok(), _ok()], calls)
    assert calls[1][0] == ["biner-baru"] and job.command == [["x0"], ["biner-baru"]]

    def bad():
        raise AppError("binary tidak ditemukan")

    steps = _steps(tmp_path)
    steps[1].resolve = bad
    job = _run(ex, _job(), ctx, steps, [_ok()])
    assert job.status == "FAILED" and job.error == "binary tidak ditemukan"


def test_exec_run_queue_errors(exe, tmp_path, monkeypatch):
    ex, ctx = exe

    async def full(*a, **k):
        raise AppError("Antrean penuh")

    monkeypatch.setattr(ex.queue, "acquire", full)
    job = _run(ex, _job(), ctx, _steps(tmp_path), [])
    assert job.status == "FAILED" and job.error == "Antrean penuh"

    async def cancelled(*a, **k):
        raise asyncio.CancelledError

    monkeypatch.setattr(ex.queue, "acquire", cancelled)
    job = _run(ex, _job(), ctx, _steps(tmp_path), [])
    assert job.status == "CANCELLED" and job.error == "Dibatalkan sebelum berjalan"


def test_exec_run_internal_error_and_cancel_while_running(exe, tmp_path):
    ex, ctx = exe
    job = _run(ex, _job(), ctx, _steps(tmp_path), [RuntimeError("boom")])
    assert job.status == "FAILED" and job.error == "Kesalahan internal: boom"
    assert ex.queue.running == 0  # slot antrean dilepas

    with pytest.raises(asyncio.CancelledError):
        _run(ex, (job := _job()), ctx, _steps(tmp_path), [asyncio.CancelledError()])
    assert job.status == "CANCELLED" and job.error == "Dibatalkan sebelum proses selesai"
    assert job.handle.cancel_event.is_set() and ex.queue.running == 0


def test_exec_run_bridge_only_for_last_run_step(exe, tmp_path, monkeypatch):
    ex, ctx = exe
    monkeypatch.setattr(ex.s, "sandbox", "bwrap")
    monkeypatch.setattr(es.port_bridge, "bridge_supported", lambda d: True)
    monkeypatch.setattr(es.port_bridge, "wrap_argv", lambda argv, d: ["jembatan", *argv])
    monkeypatch.setattr(ex.s, "cache_dir", tmp_path / "cache")
    calls = []
    job = _run(ex, _job(), ctx, _steps(tmp_path), [_ok(), _ok()], calls)
    assert calls[0][0] == ["x0"] and calls[1][0] == ["jembatan", "x1"]
    assert job.bridge_dir is not None and not job.bridge_dir.exists()  # dibersihkan saat selesai
    calls.clear()
    _run(ex, _job("test"), ctx, _steps(tmp_path), [_ok(), _ok()], calls)
    assert calls[1][0] == ["x1"]


# ---------------- ModelBench._run_case ----------------
class _Prov:
    """Penyedia palsu: tiap item skrip = list (kind, teks), Exception, atau ("SLOW", detik)."""

    def __init__(self, *script, stats=None):
        self.script = list(script)
        self.calls = 0
        self.last_stats = stats or {}

    async def stream_chat(self, model, messages, temperature, max_tokens, extra=None):
        self.calls += 1
        item = self.script.pop(0)
        if isinstance(item, BaseException):
            raise item
        if isinstance(item, tuple) and item[0] == "SLOW":
            await asyncio.sleep(item[1])
            return
        for kind, text in item:
            yield kind, text


def _case(cid):
    return next(c for c in CASES if c.id == cid)


@pytest.fixture()
def bench(client, monkeypatch):
    b = client.app.state.services.bench
    logs: list[tuple[str, str]] = []
    monkeypatch.setattr(b, "_log", lambda rid, text, kind="info": logs.append((kind, text)))
    monkeypatch.setattr(mb, "TRANSIENT_WAITS", (0.01, 0.01))
    b._test_logs = logs
    yield b
    b._live.pop("rc", None)


def _case_run(b, case, prov, opts=None):
    return asyncio.run(b._run_case("rc", case, prov, "cid", "m", opts))


def test_run_case_reasoning_then_answer(bench):
    prov = _Prov([("reasoning", "hmm " * 10), ("delta", J("read_file", path="calc.py"))],
                 stats={"completion_tokens": 12, "prompt_tokens": 300, "gen_tps": 4.5})
    res = _case_run(bench, _case("langkah_pertama"), prov)
    assert res["format_ok"] and res["tool"] == "read_file" and res["tokens"] == 12 and res["tps"] == 4.5
    assert res["prompt_tokens"] == 300 and res["thinking_tokens"] > 0 and not res["empty"]
    texts = [t for _k, t in bench._test_logs]
    assert any(t.startswith("💡 Selesai membaca prompt") and "mulai berpikir" in t for t in texts)
    assert any(t.startswith("🧠 Selesai berpikir") for t in texts)
    assert any("(prompt 300 token)" in t for t in texts)


def test_run_case_transient_retry_then_ok(bench):
    prov = _Prov(AppError("Koneksi ke penyedia AI terputus: x", code="ai_unreachable"),
                 [("delta", J("read_file", path="calc.py"))])
    res = _case_run(bench, _case("langkah_pertama"), prov)
    assert prov.calls == 2 and res["format_ok"]
    assert any("Koneksi ke model terganggu" in t for _k, t in bench._test_logs)


def test_run_case_transient_exhausted_is_provider_error(bench):
    err = AppError("Koneksi ke penyedia AI terputus: x", code="ai_unreachable")
    prov = _Prov(err, err, err)
    res = _case_run(bench, _case("langkah_pertama"), prov)
    assert prov.calls == 3 and res["note"].startswith("error penyedia: Koneksi") and res["score"] == 0.0


def test_run_case_provider_error_and_model_fault(bench):
    res = _case_run(bench, _case("langkah_pertama"), _Prov(AppError("Penyedia AI menjawab 400: bad")))
    assert res["note"] == "error penyedia: Penyedia AI menjawab 400: bad" and ("error", "⚠ " + res["note"]) in bench._test_logs
    res = _case_run(bench, _case("langkah_pertama"), _Prov(AppError("400: tool_use_failed")))
    assert res["note"].startswith("jawaban model ditolak penyedia") and res["score"] == 0.0


def test_run_case_timeout(bench, monkeypatch):
    monkeypatch.setattr(bench.s, "agent_model_timeout", 0.2)
    res = _case_run(bench, _case("langkah_pertama"), _Prov(("SLOW", 2)))
    assert res["note"] == "tidak menjawab dalam 0.2 dtk" and res["seconds"] >= 0.1
    assert ("error", "⏱ tidak menjawab dalam 0.2 dtk") in bench._test_logs


def test_run_case_only_thinking_and_json_in_reasoning(bench):
    res = _case_run(bench, _case("langkah_pertama"), _Prov([("reasoning", "saya bingung")]))
    assert any("hanya berpikir" in t for _k, t in bench._test_logs) and not res["format_ok"]
    assert res["note"].startswith("format JSON tool salah")
    bench._test_logs.clear()
    res = _case_run(bench, _case("langkah_pertama"), _Prov([("reasoning", J("read_file", path="calc.py"))]))
    assert res["format_ok"] and any("ditulis di isi pikiran" in t for _k, t in bench._test_logs)


def test_run_case_chat(bench):
    res = _case_run(bench, _case("jelaskan_rekursi"), _Prov([("delta", "Menghitung faktorial secara rekursif.")]))
    assert res["format_ok"] and res["score"] == 1.0


def test_run_case_write_file_continuation(bench):
    code = ("```python\nimport re\n\n\ndef is_palindrome(s):\n    t = re.sub(r'[^0-9a-z]', '', s.lower())\n"
            "    return t == t[::-1]\n\n\ndef word_count(s):\n    return len(s.split())\n```")
    prov = _Prov([("delta", J("write_file", path="teks_util.py"))], [("delta", code)])
    res = _case_run(bench, _case("tulis_fungsi"), prov)
    assert prov.calls == 2 and res["score"] == 0.9 and "diminta lanjutan" in res["note"]
    texts = [t for _k, t in bench._test_logs]
    assert any("write_file tanpa isi" in t for t in texts) and any("tes tersembunyi" in t for t in texts)
    # lanjutan gagal: dicatat, tidak dihitung lanjutan
    bench._test_logs.clear()
    prov = _Prov([("delta", J("write_file", path="teks_util.py"))], AppError("putus"))
    res = _case_run(bench, _case("tulis_fungsi"), prov)
    assert "diminta lanjutan" not in res["note"] and any("Lanjutan gagal: putus" in t for _k, t in bench._test_logs)


def test_run_case_checker_error(bench):
    async def boom(*a):
        raise RuntimeError("rusak")

    case = dataclasses.replace(_case("langkah_pertama"), check=boom)
    res = _case_run(bench, case, _Prov([("delta", J("read_file", path="calc.py"))]))
    assert res["score"] == 0.1 and res["note"] == "pemeriksaan error: rusak"


# ---------------- FormatService._extra_tool ----------------
@pytest.mark.parametrize("name,fn,msg", [
    ("a.rs", "rustfmt", "rustfmt"), ("a.dart", "dart", "Dart SDK"), ("a.zig", "zig", "Zig"),
    ("a.lua", "stylua", "StyLua"), ("a.rb", "rufo", "rufo"), ("Gemfile", "rufo", "rufo"), ("a.pl", "perltidy", "perltidy"),
])
def test_extra_tool_missing(client, tmp_path, monkeypatch, name, fn, msg):
    from backend.services import format_service as fs
    monkeypatch.setattr(fs.et, fn, lambda: None)
    f = tmp_path / name
    with pytest.raises(AppError) as e:
        client.app.state.services.fmt._extra_tool(tmp_path, f, f.suffix.lower(), 4)
    assert e.value.code == "formatter_missing" and e.value.message.startswith(msg)


def test_extra_tool_unknown_ext_is_none(client, tmp_path):
    assert client.app.state.services.fmt._extra_tool(tmp_path, tmp_path / "a.xyz", ".xyz", 4) is None
