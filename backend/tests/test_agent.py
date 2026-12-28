"""AI Coding Agent: task persisten, tool + izin, persetujuan, uji, laporan, pembatalan, pemulihan."""
import json
import time

import httpx
import pytest

from backend.services import ai_providers
from backend.services.agent_service import AgentService, extract_call
from backend.services.agent_tools import TOOLS, ToolError

SCRIPT: list[str] = []
SEEN: list[dict] = []
DELAY = {"s": 0.0}
CTX_FAIL = {"n": 0}
RATE_429 = {"n": 0}  # jumlah permintaan berikutnya yang dijawab 429 (batas per menit penyedia online)
TPM_413 = {"n": 0, "limit": 6000}  # permintaan berikutnya ditolak 413 "Request too large" (batas token/menit Groq)
DROP = {"n": 0}  # permintaan berikutnya gagal tersambung (koneksi putus sesaat)
PROPS = {"body": None, "n": 0}  # jawaban GET /props (None = 404, server bukan llama.cpp)
SLOW_FROM = {"n": None, "s": 30.0}  # permintaan chat ke-n dst. dibuat lambat (model "berpikir" lama)  # jumlah permintaan berikutnya yang ditolak "konteks terlampaui" (seperti llama-server)


async def _handler(request: httpx.Request) -> httpx.Response:
    import asyncio

    await asyncio.sleep(DELAY["s"])
    if request.url.path != "/v1/models" and SLOW_FROM["n"] is not None and len(SEEN) + 1 >= SLOW_FROM["n"]:
        await asyncio.sleep(SLOW_FROM["s"])
    if request.url.path == "/v1/models":
        return httpx.Response(200, json={"data": [{"id": "coder"}]})
    if request.url.path == "/props":
        PROPS["n"] += 1
        if PROPS["body"] is None:
            return httpx.Response(404, json={"error": "not found"})
        return httpx.Response(200, json=PROPS["body"])
    if request.url.host == "habis.agent":  # penyedia online gratis: kuota harian habis
        return httpx.Response(429, json={"error": {"message": "Rate limit reached on tokens per day (TPD). "
                                                              "Please try again in 9m30s."}})
    if DROP["n"] > 0:
        DROP["n"] -= 1
        raise httpx.ConnectError("koneksi putus (uji)", request=request)
    if TPM_413["n"] > 0:
        TPM_413["n"] -= 1
        SEEN.append({"rejected": True, **json.loads(request.content)})
        return httpx.Response(413, json={"error": {"message": (
            "Request too large for model `coder` in organization `org_x` service tier `on_demand` on tokens per "
            f"minute (TPM): Limit {TPM_413['limit']}, Requested 9000, please reduce your message size and try again."),
            "type": "tokens", "code": "rate_limit_exceeded"}})
    if RATE_429["n"] > 0:
        RATE_429["n"] -= 1
        return httpx.Response(429, json={"error": {"message": "Rate limit reached ... Please try again in 0.01s."}})
    if CTX_FAIL["n"] > 0:
        CTX_FAIL["n"] -= 1
        SEEN.append({"rejected": True, **json.loads(request.content)})
        return httpx.Response(400, json={"error": {"code": 400, "type": "exceed_context_size_error", "message":
                              "request (8226 tokens) exceeds the available context size (8192 tokens), try increasing it"}})
    SEEN.append(json.loads(request.content))
    text = SCRIPT.pop(0) if SCRIPT else '```json\n{"tool": "finish", "args": {"summary": "skrip habis"}}\n```'
    body = f"data: {json.dumps({'choices': [{'delta': {'content': text}}]})}\n\ndata: [DONE]\n\n"
    return httpx.Response(200, headers={"content-type": "text/event-stream"}, content=body.encode())


@pytest.fixture(autouse=True)
def fake(monkeypatch):
    monkeypatch.setattr(ai_providers, "http_client",
                        lambda timeout=30.0: httpx.AsyncClient(transport=httpx.MockTransport(_handler), timeout=timeout))
    SCRIPT.clear()
    SEEN.clear()
    DELAY["s"] = 0.0
    CTX_FAIL["n"] = 0
    RATE_429["n"] = 0
    TPM_413["n"] = 0
    TPM_413["limit"] = 6000
    DROP["n"] = 0
    SLOW_FROM["n"] = None
    AgentService._ctx_tokens.clear()
    AgentService._server_info.clear()
    PROPS["body"], PROPS["n"] = None, 0
    # Skrip tes lama tidak menyertakan putaran tinjau-diff; tes khusus menyalakannya lagi.
    from backend.services import agent_service
    monkeypatch.setattr(agent_service, "MAX_DIFF_REVIEWS", 0)


@pytest.fixture()
def model(client, auth):
    r = client.post("/api/v1/ai/connections", json={"name": "agent", "kind": "openai", "location": "local",
                                                    "base_url": "http://agent.test"}, headers=auth)
    cid = r.json()["id"]
    client.post("/api/v1/ai/apply", json={"connection_id": cid, "model": "coder"}, headers=auth)
    end = time.time() + 10
    while client.get("/api/v1/ai/status", headers=auth).json()["status"] != "ready":
        assert time.time() < end
        time.sleep(0.1)
    yield cid
    client.post("/api/v1/ai/unload", headers=auth)
    client.delete(f"/api/v1/ai/connections/{cid}", headers=auth)


def J(tool, **args):
    return "```json\n" + json.dumps({"thought": f"pakai {tool}", "tool": tool, "args": args}) + "\n```"


def wait_status(client, auth, tid, statuses, timeout=60):
    end = time.time() + timeout
    while time.time() < end:
        t = client.get(f"/api/v1/agent/tasks/{tid}", headers=auth).json()
        if t["status"] in statuses:
            return t
        time.sleep(0.1)
    raise AssertionError(f"status {t['status']} bukan {statuses}")


# ---------------- unit ----------------
def test_extract_call_variants():
    obj, code = extract_call('Oke.\n```json\n{"tool": "write_file", "args": {"path": "a.py"}}\n```\n```python\nprint(1)\n```')
    assert obj["tool"] == "write_file" and code == "print(1)\n"
    obj, code = extract_call('saya pikir {"thought": "x", "tool": "list_dir", "args": {}} begitu')
    assert obj["tool"] == "list_dir" and code is None
    with pytest.raises(ValueError):
        extract_call("tidak ada json di sini")


def test_extract_call_recovers_python_style_content():
    """Balasan asli Qwen3.5-4B dari log task gagal: isi app.py ditulis di args.content dengan gaya Python
    (''' dan reason="..."). Dulu isi file dibuang diam-diam → model mengulang 9x sampai langkah habis."""
    import ast
    from pathlib import Path

    raw = (Path(__file__).parent / "data" / "agent_broken_write_file.txt").read_text()
    obj, _ = extract_call(raw)
    content = obj["args"]["content"]
    assert obj["tool"] == "write_file" and obj["args"]["path"] == "app.py"
    assert content.startswith("from flask import Flask") and content.endswith("app.run(debug=True)\n")
    assert "render_template_string('''" in content  # ''' milik kode Python tetap utuh
    ast.parse(content)
    assert obj["args"]["reason"].startswith("Membuat backend Flask")


