"""Pustaka prompt per peran AI Agent (Perencana / Pelaksana / Peninjau).

* Satu file Markdown per prompt di ``agent_prompts/`` (ikut repo, seperti ``model_profiles/``):
    prompt_<peran>_asli.md      prompt asli (bawaan server): tidak bisa diubah/dihapus, bisa disalin
    prompt_<peran>_<nama>.md    prompt buatan pengguna: bisa diubah & dihapus
* Format file: header singkat lalu teks prompt apa adanya (mudah diedit manual, tanpa escape seperti JSON)::

    ---
    nama: Perencana teliti
    peran: planner
    ---
    Isi prompt …

* Setiap peran memilih satu prompt (disimpan di pengaturan agent); tidak memilih = prompt asli.
* File prompt buatan pengguna di-commit & di-push ke GitHub (bila server berada di repo git), memakai git
  yang sama dengan profil model agar tidak bentrok.
"""
from __future__ import annotations

import asyncio
import json
import re
import time
from pathlib import Path

from backend.config import Settings
from backend.core.exceptions import AppError, NotFound
from backend.core.logging import get_logger
from backend.database.db import Database

log = get_logger("prompts")

ROLES = ("planner", "executor", "reviewer")
ROLE_LABEL = {"planner": "Perencana", "executor": "Pelaksana", "reviewer": "Peninjau"}
MAX_TEXT = 8000
MAX_NAME = 60

BUILTIN = {
    "planner": (
        "Pahami tugas dan proyek sebelum bertindak: inspeksi file yang relevan (project_info, list_dir, search, "
        "read_file), lalu susun rencana langkah yang konkret, kecil, dan bisa diverifikasi lewat update_plan. "
        "Bila kamu dipanggil karena eskalasi (model lain gagal berulang), baca error terakhir dengan teliti, "
        "cari akar masalahnya, lalu perbaiki langsung."
    ),
    "executor": (
        "Kerjakan rencana langkah demi langkah. Baca file sebelum mengedit, buat perubahan sekecil mungkin, "
        "lalu verifikasi dengan build_file/run_tests dan perbaiki error sebelum lanjut.\n"
        "- Sebelum menambah fungsi/method baru, baca dulu fungsi yang akan dipanggil dan yang mengembalikan "
        "nilainya (read_file/search): mungkin sudah ada.\n"
        "- Jangan menulis blok SEARCH tanpa read_file TERBARU atas bagian itu; salin teksnya persis.\n"
        "- Perbarui rencana dengan bentuk delta, mis. update_plan {\"done\": [\"2\"], \"status\": "
        "{\"3\": \"in_progress\"}} — jangan menulis ulang seluruh rencana, dan jangan memanggil update_plan "
        "untuk setiap error kecil (cukup saat satu langkah selesai/berganti)."
    ),
    "reviewer": (
        "Bersikap kritis dan teliti. Jangan langsung percaya klaim di riwayat: pastikan perubahan benar-benar "
        "diterapkan, sudah diverifikasi, dan memenuhi tugas. Bila ada masalah, periksa atau perbaiki dengan tool "
        "sebelum memanggil finish."
    ),
}


def builtin_id(role: str) -> str:
    return f"prompt_{role}_asli"


def _slug(name: str) -> str:
    s = re.sub(r"[^a-z0-9]+", "_", name.lower()).strip("_")
    return (s or "kustom")[:40].rstrip("_")


def render(name: str, role: str, text: str) -> str:
    return f"---\nnama: {name}\nperan: {role}\n---\n{text.strip()}\n"


def parse(raw: str) -> tuple[dict, str]:
    """Header ``---`` (kunci: nilai) + isi. File tanpa header = seluruh isi adalah prompt."""
    meta: dict[str, str] = {}
    m = re.match(r"\A---\r?\n(.*?)\r?\n---\r?\n?", raw, re.DOTALL)
    if m:
        for line in m.group(1).splitlines():
            if ":" in line:
                k, v = line.split(":", 1)
                meta[k.strip().lower()] = v.strip()
        raw = raw[m.end():]
    return meta, raw.strip()


