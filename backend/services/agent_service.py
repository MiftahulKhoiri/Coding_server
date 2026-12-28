"""AI Coding Agent: task persisten dengan loop Understand → Inspect → Plan → Execute → Test → Review → Report.

* Model (lokal llama-server atau online) memilih SATU tool per langkah dalam format JSON. Format ini
  sengaja tidak bergantung pada fitur "tool calling" penyedia agar model lokal kecil juga bisa.
* Semua aksi lewat ``agent_tools`` (izin = irisan hak pengguna & peran 'ai'); perubahan file menjadi
  proposal di Approval Center; eksekusi lewat ExecutionService (antrean, sandbox fail-closed).
* Task, rencana, log event, dan checkpoint percakapan disimpan di SQLite. Server restart → task
  yang sedang berjalan menjadi PAUSED (bukan hilang) dan bisa dilanjutkan dari checkpoint.
* Laporan akhir dibangun server dari data nyata (proposal, hasil eksekusi); ringkasan dari model
  ditandai sebagai teks buatan AI.
"""
from __future__ import annotations

import asyncio
import json
import re
import time
import uuid
from dataclasses import dataclass, field
from pathlib import Path

from backend.config import Settings
from backend.core.exceptions import AppError, Conflict, Forbidden, NotFound
from backend.core.logging import get_logger
from backend.core.permissions import intersect_for_ai
from backend.database.db import Database
from backend.services import agent_tools, ai_providers
from backend.services.agent_tools import NeedsApproval, ToolContext, ToolError
from backend.services.ai_fallback import is_quota_error
from backend.services.context_snapshot import ContextStore

log = get_logger("agent")

ACTIVE = {"PENDING", "PLANNING", "INSPECTING", "EXECUTING", "BUILDING", "TESTING", "REVIEWING", "FIXING"}
TERMINAL = {"COMPLETED", "FAILED", "CANCELLED"}
STATUSES = ACTIVE | TERMINAL | {"PAUSED", "WAITING_APPROVAL"}
CONTEXT_BUDGET = 48_000   # anggaran karakter bila ukuran konteks model TIDAK diketahui (fallback aman)
MAX_CONTEXT_BUDGET = 400_000  # batas atas anggaran untuk model berkonteks sangat besar (online)
# Pemangkasan riwayat dengan histeresis: baru dipangkas bila melewati COMPACT_TRIGGER × anggaran, lalu sekaligus
# sampai COMPACT_TARGET × anggaran dan hasilnya DIBEKUKAN di riwayat task. Langkah berikutnya hanya menambah pesan
# di belakang, jadi awalan (prefix) prompt tetap sama dan cache prompt llama.cpp terpakai.
COMPACT_TRIGGER = 0.85
COMPACT_TARGET = 0.60
SERVER_INFO_TTL = 20.0         # dtk: info llama-server (slot, n_ctx) ditanyakan ulang; /props lokal sangat murah
SERVER_INFO_TTL_OTHER = 300.0  # dtk: server lain / info yang tadi gagal diambil
CHARS_PER_TOKEN = 3       # perkiraan aman untuk kode/teks campuran (Qwen ±3,5–4 karakter per token)
_CTX_ERR = re.compile(r"exceeds? the (?:available )?context|context size|context length", re.I)
_CTX_SIZE = re.compile(r"context (?:size|length)\D{0,20}(\d{3,7})", re.I)
KEEP_RECENT = 6           # hasil tool terakhir yang tidak dipangkas
TPM_MIN_TOKENS = 2500     # batas token/menit penyedia di bawah ini tidak cukup untuk agent → pakai model cadangan
TRANSIENT_WAITS = (5.0, 15.0, 30.0)  # jeda coba ulang saat koneksi ke model putus sesaat
MAX_PARSE_FAILS = 3
FREE_PLAN_UPDATES = 8      # update_plan yang tidak dihitung sebagai langkah
ESCALATE_AFTER_PARSE = 2  # balasan salah format berturut-turut sebelum eskalasi ke model yang lebih kuat
ESC_STEPS = 3             # langkah yang dikerjakan model eskalasi sebelum kembali ke peran normal
MAX_REVIEWS = 2           # peninjauan sebelum finish (mencegah loop tinjau tanpa akhir)
MAX_DIFF_REVIEWS = 2      # tinjau-diff-sendiri sebelum finish (diulang bila ada perubahan baru setelahnya)
DIFF_REVIEW_CHARS = 12_000
ACT_TEXT = 40_000          # karakter maks. teks model/kode/output yang dikirim ke layar Live aplikasi
ACT_FILE = 120_000         # ukuran maks. isi file yang ditampilkan di editor Live
FILE_TOOLS = {"write_file", "edit_file", "read_file"}
ROLE_LABEL = {"planner": "Perencana", "executor": "Pelaksana", "reviewer": "Peninjau", "online": "Online",
              "peneliti": "Peneliti"}
ESC_LEVEL = {"planner": 1, "online": 2}
# Instruksi peran dikirim sebagai pesan di AKHIR riwayat (bukan di system prompt) saat peran berganti, supaya
# system prompt sama untuk semua peran dan prefix (cache prompt) tidak berubah saat Perencana↔Pelaksana↔Peninjau.
ROLE_NOTE = "[peran] "
TOOL_RESPONSE_OPEN, TOOL_RESPONSE_CLOSE = "<tool_response>\n", "\n</tool_response>"
# Hasil satu putaran _next_call di _loop
_RUN, _AGAIN, _STOP = "run", "again", "stop"

REVIEW_PROMPT = """[peninjau] Agen mengusulkan task SELESAI. Kamu sekarang PENINJAU yang teliti.
Periksa riwayat di atas: apakah tugas benar-benar terpenuhi? Apakah perubahan sudah diterapkan (bukan
hanya diusulkan) dan sudah diverifikasi (build/test) bila memungkinkan? Adakah error yang tersisa atau
klaim yang tidak didukung hasil tool?
- Bila semuanya benar: panggil finish (perbaiki ringkasan/keterbatasan bila perlu).
- Bila belum: panggil tool untuk memeriksa atau memperbaiki (mis. read_file, run_tests, edit_file).
Balas dengan format JSON tool seperti biasa."""

DIFF_REVIEW_PROMPT = """[cek diff] Sebelum task dinyatakan selesai, baca ulang SEMUA perubahan yang kamu buat di
task ini (diff gabungan di bawah). Periksa dengan teliti:
- apakah setiap perubahan memang diperlukan untuk tugas, dan tidak ada yang terlewat;
- tidak ada kode yang terhapus tanpa sengaja, sisa debug (print/console.log), TODO palsu, atau isi yang disingkat;
- sintaks, impor, dan nama yang dipakai konsisten di semua file;
- proposal yang masih menunggu persetujuan disebut di ringkasan finish.
Bila ada masalah: perbaiki dengan tool (edit_file/write_file) lalu verifikasi lagi. Bila semuanya benar: panggil
finish lagi (boleh memperbaiki ringkasan/keterbatasan). Balas dengan format JSON tool seperti biasa.

{diff}"""

SYSTEM_PROMPT = """Kamu adalah AI Coding Agent di CODING_SERVER (Raspberry Pi 5). Kamu bekerja pada SATU proyek
nyata dan hanya bisa bertindak lewat tool di bawah. Jangan pernah mengarang isi file: baca dulu.

Alur kerja: pahami tugas → inspeksi proyek (project_info, list_dir, search, read_file) → buat rencana
(update_plan) → ubah file seperlunya (edit_file untuk perubahan kecil, write_file untuk file baru) →
verifikasi (build_file / run_file / run_tests) → bila gagal, baca error, cari akar masalah, perbaiki,
ulangi verifikasi → perbarui status rencana → finish.

Aturan:
- Setiap balasan berisi TEPAT SATU objek JSON dalam blok ```json:
  {{"thought": "alasan singkat", "tool": "nama_tool", "args": {{...}}}}
- Hanya SATU tool per balasan; jangan menulis beberapa blok JSON sekaligus.
- Untuk write_file/edit_file, JANGAN taruh isi file di dalam JSON. Tulis isi file di blok kode TERPISAH
  tepat setelah blok json (JSON hanya berisi path & reason). Untuk edit_file pakai format:
<<<<<<< SEARCH
teks lama persis (sertakan baris di sekitarnya agar unik, mis. nama fungsinya)
=======
teks baru
>>>>>>> REPLACE
- Perubahan file menjadi proposal; bisa saja menunggu persetujuan pengguna. Jangan menyingkat isi
  file dengan "...".
- Buat perubahan sekecil mungkin, jangan ubah hal yang tidak diminta, jangan hapus file kecuali diminta.
- Jangan mengaku tes lulus tanpa menjalankannya. Bila tidak bisa diverifikasi, katakan di finish.
- Program yang dijalankan (run_file/run_tests) TIDAK punya internet. Untuk memasang paket/library
  JANGAN menulis skrip installer (pip/npm/subprocess); tulis dulu daftar dependensinya
  (requirements.txt / package.json / go.mod / composer.json) lalu panggil install_deps. Paket Python
  dipasang ke .venv proyek dan otomatis dipakai oleh run_file & run_tests.
- Setiap selesai mengubah file kode (.py, .js, .c, …), jalankan build_file untuk file itu dan perbaiki
  error yang muncul SEBELUM lanjut. Untuk menambah kode ke file yang sudah ada, baca dulu isinya:
  jangan menambahkan fungsi/route yang sudah ada (duplikat).

Tool yang tersedia untukmu:
{tools}
"""


ANALYSIS_SYSTEM_PROMPT = """Kamu AI Peneliti kode di CODING_SERVER. Tugasmu MEMAHAMI proyek, bukan mengubahnya.

MODE ANALISIS = BACA SAJA. Kamu tidak punya tool untuk menulis/mengubah/menghapus file, menjalankan, atau menguji
kode — jangan memintanya. Pahami proyek lewat project_info, list_dir, read_file, search, list_tests, git_status,
git_diff, lalu susun temuan.

Setiap balasan tepat satu blok ```json berisi {{"thought": "alasan singkat", "tool": "nama_tool", "args": {{...}}}}.
Hanya SATU tool per balasan.

Cara kerja:
- Mulai dari project_info, lalu telusuri file penting (read_file/search) sampai kamu paham struktur & alurnya.
- Kumpulkan temuan sambil membaca; JANGAN menebak tanpa membuka file. Sebut file + nomor baris yang nyata.
- update_plan boleh dipakai untuk menata langkah penelusuran (opsional).
- Bila sudah cukup paham, panggil finish_analysis dengan laporan 3 bagian:
  1) architecture: struktur & alur proyek (modul utama, bagaimana bagian saling terhubung).
  2) findings jenis "bug": tiap item sertakan file, line, severity (HIGH/MEDIUM/LOW), description, suggestion.
  3) findings jenis "pengembangan": peluang pengembangan; sertakan description, suggestion, dan effort (perkiraan usaha).
- Jangan mengarang temuan untuk memenuhi jumlah; laporkan apa adanya. Kalau ragu suatu hal bug, jelaskan di description.

Tool yang tersedia untukmu:
{tools}
"""


def _now() -> float:
    return time.time()


def tools_text(ai_perms: set[str], mode: str = "kode") -> str:
    def sig(t) -> str:
        return ", ".join(k + ("" if a.required else "?") + ": " + a.type for k, a in t.args.items())

    return "\n".join(f"- {t.name}({sig(t)}): {t.description}" for t in agent_tools.available(ai_perms, mode))


def system_prompt(ai_perms: set[str], mode: str = "kode") -> str:
    base = ANALYSIS_SYSTEM_PROMPT if mode == "analisis" else SYSTEM_PROMPT
    return base.format(tools=tools_text(ai_perms, mode))


_STR_KEYS = ("thought", "path", "content", "search", "replace", "query", "id", "summary", "limitations",
             "remaining", "reason", "stdin")
_END_OF_VALUE = re.compile(r'"\s*(?:,\s*"[A-Za-z_]+"\s*:|})')
_ESCAPES = {"n": "\n", "t": "\t", "r": "\r", '"': '"', "\\": "\\", "/": "/", "b": "\b", "f": "\f"}