def test_compact_respects_budget_and_keeps_latest():
    big_code = "x = 1\n" * 2000
    msgs = [{"role": "system", "content": "S" * 3000}, {"role": "user", "content": "TUGAS"}]
    for i in range(8):
        msgs.append({"role": "assistant", "content": f"langkah {i} " + big_code})
        msgs.append({"role": "user", "content": f"[hasil tool read_file]\n{i} " + big_code})
    out = AgentService._compact(msgs, budget=12_000)
    assert sum(len(m["content"]) for m in out) <= 12_000
    assert out[0] == msgs[0] and out[1] == msgs[1]          # system prompt & tugas utuh
    assert out[-1]["content"].startswith("[hasil tool read_file]\n7")  # langkah terbaru tetap ada


def test_tool_validation():
    t = TOOLS["read_file"]
    assert t.validate({"path": "a.py", "start_line": "5"}) == {"path": "a.py", "start_line": 5}
    with pytest.raises(ToolError):
        t.validate({})
    with pytest.raises(ToolError):
        t.validate({"path": "a", "hack": 1})
    with pytest.raises(ToolError):
        t.validate({"path": 3})


def test_tools_permissions_listed(client, auth):
    tools = {t["name"]: t for t in client.get("/api/v1/agent/tools", headers=auth).json()["tools"]}
    assert tools["read_file"]["allowed"] and tools["write_file"]["allowed"]
    assert not tools["delete_file"]["allowed"]  # peran 'ai' tidak punya hak hapus


# ---------------- integrasi ----------------
def test_agent_full_flow_with_approval_and_tests(client, auth, project, model):
    w = lambda p, c: client.put("/api/v1/files/write", json={"project_id": project, "path": p, "content": c}, headers=auth)
    w("calc.py", "def add(a, b):\n    return a - b\n")
    w("test_calc.py", "import unittest\nfrom calc import add\n\n\nclass T(unittest.TestCase):\n"
                      "    def test_add(self):\n        self.assertEqual(add(2, 3), 5)\n")
    SCRIPT.extend([
        J("project_info"),
        J("update_plan", steps=[{"id": "1", "description": "perbaiki add", "files": ["calc.py"], "status": "in_progress",
                                 "verification": "run_tests"}]),
        J("read_file", path="calc.py"),
        J("edit_file", path="calc.py", reason="operator salah")
        + "\n```\n<<<<<<< SEARCH\n    return a - b\n=======\n    return a + b\n>>>>>>> REPLACE\n```",
        J("run_tests", id="unittest"),
        J("update_plan", steps=[{"id": "1", "description": "perbaiki add", "status": "done"}]),
        J("finish", summary="add diperbaiki", limitations="-"),
    ])
    r = client.post("/api/v1/agent/tasks", json={"project_id": project, "description": "Perbaiki fungsi add"},
                    headers=auth)
    assert r.status_code == 201, r.text
    tid = r.json()["id"]
    t = wait_status(client, auth, tid, {"WAITING_APPROVAL", "FAILED"})
    assert t["status"] == "WAITING_APPROVAL", t
    assert t["pending_proposals"] == 1 and t["plan"][0]["description"] == "perbaiki add"
    # file belum berubah sebelum disetujui
    assert "a - b" in client.get("/api/v1/files/read", params={"project_id": project, "path": "calc.py"},
                                 headers=auth).json()["content"]
    # tool dan rencana terlihat di log; konteks model berisi isi file nyata
    kinds = [e["kind"] for e in client.get(f"/api/v1/agent/tasks/{tid}/events", headers=auth).json()["events"]]
    assert "plan" in kinds and "tool_call" in kinds and "approval" in kinds
    assert any("return a - b" in m["content"] for m in SEEN[-1]["messages"])
    # resume ditolak selama masih ada proposal pending
    assert client.post(f"/api/v1/agent/tasks/{tid}/resume", headers=auth).status_code == 409

    props = client.get(f"/api/v1/agent/tasks/{tid}/proposals", headers=auth).json()["proposals"]
    assert props[0]["task_id"] == tid and props[0]["risk"] == "MEDIUM"
    r = client.post(f"/api/v1/ai/proposals/{props[0]['id']}/decide", json={"project_id": project, "approve": True},
                    headers=auth)
    assert r.status_code == 200, r.text
    # setelah disetujui task lanjut otomatis: tes dijalankan nyata lalu finish
    t = wait_status(client, auth, tid, {"COMPLETED", "FAILED"}, timeout=120)
    assert t["status"] == "COMPLETED", t
    rep = t["report"]
    assert rep["verified"]["files_changed"] == ["calc.py"]
    assert rep["verified"]["tests_passed"] == 1 and rep["verified"]["tests_failed"] == 0
    assert rep["ai_generated"]["summary"] == "add diperbaiki"
    assert t["progress"] == 1.0
    obs = [e for e in client.get(f"/api/v1/agent/tasks/{tid}/events", headers=auth).json()["events"]
           if e["kind"] == "observation" and e["data"]["tool"] == "run_tests"]
    assert "COMPLETED, exit code: 0" in obs[-1]["data"]["text"]
    assert any(x["id"] == tid for x in client.get("/api/v1/agent/tasks", params={"project_id": project},
                                                  headers=auth).json()["tasks"])
    assert client.delete(f"/api/v1/agent/tasks/{tid}", headers=auth).status_code == 200


def test_agent_auto_apply_and_tool_errors(client, auth, project, model):
    SCRIPT.extend([
        J("read_file", path="tidak_ada.py"),            # error dikembalikan ke model, task tetap jalan
        J("delete_file", path="main.py"),               # tidak diizinkan untuk agen
        J("write_file", path="notes.md") + "\n```markdown\n# Catatan\n```",
        J("write_file", path="deploy.sh", content="echo hai\n"),   # HIGH: tidak diterapkan otomatis
        J("finish", summary="ok"),
    ])
    tid = client.post("/api/v1/agent/tasks", json={"project_id": project, "description": "tulis catatan",
                                                   "auto_apply": True}, headers=auth).json()["id"]
    t = wait_status(client, auth, tid, {"COMPLETED", "FAILED"})
    assert t["status"] == "COMPLETED", t
    root = client.app.state.services.projects.project_dir(project)
    assert (root / "notes.md").read_text() == "# Catatan\n"
    assert not (root / "deploy.sh").exists() and (root / "main.py").exists()
    obs = [e["data"] for e in client.get(f"/api/v1/agent/tasks/{tid}/events", headers=auth).json()["events"]
           if e["kind"] == "observation"]
    assert not obs[0]["ok"] and "tidak ditemukan" in obs[0]["text"]
    assert not obs[1]["ok"] and "izin 'delete'" in obs[1]["text"]
    assert obs[2]["ok"] and "DITERAPKAN" in obs[2]["text"]
    assert "MENUNGGU" in obs[3]["text"]
    assert t["report"]["verified"]["files_pending"] == ["deploy.sh"]


def test_agent_bad_format_fails_and_cancel(client, auth, project, model):
    SCRIPT.extend(["bukan json", "masih bukan", "tetap bukan"])
    tid = client.post("/api/v1/agent/tasks", json={"project_id": project, "description": "x"}, headers=auth).json()["id"]
    t = wait_status(client, auth, tid, {"FAILED", "COMPLETED"})
    assert t["status"] == "FAILED" and "format" in t["error"]
    # retry dari checkpoint
    SCRIPT.extend([J("finish", summary="pulih")])
    r = client.post(f"/api/v1/agent/tasks/{tid}/resume", headers=auth)
    assert r.status_code == 200
    assert wait_status(client, auth, tid, {"COMPLETED", "FAILED"})["status"] == "COMPLETED"

    # batalkan task yang sedang berjalan (model lambat)
    DELAY["s"] = 0.3
    SCRIPT.extend([J("list_dir")] * 50)
    tid2 = client.post("/api/v1/agent/tasks", json={"project_id": project, "description": "lama",
                                                    "max_steps": 50}, headers=auth).json()["id"]
    r = client.post(f"/api/v1/agent/tasks/{tid2}/cancel", headers=auth)
    assert r.status_code == 200 and r.json()["status"] == "CANCELLED", r.json()["error"]
    assert r.json()["steps_used"] < 50
    SCRIPT.clear()


