"""Run profile per proyek: argumen, variabel lingkungan, folder kerja, stdin, dan batas waktu yang disimpan.

Disimpan di dalam proyek (``.codingserver/run.json``) agar ikut ter-commit ke Git dan ikut backup. Contoh::

    {"active": "dev",
     "profiles": [{"name": "dev", "file": "src/main.py", "args": ["--port", "8000"],
                   "env": {"DEBUG": "1"}, "cwd": "src", "stdin": null, "timeout": 120, "interactive": false}]}

``file`` kosong = file yang sedang aktif di editor. Variabel lingkungan yang mengatur cara program dicari/dimuat
(PATH, HOME, LD_*, BASH_ENV, ENV) ditolak supaya profil tidak bisa membelokkan sandbox atau engine.
"""
from __future__ import annotations

import json
import re
from pathlib import Path

from pydantic import BaseModel, Field, ValidationError, field_validator

from backend.core.exceptions import AppError

FILE = ".codingserver/run.json"
ENV_KEY = re.compile(r"^[A-Za-z_][A-Za-z0-9_]{0,63}$")
BLOCKED_ENV = {"PATH", "HOME", "BASH_ENV", "ENV", "SHELL", "IFS", "PYTHONHOME", "NODE_OPTIONS"}
MAX_FILE = 256 * 1024


def check_env(env: dict[str, str] | None) -> dict[str, str]:
    out: dict[str, str] = {}
    for k, v in (env or {}).items():
        k = str(k).strip()
        if not ENV_KEY.match(k):
            raise AppError(f"Nama variabel lingkungan tidak valid: {k!r}", code="bad_env")
        if k.upper() in BLOCKED_ENV or k.upper().startswith("LD_"):
            raise AppError(f"Variabel {k} tidak boleh diubah (dikelola server/sandbox)", code="bad_env")
        v = str(v)
        if len(v) > 4096 or "\x00" in v:
            raise AppError(f"Nilai {k} terlalu panjang atau berisi karakter tidak valid", code="bad_env")
        out[k] = v
    if len(out) > 32:
        raise AppError("Maksimal 32 variabel lingkungan", code="bad_env")
    return out


class RunProfile(BaseModel):
    name: str = Field(min_length=1, max_length=40)
    file: str = Field(default="", max_length=512)
    args: list[str] = Field(default_factory=list, max_length=64)
    env: dict[str, str] = Field(default_factory=dict)
    cwd: str = Field(default="", max_length=512)
    stdin: str | None = Field(default=None, max_length=100_000)
    timeout: int | None = Field(default=None, ge=1, le=3600)
    interactive: bool = False

    @field_validator("name")
    @classmethod
    def _name(cls, v: str) -> str:
        v = v.strip()
        if not v or any(c in v for c in "/\\\n\r\t"):
            raise ValueError("nama profil tidak valid")
        return v

    @field_validator("env")
    @classmethod
    def _env(cls, v: dict[str, str]) -> dict[str, str]:
        try:
            return check_env(v)
        except AppError as e:
            raise ValueError(e.message) from e

    @field_validator("args")
    @classmethod
    def _args(cls, v: list[str]) -> list[str]:
        if any(len(a) > 4096 or "\x00" in a for a in v):
            raise ValueError("argumen terlalu panjang atau berisi karakter tidak valid")
        return v


class RunProfiles(BaseModel):
    active: str | None = None
    profiles: list[RunProfile] = Field(default_factory=list, max_length=30)

    @field_validator("profiles")
    @classmethod
    def _unique(cls, v: list[RunProfile]) -> list[RunProfile]:
        names = [p.name.lower() for p in v]
        if len(names) != len(set(names)):
            raise ValueError("nama profil harus unik")
        return v


def load(root: Path) -> RunProfiles:
    p = root / FILE
    if not p.is_file():
        return RunProfiles()
    try:
        if p.stat().st_size > MAX_FILE:
            raise AppError(f"{FILE} terlalu besar", code="bad_run_profiles")
        data = RunProfiles.model_validate(json.loads(p.read_text(encoding="utf-8")))
    except (ValueError, ValidationError) as e:
        raise AppError(f"{FILE} rusak: {str(e).splitlines()[0][:200]}", code="bad_run_profiles") from e
    if data.active and not any(pr.name == data.active for pr in data.profiles):
        data.active = None
    return data


def save(root: Path, data: RunProfiles) -> RunProfiles:
    if data.active and not any(pr.name == data.active for pr in data.profiles):
        raise AppError(f"Profil aktif '{data.active}' tidak ada di daftar", code="bad_run_profiles")
    target = root / FILE
    if target.parent.is_symlink() or target.is_symlink():
        raise AppError("Lokasi run profile tidak boleh symlink", code="bad_path")
    target.parent.mkdir(parents=True, exist_ok=True)
    tmp = target.with_suffix(".tmp")
    tmp.write_text(json.dumps(data.model_dump(), ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    tmp.replace(target)
    return data


def find(root: Path, name: str | None) -> RunProfile | None:
    data = load(root)
    name = name or data.active
    if not name:
        return None
    for p in data.profiles:
        if p.name == name:
            return p
    raise AppError(f"Run profile '{name}' tidak ditemukan", code="profile_not_found", status_code=404)