def _lenient_string(text: str, key: str) -> tuple[str, int] | None:
    """Nilai string untuk key, toleran terhadap baris baru mentah & tanda kutip tak ter-escape di dalamnya.
    Nilai dianggap berakhir pada tanda kutip yang diikuti ', "key":' atau '}'."""
    m = re.search(r'"' + key + r'"\s*:\s*"', text)
    if not m:
        return None
    i, n = m.end(), len(text)
    out: list[str] = []
    while i < n:
        ch = text[i]
        if ch == "\\" and i + 1 < n:
            nx = text[i + 1]
            if nx == "u" and re.match(r"[0-9a-fA-F]{4}", text[i + 2:i + 6]):
                out.append(chr(int(text[i + 2:i + 6], 16)))
                i += 6
                continue
            out.append(_ESCAPES.get(nx, "\\" + nx))
            i += 2
            continue
        if ch == '"' and _END_OF_VALUE.match(text, i):
            return "".join(out), i + 1
        out.append(ch)
        i += 1
    return None


# Akhir nilai "content" yang ditulis model kecil dengan gaya Python, mis. ...\n''', reason="...")
# atau ..."}} ; penutup string boleh ''' / """ / ".
_Q = r"""(?:'''|\"\"\"|")"""
_CONTENT_START = re.compile(r'"content"\s*:\s*' + _Q)
_CONTENT_END = re.compile(_Q + r'\s*,\s*"?reason"?\s*[:=]|' + _Q + r"\s*}\s*}?\s*\)?\s*(?:```)?\s*$")


def _decode_escapes(raw: str) -> str:
    out, i = [], 0
    while i < len(raw):
        if raw[i] == "\\" and i + 1 < len(raw):
            nx = raw[i + 1]
            if nx == "u" and re.match(r"[0-9a-fA-F]{4}", raw[i + 2:i + 6]):
                out.append(chr(int(raw[i + 2:i + 6], 16)))
                i += 6
                continue
            out.append(_ESCAPES.get(nx, "\\" + nx))
            i += 2
            continue
        out.append(raw[i])
        i += 1
    return "".join(out)


def _recover_content(text: str) -> tuple[str, int] | None:
    """Selamatkan isi file dari args.content yang bukan JSON valid (jangan dibuang diam-diam).

    Batas akhir = kemunculan TERAKHIR penutup string sebelum `reason` / akhir objek, karena isi file
    sendiri boleh memuat ''' atau tanda kutip. Escape JSON (backslash-n, backslash-kutip) di-decode
    bila isinya memakai escape, bukan baris baru asli."""
    m = _CONTENT_START.search(text)
    if not m:
        return None
    ends = list(_CONTENT_END.finditer(text, m.end()))
    if not ends:
        return None
    cut = ends[-1]
    raw = text[m.end():cut.start()]
    if raw.count("\\n") > raw.count("\n"):
        raw = _decode_escapes(raw)
    if not raw.strip():
        return None
    return raw, cut.end()


def _lenient_call(text: str) -> tuple[dict, int] | None:
    m = re.search(r'"tool"\s*:\s*"([A-Za-z_]+)"', text)
    if not m:
        return None
    obj: dict = {"tool": m.group(1), "args": {}}
    end = m.end()
    for key in _STR_KEYS:
        got = _lenient_string(text, key)
        if got is None and key == "content" and obj["tool"] == "write_file":
            got = _recover_content(text)
        if got is not None:
            (obj if key == "thought" else obj["args"])[key] = got[0]
            end = max(end, got[1])
    if obj["tool"] == "write_file" and "reason" not in obj["args"]:
        r = re.search(r'reason"?\s*[:=]\s*"([^"\n]{0,300})"', text)
        if r:
            obj["args"]["reason"] = r.group(1)
    close = text.find("}", end)
    return obj, (close + 1 if close >= 0 else end)


def extract_call(text: str) -> tuple[dict, str | None]:
    """Ambil objek JSON pertama (utamakan blok ```json) + blok kode pertama SETELAH JSON."""
    candidates: list[tuple[int, int]] = []
    for m in re.finditer(r"```(?:json|JSON)\s*\n(.*?)```", text, re.S):
        candidates.append((m.start(1), m.end()))
    dec = json.JSONDecoder()
    obj, end = None, None
    for start, fence_end in candidates:
        try:
            o, _ = dec.raw_decode(text[start:].lstrip())
            if isinstance(o, dict):
                obj, end = o, fence_end
                break
        except json.JSONDecodeError:
            continue
    if obj is None:
        for m in re.finditer(r"\{", text):
            try:
                o, n = dec.raw_decode(text[m.start():])
            except json.JSONDecodeError:
                continue
            if isinstance(o, dict) and "tool" in o:
                obj, end = o, m.start() + n
                break
    if obj is None:
        # JSON rusak (biasanya isi file di dalam string tanpa escape yang benar): coba baca secara toleran
        lenient = _lenient_call(text)
        if lenient is not None:
            obj, end = lenient
    if obj is None or not isinstance(obj.get("tool"), str):
        raise ValueError("Balasan tidak berisi objek JSON dengan field \"tool\"")
    code = None
    rest = text[end:]
    m = re.search(r"```[^\n`]*\n(.*?)```", rest, re.S)
    if m:
        code = m.group(1)
    else:
        sr = re.search(r"^<{5,9} ?SEARCH", rest, re.M)
        if sr:
            # SEARCH/REPLACE tanpa pagar ``` (gaya gpt-oss & model kecil yang lupa membungkus)
            code = rest[sr.start():].strip("\n") + "\n"
        else:
            m = re.search(r"```[^\n`]*\n(.*)$", rest, re.S)
            if m and m.group(1).strip():
                code = m.group(1)  # pagar penutup lupa ditulis / jawaban terpotong
    return obj, code


# Potongan stream yang masih dibaca (tanpa dipakai) setelah tool call lengkap, sebelum stream diputus.
EARLY_STOP_GRACE_CHUNKS = 8
_TOOL_JSON_START = re.compile(r'\{\s*"(?:thought|tool)"\s*:')


def call_complete(text: str) -> bool:
    """True bila jawaban model sudah memuat satu tool call LENGKAP (JSON ketat + blok kode yang dibutuhkan).

    Model lokal kecil sering terus menulis setelah JSON pertama (mengarang hasil tool & langkah berikutnya)
    sampai max_tokens habis; di Pi 5 (±2 token/dtk) itu bisa memakan belasan menit per langkah. Agent hanya
    memakai tool call PERTAMA, jadi stream boleh dihentikan begitu ini True."""
    if '"tool"' not in text:
        return False
    dec = json.JSONDecoder()
    obj, end = None, None
    for m in re.finditer(r"```(?:json|JSON)\s*\n", text):
        try:
            o, n = dec.raw_decode(text[m.end():])
        except json.JSONDecodeError:
            continue
        if isinstance(o, dict) and isinstance(o.get("tool"), str):
            close = text.find("```", m.end() + n)
            if close < 0:
                return False  # tunggu pagar penutup blok json
            obj, end = o, close + 3
            break
    if obj is None:
        for m in _TOOL_JSON_START.finditer(text):
            try:
                o, n = dec.raw_decode(text[m.start():])
            except json.JSONDecodeError:
                continue
            if isinstance(o, dict) and isinstance(o.get("tool"), str):
                obj, end = o, m.start() + n
                break
    if obj is None:
        return False
    args = obj.get("args") if isinstance(obj.get("args"), dict) else {}
    tool = obj["tool"]
    needs_code = ((tool == "write_file" and args.get("content") is None)
                  or (tool == "edit_file" and (args.get("search") is None or args.get("replace") is None)))
    if not needs_code:
        return True
    rest = text[end:]
    return re.search(r"```[^\n`]*\n.*?```", rest, re.S) is not None


def answer_or_reasoning(text: str, reasoning: str) -> str:
    """Jawaban yang dipakai agen. Beberapa model (gpt-oss di Groq) kadang menaruh JSON tool di AKHIR isi pikiran
    (reasoning) dan membiarkan jawaban kosong: ambil JSON itu dari reasoning bila jawaban tidak berisi tool call."""
    if '"tool"' in text or not reasoning or '"tool"' not in reasoning:
        return text
    dec = json.JSONDecoder()
    starts = [m.start() for m in _TOOL_JSON_START.finditer(reasoning)]
    for st in reversed(starts):  # JSON terakhir yang lengkap (ketat, bukan toleran) & berisi "tool"
        try:
            obj, n = dec.raw_decode(reasoning[st:])
        except json.JSONDecodeError:
            continue
        if isinstance(obj, dict) and isinstance(obj.get("tool"), str):
            cand = reasoning[st:st + n]
            return (cand + ("\n" + text if text.strip() else "")).strip()
    return text


def continuation_prompt(path: str) -> str:
    """Permintaan lanjutan bila write_file dipanggil tanpa isi (dipakai agen & Uji Model)."""
    return (f"[lanjutan] JSON-mu memanggil write_file untuk {path} tetapi isinya belum ada. "
            f"Balas SEKARANG hanya dengan isi LENGKAP file {path} di dalam satu blok kode ```, tanpa JSON "
            f"dan tanpa penjelasan.")


def parse_continuation(text: str) -> str | None:
    """Isi file dari jawaban lanjutan: blok kode pertama yang bukan tool call, atau teks apa adanya."""
    content = None
    for m in re.finditer(r"```([^\n`]*)\n(.*?)```", text, re.S):
        body = m.group(2)
        if body.lstrip().startswith("{") and '"tool"' in body:  # model malah mengirim tool call lagi
            continue
        content = body
        break
    if content is None and "```" not in text and '"tool"' not in text and text.strip():
        content = text.strip("\n") + "\n"  # tanpa pagar kode: pakai teks apa adanya
    return content if content and content.strip() else None


@dataclass
class _ModelRequest:
    """Satu permintaan ke model: pesan & parameter yang PERSIS dikirim (bisa dikecilkan sebelum percobaan ulang)."""
    messages: list[dict]
    temp: float | None
    max_tok: int | None
    extra: dict | None
    wrap: bool = False  # pesan user sesudah tugas dibungkus <tool_response> (wrap_tool_responses)


def _approx_tokens(messages: list[dict]) -> int:
    return sum(len(str(m.get("content") or "")) for m in messages) // 4


def _fmt_int(n: int) -> str:
    return f"{int(n):,}".replace(",", ".")


def _chars(messages: list[dict]) -> int:
    return sum(len(str(m.get("content") or "")) for m in messages)


def wrap_tool_responses(messages: list[dict]) -> list[dict]:
    """Bungkus pesan user SESUDAH tugas (hasil tool, instruksi peran/peninjau, dst.) dengan <tool_response>.

    Templat chat Qwen3.5 merender jawaban assistant SETELAH "pertanyaan user terakhir" dengan blok
    ``<think>…</think>`` persis seperti saat dibuat, dan jawaban SEBELUMNYA tanpa blok itu. Karena setiap hasil tool
    dikirim sebagai pesan user, semua jawaban lama dulu dirender berbeda → cache prompt llama.cpp hilang tepat di
    awal jawaban terakhir (semua token jawaban diproses ulang tiap langkah). Pesan user berbentuk
    ``<tool_response>…</tool_response>`` tidak dihitung sebagai pertanyaan oleh templat itu, jadi pertanyaan
    terakhir tetap pesan tugas dan prefix tidak berubah. Hanya dipakai bila templat server memang begitu."""
    out = []
    for i, m in enumerate(messages):
        c = m.get("content")
        if (i >= 2 and m.get("role") == "user" and isinstance(c, str)
                and not (c.startswith("<tool_response>") and c.endswith("</tool_response>"))):
            m = dict(m, content=TOOL_RESPONSE_OPEN + c + TOOL_RESPONSE_CLOSE)
        out.append(m)
    return out


def unwrap_tool_response(content: str) -> str:
    if content.startswith(TOOL_RESPONSE_OPEN) and content.endswith(TOOL_RESPONSE_CLOSE):
        return content[len(TOOL_RESPONSE_OPEN):-len(TOOL_RESPONSE_CLOSE)]
    return content


def role_note(role: str, text: str) -> str:
    return f"{ROLE_NOTE}Peran sekarang: {ROLE_LABEL.get(role, role)}\n{text}".rstrip()


