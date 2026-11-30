#!/usr/bin/env python3
"""Ubah/tambah kunci di file konfigurasi .env tanpa merusak komentar.

Pemakaian: envset.py FILE KUNCI=NILAI [KUNCI=NILAI ...]
           envset.py FILE --unset KUNCI [KUNCI ...]
Baris aktif ``KUNCI=...`` diganti; bila tidak ada, baris contoh ``#KUNCI=...`` diaktifkan;
bila tidak ada juga, kunci ditambahkan di akhir file. Hanya pustaka standar (dipakai install.sh).
"""
from __future__ import annotations

import os
import re
import sys
from pathlib import Path


SAFE = re.compile(r"^[A-Za-z0-9_./:@,+=-]*$")


def quote(val: str) -> str:
    """File ini juga di-``source`` oleh skrip bash: nilai dengan karakter khusus dibungkus kutip tunggal."""
    if SAFE.match(val):
        return val
    if "'" in val:
        raise ValueError("Nilai tidak boleh berisi kutip tunggal (')")
    return f"'{val}'"


def set_keys(path: Path, pairs: dict[str, str]) -> None:
    lines = path.read_text(encoding="utf-8").splitlines() if path.exists() else []
    for key, val in pairs.items():
        new = f"{key}={quote(val)}"
        active = [i for i, ln in enumerate(lines) if re.match(rf"^\s*{re.escape(key)}\s*=", ln)]
        if active:
            lines[active[0]] = new
            for i in reversed(active[1:]):
                del lines[i]
            continue
        commented = [i for i, ln in enumerate(lines) if re.match(rf"^\s*#\s*{re.escape(key)}\s*=", ln)]
        if commented:
            lines[commented[0]] = new
        else:
            lines.append(new)
    _write(path, lines)


def unset_keys(path: Path, keys: list[str]) -> None:
    if not path.exists():
        return
    lines = path.read_text(encoding="utf-8").splitlines()
    out = []
    for ln in lines:
        m = re.match(r"^\s*([A-Z0-9_]+)\s*=", ln)
        out.append("#" + ln if m and m.group(1) in keys else ln)
    _write(path, out)


def _write(path: Path, lines: list[str]) -> None:
    tmp = path.with_suffix(path.suffix + ".tmp")
    tmp.write_text("\n".join(lines) + "\n", encoding="utf-8")
    os.chmod(tmp, 0o600)
    os.replace(tmp, path)


def main(argv: list[str]) -> int:
    if len(argv) < 2:
        print(__doc__, file=sys.stderr)
        return 2
    path = Path(argv[0])
    if argv[1] == "--unset":
        unset_keys(path, argv[2:])
        return 0
    pairs = {}
    for a in argv[1:]:
        k, sep, v = a.partition("=")
        if not sep or not re.fullmatch(r"[A-Z0-9_]+", k):
            print(f"Argumen tidak valid: {a}", file=sys.stderr)
            return 2
        if "\n" in v:
            print(f"Nilai {k} tidak boleh berisi baris baru", file=sys.stderr)
            return 2
        pairs[k] = v
    try:
        set_keys(path, pairs)
    except ValueError as e:
        print(str(e), file=sys.stderr)
        return 2
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
