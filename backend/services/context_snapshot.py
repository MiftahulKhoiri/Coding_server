"""Snapshot konteks ASLI yang dikirim ke model (agent, Uji Model, AI Chat) untuk layar "Membaca konteks" aplikasi.

* Disimpan di memori saja, satu per kunci (task / uji / percakapan), diganti setiap panggilan model.
* Yang disimpan hanya REFERENSI ke daftar pesan yang benar-benar dikirim ke ``prov.stream_chat`` (salinan dangkal
  daftar, isi string tidak digandakan) + riwayat sebelum dipangkas (juga referensi), sehingga pesan yang dipangkas /
  dibuang ``_compact`` bisa ditandai tanpa menyalin isi besar.
* Label pesan (System, Tugas, Hasil tool · run_file, Jawaban model, …) dan perkiraan token dihitung saat diminta.
* Respons dibatasi ``MAX_RESPONSE_CHARS``: isi yang melewati batas dipotong dengan penanda jelas (``truncated``).
"""
from __future__ import annotations

import re
import time
from collections import OrderedDict

MAX_RESPONSE_CHARS = 2_000_000   # ±2 MB teks per respons endpoint konteks
MAX_KEYS = 64                    # snapshot yang disimpan (task/uji/percakapan terbaru)
CHARS_PER_TOKEN = 4              # sama dengan perkiraan approx_prompt_tokens di layar Live

ROLE_PROMPT_MARK = "\n\nPERANMU SAAT INI: "   # server <= 1.28: instruksi peran di system prompt
ROLE_NOTE_PREFIX = "[peran] Peran sekarang: "  # server 1.29+: instruksi peran sebagai pesan di akhir riwayat
PROMPT_EXTRA_MARK = "\n\nAturan khusus model ini:\n"
TOOL_RESPONSE_OPEN, TOOL_RESPONSE_CLOSE = "<tool_response>\n", "\n</tool_response>"
# Penanda isi yang dipersingkat _compact (juga pada pemangkasan yang sudah dibekukan di riwayat langkah sebelumnya)
_COMPACT_NOTE = re.compile(r"…\[(?:balasan lama )?dipangkas")
_TOOL_RESULT = re.compile(r"\[hasil tool ([\w.\-]+)\]")
_USER_PREFIX = {"[peninjau]": "Instruksi peninjau", "[cek diff]": "Cek diff (semua perubahan)",
                "[lanjutan]": "Minta isi file"}


def approx_tokens(text: str) -> int:
    return (len(text) + CHARS_PER_TOKEN - 1) // CHARS_PER_TOKEN


def unwrap(content: str) -> str:
    """Isi pesan tanpa pembungkus <tool_response> (agent membungkus hasil tool untuk templat Qwen3.5)."""
    if content.startswith(TOOL_RESPONSE_OPEN) and content.endswith(TOOL_RESPONSE_CLOSE):
        return content[len(TOOL_RESPONSE_OPEN):-len(TOOL_RESPONSE_CLOSE)]
    return content


def label_for(msg: dict, index: int, total: int, kind: str = "agent") -> str:
    """Label mudah dibaca dari struktur pesan yang dibuat agent_service / ai_service / model_bench."""
    role = msg.get("role")
    content = unwrap(str(msg.get("content") or ""))
    if role == "system":
        parts = ["System"]
        if ROLE_PROMPT_MARK in content:
            parts.append("prompt peran")
        if PROMPT_EXTRA_MARK in content:
            parts.append("aturan model")
        if content.startswith("Konteks file proyek:"):
            return "System · konteks file proyek"
        return " + ".join(parts)
    if role == "assistant":
        return "Riwayat · jawaban AI" if kind == "chat" else "Jawaban model"
    return _user_label(content, index, total, kind)


def _user_label(content: str, index: int, total: int, kind: str) -> str:
    if content.startswith(ROLE_NOTE_PREFIX):
        return "Instruksi peran · " + content[len(ROLE_NOTE_PREFIX):].split("\n", 1)[0].strip()
    if content.startswith("[hasil tool]"):
        return "Hasil tool · format salah" if "FORMAT SALAH" in content[:40] else "Hasil tool"
    m = _TOOL_RESULT.match(content)
    if m:
        return f"Hasil tool · {m.group(1)}"
    for prefix, label in _USER_PREFIX.items():
        if content.startswith(prefix):
            return label
    if content.startswith("Proyek:") and "\nTUGAS:\n" in content:
        return "Tugas"
    if content.startswith("Jawabanmu sebelumnya terputus"):
        return "Minta lanjutkan"
    if kind == "chat":
        if index == total - 1:
            return "Pertanyaan + konteks file" if "\n\n---\n\n" in content and content.startswith("### ") else "Pertanyaan"
        return "Riwayat · pengguna"
    if kind == "bench":
        return "Soal kasus"
    return "Pesan pengguna"