class AgentPrompts:
    def __init__(self, settings: Settings, db: Database, profiles=None):
        self.s = settings
        self.db = db
        self.profiles = profiles  # dipinjam git & kuncinya (sinkron GitHub satu antrean)
        self.dir = settings.agent_prompts_dir
        self._write_builtins()

    # ---------- file ----------
    def _write_builtins(self) -> None:
        """Tulis/segarkan file prompt asli dari kode (sumber kebenaran prompt asli adalah server)."""
        try:
            self.dir.mkdir(parents=True, exist_ok=True)
            for role, text in BUILTIN.items():
                p = self.dir / f"{builtin_id(role)}.md"
                content = render(f"{ROLE_LABEL[role]} (asli)", role, text)
                if not p.exists() or p.read_text(encoding="utf-8") != content:
                    p.write_text(content, encoding="utf-8")
        except OSError as e:
            log.warning("Folder prompt agent tidak bisa ditulis (%s): %s", self.dir, e)

    def _path(self, pid: str) -> Path:
        if not re.fullmatch(r"prompt_[a-z]+_[a-z0-9_]+", pid or ""):
            raise NotFound("Prompt tidak ditemukan")
        return self.dir / f"{pid}.md"

    @staticmethod
    def is_builtin(pid: str) -> bool:
        return pid in {builtin_id(r) for r in ROLES}

    def _item(self, p: Path) -> dict | None:
        pid = p.stem
        if self.is_builtin(pid):
            role = pid.split("_")[1]
            return {"id": pid, "role": role, "name": f"{ROLE_LABEL[role]} (asli)", "builtin": True,
                    "text": BUILTIN[role], "file": p.name, "updated_at": None}
        try:
            meta, text = parse(p.read_text(encoding="utf-8"))
        except OSError:
            return None
        role = meta.get("peran") or ""
        if role not in ROLES or not pid.startswith(f"prompt_{role}_") or not text:
            return None
        return {"id": pid, "role": role, "name": (meta.get("nama") or pid)[:MAX_NAME], "builtin": False,
                "text": text, "file": p.name, "updated_at": p.stat().st_mtime}

    def list(self, role: str | None = None) -> list[dict]:
        items = []
        for r in ROLES:  # prompt asli selalu ada walau filenya hilang
            if role in (None, r):
                items.append(self._item(self.dir / f"{builtin_id(r)}.md"))
        if self.dir.is_dir():
            for p in sorted(self.dir.glob("prompt_*.md")):
                if self.is_builtin(p.stem):
                    continue
                it = self._item(p)
                if it and role in (None, it["role"]):
                    items.append(it)
        return items

    def get(self, pid: str) -> dict:
        p = self._path(pid)
        it = self._item(p) if (self.is_builtin(pid) or p.exists()) else None
        if not it:
            raise NotFound("Prompt tidak ditemukan")
        return it

    def text_for(self, role: str, pid: str | None) -> str:
        """Teks prompt untuk peran: prompt pilihan bila masih ada & cocok perannya, selain itu prompt asli."""
        if pid:
            try:
                it = self.get(pid)
                if it["role"] == role:
                    return it["text"]
            except NotFound:
                pass
        return BUILTIN[role]

    @staticmethod
    def _clean(name: str | None, text: str | None) -> tuple[str, str]:
        name = re.sub(r"\s+", " ", (name or "").replace("---", "")).strip()[:MAX_NAME]
        text = (text or "").strip()
        if not name:
            raise AppError("Nama prompt wajib diisi", code="prompt_no_name")
        if not text:
            raise AppError("Isi prompt wajib diisi", code="prompt_empty")
        if len(text) > MAX_TEXT:
            raise AppError(f"Prompt terlalu panjang (maks. {MAX_TEXT} karakter)", code="prompt_too_long")
        return name, text

    def create(self, role: str, name: str, text: str) -> dict:
        if role not in ROLES:
            raise AppError("Peran prompt tidak dikenal", code="bad_prompt_role")
        name, text = self._clean(name, text)
        base = f"prompt_{role}_{_slug(name)}"
        if base == builtin_id(role):
            base += "_salinan"
        pid, n = base, 2
        while (self.dir / f"{pid}.md").exists():
            pid, n = f"{base}_{n}", n + 1
        self.dir.mkdir(parents=True, exist_ok=True)
        self._path(pid).write_text(render(name, role, text), encoding="utf-8")
        self.schedule_sync(pid, f"prompt agent baru: {name}")
        return self.get(pid)

    def update(self, pid: str, name: str | None, text: str | None) -> dict:
        cur = self.get(pid)
        if cur["builtin"]:
            raise AppError("Prompt asli tidak bisa diubah. Salin dulu, lalu ubah salinannya.", code="prompt_builtin")
        name, text = self._clean(name if name is not None else cur["name"], text if text is not None else cur["text"])
        self._path(pid).write_text(render(name, cur["role"], text), encoding="utf-8")
        self.schedule_sync(pid, f"ubah prompt agent: {name}")
        return self.get(pid)

    def delete(self, pid: str) -> dict:
        cur = self.get(pid)
        if cur["builtin"]:
            raise AppError("Prompt asli tidak bisa dihapus", code="prompt_builtin")
        self._path(pid).unlink(missing_ok=True)
        self.schedule_sync(pid, f"hapus prompt agent: {cur['name']}", removed=True)
        return cur

    # ---------- sinkron GitHub ----------
    def _meta_key(self) -> str:
        return "agent_prompts_sync"

    def sync_status(self) -> dict | None:
        row = self.db.one("SELECT value FROM meta WHERE key=?", (self._meta_key(),))
        return json.loads(row["value"]) if row else None

    def _set_sync(self, status: str, message: str) -> None:
        self.db.execute("INSERT OR REPLACE INTO meta(key, value) VALUES(?, ?)", (self._meta_key(), json.dumps(
            {"status": status, "message": message[:300], "at": time.time()})))

    def schedule_sync(self, pid: str, message: str, removed: bool = False) -> None:
        if not self.s.model_profiles_git or self.profiles is None:
            self._set_sync("tidak_aktif", "Sinkron GitHub dimatikan (CS_MODEL_PROFILES_GIT=0)")
            return
        try:
            asyncio.get_running_loop().create_task(self.sync(pid, message, removed))
        except RuntimeError:
            self._set_sync("tertunda", "Belum disinkronkan")

    async def sync(self, pid: str, message: str, removed: bool = False) -> dict | None:
        """Commit file prompt itu saja lalu push. Tidak pernah menarik (pull) kode lain."""
        path = self._path(pid)
        if not (self.s.base_dir / ".git").exists() or not path.is_relative_to(self.s.base_dir):
            self._set_sync("tidak_aktif", "Folder prompt di luar repo git")
            return self.sync_status()
        rel = str(path.relative_to(self.s.base_dir))
        git = self.profiles._git
        async with self.profiles._git_lock:
            if removed:
                await git("rm", "-q", "--cached", "--ignore-unmatch", "--", rel)
            else:
                code, out = await git("add", "--", rel)
                if code:
                    self._set_sync("gagal", f"git add: {out}")
                    return self.sync_status()
            code, out = await git("commit", "-q", "-m", f"chore(agent-prompts): {message}", "--", rel)
            if code and "nothing" not in out and "no changes" not in out:
                self._set_sync("gagal", f"git commit: {out}")
                return self.sync_status()
            code, out = await git("push", "-q", "origin", "HEAD", timeout=120)
            if code:
                self._set_sync("gagal", "Tersimpan di server, belum ter-push ke GitHub: " + out)
                log.warning("Push prompt %s gagal: %s", pid, out)
            else:
                self._set_sync("ok", "Tersimpan di server & GitHub")
        return self.sync_status()