def test_agent_permissions_and_restart_recovery(client, auth, project):
    svc = client.app.state.services
    # pengguna viewer tidak boleh membuat task (izin execute) dan agen tak punya hak tulis untuknya
    from backend.core.exceptions import Forbidden

    viewer = {"id": 999, "username": "lihat", "perms": {"read"}}
    with pytest.raises(Forbidden):
        svc.agent.create({**viewer, "perms": set()}, project, "x")
    assert not [t for t in svc.agent.tools_for(viewer) if t["allowed"] and t["permission"] != "read"]
    # task yang 'berjalan' saat server mati -> PAUSED setelah restart, bukan hilang
    now = time.time()
    svc.db.execute("INSERT INTO agent_tasks(id, user_id, project_id, title, description, status, stage, created_at, "
                   "updated_at) VALUES('zombie', 1, ?, 't', 'd', 'EXECUTING', 'EXECUTING', ?, ?)", (project, now, now))
    fresh = AgentService(svc.settings, svc.db, lambda: svc)
    # sekadar membuat service (mis. mengimpor aplikasi dari skrip) tidak boleh menjeda task yang berjalan
    assert svc.db.one("SELECT status FROM agent_tasks WHERE id='zombie'")["status"] == "EXECUTING"
    fresh.recover()  # dipanggil lifespan saat server benar-benar mulai
    row = svc.db.one("SELECT status, current_op FROM agent_tasks WHERE id='zombie'")
    assert row["status"] == "PAUSED" and "checkpoint" in row["current_op"]
    svc.db.execute("DELETE FROM agent_tasks WHERE id='zombie'")


def test_agent_full_approval_mode_applies_high_risk(client, auth, project, model):
    """Mode izin 'penuh' + task tanpa auto_apply eksplisit: editan risiko TINGGI langsung diterapkan,
    task tidak berhenti di WAITING_APPROVAL."""
    assert client.put("/api/v1/ai/agent-models", json={"approval_mode": "penuh"}, headers=auth).status_code == 200
    try:
        SCRIPT.extend([
            J("write_file", path="deploy.sh", content="echo hai\n"),   # HIGH
            J("finish", summary="ok"),
        ])
        r = client.post("/api/v1/agent/tasks", json={"project_id": project, "description": "buat skrip"}, headers=auth)
        assert r.status_code == 201, r.text
        assert r.json()["auto_apply"] is True  # bawaan mengikuti mode izin
        t = wait_status(client, auth, r.json()["id"], {"COMPLETED", "FAILED", "WAITING_APPROVAL"})
        assert t["status"] == "COMPLETED", t
        root = client.app.state.services.projects.project_dir(project)
        assert (root / "deploy.sh").read_text() == "echo hai\n"
        assert t["report"]["verified"]["files_pending"] == []
    finally:
        client.put("/api/v1/ai/agent-models", json={"approval_mode": "manual"}, headers=auth)


def test_agent_manual_mode_default_waits(client, auth, project, model):
    r = client.post("/api/v1/agent/tasks", json={"project_id": project, "description": "x"}, headers=auth)
    assert r.status_code == 201 and r.json()["auto_apply"] is False
    wait_status(client, auth, r.json()["id"], {"COMPLETED", "FAILED"})


def test_agent_live_progress_visible_while_model_works(client, auth, project, model):
    """Selama model bekerja, GET task menyertakan 'live' (tahap, peran, model); hilang setelah selesai."""
    DELAY["s"] = 1.0
    SCRIPT.extend([J("finish", summary="ok")])
    tid = client.post("/api/v1/agent/tasks", json={"project_id": project, "description": "x"}, headers=auth).json()["id"]
    live = None
    end = time.time() + 10
    while time.time() < end and live is None:
        live = client.get(f"/api/v1/agent/tasks/{tid}", headers=auth).json().get("live")
        time.sleep(0.1)
    assert live and live["model"] == "coder" and live["role"] in ("planner", "executor")
    assert live["phase"] in ("loading", "prompt", "writing") and live["elapsed"] >= 0
    t = wait_status(client, auth, tid, {"COMPLETED", "FAILED"})
    assert t["status"] == "COMPLETED" and t["live"] is None


def test_agent_recovers_from_context_overflow(client, auth, project, model):
    """llama-server menolak (konteks 8192 terlampaui) → riwayat dipangkas & dicoba ulang, task tidak FAILED."""
    SCRIPT.extend([J("list_dir"), J("finish", summary="ok setelah dipangkas")])
    CTX_FAIL["n"] = 1
    tid = client.post("/api/v1/agent/tasks", json={"project_id": project, "description": "cek konteks"},
                      headers=auth).json()["id"]
    t = wait_status(client, auth, tid, {"COMPLETED", "FAILED"})
    assert t["status"] == "COMPLETED", t
    ev = client.get(f"/api/v1/agent/tasks/{tid}/events", headers=auth).json()["events"]
    trims = [e["data"] for e in ev if e["kind"] == "context_trim"]
    assert trims and trims[0]["n_ctx"] == 8192
    assert SEEN[0].get("rejected") and not SEEN[1].get("rejected")


def test_agent_warns_on_repeated_identical_error(client, auth, project, model):
    """Model mengulang panggilan yang sama-sama salah: hasil tool ke-2 memberi PERINGATAN."""
    SCRIPT.extend([J("update_plan"), J("update_plan"),
                   J("update_plan", steps=[{"id": "1", "description": "x", "status": "done"}]), J("finish", summary="ok")])
    tid = client.post("/api/v1/agent/tasks", json={"project_id": project, "description": "rencana"},
                      headers=auth).json()["id"]
    t = wait_status(client, auth, tid, {"COMPLETED", "FAILED"})
    assert t["status"] == "COMPLETED", t
    obs = [e["data"] for e in client.get(f"/api/v1/agent/tasks/{tid}/events", headers=auth).json()["events"]
           if e["kind"] == "observation"]
    assert not obs[0]["ok"] and "PERINGATAN" not in obs[0]["text"]
    assert not obs[1]["ok"] and "PERINGATAN" in obs[1]["text"]
    assert obs[2]["ok"]


def test_write_file_continuation_rejects_tool_call_as_content(client, auth, project, model):
    """Bila model menjawab permintaan isi dengan tool call lagi, JSON itu TIDAK dijadikan isi file."""
    SCRIPT.extend([J("write_file", path="b.css"), J("write_file", path="b.css"),
                   J("write_file", path="b.css") + "\n```css\nbody { margin: 0; }\n```", J("finish", summary="ok")])
    tid = client.post("/api/v1/agent/tasks", json={"project_id": project, "description": "css", "auto_apply": True},
                      headers=auth).json()["id"]
    t = wait_status(client, auth, tid, {"COMPLETED", "FAILED"})
    assert t["status"] == "COMPLETED", t
    root = client.app.state.services.projects.project_dir(project)
    assert (root / "b.css").read_text() == "body { margin: 0; }\n"
    obs = [e["data"] for e in client.get(f"/api/v1/agent/tasks/{tid}/events", headers=auth).json()["events"]
           if e["kind"] == "observation"]
    assert not obs[0]["ok"] and "Contoh persis" in obs[0]["text"]


