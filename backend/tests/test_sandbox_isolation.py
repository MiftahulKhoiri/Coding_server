"""Regresi uji E2E 14 Des 2026 (bug kritis): folder server tidak boleh terlihat dari sandbox terminal/run.

Engine HTML mengembalikan executable "browser" (bukan path); runtime_root() dulu me-resolve-nya relatif ke folder
kerja server sehingga seluruh /home/<user>/Coding_server (secret.key, DB, sandi admin, proyek lain) ter-mount
read-only ke setiap sesi terminal.
"""
import re
import time
from pathlib import Path

from backend.core.sandbox import bind_allowed, runtime_root
from backend.engines.registry import get_registry


def test_runtime_root_ignores_non_path_executables():
    assert runtime_root("browser") is None
    assert runtime_root("") is None
    assert runtime_root("relative/bin/tool") is None


def test_no_engine_mounts_server_dirs(client):
    s = client.app.state.services.settings
    for e in get_registry().all():
        for d in e.runtime_dirs():
            assert bind_allowed(d), (e.name, d)
            rd = Path(d).resolve()
            assert rd != s.base_dir and not s.base_dir.is_relative_to(rd), (e.name, d)


def test_bind_allowed_blocks_server_and_secret_dirs(client):
    s = client.app.state.services.settings
    for p in (s.base_dir, Path.home(), s.workspace_dir, s.projects_dir, s.metadata_dir, s.database_dir,
              s.metadata_dir / "secret.key", s.backups_dir, s.logs_dir, Path("/"),
              s.base_dir / "deployment" / "configuration"):
        assert not bind_allowed(p), p
    assert bind_allowed(s.projects_dir / "proyek-x")
    assert bind_allowed(s.cache_dir / "lang")


def _term_run(client, auth, token, project, script: str, marker: str, timeout=60) -> str:
    r = client.post("/api/v1/terminal/sessions", json={"project_id": project}, headers=auth)
    assert r.status_code == 201, r.text
    sid = r.json()["session_id"]
    got = ""
    try:
        with client.websocket_connect(f"/ws/terminal/{sid}?token={token}") as ws:
            ws.send_json({"type": "input", "data": script + f"; echo ==={marker}=$?\n"})
            end = time.time() + timeout
            while time.time() < end and not re.search(rf"==={marker}=\d", got):
                ev = ws.receive_json()
                if ev["type"] == "output":
                    got += ev["data"]
    finally:
        client.delete(f"/api/v1/terminal/sessions/{sid}", headers=auth)
    return re.sub(r"\x1b\[[0-9;?]*[a-zA-Z]", "", got)


def test_terminal_cannot_see_server_files(client, auth, token, project):
    s = client.app.state.services.settings
    other = client.post("/api/v1/projects", json={"name": "lain", "language": "python"}, headers=auth).json()["id"]
    try:
        other_dir = client.app.state.services.projects.project_dir(other).resolve()
        (other_dir / "rahasia.txt").write_text("x")
        targets = [s.metadata_dir / "secret.key", s.base_dir / "backend" / "main.py", s.database_dir,
                   s.base_dir / "deployment", other_dir / "rahasia.txt", s.metadata_dir]
        checks = " ".join(f'"{t}"' for t in targets)
        out = _term_run(client, auth, token, project,
                        f'for p in {checks}; do [ -e "$p" ] && echo "VIS""IBLE:$p" || echo "HID""DEN_OK"; done', "ISO")
        # Teks gema perintah memuat "VIS""IBLE"/"HID""DEN" (terpisah), jadi hanya keluaran nyata yang cocok.
        assert out.count("HIDDEN_OK") == len(targets), out[-1500:]
        assert "VISIBLE:" not in out, out[-1500:]
    finally:
        client.delete(f"/api/v1/projects/{other}", headers=auth)
