"""Tool registry untuk AI Coding Agent.

Setiap tool punya skema argumen, validasi, izin (dicek terhadap irisan hak pengguna & peran
'ai'), batas waktu, dan logging lewat event task. Tool tidak pernah memberi model akses
langsung ke shell: perubahan file selalu menjadi proposal (Approval Center), eksekusi selalu
lewat ExecutionService (antrean + sandbox fail-closed), perintah uji disusun server.
"""
from __future__ import annotations

import asyncio
from collections import Counter
from dataclasses import dataclass, field
from pathlib import Path
from typing import Any, Awaitable, Callable

from backend.core.exceptions import AppError
from backend.services.ai_edits import Edit
from backend.services.file_service import detect_language
from backend.services.test_detect import detect as detect_tests

MAX_OBS = 12_000  # karakter maksimum hasil tool yang dikirim ke model
_SKIP = {".git", "node_modules", "__pycache__", ".venv", "venv", "build", "dist", ".gradle", "target", "bin", "obj"}


class NeedsApproval(Exception):
    """Ada proposal yang belum diputuskan; task menunggu sebelum menjalankan/menguji kode."""


class ToolError(Exception):
    pass


@dataclass
class Arg:
    type: str  # string | integer | boolean | array | object
    required: bool = False
    description: str = ""


@dataclass
class Tool:
    name: str
    description: str
    perm: str
    stage: str
    args: dict[str, Arg] = field(default_factory=dict)
    timeout: float = 60.0
    handler: Callable[["ToolContext", dict], Awaitable[str]] | None = None
    # Mode task tempat tool ini tersedia: 'kode' (tulis kode) dan/atau 'analisis' (baca saja).
    modes: tuple[str, ...] = ("kode", "analisis")

    def schema(self) -> dict:
        return {"name": self.name, "description": self.description, "permission": self.perm,
                "args": {k: {"type": a.type, "required": a.required, "description": a.description}
                         for k, a in self.args.items()}}

    def validate(self, args: Any) -> dict:
        if not isinstance(args, dict):
            raise ToolError("args harus objek JSON")
        unknown = set(args) - set(self.args)
        if unknown:
            raise ToolError(f"Argumen tidak dikenal: {', '.join(sorted(unknown))}")
        py = {"string": str, "integer": int, "boolean": bool, "array": list, "object": dict}
        out = {}
        for k, a in self.args.items():
            if k not in args or args[k] is None:
                if a.required:
                    raise ToolError(f"Argumen wajib '{k}' tidak ada")
                continue
            v = args[k]
            if a.type == "integer" and isinstance(v, str) and v.strip().lstrip("-").isdigit():
                v = int(v)
            if not isinstance(v, py[a.type]) or (a.type == "integer" and isinstance(v, bool)):
                raise ToolError(f"Argumen '{k}' harus {a.type}")
            out[k] = v
        return out


@dataclass
class ToolContext:
    svc: Any  # backend.dependencies.Services
    user: dict
    task: dict
    root: Path
    ai_perms: set[str]
    code_block: str | None = None  # blok kode setelah JSON (isi file untuk write/edit)

    @property
    def project_id(self) -> str:
        return self.task["project_id"]