def test_write_file_without_content_is_requested_without_using_a_step(client, auth, project, model):
    """Model mengirim JSON write_file tanpa isi → server langsung meminta isinya (tidak menghabiskan langkah)."""
    SCRIPT.extend([J("write_file", path="halo.py"), "```python\nprint('halo')\n```",
                   J("update_plan", steps=[{"id": "1", "description": "tulis halo", "status": "done"}]),
                   J("finish", summary="ok")])
    tid = client.post("/api/v1/agent/tasks", json={"project_id": project, "description": "halo", "auto_apply": True},
                      headers=auth).json()["id"]
    t = wait_status(client, auth, tid, {"COMPLETED", "FAILED"})
    assert t["status"] == "COMPLETED", t
    root = client.app.state.services.projects.project_dir(project)
    assert (root / "halo.py").read_text() == "print('halo')\n"
    ev = client.get(f"/api/v1/agent/tasks/{tid}/events", headers=auth).json()["events"]
    assert any(e["kind"] == "continuation" and e["data"]["ok"] for e in ev)
    assert not any(e["kind"] == "observation" and not e["data"]["ok"] for e in ev)
    # 4 balasan model, tetapi hanya write_file & finish yang dihitung (lanjutan isi & update_plan gratis)
    assert t["steps_used"] == 2, t["steps_used"]


def test_default_max_steps_from_settings(client, auth, project, model):
    """'Batas langkah per task' di Model AI → AI Agent menjadi bawaan task baru (dibatasi CS_AGENT_MAX_STEPS)."""
    url = "/api/v1/ai/agent-models"
    try:
        r = client.put(url, json={"max_steps": 45}, headers=auth)
        assert r.status_code == 200, r.text
        assert r.json()["max_steps"] == 45 and r.json()["max_steps_limit"] >= 45
        assert client.put(url, json={"max_steps": 9999}, headers=auth).status_code == 422
        assert client.put(url, json={"max_steps": 500}, headers=auth).json()["max_steps"] == \
            client.app.state.services.settings.agent_max_steps
        client.put(url, json={"max_steps": 45}, headers=auth)
        SCRIPT.extend([J("finish", summary="ok")])
        t = client.post("/api/v1/agent/tasks", json={"project_id": project, "description": "x"}, headers=auth).json()
        assert t["max_steps"] == 45
        wait_status(client, auth, t["id"], {"COMPLETED", "FAILED"})
        SCRIPT.extend([J("finish", summary="ok")])
        t2 = client.post("/api/v1/agent/tasks", json={"project_id": project, "description": "y", "max_steps": 12},
                         headers=auth).json()
        assert t2["max_steps"] == 12  # nilai eksplisit di permintaan tetap dihormati
        wait_status(client, auth, t2["id"], {"COMPLETED", "FAILED"})
    finally:
        client.put(url, json={"max_steps": 30}, headers=auth)


def test_pause_while_model_thinks_is_immediate_and_resume_is_safe(client, auth, project, model):
    """Jeda saat model masih berpikir langsung berhenti (tidak menunggu jawaban); lanjutkan mengulang langkah
    itu dari checkpoint tanpa merusak hasil yang sudah ada."""
    SCRIPT.extend([J("write_file", path="satu.txt") + "\n```\nsatu\n```"])
    SLOW_FROM["n"] = 2  # langkah ke-2: model "lambat" seperti di Pi
    tid = client.post("/api/v1/agent/tasks", json={"project_id": project, "description": "jeda", "auto_apply": True},
                      headers=auth).json()["id"]
    end = time.time() + 20
    while not (client.app.state.services.projects.project_dir(project) / "satu.txt").exists():
        assert time.time() < end
        time.sleep(0.1)
    time.sleep(0.5)
    t0 = time.time()
    r = client.post(f"/api/v1/agent/tasks/{tid}/pause", headers=auth)
    assert r.status_code == 200, r.text
    t = wait_status(client, auth, tid, {"PAUSED"}, timeout=10)
    assert time.time() - t0 < 10  # tidak menunggu 30 detik jawaban model
    assert t["steps_used"] == 1
    root = client.app.state.services.projects.project_dir(project)
    assert (root / "satu.txt").read_text() == "satu\n"  # hasil langkah sebelumnya utuh
    SLOW_FROM["n"] = None
    SCRIPT.clear()
    SCRIPT.extend([J("write_file", path="dua.txt") + "\n```\ndua\n```", J("finish", summary="ok")])
    assert client.post(f"/api/v1/agent/tasks/{tid}/resume", headers=auth).status_code == 200
    t = wait_status(client, auth, tid, {"COMPLETED", "FAILED"})
    assert t["status"] == "COMPLETED", t
    assert (root / "satu.txt").read_text() == "satu\n" and (root / "dua.txt").read_text() == "dua\n"
    assert t["steps_used"] == 3


def test_force_unload_all_pauses_running_agent_task(client, auth, project, model):
    """'Paksa lepas' menjeda task agent yang sedang memakai model (dari checkpoint), bukan melewatinya."""
    SCRIPT.extend([J("write_file", path="satu.txt") + "\n```\nsatu\n```"])
    SLOW_FROM["n"] = 2
    tid = client.post("/api/v1/agent/tasks", json={"project_id": project, "description": "paksa", "auto_apply": True},
                      headers=auth).json()["id"]
    try:
        end = time.time() + 20
        while not (client.app.state.services.projects.project_dir(project) / "satu.txt").exists():
            assert time.time() < end
            time.sleep(0.1)
        time.sleep(0.5)
        r = client.post("/api/v1/ai/unload-all?force=true", headers=auth)
        assert r.status_code == 200, r.text
        assert tid in r.json()["paused_tasks"]
        t = wait_status(client, auth, tid, {"PAUSED"}, timeout=10)
        assert t["steps_used"] == 1
    finally:
        SLOW_FROM["n"] = None
        SCRIPT.clear()
        client.post(f"/api/v1/agent/tasks/{tid}/cancel", headers=auth)


def test_resumed_task_uses_latest_system_prompt(client):
    from backend.services.agent_service import system_prompt

    svc = client.app.state.services.agent
    row = {"checkpoint": json.dumps({"messages": [{"role": "system", "content": "aturan lama"},
                                                   {"role": "user", "content": "TUGAS"}]})}
    msgs = svc._messages(row, {"read", "write", "execute", "build"})
    assert msgs[0]["content"] == system_prompt({"read", "write", "execute", "build"}) and msgs[1]["content"] == "TUGAS"