class _LiveStream:
    """Jawaban satu langkah model yang sedang di-stream: potongan jawaban/pikiran + status layar Live.

    Keadaan bertahan antar percobaan ulang (setelah konteks dipangkas), sama seperti variabel lokal dulu."""

    def __init__(self, agent: "AgentService", task_id: str, live: dict, prov, target: tuple[str, str], role: str):
        self.agent, self.task_id, self.live, self.prov, self.role = agent, task_id, live, prov, role
        self.cid, self.model = target
        self.parts: list[str] = []
        self.rparts: list[str] = []  # isi pikiran (reasoning) — cadangan bila JSON tool ditaruh di sana
        live["_parts"] = self.parts  # jawaban penuh sejauh ini (untuk editor Live)
        self.thinking = 0
        self.pushed = 0.0
        self.waited = False  # sempat menunggu batas penyedia → kembalikan status saat jawaban mulai mengalir
        self.first = True
        self.stop_early = not live.get("_target_path")  # lanjutan isi file: tidak ada JSON, biarkan selesai
        self.extra_chunks = -1  # >=0: tool call sudah lengkap; sisa potongan diabaikan, stream diputus setelah tenggang

    def note(self, m: str) -> None:
        self.waited = True
        self.agent._update(self.task_id, current_op=m, last_activity=_now())

    def progress(self, p: dict) -> None:
        """Progres llama-server membaca konteks (return_progress): tampil di Live agar menunggu lama tidak
        terlihat hang. Dikirim maks. 1x/detik."""
        total, done, cache = (int(p.get(k) or 0) for k in ("total", "processed", "cache"))
        if total <= 0:
            return
        pct = max(0, min(100, round(done * 100 / total)))
        live = self.live
        live["prompt_progress"] = {"percent": pct, "total": total, "processed": done, "cache": cache}
        now = time.time()
        if now - self.pushed < 1.0 and pct < 100:
            return
        self.pushed = now
        self.waited = True  # status kembali ke "sedang menjawab" saat token pertama keluar
        cached = f", cache {_fmt_int(cache)}" if cache else ""
        self.agent._update(self.task_id, current_op=f"Memproses konteks {pct}% ({_fmt_int(total)} token{cached})",
                           last_activity=_now())

    def _answering(self) -> str:
        return f"{ROLE_LABEL.get(self.role, self.role)} ({self.model}) sedang menjawab…"

    async def collect(self, req: _ModelRequest) -> None:
        self.agent._snapshot_context(self.task_id, self.live, req.messages, self.model, self.role, req.temp,
                                     req.max_tok, req.extra)
        tok = ai_providers.prompt_progress_note.set(self.progress)
        try:
            async for kind, text in self.prov.stream_chat(self.model, req.messages, req.temp, req.max_tok, req.extra):
                if self._chunk(kind, text, time.time()):
                    return
        finally:
            ai_providers.prompt_progress_note.reset(tok)

    def _chunk(self, kind: str, text: str, now: float) -> bool:
        """Proses satu potongan; True = putuskan stream (model terus mengarang setelah tool call lengkap)."""
        live = self.live
        if self.extra_chunks >= 0:
            # Tenggang kecil agar statistik akhir penyedia (timings) tetap terbaca bila model memang
            # berhenti; bila terus menulis (mengarang langkah berikutnya), stream diputus.
            self.extra_chunks += 1
            if self.extra_chunks > EARLY_STOP_GRACE_CHUNKS:
                live["stopped_early"] = True
                return True
            return False
        if self.waited or self.first:
            self.waited = self.first = False
            self.agent._update(self.task_id, current_op=self._answering(), last_activity=_now())
        if now - self.pushed >= 1.0:  # dorong progres token ke pemantau WebSocket, maks. 1x/detik
            self.pushed = now
            self.agent._notify(self.task_id)
        if live["first_token_s"] is None:
            live["first_token_s"] = round(now - live["started"], 1)
        if kind == "delta":
            self._delta(text)
        else:
            self.rparts.append(text)
            self.thinking += max(1, len(text) // 4)
            live["phase"] = "thinking"
            live["reasoning_tokens"] = self.thinking
        live["text"] = (live["text"] + text)[-1500:]
        gen = now - live["started"] - (live["first_token_s"] or 0)
        if gen > 0.5:
            live["tps"] = round((live["tokens"] + live["reasoning_tokens"]) / gen, 2)
        self.agent.svc.ai.touch(self.cid, self.model)
        return False

    def _delta(self, text: str) -> None:
        live = self.live
        self.parts.append(text)
        if live["phase"] != "writing":  # pisahkan jawaban dari isi pikiran
            live["text"] = ""
        live["phase"] = "writing"
        live["tokens"] += max(1, len(text) // 4)
        if self.stop_early and ("}" in text or "`" in text) and call_complete("".join(self.parts)):
            self.extra_chunks = 0  # sisa teks hanya karangan model: tidak dipakai


@dataclass
class _LoopState:
    """Status kerja satu putaran _loop (dulu variabel lokal di _loop)."""
    task_id: str
    user: dict
    row: dict
    root: Path
    ai_perms: set
    task: dict
    messages: list[dict]
    steps_used: int
    pending_call: dict | None
    fail_limit: int
    parse_fails: int = 0
    last_failed_run: bool = False
    # error tool yang sama berturut-turut (model terjebak mengulang)
    same_err: dict = field(default_factory=lambda: {"sig": None, "n": 0})

    def extra(self, pc: dict | None = None) -> dict:
        return AgentService._checkpoint_extra(self.task, pc)


class AgentService:
    def __init__(self, settings: Settings, db: Database, services_ref):
        self.s = settings
        self.db = db
        self._svc_ref = services_ref  # callable -> Services (hindari import melingkar)
        self._sem = asyncio.Semaphore(max(1, settings.agent_max_concurrent))
        self._tasks: dict[str, asyncio.Task] = {}
        self._pause: set[str] = set()
        self._pause_now: set[str] = set()  # jeda segera: panggilan model yang sedang berjalan dihentikan
        # Proses model yang sedang berjalan per task (di memori, tidak disimpan): tahap, token, teks terakhir.
        self._live: dict[str, dict] = {}
        # Aktivitas terakhir per task untuk layar "Live" aplikasi (tool yang sedang/terakhir dijalankan, di memori).
        self._activity: dict[str, dict] = {}
        self._act_seq = 0
        # Konteks ASLI yang dikirim ke model pada panggilan terakhir per task (layar "Membaca konteks").
        self.contexts = ContextStore("agent")
        # Pemantau WebSocket per task: dibangunkan setiap ada event/perubahan status (tanpa polling klien).
        self._watchers: dict[str, set[asyncio.Event]] = {}
        # task -> id_slot llama.cpp tetap (cache prompt task tetap di slot yang sama)
        self._slots: dict[str, int] = {}

    def watch(self, task_id: str) -> asyncio.Event:
        ev = asyncio.Event()
        self._watchers.setdefault(task_id, set()).add(ev)
        return ev

    def unwatch(self, task_id: str, ev: asyncio.Event) -> None:
        s = self._watchers.get(task_id)
        if s:
            s.discard(ev)
            if not s:
                self._watchers.pop(task_id, None)

    def _notify(self, task_id: str) -> None:
        evs = self._watchers.get(task_id)
        if not evs:
            return
        try:
            loop = asyncio.get_running_loop()
        except RuntimeError:
            loop = None
        for ev in list(evs):
            ev_loop = getattr(ev, "_loop", None)
            if loop is not None and (ev_loop is None or ev_loop is loop):
                ev.set()
            elif ev_loop is not None:  # dipanggil dari thread lain
                ev_loop.call_soon_threadsafe(ev.set)

    def recover(self) -> None:
        """Pemulihan saat server mulai (lifespan): task yang sedang berjalan saat server mati menjadi PAUSED,
        tidak dihapus diam-diam. Tidak di konstruktor agar sekadar mengimpor aplikasi tidak menjeda task aktif."""
        self.db.execute(
            "UPDATE agent_tasks SET status='PAUSED', current_op='Server dimulai ulang; lanjutkan untuk meneruskan "
            "dari checkpoint', updated_at=? WHERE status IN (%s)" % ",".join("?" * len(ACTIVE)),
            (_now(), *sorted(ACTIVE)),
        )

    @property
    def svc(self):
        return self._svc_ref()

    # ---------- penyimpanan ----------
    def _row(self, task_id: str) -> dict:
        row = self.db.one("SELECT * FROM agent_tasks WHERE id=?", (task_id,))
        if not row:
            raise NotFound("Task agen tidak ditemukan")
        return row

    def _owned(self, task_id: str, user: dict) -> dict:
        row = self._row(task_id)
        if row["user_id"] != user["id"] and "admin" not in user["perms"]:
            raise NotFound("Task agen tidak ditemukan")
        return row

    def _update(self, task_id: str, **f) -> None:
        f["updated_at"] = _now()
        cols = ", ".join(f"{k}=?" for k in f)
        self.db.execute(f"UPDATE agent_tasks SET {cols} WHERE id=?", (*f.values(), task_id))
        self._notify(task_id)

    def _event(self, task_id: str, kind: str, data: dict) -> None:
        self.db.execute("INSERT INTO agent_events(task_id, ts, kind, data) VALUES(?,?,?,?)",
                        (task_id, _now(), kind, json.dumps(data, ensure_ascii=False, default=str)[:60_000]))
        self._notify(task_id)

    def public(self, row: dict, detail: bool = False) -> dict:
        out = {k: row.get(k) for k in ("id", "user_id", "project_id", "title", "description", "mode", "status", "stage",
                                       "progress", "current_op", "connection_id", "model", "error", "max_steps",
                                       "steps_used", "created_at", "started_at", "updated_at", "finished_at",
                                       "last_activity")}
        out["auto_apply"] = bool(row.get("auto_apply"))
        out["context_rev"] = self.contexts.rev(row["id"])  # penanda kecil saja; isi konteks lewat /context
        end = row.get("finished_at") or (_now() if row.get("status") not in TERMINAL else row.get("updated_at"))
        out["duration"] = round(end - row["started_at"], 1) if row.get("started_at") and end else None
        pend = self.db.one("SELECT COUNT(*) AS n FROM ai_proposals WHERE task_id=? AND status='pending'", (row["id"],))
        out["pending_proposals"] = pend["n"] if pend else 0
        live = self._live.get(row["id"])
        out["live"] = ({k: v for k, v in live.items() if not k.startswith("_")} | {
                           "elapsed": round(time.time() - live["started"], 1)}
                       if live and row.get("status") not in TERMINAL else None)
        if detail:
            out["plan"] = json.loads(row.get("plan") or "[]")
            out["report"] = json.loads(row["report"]) if row.get("report") else None
            out["activity"] = self.activity(row["id"]) if row.get("status") not in TERMINAL else None
        return out

    def activity(self, task_id: str) -> dict | None:
        """Apa yang sedang dikerjakan agen SAAT INI, untuk layar Live (editor/terminal) di aplikasi.

        kind="model": model sedang menjawab (text = jawaban sejauh ini, reasoning = isi pikiran terakhir,
        target_path = file yang isinya sedang ditulis). kind="tool": tool sedang/terakhir dijalankan
        (args, code = blok kode dari model, process_id = job eksekusi untuk stream terminal, output, file = isi file)."""
        live = self._live.get(task_id)
        if live:
            parts = live.get("_parts") or []
            text = "".join(parts)
            return {"id": live.get("_act_id", 0), "kind": "model", "phase": live.get("phase"), "role": live.get("role"),
                    "model": live.get("model"), "started": live.get("started"), "tokens": live.get("tokens"),
                    "tps": live.get("tps"), "text": text[-ACT_TEXT:], "text_chars": len(text),
                    "reasoning": live.get("text", "") if live.get("phase") == "thinking" else "",
                    "target_path": live.get("_target_path")}
        act = self._activity.get(task_id)
        if not act:
            return None
        out = {k: v for k, v in act.items() if not k.startswith("_")}
        if out.get("process_id") is None and act.get("_task") is not None:
            out["process_id"] = act["_task"].get("_last_job")
        return out

    def _next_act_id(self) -> int:
        self._act_seq += 1
        return self._act_seq

    @staticmethod
    def _clip_args(args) -> dict:
        if not isinstance(args, dict):
            return {"value": str(args)[:2000]}
        return {k: (v[:4000] if isinstance(v, str) else v) for k, v in args.items()}

    @staticmethod
    def _read_for_live(root: Path, rel) -> str | None:
        """Isi file proyek untuk editor Live (hanya di dalam folder proyek, ukuran dibatasi)."""
        if not isinstance(rel, str) or not rel:
            return None
        try:
            base = root.resolve()
            p = (base / rel).resolve()
            if base not in p.parents or not p.is_file() or p.stat().st_size > ACT_FILE:
                return None
            return p.read_text(encoding="utf-8", errors="replace")
        except OSError:
            return None

    # ---------- API ----------
    def tools_for(self, user: dict) -> list[dict]:
        perms = intersect_for_ai(user["perms"])
        return [t.schema() | {"allowed": t.perm in perms} for t in agent_tools.TOOLS.values()]

    def _auto_apply_text(self, row: dict) -> str:
        if not row["auto_apply"]:
            return "tidak (semua editan menunggu persetujuan)"
        if self.svc.ai.agent_models().get("approval_mode") == "penuh":
            return "ya, penuh (semua editan langsung diterapkan)"
        return "ya (risiko HIGH tetap butuh persetujuan)"

    def create(self, user: dict, project_id: str, description: str, title: str | None = None,
               auto_apply: bool | None = False, max_steps: int | None = None, mode: str = "kode") -> dict:
        perms = intersect_for_ai(user["perms"])
        if "read" not in perms:
            raise Forbidden("Agen AI tidak punya hak baca untuk pengguna ini")
        mode = (mode or "kode").strip().lower()
        if mode not in ("kode", "analisis"):
            raise AppError("Mode task harus 'kode' atau 'analisis'", code="bad_task_mode")
        if mode == "analisis":  # baca saja: paksa tanpa auto-apply (tidak ada perubahan untuk diterapkan)
            auto_apply = False
        if auto_apply is None:  # ikuti mode izin agent global
            auto_apply = (self.svc.ai.agent_models().get("approval_mode") != "manual"
                          and "write" in user["perms"])
        if auto_apply and "write" not in user["perms"]:
            raise Forbidden("Auto-apply butuh hak tulis")
        description = description.strip()
        if not description:
            raise AppError("Deskripsi tugas wajib diisi", code="empty_task")
        self.svc.projects.get(project_id, user)
        if self.svc.ai.state["status"] == "loading":
            raise AppError(f"Model masih dimuat: {self.svc.ai.state['message']}", code="ai_loading", status_code=503)
        self._target("executor")  # gagal cepat (503) bila belum ada model sama sekali
        if max_steps is None:  # bawaan dari pengaturan Model AI → AI Agent
            max_steps = int(self.svc.ai.agent_models().get("max_steps") or 30)
        tid = uuid.uuid4().hex[:12]
        now = _now()
        self.db.execute(
            "INSERT INTO agent_tasks(id, user_id, project_id, title, description, mode, status, stage, auto_apply, "
            "max_steps, created_at, updated_at) VALUES(?,?,?,?,?,?,?,?,?,?,?,?)",
            (tid, user["id"], project_id, (title or description.splitlines()[0])[:120], description[:20_000],
             mode, "PENDING", "PENDING", int(auto_apply), max(3, min(int(max_steps), self.s.agent_max_steps)), now, now),
        )
        self._event(tid, "status", {"status": "PENDING", "message": "Task dibuat"})
        self.db.audit("agent_task_create", user=user, target=tid, detail={"project_id": project_id})
        self._start(tid, user)
        return self.public(self._row(tid), detail=True)

    def list(self, user: dict, project_id: str | None = None, status: str | None = None, limit: int = 100) -> list[dict]:
        sql, args = "SELECT * FROM agent_tasks WHERE 1=1", []
        if "admin" not in user["perms"]:
            sql += " AND user_id=?"; args.append(user["id"])
        if project_id:
            sql += " AND project_id=?"; args.append(project_id)
        if status:
            sql += " AND status=?"; args.append(status.upper())
        rows = self.db.all(sql + " ORDER BY updated_at DESC LIMIT ?", (*args, min(limit, 500)))
        return [self.public(r) for r in rows]

    def get(self, user: dict, task_id: str) -> dict:
        return self.public(self._owned(task_id, user), detail=True)

    def context(self, user: dict, task_id: str) -> dict:
        """Pesan PERSIS yang dikirim ke model pada panggilan terakhir task ini (utuh) + metadata."""
        self._owned(task_id, user)
        out = self.contexts.render(task_id)
        if out is None:
            raise NotFound("Belum ada konteks yang dikirim ke model untuk task ini (sejak server dimulai)",
                           code="no_context")
        return out

    def events(self, user: dict, task_id: str, after: int = 0, limit: int = 200) -> list[dict]:
        self._owned(task_id, user)
        rows = self.db.all("SELECT id, ts, kind, data FROM agent_events WHERE task_id=? AND id>? ORDER BY id LIMIT ?",
                           (task_id, after, min(limit, 1000)))
        for r in rows:
            r["data"] = json.loads(r["data"])
        return rows

    async def cancel(self, user: dict, task_id: str) -> dict:
        row = self._owned(task_id, user)
        if row["status"] in TERMINAL:
            return self.public(row, detail=True)
        t = self._tasks.get(task_id)
        if t and not t.done():
            t.cancel()
            try:
                await asyncio.wait_for(asyncio.shield(t), 10)
            except (asyncio.CancelledError, asyncio.TimeoutError, Exception):
                pass
        row = self._row(task_id)
        if row["status"] not in TERMINAL:
            self._update(task_id, status="CANCELLED", current_op="Dibatalkan pengguna", finished_at=_now())
            self._event(task_id, "status", {"status": "CANCELLED", "message": "Dibatalkan pengguna"})
        self.db.audit("agent_task_cancel", user=user, target=task_id)
        return self.get(user, task_id)

    def pause(self, user: dict, task_id: str) -> dict:
        row = self._owned(task_id, user)
        if row["status"] not in ACTIVE:
            raise Conflict(f"Task berstatus {row['status']}, tidak bisa dijeda")
        self._pause.add(task_id)
        t = self._tasks.get(task_id)
        if task_id in self._live and t and not t.done():
            # Sedang menunggu model (bisa >10 menit di Pi): hentikan sekarang. Aman — checkpoint sudah tersimpan
            # sesudah langkah terakhir yang selesai; langkah yang belum dijawab model diulang saat dilanjutkan.
            self._pause_now.add(task_id)
            t.cancel()
            self._update(task_id, current_op="Menjeda… (menghentikan model)")
        else:  # sedang menjalankan tool (tulis file, build/test): tunggu selesai supaya tidak setengah jalan
            self._update(task_id, current_op="Akan dijeda setelah langkah ini selesai")
        return self.get(user, task_id)

    async def pause_all(self, reason: str) -> list[str]:
        """Jeda SEGERA semua task yang sedang berjalan (dipakai saat model dilepas paksa dari RAM).

        Sama seperti tombol Jeda saat menunggu model: status PAUSED dari checkpoint terakhir, langkah yang belum
        selesai diulang saat dilanjutkan. Bila sedang menjalankan build/test/instal, proses itu ikut dihentikan."""
        paused = []
        for task_id, t in list(self._tasks.items()):
            if t.done():
                continue
            self._pause.add(task_id)
            self._pause_now.add(task_id)
            t.cancel()
            paused.append(task_id)
        for task_id in paused:
            t = self._tasks.get(task_id)
            if t:
                try:
                    await asyncio.wait_for(asyncio.shield(t), 15)
                except (asyncio.CancelledError, asyncio.TimeoutError, Exception):
                    pass
            self._event(task_id, "status", {"status": "PAUSED", "message": reason})
            self._update(task_id, current_op=reason)
        return paused

    def resume(self, user: dict, task_id: str) -> dict:
        row = self._owned(task_id, user)
        if row["status"] in ACTIVE and task_id in self._tasks and not self._tasks[task_id].done():
            self._pause.discard(task_id)
            return self.get(user, task_id)
        if row["status"] not in ("PAUSED", "WAITING_APPROVAL", "FAILED", "CANCELLED"):
            raise Conflict(f"Task berstatus {row['status']}, tidak bisa dilanjutkan")
        if row["status"] == "WAITING_APPROVAL" and self.public(row)["pending_proposals"]:
            raise Conflict("Masih ada proposal yang menunggu keputusan di Approval Center", code="approval_pending")
        if row["status"] in ("FAILED", "CANCELLED"):  # retry dari checkpoint terakhir
            self._update(task_id, error="", finished_at=None,
                         max_steps=min(row["max_steps"] + 10, self.s.agent_max_steps + 20))
        self._update(task_id, status="PENDING", current_op="Menunggu giliran")
        self._event(task_id, "status", {"status": "PENDING", "message": "Dilanjutkan"})
        self._start(task_id, self._owner(row))
        return self.get(user, task_id)

    def delete(self, user: dict, task_id: str) -> None:
        row = self._owned(task_id, user)
        if row["status"] in ACTIVE:
            raise Conflict("Batalkan task dulu sebelum dihapus")
        with self.db.tx() as c:
            c.execute("DELETE FROM agent_events WHERE task_id=?", (task_id,))
            c.execute("DELETE FROM agent_tasks WHERE id=?", (task_id,))
        self.contexts.drop(task_id)

    def on_proposal_decided(self, task_id: str | None) -> None:
        """Dipanggil setelah pengguna memutuskan proposal: lanjutkan otomatis bila tak ada lagi yang pending."""
        if not task_id:
            return
        row = self.db.one("SELECT * FROM agent_tasks WHERE id=?", (task_id,))
        if row and row["status"] == "WAITING_APPROVAL" and not self.public(row)["pending_proposals"]:
            self._update(task_id, status="PENDING", current_op="Persetujuan selesai, melanjutkan")
            self._event(task_id, "status", {"status": "PENDING", "message": "Semua proposal sudah diputuskan"})
            self._start(task_id, self._owner(row))

    def _owner(self, row: dict) -> dict:
        """Hak pemilik dibaca ulang dari DB (bukan dari token lama): izin yang dicabut langsung berlaku."""
        u = self.db.one("SELECT * FROM users WHERE id=?", (row["user_id"],))
        if not u or not u["is_active"]:
            raise Forbidden("Pemilik task tidak aktif")
        pub = self.svc.auth.public(u)
        pub["perms"] = set(pub["permissions"])
        return pub

    def _start(self, task_id: str, user: dict) -> None:
        self._pause.discard(task_id)
        if not _loop_running():
            raise AppError("Event loop tidak berjalan", code="internal", status_code=500)
        t = asyncio.get_running_loop().create_task(self._run(task_id, user))
        self._tasks[task_id] = t
        t.add_done_callback(lambda _t: self._tasks.pop(task_id, None) if self._tasks.get(task_id) is _t else None)

    async def shutdown(self) -> None:
        for t in list(self._tasks.values()):
            t.cancel()

    # ---------- loop agen ----------
    def _messages(self, row: dict, ai_perms: set[str]) -> list[dict]:
        mode = row.get("mode") or "kode"
        if row.get("checkpoint"):
            try:
                msgs = json.loads(row["checkpoint"])["messages"]
                if msgs and msgs[0].get("role") == "system":
                    # Aturan & daftar tool terbaru juga berlaku untuk task yang dilanjutkan dari checkpoint.
                    msgs[0] = {"role": "system", "content": system_prompt(ai_perms, mode)}
                return msgs
            except (ValueError, KeyError):
                pass
        proj = self.svc.projects.get(row["project_id"], self._owner(row))
        user_msg = (f"Proyek: {proj['name']} (bahasa utama: {proj.get('language') or '-'})\n"
                    f"Auto-apply: {self._auto_apply_text(row)}\n"
                    f"Batas langkah: {row['max_steps']}\n\nTUGAS:\n{row['description']}")
        return [{"role": "system", "content": system_prompt(ai_perms, mode)},
                {"role": "user", "content": user_msg}]

    @staticmethod
    def _compact(messages: list[dict], budget: int = CONTEXT_BUDGET) -> list[dict]:
        """Pangkas riwayat lama agar muat konteks model; file asli tetap sumber kebenaran (bisa dibaca ulang).

        Urutan: (1) hasil tool lama, (2) balasan model lama yang panjang (mis. isi file yang sudah ditulis),
        (3) buang langkah tertua. System prompt, tugas, dan 2 pesan terakhir selalu dipertahankan."""
        total = sum(len(m["content"]) for m in messages)
        if total <= budget:
            return messages
        out = [dict(m) for m in messages]
        recent_from = max(2, len(out) - 2 * KEEP_RECENT)

        def shrink(i: int, keep: int, note: str) -> None:
            nonlocal total
            old = out[i]["content"]
            if len(old) <= keep + len(note) + 20:
                return
            out[i]["content"] = old[:keep] + note
            total -= len(old) - len(out[i]["content"])

        for i in range(2, recent_from):
            if total <= budget:
                break
            if out[i]["role"] == "user" and out[i]["content"].startswith("[hasil tool"):
                shrink(i, 300, "\n…[dipangkas; baca ulang file bila perlu]")
        for i in range(2, len(out) - 2):
            if total <= budget:
                break
            if out[i]["role"] == "assistant":
                shrink(i, 400, "\n…[balasan lama dipangkas]")
        for i in range(2, len(out) - 2):  # hasil tool terbaru pun dipangkas bila masih belum muat
            if total <= budget:
                break
            if out[i]["role"] == "user" and out[i]["content"].startswith("[hasil tool"):
                shrink(i, 1500, "\n…[dipangkas]")
        # Masih terlalu panjang: buang langkah tertua (setelah system + tugas).
        while total > budget and len(out) > 4:
            removed = out.pop(2)
            total -= len(removed["content"])
        # Upaya terakhir: pesan terbaru sendiri terlalu besar (mis. hasil tool 12 ribu karakter) →
        # sisakan awal & akhirnya saja supaya permintaan tetap muat konteks model.
        for i in range(len(out) - 1, 1, -1):
            if total <= budget:
                break
            old = out[i]["content"]
            fixed = total - len(old)
            room = max(600, budget - fixed)
            if len(old) > room:
                head, tail = room * 2 // 3, room // 3 - 40
                out[i]["content"] = old[:head] + "\n…[dipangkas agar muat konteks]…\n" + old[-max(tail, 0):]
                total = fixed + len(out[i]["content"])
        return out

    _ctx_tokens: dict[str, int] = {}  # model -> ukuran konteks (token) yang diketahui dari error server
    _server_info: dict[str, dict] = {}  # model -> info server (n_ctx per slot, total_slots, llama_cpp, templat)
    _server_probed: dict[str, float] = {}  # model -> waktu (monotonic) info server terakhir ditanyakan

    def any_active(self) -> bool:
        ph = ",".join("?" * len(ACTIVE))
        return self.db.one(f"SELECT 1 AS x FROM agent_tasks WHERE status IN ({ph}) LIMIT 1", tuple(ACTIVE)) is not None

    def forget_context(self) -> None:
        """Konteks model diubah pengguna: lupakan ukuran yang dipelajari dari error server."""
        AgentService._ctx_tokens.clear()
        AgentService._server_info.clear()
        AgentService._server_probed.clear()

    def _n_ctx(self, model: str) -> int | None:
        """Ukuran konteks (token) model: nilai terkecil yang diketahui dari error server, dari server
        (llama.cpp /props n_ctx per slot, atau context_length daftar model), dan dari pengaturan Konteks model."""
        known = [self._ctx_tokens.get(model), self._server_info.get(model, {}).get("n_ctx")]
        try:  # dari pengaturan Konteks model (file preset llama-server)
            known.append(self.svc.llama_ctx.ctx_for(model))
        except Exception:
            pass
        known = [int(n) for n in known if isinstance(n, (int, float)) and n > 0]
        return min(known) if known else None

    def _budget(self, model: str, max_tokens: int) -> int:
        """Anggaran karakter riwayat untuk model, dari ukuran konteks sebenarnya bila diketahui."""
        n_ctx = self._n_ctx(model)
        if not n_ctx:
            return CONTEXT_BUDGET
        # Sisakan ruang untuk jawaban (maks sepertiga konteks) agar model masih bisa menulis isi file.
        room = max(1024, n_ctx - min(max_tokens, n_ctx // 3) - 256)
        return min(MAX_CONTEXT_BUDGET, room * CHARS_PER_TOKEN)

    async def _probe_server(self, prov, model: str) -> dict:
        """Info server untuk model; {} bila tidak tersedia. Ditanyakan ulang berkala (SERVER_INFO_TTL), karena
        llama-server bisa dijalankan ulang dengan jumlah slot/konteks lain (mis. -np 1): id_slot lama yang sudah
        tidak ada membuat permintaan tidak pernah dilayani."""
        asked = self._server_probed.get(model)
        known = self._server_info.get(model)
        ttl = SERVER_INFO_TTL if known and known.get("llama_cpp") else SERVER_INFO_TTL_OTHER
        if known is None or (asked is not None and time.monotonic() - asked > ttl):
            fn = getattr(prov, "server_info", None)
            info: dict = {}
            if fn is not None:
                try:
                    info = await asyncio.wait_for(fn(model), 10) or {}
                except Exception as e:  # info tambahan saja: jangan gagalkan langkah
                    log.info("Info server untuk %s tidak tersedia: %s", model, e)
            self._server_info[model] = info or known or {}
            self._server_probed[model] = time.monotonic()
        return self._server_info[model]

    def _slot_for(self, task_id: str, total: int) -> int:
        """id_slot llama.cpp tetap per task. Diambil dari slot TERTINGGI yang belum dipakai task lain: permintaan
        tanpa id_slot (chat, Uji Model) memilih slot yang paling lama tidak dipakai, jadi slot task ini jarang
        diambil dan cache prompt-nya bertahan."""
        cur = self._slots.get(task_id)
        if cur is not None and cur < total:
            return cur
        used = {v for k, v in self._slots.items() if k != task_id and k in self._tasks}
        free = [i for i in range(total - 1, -1, -1) if i not in used]
        slot = free[0] if free else total - 1
        self._slots[task_id] = slot
        return slot

    def _freeze_compact(self, task_id: str, task: dict, messages: list[dict], budget: int, model: str,
                        role: str) -> list[dict] | None:
        """Pemangkasan dengan histeresis yang DIBEKUKAN di riwayat task (``messages`` diubah di tempat).

        Bila riwayat melewati COMPACT_TRIGGER × anggaran, riwayat dipangkas sekaligus ke COMPACT_TARGET × anggaran
        (system prompt & tugas tidak pernah dipangkas). Kembalikan salinan riwayat SEBELUM dipangkas (untuk menandai
        pesan yang dipangkas/dibuang di snapshot konteks), atau None bila tidak ada yang dipangkas."""
        before = _chars(messages)
        if before <= budget * COMPACT_TRIGGER:
            return None
        old = list(messages)
        new = self._compact(messages, int(budget * COMPACT_TARGET))
        dropped = len(old) - len(new)
        shrunk = sum(1 for j in range(2, len(new)) if new[j].get("content") != old[j + dropped].get("content"))
        messages[:] = new
        appended = self._ensure_role_note(task, messages, role, force_if_missing=True)
        after = _chars(messages)
        freed = max(0, (before - after) // 4)
        comp = task.get("_compaction") or {"count": 0, "dropped": 0, "tokens_freed": 0}
        task["_compaction"] = comp
        comp["count"] += 1
        comp["dropped"] += dropped
        comp["tokens_freed"] += freed
        self._event(task_id, "context_compact", {
            "model": model, "n_ctx": self._n_ctx(model), "budget_chars": budget, "messages_before": len(old),
            "messages_after": len(messages), "dropped": dropped, "shrunk": shrunk, "chars_before": before,
            "chars_after": after, "tokens_freed": freed, "round": comp["count"]})
        self._update(task_id, current_op=f"Konteks dipangkas: {dropped} pesan lama dibuang, {shrunk} dipersingkat "
                                         f"(±{_fmt_int(freed)} token)", last_activity=_now())
        log.info("Task %s: riwayat dipangkas & dibekukan %d -> %d karakter (%d pesan dibuang, %d dipersingkat)",
                 task_id, before, after, dropped, shrunk)
        return old + messages[len(messages) - 1:] if appended else old

    def _save_checkpoint(self, task_id: str, messages: list[dict], extra: dict) -> None:
        self._update(task_id, checkpoint=json.dumps({"messages": messages, **extra}, ensure_ascii=False))

    def _progress(self, task: dict, steps_used: int, max_steps: int) -> float:
        plan = task.get("_plan") or []
        if plan:
            done = sum(1 for s in plan if s["status"] in ("done", "skipped"))
            return round(done / len(plan), 3)
        return round(min(0.9, steps_used / max(1, max_steps)), 3)

    # ---------- pemilihan model (peran & eskalasi) ----------
    def _target(self, role: str) -> tuple[str, str]:
        """(connection_id, model) untuk peran; peran kosong turun ke peran lain lalu ke model aktif."""
        ai = self.svc.ai
        order = {"planner": ("planner", "executor"), "executor": ("executor",),
                 "reviewer": ("reviewer", "planner", "executor"), "online": ("online",),
                 "peneliti": ("planner", "executor")}[role]
        for r in order:
            t = ai.role_target(r)
            if t:
                return t
        t = ai.default_target()
        if not t:
            raise AppError("Belum ada model AI. Buka menu AI Pengaturan: terapkan model atau atur peran model agent.",
                           code="ai_not_configured", status_code=503)
        return t

    def _ensure_role_note(self, task: dict, messages: list[dict], role: str, force_if_missing: bool = False) -> bool:
        """Instruksi peran aktif (prompt pilihan pengguna atau prompt asli) sebagai pesan di AKHIR riwayat, hanya
        saat peran/teksnya berganti. System prompt tetap sama untuk semua peran, jadi ganti peran tidak membuat
        seluruh riwayat diproses ulang. force_if_missing: tambahkan lagi bila pesan peran terakhir ikut dibuang
        pemangkasan. True = pesan ditambahkan."""
        text = self.svc.ai.role_prompt(role)
        if not text:
            return False
        note = role_note(role, text)
        if task.get("_role_note") == note and not force_if_missing:
            return False
        if force_if_missing and any(m.get("content") == note for m in messages[2:]):
            return False
        messages.append({"role": "user", "content": note})
        task["_role_note"] = note
        return True

    @staticmethod
    def _pick_role(task: dict) -> str:
        if task.get("_esc_left", 0) > 0 and task.get("_esc_role"):
            return task["_esc_role"]
        if task.get("_mode") == "analisis":
            return "peneliti"
        if task.get("_review_pending"):
            return "reviewer"
        if not task["_plan"]:
            return "planner"
        return "executor"

    def _escalate(self, task_id: str, task: dict, reason: str, current: tuple[str, str]) -> bool:
        """Naikkan ke model yang lebih kuat: Perencana, lalu model Online (hanya bila diizinkan)."""
        conf = self.svc.ai.agent_models()
        chain: list[tuple[str, tuple[str, str]]] = []
        try:
            chain.append(("planner", self._target("planner")))
        except AppError:
            pass
        if conf.get("allow_online") and conf.get("online"):
            chain.append(("online", (conf["online"]["connection_id"], conf["online"]["model"])))
        cur_level = ESC_LEVEL.get(task.get("_esc_role") or "", 0) if task.get("_esc_left", 0) > 0 else 0
        for role, tgt in chain:
            if ESC_LEVEL[role] > cur_level and tgt != current:
                task["_esc_role"], task["_esc_left"] = role, ESC_STEPS
                self._event(task_id, "escalation", {"to_role": role, "to_model": tgt[1], "from_model": current[1],
                                                    "reason": reason})
                log.info("Task %s eskalasi ke %s (%s): %s", task_id, role, tgt[1], reason)
                return True
        return False

    async def _ask_model(self, task_id: str, messages: list[dict], target: tuple[str, str],
                         role: str = "executor", target_path: str | None = None,
                         history: list[dict] | None = None, task: dict | None = None) -> tuple[str, str, dict]:
        """history = riwayat lengkap sebelum dipangkas (hanya untuk menandai pesan yang dipangkas di snapshot).
        task = status task: ``messages`` adalah riwayat task itu sendiri dan pemangkasan dibekukan di dalamnya."""
        ai = self.svc.ai
        cid, model = target
        live = {"phase": "loading", "role": role, "model": model, "started": time.time(), "tokens": 0,
                "reasoning_tokens": 0, "first_token_s": None, "tps": None, "text": "",
                "approx_prompt_tokens": sum(len(str(m.get("content") or "")) for m in messages) // 4,
                "_act_id": self._next_act_id(), "_target_path": target_path,
                "_history": history if history is not None else messages, "_task": task}
        self._live[task_id] = live
        # Model ONLINE yang kuotanya habis dilewati / diganti cadangan (AI Pengaturan → Cadangan model online);
        # langkah diulang dengan model cadangan memakai riwayat yang sama, jadi task berlanjut.
        cands = ai.fallback.candidates(target)
        try:
            for i, tgt in enumerate(cands):
                live["model"] = tgt[1]
                fast = ai_providers.rate_limit_fast_fail.set(i < len(cands) - 1)
                try:
                    return await self._ask_model_retry(task_id, messages, tgt, role, live)
                except AppError as e:
                    if not is_quota_error(e) or len(cands) < 2:
                        raise
                    secs = ai.fallback.mark(tgt, e)
                    if i == len(cands) - 1:
                        e.message = "Kuota semua model online (utama & cadangan) sedang habis. " + e.message
                        raise
                    nxt = cands[i + 1]
                    self._event(task_id, "model_switch", {"role": role, "from_model": tgt[1], "to_model": nxt[1],
                                                          "rest_seconds": int(secs), "reason": e.message[:300]})
                    self._update(task_id, current_op=f"🔁 Kuota {ai.fallback.label(tgt)} habis — dilanjutkan oleh "
                                                     f"{ai.fallback.label(nxt)}", last_activity=_now())
                    log.info("Task %s: kuota %s habis, lanjut dengan %s", task_id, tgt[1], nxt[1])
                    live.update(phase="loading", tokens=0, reasoning_tokens=0, first_token_s=None, tps=None, text="",
                                started=time.time())
                finally:
                    ai_providers.rate_limit_fast_fail.reset(fast)
            raise AssertionError("tidak ada model")  # tidak tercapai: daftar kandidat tidak pernah kosong
        finally:
            if self._live.get(task_id) is live:
                self._live.pop(task_id, None)

    async def _ask_model_retry(self, task_id: str, messages: list[dict], target: tuple[str, str], role: str,
                               live: dict) -> tuple[str, str, dict]:
        """Satu langkah model; gangguan sesaat (koneksi putus, 5xx) dicoba ulang dengan jeda bertahap."""
        for attempt in range(len(TRANSIENT_WAITS) + 1):
            try:
                return await self._ask_model_live(task_id, messages, target, role, live)
            except AppError as e:
                if not ai_providers.is_transient(e) or attempt >= len(TRANSIENT_WAITS):
                    raise
                wait = TRANSIENT_WAITS[attempt]
                log.info("Task %s: gangguan model %s (%s), coba lagi %d/%d dalam %.0f dtk",
                         task_id, target[1], e.message[:120], attempt + 1, len(TRANSIENT_WAITS), wait)
                self._update(task_id, current_op=f"⚠️ Koneksi ke model terganggu — coba lagi "
                                                 f"{attempt + 1}/{len(TRANSIENT_WAITS)} dalam {int(wait)} dtk",
                             last_activity=_now())
                live.update(phase="loading", tokens=0, reasoning_tokens=0, first_token_s=None, tps=None, text="",
                            started=time.time())
                await asyncio.sleep(wait)
        raise AssertionError("tidak tercapai")

    async def _ask_model_live(self, task_id: str, messages: list[dict], target: tuple[str, str], role: str,
                              live: dict) -> tuple[str, str, dict]:
        ai = self.svc.ai
        cid, model = target
        row, prov = await ai.acquire(cid, model, on_status=lambda m: self._update(task_id, current_op=m,
                                                                                 last_activity=_now()))
        # Model siap: status "Memuat model … N dtk" tidak boleh tertinggal selama model berpikir.
        self._update(task_id, current_op=f"{ROLE_LABEL.get(role, role)} ({model}) sedang berpikir…",
                     last_activity=_now())
        started = time.time()
        info = await self._probe_server(prov, model)
        req = self._model_request(ai, row, model, role, messages)
        budget = self._budget(model, int(req.max_tok or 2048))
        task = live.get("_task")
        if task is not None:
            pre = self._freeze_compact(task_id, task, messages, budget, model, role)
            live["_history"] = pre if pre is not None else messages
            req = self._model_request(ai, row, model, role, messages)
        req.messages = self._compact(req.messages, budget)  # jaring pengaman (biasanya tidak memangkas apa pun)
        self._llama_cpp_options(task_id, req, info)
        live["approx_prompt_tokens"] = _approx_tokens(req.messages)
        live.update(phase="prompt", started=time.time())
        stream = _LiveStream(self, task_id, live, prov, target, role)
        ai.hold(cid, model)  # cegah model dibongkar selama dipakai
        # Penyedia online kena batas per menit (429): status "menunggu" terlihat di task & layar Live.
        note_tok = ai_providers.rate_limit_note.set(stream.note)
        try:
            try:
                await asyncio.wait_for(stream.collect(req), self.s.agent_model_timeout)
            except AppError as e:
                if stream.parts or not self._shrink_request(task_id, e, req, model, live):
                    raise
                await asyncio.wait_for(stream.collect(req), self.s.agent_model_timeout)
        finally:
            ai_providers.rate_limit_note.reset(note_tok)
            ai.release(cid, model)
        text = answer_or_reasoning("".join(stream.parts), "".join(stream.rparts))
        live.pop("stopped_early", None)
        return text, model, self._model_stats(prov, row, role, req.temp, text, stream.thinking, time.time() - started,
                                              live.get("first_token_s"))

    def _llama_cpp_options(self, task_id: str, req: "_ModelRequest", info: dict) -> None:
        """Opsi khusus server llama.cpp (terdeteksi lewat /props): slot tetap per task + cache_prompt agar cache
        prompt task ada di slot yang sama (juga setelah stream diputus lebih awal: permintaan berikutnya menunggu
        slot itu, bukan jatuh ke slot kosong), progres baca konteks untuk layar Live, dan pembungkus hasil tool
        untuk templat Qwen3.5 (lihat wrap_tool_responses)."""
        if not info.get("llama_cpp"):
            return
        extra = dict(req.extra or {})
        extra.setdefault("cache_prompt", True)
        extra.setdefault("return_progress", True)
        if info.get("total_slots"):
            extra.setdefault("id_slot", self._slot_for(task_id, int(info["total_slots"])))
        req.extra = extra
        if info.get("tool_response_wrap"):
            req.messages = wrap_tool_responses(req.messages)
            req.wrap = True

    def _model_request(self, ai, row: dict, model: str, role: str, messages: list[dict]) -> "_ModelRequest":
        """Pesan + parameter sampling untuk satu langkah (instruksi peran sudah ada di riwayat): profil model (Perencana/Peninjau/
        Online memakai preset "kualitas", Pelaksana preset "cepat"); profil dimatikan = pengaturan chat lama."""
        conf = ai.settings()
        opts = ai.profiles.request_options(row, model, "cepat" if role == "executor" else "kualitas")
        if opts:
            return _ModelRequest(ai.profiles.with_prompt_extra(messages, opts["prompt_extra"]), opts["temperature"],
                                 opts["max_tokens"], opts["extra"])
        # Satu langkah = satu tool call (+ isi file bila perlu): cukup 1024–4096 token; stream juga
        # dihentikan begitu tool call lengkap (call_complete).
        return _ModelRequest(messages, min(float(conf.get("temperature") or 0.2), 0.4),
                             min(max(int(conf.get("max_tokens") or 1024), 1024), 4096), None)

    def _shrink_request(self, task_id: str, e: AppError, req: "_ModelRequest", model: str, live: dict) -> bool:
        """Permintaan ditolak karena terlalu besar → kecilkan ``req`` untuk satu percobaan lagi. False = error lain
        (atau batas penyedia terlalu kecil untuk agent): dilempar ulang oleh pemanggil."""
        m = _CTX_ERR.search(e.message or "")
        lim = getattr(e, "limit_tokens", None) if getattr(e, "too_large", False) else None
        if not (m or lim):
            return False
        sent = sum(len(str(x.get("content") or "")) for x in req.messages)
        if lim:
            # Batas token per menit penyedia online (mis. Groq 413 "Request too large"): satu permintaan
            # (prompt + max_tokens) harus muat di bawah batas itu. Terlalu kecil → model cadangan.
            cap = int(lim * 0.85)
            if cap < TPM_MIN_TOKENS:
                return False
            req.max_tok = min(int(req.max_tok or 2048), max(512, cap // 3))
            self._ctx_tokens[model] = min(self._ctx_tokens.get(model, cap), cap)
        else:
            # Konteks model terlampaui: catat ukurannya, pangkas riwayat lebih kuat, coba sekali lagi.
            size = _CTX_SIZE.search(e.message or "")
            known = int(size.group(1)) if size else max(2048, int(sent / CHARS_PER_TOKEN * 0.8))
            self._ctx_tokens[model] = min(self._ctx_tokens.get(model, known), known)
        budget = min(int(sent * 0.7), self._budget(model, int(req.max_tok or 2048)))
        base = ([dict(x, content=unwrap_tool_response(x["content"])) if isinstance(x.get("content"), str) else x
                 for x in req.messages] if req.wrap else req.messages)
        req.messages = self._compact(base, budget)
        if req.wrap:
            req.messages = wrap_tool_responses(req.messages)
        live["approx_prompt_tokens"] = _approx_tokens(req.messages)
        self._event(task_id, "context_trim", {"model": model, "n_ctx": self._ctx_tokens[model],
                                              "chars_before": sent,
                                              "chars_after": sum(len(x["content"]) for x in req.messages)})
        log.info("Task %s: konteks %s terlampaui (%s token), riwayat dipangkas %d -> %d karakter",
                 task_id, model, self._ctx_tokens[model], sent, budget)
        return True

    @staticmethod
    def _model_stats(prov, row: dict, role: str, temp, text: str, thinking_tokens: int, secs: float,
                     first_token_s: float | None = None) -> dict:
        """Statistik satu langkah. prompt_tokens = token prompt yang baru diproses (di luar cache), cache_tokens =
        dari cache, context_tokens = keduanya (ukuran konteks sebenarnya). tps cadangan (penyedia tidak mengirim
        kecepatan, mis. stream diputus lebih awal) = token jawaban+pikiran / waktu SETELAH token pertama."""
        st = dict(prov.last_stats)  # penyedia mengosongkan last_stats di awal stream (aman walau dihentikan awal)
        tokens = int(st.get("completion_tokens") or max(1, len(text) // 4))
        gen_secs = secs - (first_token_s or 0) if first_token_s is not None and secs - first_token_s > 0.05 else secs
        if st.get("completion_tokens"):
            fallback_tps = tokens / max(gen_secs, 0.01)
        else:  # perkiraan dari teks: pikiran juga ikut dihasilkan
            fallback_tps = (tokens + thinking_tokens) / max(gen_secs, 0.01)
        prompt, cache = st.get("prompt_tokens"), st.get("cache_tokens")
        context = (int(prompt or 0) + int(cache)) if cache is not None else prompt
        return {"seconds": round(secs, 1), "tokens": tokens,
                "tps": round(float(st.get("gen_tps") or fallback_tps), 2),
                "prompt_tokens": prompt, "cache_tokens": cache, "context_tokens": context,
                "prompt_ms": round(st["prompt_ms"]) if st.get("prompt_ms") else None,
                "gen_ms": round(st["gen_ms"]) if st.get("gen_ms") else None,
                "first_token_s": first_token_s, "connection": row["name"], "location": row["location"],
                "thinking_tokens": thinking_tokens, "profile": "cepat" if role == "executor" else "kualitas",
                "temperature": temp}

    def _snapshot_context(self, task_id: str, live: dict, sent: list[dict], model: str, role: str, temp,
                          max_tok, extra) -> None:
        """Catat pesan yang PERSIS akan dikirim ke stream_chat (dipanggil tepat sebelum setiap permintaan)."""
        try:
            step = int(self._row(task_id)["steps_used"]) + 1
        except (AppError, KeyError, TypeError, ValueError):
            step = None
        meta = {"kind": "agent", "task_id": task_id, "model": model, "role": role,
                "role_label": ROLE_LABEL.get(role, role), "temperature": temp, "max_tokens": max_tok,
                "extra": extra, "step": step, "target_path": live.get("_target_path")}
        comp = (live.get("_task") or {}).get("_compaction")
        if comp:  # pemangkasan yang sudah dibekukan di riwayat pada langkah-langkah sebelumnya
            meta["compaction"] = dict(comp)
        live["context_rev"] = self.contexts.put(task_id, sent, meta, live.get("_history"))

    async def _ask_file_content(self, task_id: str, messages: list[dict], target: tuple[str, str], role: str,
                                path: str, task: dict | None = None) -> str | None:
        """Lanjutan write_file: minta HANYA isi file. Tidak dihitung sebagai langkah task."""
        ask = continuation_prompt(path)
        messages.append({"role": "user", "content": ask})
        self._update(task_id, current_op=f"Meminta isi {path} dari model", last_activity=_now())
        try:
            text, model, stats = await self._ask_model(task_id, messages, target, role, target_path=path,
                                                       task=task)
        except (AppError, asyncio.TimeoutError):
            messages.pop()
            return None
        messages.append({"role": "assistant", "content": text})
        content = parse_continuation(text)
        self._event(task_id, "continuation", {"path": path, "model": model, "ok": bool(content),
                                              "chars": len(content or ""), **{k: stats[k] for k in ("seconds", "tokens")}})
        return content

    async def _run(self, task_id: str, user: dict) -> None:
        async with self._sem:
            try:
                await self._run_inner(task_id, user)
            finally:
                self._activity.pop(task_id, None)

    async def _run_inner(self, task_id: str, user: dict) -> None:
        """Isi _run: jalankan loop dengan batas waktu dan ubah semua error menjadi status task."""
        try:
            await asyncio.wait_for(self._loop(task_id, user), self.s.agent_task_timeout)
        except asyncio.TimeoutError:
            self._fail(task_id, f"Melebihi batas waktu task ({self.s.agent_task_timeout} detik)")
        except asyncio.CancelledError:
            if task_id in self._pause_now:  # jeda segera (bukan batal)
                self._pause_now.discard(task_id)
                self._pause.discard(task_id)
                self._live.pop(task_id, None)
                self._set_stage(task_id, "PAUSED", "Dijeda pengguna — langkah yang belum selesai diulang saat dilanjutkan")
                return
            row = self.db.one("SELECT status FROM agent_tasks WHERE id=?", (task_id,))
            if row and row["status"] not in TERMINAL:
                self._update(task_id, status="CANCELLED", current_op="Dibatalkan", finished_at=_now())
                self._event(task_id, "status", {"status": "CANCELLED", "message": "Dibatalkan"})
            raise
        except AppError as e:
            if ai_providers.is_transient(e) or (isinstance(e, ai_providers.RateLimited) and not e.too_large):
                # Koneksi/penyedia masih terganggu setelah dicoba ulang: jeda (checkpoint tetap), bukan gagal.
                log.warning("Task agen %s dijeda otomatis: %s", task_id, e.message)
                self._live.pop(task_id, None)
                msg = f"Dijeda otomatis: {e.message[:200]} — ketuk Lanjutkan setelah koneksi pulih"
                self._set_stage(task_id, "PAUSED", msg)
                self._event(task_id, "status", {"status": "PAUSED", "message": msg})
                return
            log.warning("Task agen %s gagal: %s", task_id, e.message)
            self._fail(task_id, e.message)
        except Exception as e:  # jangan biarkan task menggantung tanpa status
            log.exception("Task agen %s error", task_id)
            self._fail(task_id, f"Kesalahan internal: {e}")

    def _fail(self, task_id: str, msg: str) -> None:
        self._update(task_id, status="FAILED", error=msg[:2000], current_op="", finished_at=_now())
        self._event(task_id, "error", {"message": msg})
        self._event(task_id, "status", {"status": "FAILED", "message": msg})

    def _set_stage(self, task_id: str, status: str, op: str) -> None:
        self._update(task_id, status=status, stage=status, current_op=op[:300], last_activity=_now())
        self._event(task_id, "status", {"status": status, "message": op[:300]})

    async def _loop(self, task_id: str, user: dict) -> None:
        st = self._loop_state(task_id, user)
        while True:
            if task_id in self._pause:
                self._pause.discard(task_id)
                self._save_checkpoint(task_id, st.messages, st.extra(st.pending_call))
                self._set_stage(task_id, "PAUSED", "Dijeda pengguna")
                return
            if st.pending_call is None:
                nxt = await self._next_call(st)
                if nxt == _STOP:
                    return
                if nxt == _AGAIN:
                    continue
            if await self._run_pending(st):
                return

    # ---------- bagian _loop: menyiapkan status, meminta langkah ke model, menjalankan tool ----------
    def _loop_state(self, task_id: str, user: dict) -> _LoopState:
        row = self._row(task_id)
        svc = self.svc
        root = svc.projects.project_dir(row["project_id"])
        svc.projects.get(row["project_id"], user)  # akses proyek masih sah?
        ai_perms = intersect_for_ai(user["perms"])
        if (row.get("mode") or "kode") == "analisis":
            # Mode analisis = baca saja: batasi ke hak 'read' sehingga tool tulis/eksekusi tidak tersedia
            # (gerbang ini di luar prompt — model tidak bisa mengubah kode walau mencoba).
            ai_perms = ai_perms & {"read"}
        ck = json.loads(row["checkpoint"]) if row.get("checkpoint") else {}
        task = self._task_state(task_id, row, ck)
        messages = self._messages(row, ai_perms)
        if not row.get("started_at"):
            self._update(task_id, started_at=_now())
        self._set_stage(task_id, "PLANNING" if not task["_plan"] else "EXECUTING", "Menghubungi model AI")
        return _LoopState(task_id=task_id, user=user, row=row, root=root, ai_perms=ai_perms, task=task,
                          messages=messages, steps_used=row["steps_used"], pending_call=ck.get("pending_call"),
                          fail_limit=max(1, int(svc.ai.agent_models().get("escalate_after_failures") or 2)))

    async def _next_call(self, st: _LoopState) -> str:
        """Minta langkah berikutnya ke model. _RUN = st.pending_call siap dijalankan, _AGAIN = ulangi putaran,
        _STOP = task berhenti (selesai/gagal)."""
        task_id, task = st.task_id, st.task
        if st.steps_used >= st.row["max_steps"]:
            self._finish(task_id, task, st.steps_used, {"summary": None},
                         incomplete=f"Batas {st.row['max_steps']} langkah tercapai sebelum agen memanggil finish")
            return _STOP
        role = self._pick_role(task)
        target = self._target(role)
        # Sinyal untuk UI (animasi "Berpikir"): model mana yang sedang menyusun langkah berikutnya.
        self._update(task_id, current_op=f"{ROLE_LABEL[role]} ({target[1]}) sedang berpikir…", last_activity=_now())
        self._event(task_id, "thinking", {"step": st.steps_used + 1, "role": role, "model": target[1]})
        self._ensure_role_note(task, st.messages, role)
        try:
            text, model, stats = await self._ask_model(task_id, st.messages, target, role, task=task)
        except (AppError, asyncio.TimeoutError) as e:
            self._on_model_error(st, e, target)  # melempar kembali bila tidak bisa dieskalasi
            return _AGAIN
        st.steps_used += 1
        self._update(task_id, steps_used=st.steps_used, model=model, connection_id=target[0])
        st.messages.append({"role": "assistant", "content": text})
        try:
            call, code = extract_call(text)
            st.parse_fails = 0
        except ValueError as e:
            return self._on_bad_reply(st, e, text, role, model, target)
        self._count_escalation_step(task_id, task, role, model)
        await self._set_pending_call(st, call, code, role, model, target, stats)
        held, st.steps_used = self._hold_finish(task_id, task, call["tool"], role, model, st.messages, st.steps_used)
        if held:  # finish ditahan untuk tinjau-diri diff / Peninjau
            self._save_checkpoint(task_id, st.messages, st.extra())
            st.pending_call = None
            return _AGAIN
        return _RUN

    def _on_model_error(self, st: _LoopState, e: Exception, target: tuple[str, str]) -> None:
        """Model gagal dipanggil: eskalasi ke model lain bila bisa (kembali normal), selain itu lempar error."""
        msg = e.message if isinstance(e, AppError) else f"tidak menjawab dalam {self.s.agent_model_timeout} detik"
        self._event(st.task_id, "error", {"message": f"Model {target[1]} gagal: {msg}"})
        escalated = self._escalate(st.task_id, st.task, f"Model {target[1]} gagal: {msg}", target)
        self._save_checkpoint(st.task_id, st.messages, st.extra())
        if escalated:
            return
        if isinstance(e, ai_providers.RateLimited):
            raise e
        raise AppError(f"Model {target[1]} gagal: {msg}",
                       code=e.code if isinstance(e, AppError) and ai_providers.is_transient(e) else "ai_error")

    def _on_bad_reply(self, st: _LoopState, e: ValueError, text: str, role: str, model: str,
                      target: tuple[str, str]) -> str:
        """Balasan model bukan JSON tool yang valid: minta ulang, eskalasi, atau gagalkan task."""
        task_id = st.task_id
        st.parse_fails += 1
        self._event(task_id, "error", {"message": f"Balasan {model} tidak valid: {e}", "raw": text[:2000],
                                       "role": role, "model": model})
        st.messages.append({"role": "user", "content": "[hasil tool] FORMAT SALAH: balas dengan tepat satu "
                            "blok ```json berisi {\"thought\", \"tool\", \"args\"}."})
        if st.parse_fails >= ESCALATE_AFTER_PARSE and self._escalate(
                task_id, st.task, f"{model} berulang kali salah format JSON tool", target):
            st.parse_fails = 0
            self._save_checkpoint(task_id, st.messages, st.extra())
            return _AGAIN
        if st.parse_fails >= MAX_PARSE_FAILS:
            self._save_checkpoint(task_id, st.messages, st.extra())
            self._fail(task_id, "Model berulang kali tidak mengikuti format JSON tool. Coba model lain "
                                "atau atur model Perencana/Online untuk eskalasi.")
            return _STOP
        return _AGAIN

    def _count_escalation_step(self, task_id: str, task: dict, role: str, model: str) -> None:
        """Satu langkah model eskalasi terpakai; setelah ESC_STEPS langkah kembali ke peran normal."""
        if task["_esc_left"] > 0 and role == task["_esc_role"]:
            task["_esc_left"] -= 1
            if task["_esc_left"] == 0:
                self._event(task_id, "escalation_end", {"role": task["_esc_role"], "model": model})
                task["_esc_role"] = None

    async def _set_pending_call(self, st: _LoopState, call: dict, code: str | None, role: str, model: str,
                                target: tuple[str, str], stats: dict) -> None:
        st.pending_call = {"tool": call["tool"], "args": call.get("args") or {}, "code": code,
                           "thought": str(call.get("thought", ""))[:2000]}
        # write_file tanpa isi (model sering berhenti setelah JSON): minta isinya langsung, TANPA
        # menghabiskan langkah. Dulu ini memakan 1 langkah + 1 error untuk hampir setiap file.
        pargs = st.pending_call["args"]
        if (call["tool"] == "write_file" and code is None and isinstance(pargs, dict)
                and pargs.get("content") is None and isinstance(pargs.get("path"), str)):
            filled = await self._ask_file_content(st.task_id, st.messages, target, role, pargs["path"], st.task)
            if filled is not None:
                st.pending_call["code"] = filled
        self._event(st.task_id, "thought", {"text": st.pending_call["thought"], "role": role, "model": model, **stats})

    async def _run_pending(self, st: _LoopState) -> bool:
        """Jalankan st.pending_call. True = _loop berhenti (menunggu persetujuan atau task selesai)."""
        task_id, task, pending_call = st.task_id, st.task, st.pending_call
        name = pending_call["tool"]
        tool = agent_tools.TOOLS.get(name)
        stage = tool.stage if tool else "EXECUTING"
        if stage == "EXECUTING" and st.last_failed_run:
            stage = "FIXING"
        self._set_stage(task_id, stage, f"{name}: {json.dumps(pending_call['args'], ensure_ascii=False)[:200]}")
        self._event(task_id, "tool_call", {"tool": name, "args": pending_call["args"],
                                           "has_code_block": pending_call.get("code") is not None})
        ctx = ToolContext(svc=self.svc, user=st.user, task=task, root=st.root, ai_perms=st.ai_perms,
                          code_block=pending_call.get("code"))
        runs_before = len(task["_runs"])
        task["_last_job"] = None
        targs = pending_call["args"] if isinstance(pending_call["args"], dict) else {}
        act = self._tool_activity(task, st.root, name, pending_call, targs)
        self._activity[task_id] = act
        self._notify(task_id)
        try:
            obs = await agent_tools.call(ctx, name, pending_call["args"])
            ok = True
        except NeedsApproval:
            act.update(done=True, ok=True, output="Menunggu persetujuan perubahan sebelum menjalankan kode",
                       finished=_now(), process_id=task.get("_last_job"))
            self._save_checkpoint(task_id, st.messages, st.extra(pending_call))
            self._set_stage(task_id, "WAITING_APPROVAL", "Menunggu persetujuan proposal sebelum menjalankan/menguji kode")
            self._event(task_id, "approval", {"pending": self.public(self._row(task_id))["pending_proposals"]})
            return True
        except ToolError as e:
            obs, ok = f"ERROR: {e}", False
        self._record_tool_result(st, name, act, targs, obs, ok, runs_before)
        if name in ("finish", "finish_analysis") and ok:
            self._finish(task_id, task, st.steps_used, task.get("_finish") or {}, analysis=task.get("_analysis"))
            return True
        return False

    def _record_tool_result(self, st: _LoopState, name: str, act: dict, targs: dict, obs: str, ok: bool,
                            runs_before: int) -> None:
        """Bukukan hasil tool: layar Live, error berulang, hasil run/test, rencana, progres, checkpoint."""
        task_id, task = st.task_id, st.task
        act.update(done=True, ok=ok, output=obs[-ACT_TEXT:], finished=_now(), process_id=task.get("_last_job"))
        if name in FILE_TOOLS:
            act["file"] = self._read_for_live(st.root, targs.get("path")) or act.get("file")
        self._notify(task_id)
        st.pending_call = None
        obs = self._note_repeated_error(task_id, task, name, ok, obs, st.same_err)
        if len(task["_runs"]) > runs_before:
            st.last_failed_run = self._note_run_result(task_id, task, st.fail_limit)
        self._event(task_id, "observation", {"tool": name, "ok": ok, "text": obs[:8000]})
        if name == "update_plan" and ok:
            st.steps_used = self._note_plan_update(task_id, task, st.steps_used)
        self._update(task_id, progress=self._progress(task, st.steps_used, st.row["max_steps"]))
        st.messages.append({"role": "user", "content": f"[hasil tool {name}]\n{obs}"})
        self._save_checkpoint(task_id, st.messages, st.extra())

    # ---------- bagian _loop yang dipisah (status task, gerbang finish, pembukuan hasil tool) ----------
    @staticmethod
    def _task_state(task_id: str, row: dict, ck: dict) -> dict:
        """Status kerja task dari baris DB + checkpoint (peran/eskalasi/peninjauan ikut checkpoint)."""
        ast = ck.get("agent_state") or {}
        return {"id": task_id, "project_id": row["project_id"], "auto_apply": bool(row["auto_apply"]),
                "_mode": row.get("mode") or "kode",
                "_plan": json.loads(row.get("plan") or "[]"), "_runs": ck.get("runs", []),
                "_esc_role": ast.get("esc_role"), "_esc_left": int(ast.get("esc_left") or 0),
                "_reviews": int(ast.get("reviews") or 0), "_review_pending": bool(ast.get("review_pending")),
                "_fail_runs": int(ast.get("fail_runs") or 0), "_free_plans": int(ast.get("free_plans") or 0),
                "_diff_reviews": int(ast.get("diff_reviews") or 0),
                "_diff_reviewed_at": int(ast.get("diff_reviewed_at") or 0),
                "_role_note": ast.get("role_note"), "_compaction": ast.get("compaction")}

    @staticmethod
    def _checkpoint_extra(task: dict, pc: dict | None = None) -> dict:
        return {"runs": task["_runs"], "pending_call": pc, "agent_state": {
            "esc_role": task["_esc_role"], "esc_left": task["_esc_left"], "reviews": task["_reviews"],
            "review_pending": task["_review_pending"], "fail_runs": task["_fail_runs"],
            "free_plans": task["_free_plans"], "diff_reviews": task["_diff_reviews"],
            "diff_reviewed_at": task["_diff_reviewed_at"], "role_note": task.get("_role_note"),
            "compaction": task.get("_compaction")}}

    def _hold_finish(self, task_id: str, task: dict, tool: str, role: str, model: str, messages: list[dict],
                     steps_used: int) -> tuple[bool, int]:
        """(ditahan?, steps_used). finish ditahan untuk tinjau-diri diff, lalu untuk Peninjau bila diatur."""
        diff_text = self._diff_review_text(task_id, task) if tool == "finish" else None
        if diff_text is not None:
            # Tinjau-diri: agen membaca ulang diff gabungan semua perubahannya sebelum boleh selesai
            # (tidak menghabiskan langkah; diulang bila ada proposal baru setelah tinjauan terakhir).
            task["_diff_reviews"] += 1
            steps_used = max(0, steps_used - 1)
            self._update(task_id, steps_used=steps_used)
            messages.append({"role": "user", "content": DIFF_REVIEW_PROMPT.format(diff=diff_text)})
            self._event(task_id, "diff_review", {"round": task["_diff_reviews"], "chars": len(diff_text)})
            self._set_stage(task_id, "REVIEWING", "Agen membaca ulang semua perubahannya (diff) sebelum selesai")
            return True, steps_used
        if role == "reviewer":
            task["_review_pending"] = False
            self._event(task_id, "review", {"model": model, "approved": tool == "finish"})
        elif tool == "finish" and self.svc.ai.role_target("reviewer") is not None and task["_reviews"] < MAX_REVIEWS:
            # Tahan dulu: Peninjau memeriksa hasil sebelum task dinyatakan selesai.
            task["_reviews"] += 1
            task["_review_pending"] = True
            messages.append({"role": "user", "content": REVIEW_PROMPT})
            self._set_stage(task_id, "REVIEWING", "Peninjau memeriksa hasil sebelum task selesai")
            return True, steps_used
        return False, steps_used

    def _tool_activity(self, task: dict, root: Path, name: str, pending_call: dict, targs: dict) -> dict:
        """Aktivitas live (layar Live/editor) untuk satu panggilan tool."""
        act = {"id": self._next_act_id(), "kind": "tool", "tool": name,
               "args": self._clip_args(pending_call["args"]), "path": targs.get("path"),
               "code": (pending_call.get("code") or "")[:ACT_TEXT], "thought": pending_call.get("thought", ""),
               "started": _now(), "done": False, "ok": None, "output": "", "file": None, "_task": task}
        if name == "read_file":
            act["file"] = self._read_for_live(root, targs.get("path"))
        return act

    def _note_repeated_error(self, task_id: str, task: dict, name: str, ok: bool, obs: str, same_err: dict) -> str:
        """Error tool yang SAMA berturut-turut: beri peringatan ke model dan coba eskalasi."""
        sig = f"{name}|{obs[:200]}" if not ok else None
        same_err["n"] = (same_err["n"] + 1 if sig == same_err["sig"] else 1) if sig else 0
        same_err["sig"] = sig
        if same_err["n"] >= 2:
            obs += ("\nPERINGATAN: kesalahan yang SAMA terulang. Jangan kirim panggilan yang sama lagi; "
                    "ikuti contoh format di atas dengan tepat.")
            if task["_esc_left"] == 0:
                cur = self._target(self._pick_role(task))
                if self._escalate(task_id, task, f"Error yang sama terulang {same_err['n']}x ({name})", cur):
                    same_err["n"] = 0
        return obs

    def _note_run_result(self, task_id: str, task: dict, fail_limit: int) -> bool:
        """Catat hasil run/test terakhir; eskalasi bila gagal berturut-turut. Kembalikan True bila gagal."""
        r = task["_runs"][-1]
        failed = not (r["status"] == "COMPLETED" and r["exit_code"] == 0)
        task["_fail_runs"] = task["_fail_runs"] + 1 if failed else 0
        if task["_fail_runs"] >= fail_limit and task["_esc_left"] == 0:
            cur = self._target(self._pick_role(task))
            if self._escalate(task_id, task, f"Verifikasi gagal {task['_fail_runs']} kali berturut-turut", cur):
                task["_fail_runs"] = 0
        return failed

    def _note_plan_update(self, task_id: str, task: dict, steps_used: int) -> int:
        self._update(task_id, plan=json.dumps(task["_plan"], ensure_ascii=False))
        self._event(task_id, "plan", {"steps": task["_plan"]})
        # Memperbarui rencana hanya pencatatan: tidak menghabiskan jatah langkah (maks FREE_PLAN_UPDATES
        # kali per task supaya tidak bisa jadi loop tanpa akhir).
        if task["_free_plans"] < FREE_PLAN_UPDATES and steps_used > 0:
            task["_free_plans"] += 1
            steps_used -= 1
            self._update(task_id, steps_used=steps_used)
        return steps_used

    def _diff_review_text(self, task_id: str, task: dict) -> str | None:
        """Diff gabungan proposal task untuk ditinjau agen sebelum finish; None bila tidak perlu (tidak ada
        perubahan baru sejak tinjauan terakhir, atau batas tinjauan tercapai)."""
        if task["_diff_reviews"] >= MAX_DIFF_REVIEWS:
            return None
        rows = self.db.all("SELECT id FROM ai_proposals WHERE task_id=? AND status IN ('pending','approved') ORDER BY id",
                           (task_id,))
        if not rows or rows[-1]["id"] <= task["_diff_reviewed_at"]:
            return None
        task["_diff_reviewed_at"] = rows[-1]["id"]
        props = sorted(self.svc.ai.proposals(task["project_id"], None, None, task_id), key=lambda p: p["id"])
        parts, total = [], 0
        for p in props:
            if p.get("status") not in ("pending", "approved"):
                continue
            label = "diterapkan" if p["status"] == "approved" else "MENUNGGU PERSETUJUAN"
            head = f"### {p['path']} ({p.get('action', 'write')}, {label}, +{p.get('additions', 0)}/-{p.get('deletions', 0)})"
            body = (p.get("diff") or "").strip() or "(tanpa diff)"
            chunk = head + "\n```diff\n" + body + "\n```"
            if total + len(chunk) > DIFF_REVIEW_CHARS:
                parts.append(f"... diff {len(props) - len(parts)} proposal lain dipotong (baca filenya dengan read_file)")
                break
            parts.append(chunk)
            total += len(chunk)
        return "\n\n".join(parts) if parts else None

    def _finish(self, task_id: str, task: dict, steps_used: int, fin: dict, incomplete: str | None = None,
                analysis: dict | None = None) -> None:
        props = self.db.all("SELECT id, path, action, status, risk, additions, deletions FROM ai_proposals "
                            "WHERE task_id=? ORDER BY id", (task_id,))
        report = {
            "verified": self._verified(props, task.get("_runs") or [], steps_used, task.get("_plan") or []),
            "ai_generated": {k: fin.get(k) for k in ("summary", "limitations", "remaining")},
            "note": "Bagian 'verified' dihitung server dari data nyata; 'ai_generated' adalah klaim model.",
        }
        if analysis:
            # Mode analisis: laporan temuan terstruktur (arsitektur + bug + pengembangan) dari model.
            report["analysis"] = analysis
        if incomplete:
            report["incomplete"] = incomplete
        status = "FAILED" if incomplete else "COMPLETED"
        self._update(task_id, status=status, stage=status, report=json.dumps(report, ensure_ascii=False, default=str),
                     progress=1.0 if not incomplete else self._progress(task, steps_used, 1), current_op="",
                     error=incomplete or "", finished_at=_now())
        self._event(task_id, "report", report)
        self._event(task_id, "status", {"status": status, "message": incomplete or "Task selesai"})

    @staticmethod
    def _verified(props: list[dict], runs: list[dict], steps_used: int, plan: list) -> dict:
        """Bagian laporan yang dihitung server dari data nyata (proposal & hasil eksekusi)."""
        tests = [r for r in runs if r["kind"] == "test"]
        passed = sum(1 for r in tests if r["status"] == "COMPLETED" and r["exit_code"] == 0)
        return {
            "proposals": props,
            "files_changed": sorted({p["path"] for p in props if p["status"] == "approved"}),
            "files_pending": sorted({p["path"] for p in props if p["status"] == "pending"}),
            "runs": runs,
            "tests_passed": passed,
            "tests_failed": len(tests) - passed,
            "steps_used": steps_used,
            "plan": plan,
        }


def _loop_running() -> bool:
    try:
        asyncio.get_running_loop()
        return True
    except RuntimeError:
        return False
