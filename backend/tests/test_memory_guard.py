"""Penjaga RAM sesi hidup lama (terminal, LSP, debugger) + oom_score_adj untuk program pengguna."""
import asyncio
import subprocess
import sys

from backend.core.process_manager import memory_guard
from backend.core.sandbox import Limits, make_preexec


def test_memory_guard_kills_tree():
    async def run():
        p = await asyncio.create_subprocess_exec(
            sys.executable, "-c", "x = b'1' * (300 * 1024 * 1024); import time; time.sleep(30)")
        hit: list[float] = []
        await asyncio.wait_for(memory_guard(p.pid, 150, hit.append, interval=0.2), 20)
        assert await asyncio.wait_for(p.wait(), 5) != 0
        return hit

    hit = asyncio.run(run())
    assert hit and hit[0] > 150


def test_user_programs_get_high_oom_score():
    out = subprocess.run(["cat", "/proc/self/oom_score_adj"], capture_output=True, text=True,
                         preexec_fn=make_preexec(Limits(timeout=10))).stdout.strip()
    assert out == "1000"


def test_terminal_kills_heavy_command_but_keeps_shell(client, auth, token, project):
    svc = client.app.state.services
    old = svc.settings.session_memory_limit_mb
    svc.settings.session_memory_limit_mb = 200
    try:
        sid = client.post("/api/v1/terminal/sessions", json={"project_id": project}, headers=auth).json()["session_id"]
        got = ""
        with client.websocket_connect(f"/ws/terminal/{sid}?token={token}") as ws:
            ws.send_json({"type": "input", "data":
                          "python3 -c 'x=b\"1\"*(400*1024*1024); import time; time.sleep(60)'; echo MASIH_\"\"HIDUP\n"})
            for _ in range(2000):
                ev = ws.receive_json()
                if ev["type"] == "output":
                    got += ev["data"]
                if "MASIH_HIDUP\r\n" in got:
                    break
        client.delete(f"/api/v1/terminal/sessions/{sid}", headers=auth)
    finally:
        svc.settings.session_memory_limit_mb = old
    assert "Perintah dihentikan" in got
    assert got.index("MASIH_HIDUP") > got.index("Perintah dihentikan")  # shell tetap hidup sesudahnya


def test_auto_limits_scale_with_ram():
    from backend.config import auto_resources

    pi3 = auto_resources(total_mb=906, cpus=4)
    pi5 = auto_resources(total_mb=16_000, cpus=4)
    assert pi3["lsp_max_sessions"] == 2 and pi3["session_memory_limit_mb"] == 453
    assert pi5["lsp_max_sessions"] == 6 and pi5["session_memory_limit_mb"] == 8000


def test_terminal_close_kills_whole_tree(client, auth, token, project):
    import time

    import psutil

    svc = client.app.state.services
    sid = client.post("/api/v1/terminal/sessions", json={"project_id": project}, headers=auth).json()["session_id"]
    with client.websocket_connect(f"/ws/terminal/{sid}?token={token}") as ws:
        ws.send_json({"type": "input", "data": "sleep 300 & echo SIAP_\"\"TUTUP\n"})
        got = ""
        while "SIAP_TUTUP\r\n" not in got:
            ev = ws.receive_json()
            got += ev.get("data", "")
        pids = [c.pid for c in psutil.Process(svc.terminal.sessions[sid].pid).children(recursive=True)]
        assert any(psutil.Process(p).name() == "sleep" for p in pids)
    client.delete(f"/api/v1/terminal/sessions/{sid}", headers=auth)
    time.sleep(1)
    alive = [p for p in pids if psutil.pid_exists(p) and psutil.Process(p).status() != psutil.STATUS_ZOMBIE]
    assert not alive