def test_auto_check_after_edit_and_finish_gate(client, auth, project, model):
    """Server memeriksa sendiri file kode yang diterapkan; finish ditolak selama masih ada error (kasus nyata:
    model menyatakan app.py 'sudah lengkap' padahal ada route ganda)."""
    dup = "def login():\n    return 1\n\n\ndef login():\n    return 2\n"
    good = "def login():\n    return 1\n"
    SCRIPT.extend([
        J("write_file", path="app.py") + f"\n```python\n{dup}```",
        J("finish", summary="sudah lengkap"),                      # ditolak gerbang
        J("write_file", path="app.py") + f"\n```python\n{good}```",
        J("finish", summary="diperbaiki"),
    ])
    tid = client.post("/api/v1/agent/tasks", json={"project_id": project, "description": "app", "auto_apply": True},
                      headers=auth).json()["id"]
    t = wait_status(client, auth, tid, {"COMPLETED", "FAILED"}, timeout=120)
    assert t["status"] == "COMPLETED", t
    obs = [e["data"] for e in client.get(f"/api/v1/agent/tasks/{tid}/events", headers=auth).json()["events"]
           if e["kind"] == "observation"]
    assert "Cek otomatis app.py: GAGAL" in obs[0]["text"] and "'login' didefinisikan ulang" in obs[0]["text"]
    assert not obs[1]["ok"] and "Belum bisa selesai" in obs[1]["text"]
    assert "Cek otomatis app.py: OK" in obs[2]["text"]
    assert obs[3]["ok"] and t["report"]["ai_generated"]["summary"] == "diperbaiki"
    assert any(r["kind"] == "build" for r in t["report"]["verified"]["runs"])


def test_ws_agent_stream_pushes_task_events_and_end(client, auth, token, project, model):
    """WebSocket /ws/agent/{id}: status, log, dan proposal didorong tanpa polling; ditutup saat task selesai."""
    SCRIPT[:] = [J("list_files", path="."), J("finish", summary="beres")]
    DELAY["s"] = 0.3
    r = client.post("/api/v1/agent/tasks", json={"project_id": project, "description": "lihat file lalu selesai"},
                    headers=auth)
    assert r.status_code == 201, r.text
    tid = r.json()["id"]
    kinds, statuses, ev_ids = [], [], []
    with client.websocket_connect(f"/ws/agent/{tid}?token={token}") as ws:
        for _ in range(500):
            m = ws.receive_json()
            kinds.append(m["type"])
            if m["type"] == "task":
                statuses.append(m["task"]["status"])
            if m["type"] == "events":
                ev_ids += [e["id"] for e in m["events"]]
            if m["type"] == "end":
                assert m["task"]["status"] == "COMPLETED", m
                break
    assert kinds[0] == "task" and "events" in kinds and "proposals" in kinds and kinds[-1] == "end", kinds
    assert ev_ids == sorted(set(ev_ids)), "event dikirim dobel/tidak urut"
    # task orang lain / token salah ditolak
    with client.websocket_connect(f"/ws/agent/{tid}?token=salah") as ws:
        assert ws.receive_json()["type"] == "error"


def test_agent_reviews_its_own_diff_before_finish(client, auth, project, model, monkeypatch):
    """Sebelum finish, agen diberi diff gabungan semua perubahannya (diterapkan & menunggu) dan harus memanggil
    finish lagi; diulang hanya bila ada perubahan baru, maks. MAX_DIFF_REVIEWS kali; tidak menghabiskan langkah."""
    from backend.services import agent_service
    monkeypatch.setattr(agent_service, "MAX_DIFF_REVIEWS", 2)
    SCRIPT.extend([
        J("write_file", path="hitung.py") + "\n```python\ndef tambah(a, b):\n    return a - b\n```",
        J("finish", summary="selesai cepat"),                        # ditahan: tinjau diff
        J("edit_file", path="hitung.py") + "\n```\n<<<<<<< SEARCH\n    return a - b\n=======\n    return a + b\n>>>>>>> REPLACE\n```",
        J("finish", summary="diperbaiki"),                           # ditahan lagi: ada perubahan baru
        J("finish", summary="diperbaiki setelah tinjau"),            # diterima
    ])
    tid = client.post("/api/v1/agent/tasks", json={"project_id": project, "description": "fungsi tambah",
                                                   "auto_apply": True}, headers=auth).json()["id"]
    t = wait_status(client, auth, tid, {"COMPLETED", "FAILED"}, timeout=60)
    assert t["status"] == "COMPLETED", t
    assert t["report"]["ai_generated"]["summary"] == "diperbaiki setelah tinjau"
    ev = client.get(f"/api/v1/agent/tasks/{tid}/events", headers=auth).json()["events"]
    assert [e["data"]["round"] for e in ev if e["kind"] == "diff_review"] == [1, 2]
    prompts = [m["messages"][-1]["content"] for m in SEEN if m.get("messages")]
    review = [p for p in prompts if p.startswith("[cek diff]")]
    assert len(review) == 2 and "hitung.py" in review[0] and "-    return a - b" in review[1], review


def test_live_activity_model_and_tool(client, auth, project, model, tmp_path):
    """Layar Live aplikasi: 'activity' menunjukkan teks model yang sedang ditulis (dengan file target),
    lalu tool yang sedang/terakhir dijalankan (args, kode, id job, isi file). Hilang setelah task selesai."""
    SLOW_FROM["n"], SLOW_FROM["s"] = 2, 2.0  # jawaban ke-2 lambat → sempat terlihat saat model menulis
    SCRIPT.extend([J("write_file", path="hello.py") + "\n```python\nprint('hai')\n```",
                   J("finish", summary="ok")])
    tid = client.post("/api/v1/agent/tasks", json={"project_id": project, "description": "tulis hello",
                                                   "auto_apply": True}, headers=auth).json()["id"]
    proot = client.app.state.services.projects.project_dir(project)
    act = None
    end = time.time() + 15
    while time.time() < end:
        act = client.get(f"/api/v1/agent/tasks/{tid}", headers=auth).json().get("activity")
        if act and act["kind"] == "model" and (proot / "hello.py").exists():  # langkah ke-2: model sedang menjawab
            break
        time.sleep(0.05)
    assert act and act["kind"] == "model" and act["model"] == "coder" and act["phase"] in ("loading", "prompt", "writing")
    assert "text" in act and "target_path" in act
    t = wait_status(client, auth, tid, {"COMPLETED", "FAILED"})
    assert t["status"] == "COMPLETED" and t["activity"] is None
    # daftar task (tanpa detail) tidak membawa teks penuh model
    lst = client.get("/api/v1/agent/tasks", params={"project_id": project}, headers=auth).json()["tasks"]
    assert all("activity" not in x for x in lst)

    agent = client.app.state.services.agent
    root = tmp_path / "proj"
    root.mkdir()
    (root / "a.py").write_text("x = 1\n")
    (tmp_path / "rahasia.txt").write_text("jangan")
    assert agent._read_for_live(root, "a.py") == "x = 1\n"
    assert agent._read_for_live(root, "../rahasia.txt") is None      # tidak boleh keluar folder proyek
    assert agent._read_for_live(root, "tidak_ada.py") is None

    fake_task = {"_last_job": "job-123"}
    agent._activity["T1"] = {"id": 7, "kind": "tool", "tool": "run_tests", "args": {}, "done": False, "_task": fake_task}
    a = agent.activity("T1")
    assert a["kind"] == "tool" and a["process_id"] == "job-123" and "_task" not in a
    agent._live["T1"] = {"phase": "writing", "role": "executor", "model": "m", "started": time.time(), "text": "abc",
                         "_parts": ["```json\n{}\n```\n```python\n", "print(1)\n"], "_target_path": "b.py", "_act_id": 9}
    a = agent.activity("T1")
    assert a["kind"] == "model" and a["text"].endswith("print(1)\n") and a["target_path"] == "b.py"
    pub_live = agent.public(agent._row(tid))["live"]  # task selesai → None; pastikan _parts tidak bocor di tempat lain
    assert pub_live is None
    agent._live.pop("T1"); agent._activity.pop("T1")


