"""Portabilitas: Python di $HOME (pyenv/conda/uv), versi gdb untuk debugger, laporan kompatibilitas."""
import os
import sys
from pathlib import Path


def test_sql_engine_binds_python_in_home(tmp_path, monkeypatch):
    from backend.engines.sql_engine import SqlEngine

    home = tmp_path / "home"
    exe = home / ".pyenv" / "versions" / "3.12.1" / "bin" / "python3.12"
    exe.parent.mkdir(parents=True)
    exe.write_text("")
    monkeypatch.setattr(Path, "home", classmethod(lambda cls: home))
    monkeypatch.setattr(SqlEngine, "executable", lambda self: str(exe))
    assert home / ".pyenv" / "versions" / "3.12.1" in SqlEngine().runtime_dirs()


def test_python_engine_resolves_pyenv_shim(tmp_path, monkeypatch):
    import backend.engines.base_engine as base
    from backend.engines.python_engine import PythonEngine

    shim = tmp_path / ".pyenv" / "shims" / "python3"
    shim.parent.mkdir(parents=True)
    shim.write_text(f'#!/bin/sh\nexec "{sys.executable}" "$@"\n')
    shim.chmod(0o755)
    monkeypatch.setattr(base, "find_executable", lambda *names: str(shim))
    PythonEngine._resolved.clear()
    assert PythonEngine().executable() == os.path.realpath(sys.executable)


def test_gdb_version_gate(tmp_path):
    from backend.core import compat as ds

    def fake(ver: str) -> str:
        p = tmp_path / f"gdb{ver}"
        p.write_text(f"#!/bin/sh\necho 'GNU gdb (Debian {ver}-1) {ver}'\n")
        p.chmod(0o755)
        return str(p)

    assert ds.gdb_version(fake("16.3")) == (16, 3)
    assert ds.gdb_problem(fake("16.3")) is None
    assert "terlalu lama" in ds.gdb_problem(fake("13.1"))
    assert "belum terpasang" in ds.gdb_problem(None)


def test_compat_report_api(client, auth):
    r = client.get("/api/v1/system/compat?refresh=true", headers=auth)
    assert r.status_code == 200, r.text
    data = r.json()
    ids = {c["id"] for c in data["checks"]}
    assert {"os", "arch", "python", "sandbox", "debugger", "disk"} <= ids
    assert all(c["status"] in ("ok", "warn", "fail") for c in data["checks"])
    assert data["summary"]["verdict"] in ("ready", "limited", "blocked")
    assert client.get("/api/v1/system/compat").status_code == 401


def test_compat_sandbox_diagnoses_apparmor(monkeypatch):
    from backend.core import compat

    monkeypatch.setattr(compat.shutil, "which", lambda n: "/usr/bin/bwrap" if n == "bwrap" else None)
    monkeypatch.setattr(compat, "bwrap_probe", lambda: (False, "setting up uid map: Permission denied"))
    real = compat._read
    monkeypatch.setattr(compat, "_read", lambda p: "1" if p.endswith("apparmor_restrict_unprivileged_userns") else real(p))
    c = compat.sandbox_check()
    assert c["status"] == "fail" and "AppArmor" in c["detail"] and "apparmor_parser" in c["fix"]