class ContextStore:
    """Snapshot konteks terakhir per kunci (LRU kecil, di memori)."""

    def __init__(self, kind: str, max_keys: int = MAX_KEYS):
        self.kind = kind
        self.max_keys = max_keys
        self._snaps: OrderedDict[str, dict] = OrderedDict()
        self._rev = 0

    def put(self, key, sent: list[dict], meta: dict, history: list[dict] | None = None) -> int:
        """Catat pesan PERSIS yang dikirim ke penyedia. history = riwayat sebelum _compact (opsional)."""
        self._rev += 1
        key = str(key)
        self._snaps.pop(key, None)
        self._snaps[key] = {"rev": self._rev, "time": time.time(), "meta": dict(meta),
                            "sent": list(sent), "history": list(history) if history is not None else None}
        while len(self._snaps) > self.max_keys:
            self._snaps.popitem(last=False)
        return self._rev

    def rev(self, key) -> int | None:
        s = self._snaps.get(str(key))
        return s["rev"] if s else None

    def raw(self, key) -> dict | None:
        return self._snaps.get(str(key))

    def drop(self, key) -> None:
        self._snaps.pop(str(key), None)

    def render(self, key, limit: int = MAX_RESPONSE_CHARS) -> dict | None:
        s = self._snaps.get(str(key))
        if s is None:
            return None
        return render(s, self.kind, limit)


def compact_marks(history: list[dict] | None, sent: list[dict]) -> tuple[list[tuple[int, int]], dict[int, int]]:
    """Pemetaan hasil _compact: (daftar (indeks riwayat, jumlah karakter) pesan yang dibuang,
    {indeks pesan terkirim: panjang asli} untuk pesan yang dipangkas).

    _compact hanya memangkas isi pesan indeks >= 2 dan membuang pesan berurutan mulai indeks 2, jadi pesan terkirim
    ke-j (j >= 2) adalah riwayat ke-(j + jumlah dibuang)."""
    if not history:
        return [], {}
    k = len(history) - len(sent)
    if k < 0 or len(sent) < 2:
        return [], {}
    dropped = [(i, len(str(history[i].get("content") or ""))) for i in range(2, 2 + k)]
    shrunk: dict[int, int] = {}
    for j in range(2, len(sent)):
        h = history[j + k]
        if h.get("role") != sent[j].get("role"):
            return [], {}  # struktur tidak cocok (tidak terduga): jangan menandai apa pun
        hc, sc = str(h.get("content") or ""), unwrap(str(sent[j].get("content") or ""))
        if hc != sc:
            shrunk[j] = len(hc)
    return dropped, shrunk


def render(snap: dict, kind: str, limit: int = MAX_RESPONSE_CHARS) -> dict:
    sent, history = snap["sent"], snap["history"]
    dropped, shrunk = compact_marks(history, sent)
    n = len(sent)
    budget = limit
    truncated_any = False
    msgs: list[dict] = []
    total_tok = 0
    for i, m in enumerate(sent):
        content = str(m.get("content") or "")
        tok = approx_tokens(content)
        total_tok += tok
        earlier = i >= 2 and i not in shrunk and bool(_COMPACT_NOTE.search(content))
        item = {"index": i, "role": m.get("role"), "label": label_for(m, i, n, kind), "content": content,
                "chars": len(content), "approx_tokens": tok, "compacted": i in shrunk or earlier, "dropped": False}
        if i in shrunk:
            item["original_chars"] = shrunk[i]
        elif earlier:
            item["compacted_earlier"] = True  # dipersingkat & dibekukan pada langkah sebelumnya (panjang asli tak ada)
        if len(content) > budget:
            item["content"] = content[:max(0, budget)]
            item["truncated"] = True
            truncated_any = True
        budget -= len(item["content"])
        msgs.append(item)
    # Pesan yang dibuang _compact: tidak dikirim ke model, hanya penanda (tanpa isi).
    for pos, (hi, chars) in enumerate(dropped):
        h = history[hi]
        msgs.insert(2 + pos, {"index": None, "history_index": hi, "role": h.get("role"),
                              "label": label_for(h, hi, len(history), kind), "content": "", "chars": 0,
                              "original_chars": chars, "approx_tokens": 0, "compacted": True, "dropped": True})
    meta = dict(snap["meta"])
    meta.update(rev=snap["rev"], time=snap["time"], messages=n, approx_total_tokens=total_tok,
                total_chars=sum(len(str(m.get("content") or "")) for m in sent),
                dropped=len(dropped), compacted=len(shrunk),
                compacted_earlier=sum(1 for m in msgs if m.get("compacted_earlier")), history_messages=len(history) if history else n,
                truncated=truncated_any, limit_chars=limit)
    return {"meta": meta, "messages": msgs}