def test_extract_call_accepts_unfenced_search_replace_and_unclosed_fence():
    """gpt-oss menulis SEARCH/REPLACE tanpa pagar ```; model kecil kadang lupa menutup pagar."""
    t = ('```json\n{"thought": "x", "tool": "edit_file", "args": {"path": "calc.py"}}\n```\n'
         "<<<<<<< SEARCH\ndef add(a, b):\n    return a - b\n=======\ndef add(a, b):\n    return a + b\n>>>>>>> REPLACE")
    call, code = extract_call(t)
    assert call["tool"] == "edit_file" and code.startswith("<<<<<<< SEARCH") and code.rstrip().endswith(">>>>>>> REPLACE")
    from backend.services.ai_edits import parse_edits
    blocks = [b for e in parse_edits(f"```edit file=calc.py\n{code}```") for b in e.blocks]
    assert blocks == [("def add(a, b):\n    return a - b\n", "def add(a, b):\n    return a + b\n")]
    call, code = extract_call('{"tool": "write_file", "args": {"path": "a.py"}}\n```python\nprint(1)\n')
    assert code == "print(1)\n"
    # tanpa kode sama sekali tetap None (agen lalu meminta lanjutan)
    assert extract_call('```json\n{"tool": "write_file", "args": {"path": "a.py"}}\n```')[1] is None


def test_parse_continuation():
    from backend.services.agent_service import parse_continuation
    assert parse_continuation("```python\nx = 1\n```") == "x = 1\n"
    assert parse_continuation("x = 1") == "x = 1\n"
    assert parse_continuation('```json\n{"tool": "write_file"}\n```') is None
    assert parse_continuation("   ") is None


def test_tool_json_taken_from_reasoning_when_answer_empty():
    """gpt-oss (Groq) kadang menaruh JSON tool di akhir isi pikiran dan jawabannya kosong."""
    from backend.services.agent_service import answer_or_reasoning
    r = 'We need to inspect project. Use project_info.{"thought":"lihat proyek", "tool":"project_info", "args":{}}'
    t = answer_or_reasoning("", r)
    assert extract_call(t)[0]["tool"] == "project_info"
    # jawaban normal tidak diubah
    ok = '```json\n{"tool": "list_dir", "args": {}}\n```'
    assert answer_or_reasoning(ok, r) == ok
    # reasoning tanpa JSON tool: jawaban tetap apa adanya
    assert answer_or_reasoning("", "hanya berpikir") == ""
    # JSON rusak di reasoning tidak dipakai
    assert answer_or_reasoning("", 'coba {"tool": "x", "args": {') == ""


def test_agent_waits_on_provider_rate_limit_and_continues(client, auth, project, model, monkeypatch):
    """Penyedia online menjawab 429: agen menunggu lalu melanjutkan (tidak gagal); status 'menunggu' tidak tertinggal."""
    from backend.services import ai_providers
    monkeypatch.setattr(ai_providers, "RATE_MIN_WAIT", 0.0)
    monkeypatch.setattr(ai_providers, "RATE_PAD", 0.0)
    RATE_429["n"] = 2
    SCRIPT.extend([J("list_dir"), J("finish", summary="ok")])
    tid = client.post("/api/v1/agent/tasks", json={"project_id": project, "description": "x"}, headers=auth).json()["id"]
    t = wait_status(client, auth, tid, {"COMPLETED", "FAILED"})
    assert t["status"] == "COMPLETED", t
    assert "Batas pemakaian" not in t["current_op"]


def test_agent_switches_online_model_when_quota_runs_out(client, auth, project):
    """Kuota model online habis di tengah task: langkah diulang dengan model cadangan dan task selesai."""
    from backend.main import app

    ids = []
    for name, host in (("Online habis", "habis.agent"), ("Online cadangan", "agent.test")):
        r = client.post("/api/v1/ai/connections", json={"name": name, "kind": "openai", "location": "online",
                                                        "base_url": f"http://{host}", "api_key": "k"}, headers=auth)
        ids.append(r.json()["id"])
    client.put("/api/v1/ai/fallback", json={"enabled": True, "chain": [{"connection_id": ids[1], "model": "coder"}]},
               headers=auth)
    client.post("/api/v1/ai/apply", json={"connection_id": ids[0], "model": "coder", "wait": True}, headers=auth)
    try:
        SCRIPT.extend([J("list_dir"), J("finish", summary="selesai dengan cadangan")])
        tid = client.post("/api/v1/agent/tasks", json={"project_id": project, "description": "x"}, headers=auth).json()["id"]
        t = wait_status(client, auth, tid, {"COMPLETED", "FAILED"}, timeout=30)
        assert t["status"] == "COMPLETED", t
        ev = client.get(f"/api/v1/agent/tasks/{tid}/events", headers=auth).json()["events"]
        sw = [e["data"] for e in ev if e["kind"] == "model_switch"]
        assert len(sw) == 1 and sw[0]["to_model"] == "coder"  # langkah ke-2 langsung ke cadangan, tanpa 429 lagi
        assert len(SEEN) == 2
    finally:
        client.put("/api/v1/ai/fallback", json={"enabled": False, "chain": []}, headers=auth)
        app.state.services.ai.fallback.clear()
        client.post("/api/v1/ai/unload", headers=auth)
        for cid in ids:
            client.delete(f"/api/v1/ai/connections/{cid}", headers=auth)


def test_provider_errors_classified():
    """413 batas token/menit dikenali beserta limitnya; koneksi putus & 5xx = gangguan sesaat."""
    from backend.core.exceptions import AppError
    from backend.services.ai_fallback import is_quota_error

    req = httpx.Request("POST", "http://x/v1/chat/completions")
    e = ai_providers._err(httpx.Response(413, request=req), json.dumps({"error": {"message":
        "Request too large for model `m` on tokens per minute (TPM): Limit 6000, Requested 7340, please reduce"}}))
    assert isinstance(e, ai_providers.RequestTooLarge) and e.limit_tokens == 6000 and e.too_large
    assert is_quota_error(e) and not ai_providers.is_transient(e)
    assert ai_providers.is_transient(AppError("Koneksi ke penyedia AI terputus: x", code="ai_unreachable"))
    assert ai_providers.is_transient(AppError("Penyedia AI menjawab 503: overloaded", code="ai_error"))
    assert not ai_providers.is_transient(AppError("Penyedia AI menjawab 400: bad", code="ai_error"))
    assert not ai_providers.is_transient(ai_providers.RateLimited("Penyedia AI menjawab 429: x", 1))


def test_agent_trims_to_provider_tpm_limit(client, auth, project, model):
    """Groq 413 'Request too large' (TPM 6000): riwayat & max_tokens dipangkas agar muat, task tetap selesai."""
    SCRIPT.extend([J("list_dir"), J("finish", summary="ok setelah dipangkas ke batas TPM")])
    TPM_413["n"] = 1
    tid = client.post("/api/v1/agent/tasks", json={"project_id": project, "description": "cek batas tpm"},
                      headers=auth).json()["id"]
    t = wait_status(client, auth, tid, {"COMPLETED", "FAILED"})
    assert t["status"] == "COMPLETED", t
    ev = client.get(f"/api/v1/agent/tasks/{tid}/events", headers=auth).json()["events"]
    trims = [e["data"] for e in ev if e["kind"] == "context_trim"]
    assert trims and trims[0]["n_ctx"] == int(6000 * 0.85)
    assert SEEN[0].get("rejected") and not SEEN[1].get("rejected")
    assert SEEN[1]["max_tokens"] <= int(6000 * 0.85) // 3


