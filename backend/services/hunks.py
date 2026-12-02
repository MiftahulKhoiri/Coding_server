"""Hunk diff untuk persetujuan sebagian: pecah perubahan (isi lama → isi baru) menjadi bagian-bagian yang bisa
disetujui satu per satu, lalu susun isi akhir hanya dari hunk yang dipilih.

Perubahan yang berjarak ≤ MERGE_GAP baris digabung jadi satu hunk agar editan yang saling terkait (mis. tanda
tangan fungsi dan isinya) tidak bisa terpisah sebagian.
"""
from __future__ import annotations

import difflib

CONTEXT = 3
MERGE_GAP = 2


def _groups(old_lines: list[str], new_lines: list[str]) -> tuple[list, list[list[int]]]:
    """(opcodes, kelompok) — kelompok = daftar indeks opcode non-equal yang membentuk satu hunk."""
    ops = difflib.SequenceMatcher(None, old_lines, new_lines, autojunk=False).get_opcodes()
    groups: list[list[int]] = []
    last_change = None
    for i, (tag, i1, i2, _j1, _j2) in enumerate(ops):
        if tag == "equal":
            continue
        if groups and last_change is not None:
            gap = sum(ops[k][2] - ops[k][1] for k in range(last_change + 1, i) if ops[k][0] == "equal")
            if gap <= MERGE_GAP:
                groups[-1].append(i)
                last_change = i
                continue
        groups.append([i])
        last_change = i
    return ops, groups


def hunks(old: str, new: str) -> list[dict]:
    """Daftar hunk: {index, old_start, old_lines, new_start, new_lines, additions, deletions, text}."""
    a, b = old.splitlines(keepends=True), new.splitlines(keepends=True)
    ops, groups = _groups(a, b)
    out = []
    for n, g in enumerate(groups):
        first, last = ops[g[0]], ops[g[-1]]
        i1, i2 = max(0, first[1] - CONTEXT), min(len(a), last[2] + CONTEXT)
        j1, j2 = max(0, first[3] - CONTEXT), min(len(b), last[4] + CONTEXT)
        lines, adds, dels = [], 0, 0
        for k in range(g[0], g[-1] + 1):
            tag, x1, x2, y1, y2 = ops[k]
            if tag == "equal":
                lines += [" " + s.rstrip("\n") for s in a[x1:x2]]
                continue
            lines += ["-" + s.rstrip("\n") for s in a[x1:x2]]
            lines += ["+" + s.rstrip("\n") for s in b[y1:y2]]
            dels += x2 - x1
            adds += y2 - y1
        pre = [" " + s.rstrip("\n") for s in a[i1:first[1]]]
        post = [" " + s.rstrip("\n") for s in a[last[2]:i2]]
        header = f"@@ -{i1 + 1},{i2 - i1} +{j1 + 1},{j2 - j1} @@"
        out.append({"index": n, "old_start": first[1] + 1, "old_lines": last[2] - first[1],
                    "new_start": first[3] + 1, "new_lines": last[4] - first[3], "additions": adds,
                    "deletions": dels, "text": "\n".join([header, *pre, *lines, *post])})
    return out


def apply_hunks(old: str, new: str, selected: set[int]) -> str:
    """Isi akhir = isi lama dengan hanya hunk terpilih yang diterapkan."""
    a, b = old.splitlines(keepends=True), new.splitlines(keepends=True)
    ops, groups = _groups(a, b)
    chosen = {k for n, g in enumerate(groups) if n in selected for k in g if ops[k][0] != "equal"}
    res: list[str] = []
    for k, (tag, i1, i2, j1, j2) in enumerate(ops):
        res += b[j1:j2] if (tag != "equal" and k in chosen) else a[i1:i2]
    return "".join(res)
