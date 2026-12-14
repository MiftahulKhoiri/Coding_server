"""Regresi dari uji end-to-end 14 Des 2026 (bug 4, 5, 6, 7, 8)."""
import time

from backend.tests.conftest import wait_job


def _write(client, auth, project, path, content="x"):
    return client.put("/api/v1/files/write", json={"project_id": project, "path": path, "content": content},
                      headers=auth)


def test_long_file_names(client, auth, project):
    # Bug 4: nama 241–255 karakter dulu 500 karena nama file sementara melewati 255 byte.
    for n in (200, 241, 250, 255):
        name = "a" * (n - 3) + ".py"
        r = _write(client, auth, project, name)
        assert r.status_code == 200, (n, r.text)
    r = _write(client, auth, project, "b" * 256)
    assert r.status_code == 400 and r.json()["error"]["code"] == "name_too_long", r.text
    r = _write(client, auth, project, "folder/" + "é" * 128)  # 256 byte UTF-8
    assert r.status_code == 400, r.text


def test_unhandled_error_is_json_500(client):
    # Bug 5: error tak tertangani harus jadi JSON 500 tanpa me-raise ulang (yang memutus keep-alive).
    def boom():
        raise RuntimeError("uji")

    client.app.router.add_api_route("/__uji_boom", boom, methods=["GET"])
    try:
        r = client.get("/__uji_boom")
        assert r.status_code == 500 and r.json()["error"]["code"] == "internal_error"
        assert client.get("/api/v1/system/health").status_code == 200
    finally:
        client.app.router.routes[:] = [rt for rt in client.app.router.routes if getattr(rt, "path", "") != "/__uji_boom"]


def test_blank_project_name_is_validation_error(client, auth):
    # Bug 7: nama hanya spasi dulu 409 conflict.
    for name in ("   ", "\t", ""):
        r = client.post("/api/v1/projects", json={"name": name, "language": "python"}, headers=auth)
        assert r.status_code in (400, 422), (repr(name), r.status_code, r.text)


def test_run_error_hides_server_paths(client, auth, project):
    # Bug 8: pesan error run tidak menampilkan path server lengkap.
    _write(client, auth, project, "salah.py", "x = (\n")
    r = client.post("/api/v1/execution/run", json={"project_id": project, "path": "salah.py"}, headers=auth)
    assert r.status_code in (200, 201, 202), r.text
    job = wait_job(client, auth, r.json()["process_id"])
    root = str(client.app.state.services.projects.project_dir(project).resolve())
    text = repr(job)
    assert root not in text, text[:2000]
    assert str(client.app.state.services.settings.workspace_dir) not in text, text[:2000]


def test_delete_project_cleans_history_and_rows(client, auth):
    # Bug 6: hapus proyek meninggalkan folder history & baris yatim.
    s = client.app.state.services
    pid = client.post("/api/v1/projects", json={"name": "hapus", "language": "python"}, headers=auth).json()["id"]
    _write(client, auth, pid, "a.py", "print(1)\n")
    _write(client, auth, pid, "a.py", "print(2)\n")  # snapshot history
    r = client.post("/api/v1/execution/run", json={"project_id": pid, "path": "a.py"}, headers=auth)
    wait_job(client, auth, r.json()["process_id"])
    assert (s.settings.history_dir / pid).is_dir()
    assert s.db.one("SELECT COUNT(*) AS n FROM file_history WHERE project_id=?", (pid,))["n"] > 0
    assert client.delete(f"/api/v1/projects/{pid}", headers=auth).status_code == 200
    time.sleep(0.2)
    assert not (s.settings.history_dir / pid).exists()
    for table in ("file_history", "executions", "ai_proposals"):
        assert s.db.one(f"SELECT COUNT(*) AS n FROM {table} WHERE project_id=?", (pid,))["n"] == 0, table


def test_cleanup_orphans_is_safe_and_idempotent(client, auth, project):
    s = client.app.state.services
    ghost = "hantu-abc123"
    (s.settings.history_dir / ghost).mkdir(parents=True, exist_ok=True)
    (s.settings.history_dir / ghost / "snap").write_text("x")
    s.db.execute("INSERT INTO executions(id, project_id, user_id, action, language, file, command, status, created_at) "
                 "VALUES('hantu-job', ?, 1, 'run', 'python', 'a.py', '[]', 'COMPLETED', 0)", (ghost,))
    _write(client, auth, project, "tetap.py", "1")
    _write(client, auth, project, "tetap.py", "2")
    before = s.db.one("SELECT COUNT(*) AS n FROM file_history WHERE project_id=?", (project,))["n"]
    gone = s.projects.cleanup_orphans()
    assert ghost in gone and project not in gone
    assert not (s.settings.history_dir / ghost).exists()
    assert s.db.one("SELECT COUNT(*) AS n FROM executions WHERE project_id=?", (ghost,))["n"] == 0
    assert s.db.one("SELECT COUNT(*) AS n FROM file_history WHERE project_id=?", (project,))["n"] == before > 0
    backups = list(s.settings.metadata_dir.glob("*.pre-orphan-cleanup-*.db"))
    assert backups and all((b.stat().st_mode & 0o777) == 0o600 for b in backups)
    assert s.projects.cleanup_orphans() == []  # idempoten