def test_agent_tpm_limit_too_small_fails_clearly(client, auth, project, model):
    """Batas TPM terlalu kecil untuk agent dan tidak ada cadangan: task gagal dengan pesan 413 yang jelas."""
    TPM_413["n"], TPM_413["limit"] = 1, 1000
    tid = client.post("/api/v1/agent/tasks", json={"project_id": project, "description": "x"}, headers=auth).json()["id"]
    t = wait_status(client, auth, tid, {"COMPLETED", "FAILED", "PAUSED"})
    assert t["status"] == "FAILED" and "413" in t["error"], t


def test_agent_retries_transient_connection_drop(client, auth, project, model, monkeypatch):
    """Koneksi ke model putus sesaat: langkah dicoba ulang dan task selesai (dulu langsung FAILED)."""
    from backend.services import agent_service
    monkeypatch.setattr(agent_service, "TRANSIENT_WAITS", (0.05, 0.05))
    DROP["n"] = 2
    SCRIPT.extend([J("list_dir"), J("finish", summary="ok setelah koneksi pulih")])
    tid = client.post("/api/v1/agent/tasks", json={"project_id": project, "description": "x"}, headers=auth).json()["id"]
    t = wait_status(client, auth, tid, {"COMPLETED", "FAILED", "PAUSED"})
    assert t["status"] == "COMPLETED", t


def test_agent_pauses_when_connection_stays_down(client, auth, project, model, monkeypatch):
    """Koneksi tetap putus setelah semua coba ulang: task DIJEDA (bisa dilanjutkan), bukan gagal."""
    from backend.services import agent_service
    monkeypatch.setattr(agent_service, "TRANSIENT_WAITS", (0.05,))
    DROP["n"] = 2
    tid = client.post("/api/v1/agent/tasks", json={"project_id": project, "description": "x"}, headers=auth).json()["id"]
    t = wait_status(client, auth, tid, {"COMPLETED", "FAILED", "PAUSED"})
    assert t["status"] == "PAUSED" and "Lanjutkan" in t["current_op"], t
    SCRIPT.extend([J("finish", summary="dilanjutkan")])
    assert client.post(f"/api/v1/agent/tasks/{tid}/resume", headers=auth).status_code == 200
    t = wait_status(client, auth, tid, {"COMPLETED", "FAILED"})
    assert t["status"] == "COMPLETED", t


def test_loop_max_steps_reached_is_incomplete(client, auth, project, model):
    SCRIPT.extend([J("list_dir")] * 5)
    tid = client.post("/api/v1/agent/tasks", json={"project_id": project, "description": "x", "max_steps": 3},
                      headers=auth).json()["id"]
    t = wait_status(client, auth, tid, {"COMPLETED", "FAILED"})
    assert t["status"] == "FAILED" and t["steps_used"] == 3, t
    assert t["error"] == "Batas 3 langkah tercapai sebelum agen memanggil finish"
    assert t["report"]["incomplete"] == t["error"]
    assert len(SEEN) == 3


def test_loop_pause_between_steps_and_resume(client, auth, project, model, monkeypatch):
    """Jeda yang diminta saat tool berjalan berlaku di awal putaran berikutnya (checkpoint tersimpan)."""
    from backend.services import agent_tools

    svc = client.app.state.services
    orig = agent_tools.call

    async def call(ctx, name, args):
        out = await orig(ctx, name, args)
        svc.agent._pause.add(ctx.task["id"])
        return out

    monkeypatch.setattr(agent_tools, "call", call)
    SCRIPT.extend([J("list_dir")])
    tid = client.post("/api/v1/agent/tasks", json={"project_id": project, "description": "jeda"},
                      headers=auth).json()["id"]
    t = wait_status(client, auth, tid, {"PAUSED", "COMPLETED", "FAILED"})
    assert t["status"] == "PAUSED" and t["steps_used"] == 1 and t["current_op"] == "Dijeda pengguna", t
    monkeypatch.setattr(agent_tools, "call", orig)
    SCRIPT.extend([J("finish", summary="ok")])
    assert client.post(f"/api/v1/agent/tasks/{tid}/resume", headers=auth).status_code == 200
    t = wait_status(client, auth, tid, {"COMPLETED", "FAILED"})
    assert t["status"] == "COMPLETED" and t["steps_used"] == 2, t



# ---------------- konteks asli untuk layar "Membaca konteks" ----------------
def test_context_snapshot_equals_sent_messages_and_access(client, auth, project, model):
    SCRIPT.extend([J("project_info"), J("finish", summary="ok", limitations="-")])
    tid = client.post("/api/v1/agent/tasks", json={"project_id": project, "description": "Lihat konteks"},
                      headers=auth).json()["id"]
    t = wait_status(client, auth, tid, {"COMPLETED", "FAILED"})
    assert t["status"] == "COMPLETED", t
    ctx = client.get(f"/api/v1/agent/tasks/{tid}/context", headers=auth).json()
    sent = [m for m in ctx["messages"] if not m["dropped"]]
    assert [(m["role"], m["content"]) for m in sent] == [(m["role"], m["content"]) for m in SEEN[-1]["messages"]]
    assert [m["index"] for m in sent] == list(range(len(sent)))
    labels = [m["label"] for m in sent]
    assert labels[0].startswith("System") and labels[1] == "Tugas"
    assert "Hasil tool · project_info" in labels and "Jawaban model" in labels
    assert "Lihat konteks" in sent[1]["content"]
    meta = ctx["meta"]
    assert meta["model"] == "coder" and meta["role"] in ("planner", "executor", "reviewer")
    assert meta["max_tokens"] and meta["temperature"] is not None and meta["step"] >= 1
    assert meta["approx_total_tokens"] == sum(m["approx_tokens"] for m in sent) and not meta["truncated"]
    assert t["context_rev"] == meta["rev"]
    # isi konteks TIDAK ikut di status task (hanya penanda revisi)
    assert "messages" not in json.dumps(t.get("live") or {})
    # pengguna lain tidak boleh melihat konteks task orang lain
    client.post("/api/v1/auth/users", json={"username": "ctx_dev", "password": "ctx-dev-pass1", "role": "developer"},
                headers=auth)
    tok = client.post("/api/v1/auth/login", json={"username": "ctx_dev", "password": "ctx-dev-pass1"}).json()
    h = {"Authorization": f"Bearer {tok['access_token']}"}
    assert client.get(f"/api/v1/agent/tasks/{tid}/context", headers=h).status_code == 404
    assert client.get("/api/v1/agent/tasks/tidakada/context", headers=auth).status_code == 404