def clip(text: str, limit: int = MAX_OBS) -> str:
    if len(text) <= limit:
        return text
    head = text[: limit * 2 // 3]
    tail = text[-limit // 3:]
    return f"{head}\n…[dipotong {len(text) - limit} karakter]…\n{tail}"


# ---------------- inspeksi ----------------
async def _project_info(ctx: ToolContext, _: dict) -> str:
    langs: Counter[str] = Counter()
    files = 0
    markers = []
    for p in ctx.root.rglob("*"):
        rel = p.relative_to(ctx.root)
        if any(part in _SKIP for part in rel.parts) or p.is_symlink() or not p.is_file():
            continue
        files += 1
        lang = detect_language(p.name)
        if lang and lang not in ("plaintext", "text"):
            langs[lang] += 1
        if p.name in ("CMakeLists.txt", "Makefile", "package.json", "go.mod", "pyproject.toml", "requirements.txt",
                      "setup.py", "build.gradle", "build.gradle.kts", "pom.xml", "Cargo.toml", "composer.json"):
            markers.append(str(rel))
        if files > 20000:
            break
    tests = detect_tests(ctx.root, ctx.svc.settings.cache_dir / "lang")
    lines = [f"Jumlah file: {files}",
             "Bahasa: " + (", ".join(f"{k} ({v})" for k, v in langs.most_common(8)) or "-"),
             "File build/dependensi: " + (", ".join(markers[:20]) or "-"),
             "Perintah uji terdeteksi: " + (", ".join(f"{t.id} → {' '.join(t.argv[1:]) or t.argv[0]}"
                                                       for t in tests) or "tidak ada"),
             "Repo git: " + ("ya" if (ctx.root / ".git").is_dir() else "tidak")]
    return "\n".join(lines)


async def _list_dir(ctx: ToolContext, a: dict) -> str:
    depth = max(1, min(int(a.get("depth", 2)), 4))
    tree = ctx.svc.files.tree(ctx.root, a.get("path", ""), depth=depth, show_hidden=False)
    out: list[str] = []

    def walk(node: dict, indent: int) -> None:
        for ch in node.get("children") or []:
            if ch["name"] in _SKIP:
                continue
            suffix = "/" if ch["type"] == "folder" else f"  ({ch['size']} B)"
            out.append("  " * indent + ch["name"] + suffix)
            if len(out) > 400:
                return
            walk(ch, indent + 1)

    walk(tree, 0)
    return "\n".join(out) or "(folder kosong)"


async def _read_file(ctx: ToolContext, a: dict) -> str:
    f = ctx.svc.files.read(ctx.root, a["path"])
    if f.get("binary"):
        return f"{f['path']} adalah file biner ({f['size']} byte); tidak ditampilkan."
    lines = f["content"].splitlines()
    start = max(1, int(a.get("start_line", 1)))
    end = min(len(lines), int(a.get("end_line", start + 399)))
    body = "\n".join(f"{i:>5}| {lines[i - 1]}" for i in range(start, end + 1))
    more = f"\n[baris {start}-{end} dari {len(lines)}; minta start_line={end + 1} untuk lanjut]" if end < len(lines) else ""
    return clip(f"File {f['path']} ({len(lines)} baris, sha256 {f['sha256'][:12]}):\n{body}{more}")


async def _search(ctx: ToolContext, a: dict) -> str:
    res = ctx.svc.files.search(ctx.root, a["query"], content=a.get("content", True), path=a.get("path", ""), limit=60)
    if not res:
        return "Tidak ada hasil."
    rows = [f"{r['path']}:{r['line']}: {r['text']}" if "line" in r else r["path"] for r in res]
    return clip("\n".join(rows))


# ---------------- rencana ----------------
PLAN_STATUSES = ("pending", "in_progress", "done", "skipped", "failed")
MAX_PLAN_STEPS = 30


def _plan_step(s, i: int) -> dict:
    if not isinstance(s, dict) or not str(s.get("description", "")).strip():
        raise ToolError("Setiap langkah butuh 'description'")
    status = str(s.get("status", "pending")).lower()
    if status not in PLAN_STATUSES:
        status = "pending"
    files = s.get("files") or []
    return {"id": str(s.get("id") or i)[:20], "description": str(s["description"])[:400],
            "files": [str(x)[:300] for x in files][:20] if isinstance(files, list) else [],
            "depends_on": [str(x)[:20] for x in (s.get("depends_on") or [])][:10]
            if isinstance(s.get("depends_on"), list) else [],
            "risk": str(s.get("risk", "MEDIUM")).upper()[:6],
            "verification": str(s.get("verification", ""))[:300], "status": status}


def _plan_delta(plan: list[dict], a: dict) -> list[str]:
    """Bentuk delta update_plan (hemat token; rencana tidak ditulis ulang): done=[id…], status={id: status},
    add=[{description, …}]. Mengubah ``plan`` di tempat; kembalikan ringkasan perubahan."""
    by_id = {s["id"]: s for s in plan}
    notes: list[str] = []

    def step(sid) -> dict:
        key = str(sid).strip()
        if key not in by_id:
            raise ToolError(f"Langkah id {key} tidak ada di rencana (id yang ada: {', '.join(by_id) or '-'})")
        return by_id[key]

    changes: list[tuple[dict, str]] = [(step(sid), "done") for sid in (a.get("done") or [])]
    for sid, st in (a.get("status") or {}).items():
        st = str(st).lower()
        if st not in PLAN_STATUSES:
            raise ToolError(f"Status '{st}' tidak dikenal (pakai {'|'.join(PLAN_STATUSES)})")
        changes.append((step(sid), st))
    for s, st in changes:
        s["status"] = st
        notes.append(f"{s['id']}→{st}")
    used = {s["id"] for s in plan}
    nxt = max([int(x) for x in used if x.isdigit()] or [0]) + 1
    for raw in a.get("add") or []:
        if len(plan) >= MAX_PLAN_STEPS:
            raise ToolError(f"Rencana maksimal {MAX_PLAN_STEPS} langkah")
        new = _plan_step(raw, nxt)
        if new["id"] in used:
            new["id"] = str(nxt)
        plan.append(new)
        used.add(new["id"])
        nxt = max(nxt, int(new["id"]) if new["id"].isdigit() else nxt) + 1
        notes.append(f"+{new['id']}")
    return notes


async def _update_plan(ctx: ToolContext, a: dict) -> str:
    delta = any(a.get(k) for k in ("done", "status", "add"))
    if a.get("steps"):
        if delta:
            raise ToolError("Pakai steps (rencana lengkap) ATAU done/status/add (perubahan saja), jangan keduanya")
        steps = [_plan_step(s, i) for i, s in enumerate(a["steps"][:MAX_PLAN_STEPS], 1)]
        ctx.task["_plan"] = steps
        done = sum(1 for s in steps if s["status"] in ("done", "skipped"))
        return f"Rencana disimpan: {len(steps)} langkah ({done} selesai)."
    if not delta:
        raise ToolError("update_plan butuh steps (rencana lengkap) atau perubahan: done=[id], status={id: status}, "
                        "add=[{description}]")
    plan = [dict(s) for s in (ctx.task.get("_plan") or [])]
    if not plan and not a.get("add"):
        raise ToolError("Belum ada rencana: buat dulu dengan steps=[…]")
    notes = _plan_delta(plan, a)
    ctx.task["_plan"] = plan
    done = sum(1 for s in plan if s["status"] in ("done", "skipped"))
    nxt = next((s for s in plan if s["status"] in ("in_progress", "pending")), None)
    tail = f" Berikutnya: {nxt['id']}. {nxt['description'][:120]}" if nxt else ""
    return f"Rencana diperbarui ({', '.join(notes)}): {len(plan)} langkah, {done} selesai.{tail}"


# ---------------- perubahan file (selalu lewat proposal) ----------------
def _after_proposal(ctx: ToolContext, row: dict) -> str:
    svc = ctx.svc
    if row["status"] == "failed":
        raise ToolError(f"Editan tidak bisa dibuat: {row['error']}")
    msg = f"Proposal #{row['id']} untuk {row['path']} (+{row['additions']}/-{row['deletions']}, risiko {row['risk']})"
    full = svc.ai.agent_models().get("approval_mode") == "penuh"
    if ctx.task.get("auto_apply") and (row["risk"] != "HIGH" or (full and row["action"] == "write")):
        try:
            # Mode izin "penuh": risiko TINGGI juga diterapkan (tetap tercatat & bisa dibatalkan di Approval Center).
            svc.ai.decide(ctx.user, ctx.project_id, ctx.root, row["id"], True, confirm_high_risk=full)
            return msg + " DITERAPKAN otomatis (bisa dibatalkan di Approval Center)."
        except AppError as e:
            svc.db.execute("UPDATE ai_proposals SET status='failed', error=? WHERE id=?", (e.message, row["id"]))
            raise ToolError(f"Gagal menerapkan: {e.message}")
    return msg + " dibuat dan MENUNGGU persetujuan pengguna; file belum berubah sampai disetujui."


# ---------------- cek otomatis (tidak bergantung pada kepatuhan model) ----------------
AUTO_CHECK_EXT = {".py", ".js", ".mjs", ".cjs", ".php"}  # cek statis cepat (sintaks + definisi ganda Python)
MAX_FINISH_BLOCKS = 2


async def _check_file(ctx: ToolContext, rel: str) -> tuple[bool, str] | None:
    """Jalankan build_file (cek sintaks) untuk satu file kode; None bila tipe file tidak dicek."""
    if Path(rel).suffix.lower() not in AUTO_CHECK_EXT or not (ctx.root / rel).is_file():
        return None
    svc = ctx.svc
    try:
        job = await svc.execution.submit(user=ctx.user, project_id=ctx.project_id, project_dir=ctx.root,
                                         file_rel=rel, action="build")
        ctx.task["_last_job"] = job.id
        await svc.execution.wait(job, timeout=svc.settings.build_timeout + 30)
    except (AppError, asyncio.TimeoutError) as e:  # antrean penuh / engine tidak ada: jangan gagalkan langkah
        return None if isinstance(e, asyncio.TimeoutError) else (True, f"(cek dilewati: {e.message})")
    ok = job.status == "COMPLETED" and job.exit_code == 0
    ctx.task.setdefault("_runs", []).append({"kind": "build", "target": rel, "status": job.status,
                                             "exit_code": job.exit_code, "process_id": job.id, "auto": True})
    detail = (job.stderr or job.stdout or job.error or "").strip()
    detail = detail.replace(str(ctx.root) + "/", "")
    return ok, (detail[-1500:] if detail else ("OK" if ok else job.status))


async def _auto_check_note(ctx: ToolContext, msg: str, rel: str) -> str:
    if "DITERAPKAN" not in msg:
        return msg
    res = await _check_file(ctx, rel)
    if res is None:
        return msg
    ok, detail = res
    if ok:
        return msg + f"\nCek otomatis {rel}: OK (sintaks benar, tanpa definisi ganda)."
    return (msg + f"\nCek otomatis {rel}: GAGAL — perbaiki dulu sebelum lanjut:\n{detail}\n"
            "Tip: untuk file yang rusak/berantakan, tulis ulang SELURUH file dengan write_file (lebih aman dari edit_file).")


async def _write_file(ctx: ToolContext, a: dict) -> str:
    content = a.get("content")
    if content is None:
        content = ctx.code_block
    if content is None:
        raise ToolError(
            "Isi file tidak ada. Tulis isi file LENGKAP di blok kode TERPISAH tepat setelah blok json, "
            "dalam balasan yang SAMA. Contoh persis:\n"
            "```json\n"
            f'{{"thought": "menulis {a["path"]}", "tool": "write_file", "args": {{"path": "{a["path"]}"}}}}\n'
            "```\n"
            "```\n"
            "<isi file lengkap di sini>\n"
            "```")
    row = ctx.svc.ai.propose_edit(ctx.user, ctx.project_id, ctx.root, Edit(a["path"], "full", content=content),
                                  reason=a.get("reason", "")[:300] or "agent", task_id=ctx.task["id"])
    return await _auto_check_note(ctx, _after_proposal(ctx, row), row["path"])


async def _edit_file(ctx: ToolContext, a: dict) -> str:
    blocks: list[tuple[str, str]] = []
    if "search" in a:
        blocks.append((a["search"], a.get("replace", "")))
    elif ctx.code_block:
        from backend.services.ai_edits import normalize_search_replace, parse_edits

        parsed = parse_edits(f"```edit file={a['path']}\n{normalize_search_replace(ctx.code_block)}```")
        for e in parsed:
            blocks.extend(e.blocks)
    if not blocks:
        raise ToolError("Butuh args.search & args.replace, atau blok SEARCH/REPLACE setelah JSON")
    row = ctx.svc.ai.propose_edit(ctx.user, ctx.project_id, ctx.root, Edit(a["path"], "replace", blocks=blocks),
                                  reason=a.get("reason", "")[:300] or "agent", task_id=ctx.task["id"])
    return await _auto_check_note(ctx, _after_proposal(ctx, row), row["path"])


async def _delete_file(ctx: ToolContext, a: dict) -> str:
    row = ctx.svc.ai.propose(ctx.user, ctx.project_id, a["path"], "delete", None, a.get("reason", "agent"),
                             root=ctx.root, task_id=ctx.task["id"])
    return f"Proposal hapus #{row['id']} untuk {row['path']} dibuat (risiko HIGH); menunggu persetujuan eksplisit."


# ---------------- eksekusi ----------------
def _pending(ctx: ToolContext) -> list[dict]:
    return ctx.svc.ai.proposals(ctx.project_id, "pending", None, ctx.task["id"])


def _job_summary(job) -> str:
    out = job.stdout[-6000:]
    err = job.stderr[-4000:]
    return clip(f"Status: {job.status}, exit code: {job.exit_code}, durasi: {job.duration}s"
                + (f", error: {job.error}" if job.error else "")
                + (f"\n--- stdout (akhir) ---\n{out}" if out.strip() else "")
                + (f"\n--- stderr (akhir) ---\n{err}" if err.strip() else ""))


async def _run_or_build(ctx: ToolContext, a: dict, action: str) -> str:
    if _pending(ctx):
        raise NeedsApproval()
    svc = ctx.svc
    job = await svc.execution.submit(user=ctx.user, project_id=ctx.project_id, project_dir=ctx.root,
                                     file_rel=a["path"], action=action,
                                     args=[str(x) for x in a.get("args", [])][:32] if action == "run" else None,
                                     stdin=a.get("stdin") if action == "run" else None)
    ctx.task["_last_job"] = job.id
    await svc.execution.wait(job, timeout=svc.settings.build_timeout + svc.settings.run_timeout * 2 + 30)
    ctx.task.setdefault("_runs", []).append({"kind": action, "target": a["path"], "status": job.status,
                                             "exit_code": job.exit_code, "process_id": job.id})
    return _job_summary(job)


async def _run_file(ctx: ToolContext, a: dict) -> str:
    return await _run_or_build(ctx, a, "run")


async def _build_file(ctx: ToolContext, a: dict) -> str:
    return await _run_or_build(ctx, a, "build")


async def _list_tests(ctx: ToolContext, _: dict) -> str:
    tests = detect_tests(ctx.root, ctx.svc.settings.cache_dir / "lang")
    if not tests:
        return "Tidak ada perintah uji yang terdeteksi (pytest/unittest, go test, cargo test, zig build test, prove, npm test, make test)."
    return "\n".join(f"- id={t.id}: {' '.join(t.argv)}" + (f"  ({t.note})" if t.note else "") for t in tests)


async def _run_tests(ctx: ToolContext, a: dict) -> str:
    if _pending(ctx):
        raise NeedsApproval()
    tests = detect_tests(ctx.root, ctx.svc.settings.cache_dir / "lang")
    if not tests:
        raise ToolError("Tidak ada perintah uji terdeteksi untuk proyek ini")
    want = a.get("id")
    t = next((x for x in tests if x.id == want), None) if want else tests[0]
    if t is None:
        raise ToolError(f"id uji '{want}' tidak dikenal. Pilihan: {', '.join(x.id for x in tests)}")
    svc = ctx.svc
    job = await svc.execution.submit_command(user=ctx.user, project_id=ctx.project_id, project_dir=ctx.root,
                                             argv=t.argv, action="test", label=t.framework, env=t.env)
    ctx.task["_last_job"] = job.id
    await svc.execution.wait(job, timeout=svc.settings.build_timeout + 30)
    ctx.task.setdefault("_runs", []).append({"kind": "test", "target": t.id, "status": job.status,
                                             "exit_code": job.exit_code, "process_id": job.id})
    return f"Perintah: {' '.join(t.argv)}\n" + _job_summary(job)


async def _install_deps(ctx: ToolContext, a: dict) -> str:
    """Pasang dependensi proyek. Perintah disusun server (deps_install); hanya langkah ini yang
    mendapat jaringan, tetap di dalam sandbox dengan folder proyek sebagai satu-satunya tempat tulis."""
    from backend.services import deps_install

    if _pending(ctx):
        raise NeedsApproval()
    svc = ctx.svc
    cache = svc.settings.cache_dir / "lang"
    try:
        plans = deps_install.plan(ctx.root, cache, a.get("kind"), a.get("packages"))
    except AppError as e:
        raise ToolError(e.message)
    if not svc.settings.install_network:
        note = "PERINGATAN: CS_INSTALL_NETWORK=false, instal tanpa internet kemungkinan gagal.\n"
    else:
        note = ""
    reports = []
    for pl in plans:
        job = await svc.execution.submit_commands(
            user=ctx.user, project_id=ctx.project_id, project_dir=ctx.root, commands=pl.commands,
            action="install", label=f"install:{pl.kind}", timeout=svc.settings.install_timeout,
            network=svc.settings.install_network)
        ctx.task["_last_job"] = job.id
        await svc.execution.wait(job, timeout=svc.settings.install_timeout * max(1, len(pl.commands)) + 60)
        ctx.task.setdefault("_runs", []).append({"kind": "install", "target": pl.kind, "status": job.status,
                                                 "exit_code": job.exit_code, "process_id": job.id})
        head = f"[{pl.label}] " + " && ".join(" ".join(c[0][-6:]) for c in pl.commands)
        tail = ""
        if job.status == "COMPLETED" and pl.kind == "python":
            tail = "\nPaket terpasang di .venv proyek; run_file & run_tests otomatis memakai .venv ini."
        reports.append(head + "\n" + _job_summary(job) + tail)
    return clip(note + "\n\n".join(reports))


# ---------------- git (baca saja) ----------------
async def _git_status(ctx: ToolContext, _: dict) -> str:
    if not (ctx.root / ".git").is_dir():
        return "Proyek bukan repo git."
    st = await ctx.svc.git.status(ctx.root, ctx.user)
    files = "\n".join(f"{f['index']}{f['worktree']} {f['path']}" for f in st["files"][:200])
    return f"Branch: {st['branch']}\n" + (files or "(bersih)")


async def _git_diff(ctx: ToolContext, a: dict) -> str:
    if not (ctx.root / ".git").is_dir():
        return "Proyek bukan repo git."
    r = await ctx.svc.git.diff(ctx.root, ctx.user, path=a.get("path"))
    return clip(r.get("stdout") or "(tidak ada perubahan)")


async def _finish(ctx: ToolContext, a: dict) -> str:
    # Gerbang selesai: semua file kode yang diubah task ini harus lolos cek otomatis. Model kecil sering
    # menyatakan "sudah lengkap" tanpa memverifikasi (kasus nyata: app.py dengan 5 route ganda).
    if ctx.task.get("_finish_blocks", 0) < MAX_FINISH_BLOCKS:
        changed = sorted({p["path"] for p in ctx.svc.ai.proposals(ctx.project_id, "approved", None, ctx.task["id"])
                          if p.get("action") == "write"})
        failures = []
        for rel in changed:
            res = await _check_file(ctx, rel)
            if res is not None and not res[0]:
                failures.append(f"- {rel}:\n{res[1]}")
        if failures:
            ctx.task["_finish_blocks"] = ctx.task.get("_finish_blocks", 0) + 1
            raise ToolError("Belum bisa selesai: file berikut gagal cek otomatis. Perbaiki dulu (tulis ulang file "
                            "utuh dengan write_file bila perlu), lalu panggil finish lagi.\n" + "\n".join(failures))
    ctx.task["_finish"] = {k: a.get(k) for k in ("summary", "limitations", "remaining")}
    return "Selesai."


# ---------------- mode analisis (baca saja: laporan temuan) ----------------
MAX_FINDINGS = 50
FINDING_KINDS = ("bug", "pengembangan")


def _norm_finding(f: Any, i: int) -> dict:
    """Satu temuan analisis dari model. Toleran nama kunci Inggris/Indonesia; nilai dipangkas & divalidasi."""
    if not isinstance(f, dict):
        raise ToolError("Setiap temuan harus objek JSON {kind, file, description, suggestion, ...}")

    def pick(*keys: str) -> str:
        for k in keys:
            v = f.get(k)
            if v not in (None, ""):
                return str(v)
        return ""

    kind = pick("kind", "jenis", "type").lower()
    kind = "pengembangan" if kind.startswith(("peng", "dev", "enh", "feat")) else "bug"
    line_raw = pick("line", "baris")
    line = int(line_raw) if line_raw.strip().lstrip("-").isdigit() else None
    desc = pick("description", "deskripsi", "detail")
    if not desc:
        raise ToolError(f"Temuan #{i} tanpa 'description'")
    sev = pick("severity", "keparahan").upper()[:8] or ("MEDIUM" if kind == "bug" else "")
    return {"id": i, "kind": kind, "file": pick("file", "path", "berkas")[:400], "line": line,
            "title": pick("title", "judul")[:200], "severity": sev,
            "description": desc[:3000], "suggestion": pick("suggestion", "usulan", "fix", "perbaikan")[:3000],
            "effort": pick("effort", "usaha", "dampak", "impact")[:200]}


async def _finish_analysis(ctx: ToolContext, a: dict) -> str:
    """Akhiri task mode analisis dengan laporan terstruktur 3 bagian. TIDAK mengubah file (mode baca saja)."""
    raw = a.get("findings") or a.get("temuan") or []
    if not isinstance(raw, list):
        raise ToolError("'findings' harus array temuan")
    findings = [_norm_finding(f, i) for i, f in enumerate(raw[:MAX_FINDINGS], 1)]
    arch = str(a.get("architecture") or a.get("arsitektur") or "").strip()
    if not arch:
        raise ToolError("Bagian 'architecture' (arsitektur & alur proyek) wajib diisi")
    ctx.task["_analysis"] = {"architecture": arch[:12000], "findings": findings,
                             "summary": str(a.get("summary") or "")[:3000]}
    # Agar jalur laporan yang sudah ada tetap jalan (ringkasan klaim model).
    ctx.task["_finish"] = {"summary": a.get("summary"), "limitations": a.get("limitations"), "remaining": None}
    bugs = sum(1 for f in findings if f["kind"] == "bug")
    return f"Analisis selesai: {len(findings)} temuan ({bugs} bug, {len(findings) - bugs} pengembangan)."


TOOLS: dict[str, Tool] = {t.name: t for t in [
    Tool("project_info", "Ringkasan proyek: bahasa, file build, perintah uji, repo git.", "read", "INSPECTING",
         handler=_project_info),
    Tool("list_dir", "Daftar isi folder (rekursif sampai depth).", "read", "INSPECTING",
         {"path": Arg("string", description="path relatif, kosong = akar"), "depth": Arg("integer")}, handler=_list_dir),
    Tool("read_file", "Baca file dengan nomor baris (maks 400 baris per panggilan).", "read", "INSPECTING",
         {"path": Arg("string", True), "start_line": Arg("integer"), "end_line": Arg("integer")}, handler=_read_file),
    Tool("search", "Cari teks di isi file (content=true) atau nama file (content=false).", "read", "INSPECTING",
         {"query": Arg("string", True), "content": Arg("boolean"), "path": Arg("string")}, handler=_search),
    Tool("update_plan", "Buat rencana kerja SEKALI: steps=[{id, description, files, depends_on, risk, verification, "
         "status}] (status pending|in_progress|done|skipped|failed). Sesudahnya kirim PERUBAHAN saja: "
         "done=[id], status={\"id\": \"in_progress\"}, add=[{description}] — jangan tulis ulang seluruh rencana.",
         "read", "PLANNING",
         {"steps": Arg("array"), "done": Arg("array"), "status": Arg("object"), "add": Arg("array")},
         handler=_update_plan),
    Tool("write_file", "Buat/ganti file utuh. Isi di args.content ATAU blok kode tepat setelah JSON.", "write",
         "EXECUTING", {"path": Arg("string", True), "content": Arg("string"), "reason": Arg("string")},
         handler=_write_file),
    Tool("edit_file", "Ubah sebagian file: args.search (teks lama persis) & args.replace, ATAU blok "
         "SEARCH/REPLACE setelah JSON.", "write", "EXECUTING",
         {"path": Arg("string", True), "search": Arg("string"), "replace": Arg("string"), "reason": Arg("string")},
         handler=_edit_file),
    Tool("delete_file", "Usulkan penghapusan file (selalu butuh persetujuan eksplisit).", "delete", "EXECUTING",
         {"path": Arg("string", True), "reason": Arg("string")}, handler=_delete_file),
    Tool("build_file", "Kompilasi/cek sintaks satu file sumber di sandbox.", "build", "BUILDING",
         {"path": Arg("string", True)}, timeout=900, handler=_build_file),
    Tool("run_file", "Jalankan satu file program di sandbox dan lihat output.", "execute", "TESTING",
         {"path": Arg("string", True), "args": Arg("array"), "stdin": Arg("string")}, timeout=900, handler=_run_file),
    Tool("install_deps", "Pasang dependensi proyek (butuh internet; program biasa TIDAK punya internet). "
         "Tanpa args: dari requirements.txt/pyproject.toml (pip → .venv proyek), package.json (npm), go.mod, "
         "composer.json. packages=[\"flask\", \"requests>=2\"] untuk paket tambahan; kind=python|node|go|php "
         "bila proyek campuran.", "execute", "BUILDING",
         {"packages": Arg("array", description="nama paket tambahan (opsional)"),
          "kind": Arg("string", description="python|node|go|php (opsional)")},
         timeout=3600, handler=_install_deps),
    Tool("list_tests", "Daftar perintah uji yang terdeteksi.", "read", "INSPECTING", handler=_list_tests),
    Tool("run_tests", "Jalankan perintah uji terdeteksi (id dari list_tests; default yang pertama).", "execute",
         "TESTING", {"id": Arg("string")}, timeout=900, handler=_run_tests),
    Tool("git_status", "Status git proyek.", "read", "REVIEWING", handler=_git_status),
    Tool("git_diff", "Diff git (perubahan yang sudah diterapkan).", "read", "REVIEWING",
         {"path": Arg("string")}, handler=_git_diff),
    Tool("finish", "Akhiri task dengan ringkasan, keterbatasan, dan sisa pekerjaan.", "read", "REVIEWING",
         {"summary": Arg("string", True), "limitations": Arg("string"), "remaining": Arg("string")}, handler=_finish,
         modes=("kode",)),
    Tool("finish_analysis", "Akhiri task ANALISIS dengan laporan: architecture (arsitektur & alur), findings "
         "(array temuan; tiap temuan: kind=bug|pengembangan, file, line?, severity/effort, description, suggestion). "
         "Mode analisis TIDAK mengubah file — ini satu-satunya cara menyelesaikan task analisis.", "read", "REVIEWING",
         {"architecture": Arg("string", True), "findings": Arg("array", True), "summary": Arg("string"),
          "limitations": Arg("string")}, handler=_finish_analysis, modes=("analisis",)),
]}


def available(ai_perms: set[str], mode: str = "kode") -> list[Tool]:
    return [t for t in TOOLS.values() if t.perm in ai_perms and mode in t.modes]


async def call(ctx: ToolContext, name: str, args: Any) -> str:
    mode = ctx.task.get("_mode") or "kode"
    tool = TOOLS.get(name)
    if tool is None:
        raise ToolError(f"Tool '{name}' tidak ada. Tool tersedia: "
                        f"{', '.join(t.name for t in available(ctx.ai_perms, mode))}")
    if tool.perm not in ctx.ai_perms:
        raise ToolError(f"Tool '{name}' butuh izin '{tool.perm}' yang tidak dimiliki agen untuk pengguna ini")
    if mode not in tool.modes:
        raise ToolError(f"Tool '{name}' tidak tersedia di mode '{mode}'. "
                        f"Tool tersedia: {', '.join(t.name for t in available(ctx.ai_perms, mode))}")
    clean = tool.validate(args)
    try:
        return await asyncio.wait_for(tool.handler(ctx, clean), tool.timeout)
    except asyncio.TimeoutError:
        raise ToolError(f"Tool '{name}' melebihi batas waktu {int(tool.timeout)} detik")
    except AppError as e:
        raise ToolError(e.message)
    except ValueError as e:
        raise ToolError(str(e))
