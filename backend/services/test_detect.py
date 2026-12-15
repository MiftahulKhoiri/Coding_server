"""Deteksi perintah uji proyek (pytest/unittest, go test, npm test, make test).

Dipakai agen AI (tool ``run_tests``). Perintah TIDAK pernah berasal dari model: model hanya
memilih ``id`` dari daftar hasil deteksi, lalu server menyusun argv-nya sendiri. Semua
dijalankan lewat ExecutionService (antrean + sandbox + batas sumber daya yang sama).
"""
from __future__ import annotations

import json
import subprocess
from dataclasses import dataclass, field
from functools import lru_cache
from pathlib import Path

from backend.engines.base_engine import find_executable

_SKIP = {".git", "node_modules", "__pycache__", ".venv", "venv", "build", "dist", "target"}


@dataclass
class DetectedTest:
    id: str
    framework: str
    argv: list[str]
    env: dict[str, str] = field(default_factory=dict)
    note: str = ""

    def public(self) -> dict:
        return {"id": self.id, "framework": self.framework, "command": " ".join(self.argv), "note": self.note}


@lru_cache
def _python_has_pytest(python: str) -> bool:
    try:
        return subprocess.run([python, "-c", "import pytest"], capture_output=True, timeout=20).returncode == 0
    except Exception:
        return False


def _has_python_tests(root: Path) -> bool:
    n = 0
    for p in root.rglob("*.py"):
        if any(part in _SKIP for part in p.relative_to(root).parts):
            continue
        n += 1
        if p.name.startswith("test_") or p.name.endswith("_test.py"):
            return True
        if n > 5000:
            break
    return (root / "pytest.ini").is_file() or (root / "conftest.py").is_file()


def detect(root: Path, cache_dir: Path) -> list[DetectedTest]:
    out: list[DetectedTest] = _python_tests(root)
    for found in (_go_test(root, cache_dir), _cargo_test(root, cache_dir), _zig_test(root, cache_dir),
                  _prove_test(root), _npm_test(root, cache_dir), _make_test(root)):
        if found:
            out.append(found)
    return out


def _python_tests(root: Path) -> list[DetectedTest]:
    from backend.services.deps_install import project_python, venv_has_module

    sys_py = find_executable("python3", "python")
    venv = project_python(root)
    if not (sys_py and _has_python_tests(root)):
        return []
    # .venv proyek (hasil install_deps) diutamakan; pytest di venv dicek lewat filesystem saja.
    py = str(venv) if venv else sys_py
    has_pytest = venv_has_module(venv, "pytest") if venv else _python_has_pytest(sys_py)
    where = ".venv proyek" if venv else "Python sistem"
    out: list[DetectedTest] = []
    if has_pytest:
        out.append(DetectedTest("pytest", "pytest", [py, "-m", "pytest", "-q", "-rA", "-p", "no:cacheprovider"],
                               env={"PYTHONDONTWRITEBYTECODE": "1"}, note=where if venv else ""))
    out.append(DetectedTest("unittest", "unittest", [py, "-m", "unittest", "discover", "-v"],
                           env={"PYTHONDONTWRITEBYTECODE": "1"},
                           note="" if out else f"pytest tidak terpasang di {where} (pasang dengan install_deps)"))
    return out


def _go_test(root: Path, cache_dir: Path) -> DetectedTest | None:
    go = find_executable("go")
    if not (go and (root / "go.mod").is_file()):
        return None
    return DetectedTest("go", "go test", [go, "test", "-v", "./..."],
                        env={"GOCACHE": str(cache_dir / "go-build"), "GOPATH": str(cache_dir / "gopath"),
                             "GOFLAGS": "-mod=mod", "GOTOOLCHAIN": "local"})


def _cargo_test(root: Path, cache_dir: Path) -> DetectedTest | None:
    cargo = find_executable("cargo")
    if not (cargo and (root / "Cargo.toml").is_file()):
        return None
    return DetectedTest("cargo", "cargo test", [cargo, "test", "--offline"],
                        env={"CARGO_HOME": str(cache_dir / "cargo"), "CARGO_TARGET_DIR": str(cache_dir / "cargo-target")})


def _zig_test(root: Path, cache_dir: Path) -> DetectedTest | None:
    zig = find_executable("zig")
    if not (zig and (root / "build.zig").is_file()):
        return None
    return DetectedTest("zig", "zig build test", [zig, "build", "test", "--summary", "all"],
                        env={"ZIG_GLOBAL_CACHE_DIR": str(cache_dir / "zig-global"),
                             "ZIG_LOCAL_CACHE_DIR": str(cache_dir / "zig-local")})


def _prove_test(root: Path) -> DetectedTest | None:
    prove = find_executable("prove")
    if prove and (root / "t").is_dir() and any((root / "t").glob("*.t")):
        return DetectedTest("prove", "prove (Perl)", [prove, "-l", "-v", "t"])
    return None


def _npm_test(root: Path, cache_dir: Path) -> DetectedTest | None:
    pkg = root / "package.json"
    npm = find_executable("npm")
    if not (npm and pkg.is_file()):
        return None
    try:
        script = (json.loads(pkg.read_text(encoding="utf-8")).get("scripts") or {}).get("test")
    except (OSError, ValueError):
        script = None
    if script and "no test specified" not in script:
        return DetectedTest("npm", "npm test", [npm, "test", "--silent"],
                            env={"npm_config_cache": str(cache_dir / "npm")}, note=script[:120])
    return None


def _make_test(root: Path) -> DetectedTest | None:
    make = find_executable("make")
    mk = root / "Makefile"
    if not (make and mk.is_file()):
        return None
    try:
        if any(line.startswith("test:") for line in mk.read_text(encoding="utf-8", errors="ignore").splitlines()):
            return DetectedTest("make", "make test", [make, "test"])
    except OSError:
        pass
    return None


# Argumen penyaring per framework (nilai filter pengguna selalu satu elemen argv, tidak pernah lewat shell).
FILTER_ARGS = {"pytest": ["-k"], "unittest": ["-k"], "go": ["-run"], "cargo": [], "zig": None, "prove": None,
               "npm": None, "make": None}


def with_filter(t: DetectedTest, flt: str | None) -> list[str]:
    """argv uji dengan penyaring nama tes (bila framework mendukung)."""
    if not flt:
        return list(t.argv)
    flag = FILTER_ARGS.get(t.id)
    if flag is None:
        raise ValueError(f"{t.framework} tidak mendukung penyaring nama tes")
    if t.id == "go":  # ./... harus tetap paling akhir
        return t.argv[:-1] + [*flag, flt, t.argv[-1]]
    return [*t.argv, *flag, flt]