def test_context_snapshot_marks_compacted_messages(client, auth, project, model, monkeypatch):
    """Riwayat melebihi anggaran: pesan yang dipangkas/dibuang _compact ditandai, yang terkirim tetap sama persis."""
    from backend.services import agent_service
    monkeypatch.setattr(agent_service, "CONTEXT_BUDGET", 9000)
    monkeypatch.setattr(AgentService, "_n_ctx", lambda self, model: None)  # ukuran konteks model tidak diketahui
    client.put("/api/v1/files/write", json={"project_id": project, "path": "besar.py",
                                            "content": "".join(f"x{i} = {i}\n" for i in range(600))}, headers=auth)
    SCRIPT.extend([J("read_file", path="besar.py"), J("read_file", path="besar.py"), J("read_file", path="besar.py"),
                   J("finish", summary="ok", limitations="-")])
    tid = client.post("/api/v1/agent/tasks", json={"project_id": project, "description": "baca besar"},
                      headers=auth).json()["id"]
    st = wait_status(client, auth, tid, {"COMPLETED", "FAILED"})
    assert st["status"] == "COMPLETED", st["error"]
    ctx = client.get(f"/api/v1/agent/tasks/{tid}/context", headers=auth).json()
    sent = [m for m in ctx["messages"] if not m["dropped"]]
    assert [m["content"] for m in sent] == [m["content"] for m in SEEN[-1]["messages"]]
    marked = [m for m in ctx["messages"] if m["compacted"]]
    meta = ctx["meta"]
    assert marked and meta["dropped"] + meta["compacted"] + meta["compacted_earlier"] == len(marked)
    for m in marked:
        assert m["dropped"] or m.get("compacted_earlier") or m["original_chars"] > m["chars"]
    assert meta["history_messages"] == meta["messages"] + meta["dropped"]
    # pemangkasan dibekukan di riwayat task (histeresis) dan dicatat sebagai event context_compact
    assert meta["compaction"]["count"] >= 1
    evs = [e for e in client.get(f"/api/v1/agent/tasks/{tid}/events", headers=auth).json()["events"]
           if e["kind"] == "context_compact"]
    assert evs and evs[0]["data"]["chars_after"] < evs[0]["data"]["chars_before"]


# ---------------- mode analisis (baca saja: laporan temuan) ----------------
def test_analysis_mode_reports_findings_and_is_read_only(client, auth, project, model):
    w = lambda p, c: client.put("/api/v1/files/write", json={"project_id": project, "path": p, "content": c},
                                headers=auth)
    w("app.py", "def add(a, b):\n    return a - b\n")
    SCRIPT.extend([
        J("project_info"),
        J("read_file", path="app.py"),
        J("finish_analysis", architecture="Satu modul app.py berisi fungsi add.",
          findings=[
              {"kind": "bug", "file": "app.py", "line": 2, "severity": "high",
               "description": "add mengurangi, bukan menjumlah", "suggestion": "ganti - jadi +"},
              {"kind": "pengembangan", "file": "app.py",
               "description": "tambah type hints", "suggestion": "def add(a: int, b: int) -> int", "effort": "kecil"},
          ], summary="1 bug, 1 pengembangan"),
    ])
    tid = client.post("/api/v1/agent/tasks",
                      json={"project_id": project, "description": "Analisis app.py", "mode": "analisis"},
                      headers=auth).json()["id"]
    t = wait_status(client, auth, tid, {"COMPLETED", "FAILED"}, timeout=60)
    assert t["status"] == "COMPLETED", t
    assert t["mode"] == "analisis"
    an = t["report"]["analysis"]
    assert an["architecture"].startswith("Satu modul")
    assert len(an["findings"]) == 2
    bug = next(f for f in an["findings"] if f["kind"] == "bug")
    assert bug["file"] == "app.py" and bug["line"] == 2 and bug["severity"] == "HIGH"
    assert any(f["kind"] == "pengembangan" and f["effort"] == "kecil" for f in an["findings"])
    # baca saja: tidak ada proposal perubahan file & file tak berubah
    assert t["report"]["verified"]["files_changed"] == []
    assert client.get(f"/api/v1/agent/tasks/{tid}/proposals", headers=auth).json()["proposals"] == []
    assert "a - b" in client.get("/api/v1/files/read", params={"project_id": project, "path": "app.py"},
                                 headers=auth).json()["content"]
    # system prompt mode analisis dikirim ke model (baca saja); write_file tidak ditawarkan, finish_analysis ya
    sys = SEEN[0]["messages"][0]["content"]
    assert "BACA SAJA" in sys and "write_file" not in sys and "finish_analysis" in sys


def test_analysis_mode_rejects_write_tools(client, auth, project, model):
    w = lambda p, c: client.put("/api/v1/files/write", json={"project_id": project, "path": p, "content": c},
                                headers=auth)
    w("app.py", "x = 1\n")
    SCRIPT.extend([
        J("write_file", path="app.py", content="x = 2\n"),  # harus ditolak: tidak tersedia di mode analisis
        J("finish_analysis", architecture="app.py sepele", findings=[]),
    ])
    tid = client.post("/api/v1/agent/tasks",
                      json={"project_id": project, "description": "coba ubah", "mode": "analisis"},
                      headers=auth).json()["id"]
    t = wait_status(client, auth, tid, {"COMPLETED", "FAILED"}, timeout=60)
    assert t["status"] == "COMPLETED", t
    obs = [e for e in client.get(f"/api/v1/agent/tasks/{tid}/events", headers=auth).json()["events"]
           if e["kind"] == "observation" and e["data"]["tool"] == "write_file"]
    assert obs and obs[0]["data"]["ok"] is False
    # perubahan tidak pernah terjadi: tanpa proposal & file utuh
    assert client.get(f"/api/v1/agent/tasks/{tid}/proposals", headers=auth).json()["proposals"] == []
    assert client.get("/api/v1/files/read", params={"project_id": project, "path": "app.py"},
                      headers=auth).json()["content"] == "x = 1\n"


def test_analysis_mode_forces_no_auto_apply(client, auth, project, model):
    # Mode analisis baca saja: auto_apply dipaksa mati walau diminta True.
    tid = client.post("/api/v1/agent/tasks",
                      json={"project_id": project, "description": "x", "mode": "analisis", "auto_apply": True},
                      headers=auth).json()["id"]
    assert client.get(f"/api/v1/agent/tasks/{tid}", headers=auth).json()["auto_apply"] is False


def test_analysis_mode_rejects_bad_mode(client, auth, project, model):
    r = client.post("/api/v1/agent/tasks",
                    json={"project_id": project, "description": "x", "mode": "ngawur"}, headers=auth)
    assert r.status_code >= 400


def test_analysis_finding_normalizer_unit():
    from backend.services.agent_tools import _norm_finding, available
    f = _norm_finding({"jenis": "dev", "berkas": "a.py", "baris": "10", "deskripsi": "x", "usulan": "y",
                       "usaha": "sedang"}, 1)
    assert f["kind"] == "pengembangan" and f["file"] == "a.py" and f["line"] == 10 and f["effort"] == "sedang"
    b = _norm_finding({"file": "b.py", "description": "bug", "severity": "low"}, 2)
    assert b["kind"] == "bug" and b["severity"] == "LOW" and b["line"] is None
    with pytest.raises(ToolError):
        _norm_finding({"file": "c.py"}, 3)  # tanpa description
    # mode analisis hanya menawarkan tool baca + finish_analysis (tanpa write/edit/run/finish biasa)
    names = {t.name for t in available({"read"}, "analisis")}
    assert "finish_analysis" in names and "read_file" in names and "project_info" in names
    assert not (names & {"write_file", "edit_file", "delete_file", "run_file", "run_tests", "build_file", "finish"})
    # mode kode: sebaliknya (finish biasa ada, finish_analysis tidak)
    kode = {t.name for t in available({"read", "write", "execute", "build"}, "kode")}
    assert "finish" in kode and "finish_analysis" not in kode and "write_file" in kode
