"""Pengaturan sandbox & eksekusi yang boleh diubah admin utama dari aplikasi (tanpa restart server).

Nilai disimpan di ``workspace/metadata/runtime_settings.json`` dan diterapkan di atas
``coding_server.env`` setiap server start, jadi perubahan dari APK bertahan setelah restart.
Hanya nilai di ``EDITABLE`` yang bisa diubah. Mematikan sandbox (``CS_SANDBOX=none``) sengaja TIDAK
termasuk: itu hanya bisa dilakukan langsung di file konfigurasi di server.
"""
from __future__ import annotations

import json
import os
import tempfile
from pathlib import Path
from typing import Any

FILE_NAME = "runtime_settings.json"

# nama -> (tipe, min, max); batas max memori dihitung dari RAM mesin.
EDITABLE: dict[str, tuple[type, int | None, int | None]] = {
    "run_timeout": (int, 5, 3600),
    "build_timeout": (int, 30, 3600),
    "install_timeout": (int, 60, 3600),
    "memory_limit_mb": (int, 128, None),
    "sandbox_network": (bool, None, None),
    "install_network": (bool, None, None),
    "terminal_network": (bool, None, None),
}


def _path(settings) -> Path:
    return settings.metadata_dir / FILE_NAME


def bounds(settings, name: str) -> tuple[int | None, int | None]:
    _, lo, hi = EDITABLE[name]
    if name == "memory_limit_mb":
        hi = max(512, int(settings.total_memory_mb or 0) or 4096)
    return lo, hi


def validate(settings, changes: dict[str, Any]) -> dict[str, Any]:
    """Periksa tipe & batas; lempar ValueError dengan pesan yang bisa ditampilkan."""
    out: dict[str, Any] = {}
    for name, val in changes.items():
        if name not in EDITABLE:
            raise ValueError(f"Pengaturan '{name}' tidak bisa diubah dari aplikasi")
        typ = EDITABLE[name][0]
        if typ is bool:
            if not isinstance(val, bool):
                raise ValueError(f"{name} harus true/false")
        else:
            if isinstance(val, bool) or not isinstance(val, int):
                raise ValueError(f"{name} harus bilangan bulat")
            lo, hi = bounds(settings, name)
            if (lo is not None and val < lo) or (hi is not None and val > hi):
                raise ValueError(f"{name} harus antara {lo} dan {hi}")
        out[name] = val
    return out


def load(settings) -> dict[str, Any]:
    try:
        data = json.loads(_path(settings).read_text())
    except (OSError, ValueError):
        return {}
    if not isinstance(data, dict):
        return {}
    clean: dict[str, Any] = {}
    for k, v in data.items():
        try:
            clean.update(validate(settings, {k: v}))
        except ValueError:
            continue  # nilai lama yang tidak valid lagi diabaikan, bukan menggagalkan start
    return clean


def apply_on_start(settings) -> None:
    """Simpan nilai dari env sebagai bawaan, lalu terapkan nilai yang disimpan dari aplikasi."""
    settings.runtime_defaults = {k: getattr(settings, k) for k in EDITABLE}
    for k, v in load(settings).items():
        setattr(settings, k, v)


def _write(settings, data: dict[str, Any]) -> None:
    p = _path(settings)
    p.parent.mkdir(parents=True, exist_ok=True)
    if not data:
        p.unlink(missing_ok=True)
        return
    fd, tmp = tempfile.mkstemp(dir=p.parent, prefix=".rs_")
    with os.fdopen(fd, "w") as f:
        json.dump(data, f, indent=2, sort_keys=True)
    os.replace(tmp, p)


def update(settings, changes: dict[str, Any]) -> dict[str, Any]:
    """Validasi, terapkan langsung ke Settings yang hidup, lalu simpan. Kembalikan perubahan nyata."""
    clean = validate(settings, changes)
    stored = load(settings)
    applied = {}
    for k, v in clean.items():
        if getattr(settings, k) != v:
            applied[k] = {"old": getattr(settings, k), "new": v}
        setattr(settings, k, v)
        if v == settings.runtime_defaults.get(k):
            stored.pop(k, None)  # sama dengan bawaan env: tidak perlu disimpan
        else:
            stored[k] = v
    _write(settings, stored)
    return applied


def reset(settings) -> None:
    for k, v in settings.runtime_defaults.items():
        setattr(settings, k, v)
    _write(settings, {})


def state(settings) -> dict[str, Any]:
    from backend.core.sandbox import bwrap_available

    stored = load(settings)
    values = {}
    for k, (typ, _, _) in EDITABLE.items():
        lo, hi = bounds(settings, k)
        values[k] = {"value": getattr(settings, k), "default": settings.runtime_defaults.get(k, getattr(settings, k)),
                     "changed": k in stored, "type": "bool" if typ is bool else "int", "min": lo, "max": hi}
    return {
        "settings": values,
        "status": {
            "sandbox_mode": settings.sandbox,
            "sandbox_enabled": settings.sandbox_enabled,
            "bwrap_available": bwrap_available(),
            "preview_port": settings.preview_port_active or None,
            "total_memory_mb": settings.total_memory_mb,
        },
    }
