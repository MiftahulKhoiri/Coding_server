"""Instal di mana saja: profil sumber daya otomatis, koneksi AI dari konfigurasi, runtime bahasa, envset."""
import os
import subprocess
import sys
import time
from pathlib import Path

import pytest

from backend.config import auto_resources, build_settings
from backend.services import runtime_service as rs
from backend.services.ai_providers import env_connection_kind

ROOT = Path(__file__).resolve().parents[2]


@pytest.mark.parametrize("mem,cpu,jobs,limit,free", [
    (954, 4, 1, 238, 119),      # Pi 3 1 GB
    (4096, 4, 2, 1024, 512),    # Pi 4/5 4 GB
    (16384, 4, 2, 1024, 512),   # Pi 5 16 GB = bawaan lama
    (65536, 16, 4, 1024, 512),  # PC/server besar
])
def test_auto_resources(mem, cpu, jobs, limit, free):
    r = auto_resources(mem, cpu)
    assert (r["max_concurrent_jobs"], r["memory_limit_mb"], r["min_free_memory_mb"]) == (jobs, limit, free)


def test_explicit_value_beats_auto_and_auto_keyword():
    s = build_settings({"CS_MEMORY_LIMIT_MB": "777", "CS_MAX_CONCURRENT_JOBS": "auto"})
    assert s.memory_limit_mb == 777
    assert s.max_concurrent_jobs == auto_resources()["max_concurrent_jobs"]
    assert s.total_memory_mb > 0


@pytest.mark.parametrize("url,kind,loc", [
    ("http://127.0.0.1:8080", "openai", "local"),
    ("http://192.168.1.20:8080", "openai", "local"),
    ("http://100.101.1.2:8080", "openai", "local"),  # Tailscale
    ("http://pi5.local:8080", "openai", "local"),
    ("https://openrouter.ai/api", "openai", "online"),
    ("https://api.anthropic.com", "anthropic", "online"),
    ("https://generativelanguage.googleapis.com", "gemini", "online"),
])
def test_env_connection_kind(url, kind, loc):
    assert env_connection_kind(url) == (kind, loc)
    assert env_connection_kind(url, "llama_router")[0] == "llama_router"


def test_runtimes_api_lists_all_engines(client, auth):
    r = client.get("/api/v1/system/runtimes", headers=auth)
    assert r.status_code == 200, r.text
    d = r.json()
    ids = {x["engine_id"] for x in d["runtimes"]}
    assert {"python", "c", "cpp", "javascript", "go", "java", "csharp", "php", "sql", "web", "shell"} <= ids
    py = next(x for x in d["runtimes"] if x["engine_id"] == "python")
    assert py["installed"] and py["builtin"]
    assert "arch" in d and "can_sudo" in d


def test_runtimes_install_validation(client, auth):
    r = client.post("/api/v1/system/runtimes/install", json={"engine_ids": ["cobol"]}, headers=auth)
    assert r.status_code == 400 and r.json()["error"]["code"] == "unknown_runtime"
    r = client.post("/api/v1/system/runtimes/install", json={"engine_ids": ["python"], "method": "rm -rf"}, headers=auth)
    assert r.status_code == 422


def test_runtimes_builtin_job_completes(client, auth):
    r = client.post("/api/v1/system/runtimes/install", json={"engine_ids": ["python", "sql"]}, headers=auth)
    assert r.status_code == 200, r.text
    for _ in range(50):
        j = client.get("/api/v1/system/runtimes/job", headers=auth).json()["job"]
        if j["status"] != "running":
            break
        time.sleep(0.1)
    assert j["status"] == "done" and all(v["ok"] for v in j["results"].values())


def test_remove_refuses_unmanaged(client, auth):
    r = client.post("/api/v1/system/runtimes/c/remove", headers=auth)
    assert r.status_code == 200
    for _ in range(50):
        j = client.get("/api/v1/system/runtimes/job", headers=auth).json()["job"]
        if j["status"] != "running":
            break
        time.sleep(0.1)
    assert j["status"] == "failed" and "tidak dipasang oleh CODING_SERVER" in j["results"]["c"]["error"]


def test_runtimes_requires_admin_for_install(client, auth):
    u = client.post("/api/v1/auth/users", json={"username": "rt_viewer", "password": "viewer-pass-123", "role": "viewer"},
                    headers=auth)
    assert u.status_code in (200, 201), u.text
    t = client.post("/api/v1/auth/login", json={"username": "rt_viewer", "password": "viewer-pass-123"}).json()["access_token"]
    h = {"Authorization": f"Bearer {t}"}
    assert client.get("/api/v1/system/runtimes", headers=h).status_code == 200
    assert client.post("/api/v1/system/runtimes/install", json={"engine_ids": ["go"]}, headers=h).status_code == 403


def test_extract_strips_top_folder(tmp_path):
    import tarfile

    src = tmp_path / "src" / "node-v1-linux" / "bin"
    src.mkdir(parents=True)
    (src / "node").write_text("#!/bin/sh\necho v1\n")
    arc = tmp_path / "a.tar.gz"
    with tarfile.open(arc, "w:gz") as tf:
        tf.add(tmp_path / "src" / "node-v1-linux", arcname="node-v1-linux")
    target = tmp_path / "opt" / "node"
    target.parent.mkdir()
    rs._extract_into(arc, target, lambda m: None)
    assert (target / "bin" / "node").is_file()
    rs._extract_into(arc, target, lambda m: None)  # pasang ulang menimpa
    assert (target / "bin" / "node").is_file() and not target.with_name("node.old").exists()


def test_envset(tmp_path):
    f = tmp_path / "x.env"
    f.write_text("# contoh\n#CS_AI_BASE_URL=http://contoh\nCS_PORT=8800\n")
    run = lambda *a: subprocess.run([sys.executable, str(ROOT / "scripts" / "envset.py"), str(f), *a],
                                    capture_output=True, text=True)
    assert run("CS_AI_BASE_URL=https://openrouter.ai/api", "CS_PORT=9000", "CS_AI_API_KEY=sk a$b").returncode == 0
    txt = f.read_text()
    assert "CS_AI_BASE_URL=https://openrouter.ai/api" in txt and "#CS_AI_BASE_URL" not in txt
    assert "CS_PORT=9000" in txt and "CS_AI_API_KEY='sk a$b'" in txt
    assert oct(os.stat(f).st_mode & 0o777) == "0o600"
    assert run("CS_X=it's").returncode == 2
    # bash bisa source tanpa mengeksekusi apa pun & nilai terbaca utuh
    out = subprocess.run(["bash", "-c", f"set -a; . '{f}'; echo \"$CS_AI_API_KEY\""], capture_output=True, text=True)
    assert out.stdout.strip() == "sk a$b"
