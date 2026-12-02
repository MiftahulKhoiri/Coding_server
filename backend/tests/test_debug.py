"""Debugger nyata lewat /ws/debug di sandbox: debugpy (Python) dan gdb -i=dap (C). Dilewati bila tidak terpasang."""
import pytest

from backend.config import get_settings
from backend.engines.registry import get_registry
from backend.services.debug_service import DebugService

ST = DebugService(get_settings(), get_registry()).status()["languages"]


def put(client, auth, project, path, content):
    r = client.put("/api/v1/files/write", json={"project_id": project, "path": path, "content": content}, headers=auth)
    assert r.status_code == 200, r.text


def until(ws, kind, limit=300):
    seen = []
    for _ in range(limit):
        m = ws.receive_json()
        seen.append(m)
        if m["type"] == kind:
            return m, seen
        assert m["type"] not in ("error", "end"), m
    raise AssertionError(f"tidak menerima {kind}: {[s['type'] for s in seen]}")


def run_session(client, token, project, path, bp_line, expect_var, expect_out, step_var=None):
    with client.websocket_connect(f"/ws/debug?project_id={project}&path={path}&token={token}") as ws:
        assert ws.receive_json()["type"] == "ready"
        ws.send_json({"cmd": "start", "breakpoints": {path: [bp_line]}})
        stopped, seen = until(ws, "stopped")
        assert stopped["reason"] == "breakpoint", stopped
        top = next(f for f in stopped["frames"] if not f["external"])
        assert top["path"] == path and top["line"] == bp_line, stopped["frames"]
        assert "/home/" not in str(stopped), "path asli bocor"
        local = {v["name"]: v["value"] for v in stopped["scopes"][0]["variables"]}
        assert local.get(expect_var[0]) == expect_var[1], local
        ws.send_json({"cmd": "evaluate", "expression": expect_var[0], "frameId": stopped["frameId"]})
        ev, _ = until(ws, "evaluate")
        assert ev.get("result") == expect_var[1], ev
        ws.send_json({"cmd": "next"})
        stepped, _ = until(ws, "stopped")
        assert stepped["reason"] == "step"
        if step_var:
            local = {v["name"]: v["value"] for v in stepped["scopes"][0]["variables"]}
            assert local.get(step_var[0]) == step_var[1], local
        ws.send_json({"cmd": "continue"})
        out = []
        for _ in range(300):
            m = ws.receive_json()
            if m["type"] == "output":
                out.append(m["text"])
            if m["type"] == "exited":
                assert m["exitCode"] in (0, None), m
                break
        assert expect_out in "".join(out), out
        ws.send_json({"cmd": "stop"})


@pytest.mark.skipif(not ST.get("python"), reason="debugpy tidak terpasang")
def test_debug_python(client, auth, token, project):
    put(client, auth, project, "app/hitung.py", "x = 41\nx += 1\nprint('hasil', x)\n")
    run_session(client, token, project, "app/hitung.py", 2, ("x", "41"), "hasil 42", step_var=("x", "42"))


@pytest.mark.skipif(not ST.get("c"), reason="gdb/gcc tidak terpasang")
def test_debug_c(client, auth, token, project):
    put(client, auth, project, "src/main.c",
        '#include <stdio.h>\nint main(void) {\n    int x = 41;\n    x++;\n    printf("hasil %d\\n", x);\n    return 0;\n}\n')
    run_session(client, token, project, "src/main.c", 4, ("x", "41"), "hasil 42", step_var=("x", "42"))


@pytest.mark.skipif(not ST.get("c"), reason="gdb/gcc tidak terpasang")
def test_debug_c_compile_error_reported(client, auth, token, project):
    put(client, auth, project, "bad.c", "int main( { return 0 }\n")
    with client.websocket_connect(f"/ws/debug?project_id={project}&path=bad.c&token={token}") as ws:
        assert ws.receive_json()["type"] == "ready"
        ws.send_json({"cmd": "start"})
        msgs = []
        for _ in range(50):
            m = ws.receive_json()
            msgs.append(m)
            if m["type"] in ("error", "end"):
                break
        err = next(m for m in msgs if m["type"] == "error")
        assert err["code"] == "debug_build_failed"
        assert any(m["type"] == "output" and "error" in m["text"] for m in msgs)


def test_debug_rejects_unsupported_and_traversal(client, auth, token, project):
    put(client, auth, project, "notes.txt", "x")
    with client.websocket_connect(f"/ws/debug?project_id={project}&path=notes.txt&token={token}") as ws:
        m = ws.receive_json()
        assert m["type"] == "error" and m["code"] == "debug_unsupported"
    with client.websocket_connect(f"/ws/debug?project_id={project}&path=../../etc/passwd&token={token}") as ws:
        assert ws.receive_json()["type"] == "error"
    with client.websocket_connect(f"/ws/debug?project_id={project}&path=notes.txt&token=salah") as ws:
        assert ws.receive_json()["type"] == "error"
