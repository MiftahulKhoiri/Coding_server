"""Ganti model ONLINE otomatis saat kuota/token gratis habis, lalu lanjutkan pekerjaan yang sama.

Penyedia online gratis (Groq, Gemini, OpenRouter, …) punya batas per menit dan per hari. Bila model yang
dipakai menjawab "kuota habis" (HTTP 429/402 atau pesan quota/credit), model itu ditandai habis untuk
sementara dan permintaan yang SAMA langsung dikirim ke model berikutnya di daftar cadangan:

* AI Chat: bila jawaban belum mulai, diulang di model cadangan; bila sudah setengah jalan, model cadangan
  diminta melanjutkan dari titik terakhir (jawaban tetap satu).
* AI Agent: langkah yang gagal diulang dengan model cadangan; riwayat task (rencana, hasil tool) tetap,
  jadi task berjalan terus. Langkah berikutnya otomatis melewati model yang masih habis.

Hanya untuk model ONLINE: model lokal (llama-server) tidak punya kuota dan tidak pernah diganti.
"""
from __future__ import annotations

import re
import time

from backend.core.exceptions import AppError, NotFound
from backend.core.logging import get_logger
from backend.services.ai_providers import RateLimited, RequestTooLarge

log = get_logger("ai_fallback")

META_KEY = "ai_fallback"
MAX_CHAIN = 100  # praktis tanpa batas; hanya pengaman agar daftar tidak tak hingga
_QUOTA = re.compile(r"quota|credit|insufficient|billing|exceeded|exhausted|rate.?limit|too many requests|"
                    r"limit reached|per day|daily|payment|free.?tier|tokens per", re.I)
_DAILY = re.compile(r"per.?day|daily|PerDay|\bTPD\b|\bRPD\b|insufficient|credit|billing|payment", re.I)
_STATUS = re.compile(r"menjawab (\d{3})")

CONTINUE_PROMPT = ("Jawabanmu sebelumnya terputus karena batas penyedia. Lanjutkan TEPAT dari kata terakhir di atas, "
                   "tanpa mengulang bagian yang sudah ditulis dan tanpa pembuka.")


def is_quota_error(e: BaseException) -> bool:
    """Error yang layak dipindah ke model lain (kuota/token habis), bukan error kode/permintaan biasa."""
    if isinstance(e, (RateLimited, RequestTooLarge)):
        return True
    if not isinstance(e, AppError):
        return False
    msg = e.message or ""
    m = _STATUS.search(msg)
    status = int(m.group(1)) if m else 0
    if status in (402, 429):
        return True
    return status in (401, 403) and bool(_QUOTA.search(msg))


def cooldown_seconds(e: BaseException) -> float:
    """Berapa lama model dianggap habis. Kuota harian/kredit: 1 jam (dicoba lagi sesudahnya)."""
    msg = getattr(e, "message", "") or ""
    if _DAILY.search(msg) or getattr(e, "too_large", False):
        return 3600.0
    ra = getattr(e, "retry_after", None)
    if isinstance(e, RateLimited):
        return float(min(max(ra or 60.0, 30.0), 600.0)) + 5.0
    return 3600.0


class OnlineFallback:
    def __init__(self, ai) -> None:
        self.ai = ai
        self.exhausted: dict[tuple[str, str], dict] = {}  # (cid, model) -> {until, reason, since}

    # ---------- konfigurasi ----------
    def config(self) -> dict:
        import json

        row = self.ai.db.one("SELECT value FROM meta WHERE key=?", (META_KEY,))
        data = {"enabled": False, "chain": []}
        if row:
            try:
                data.update(json.loads(row["value"]))
            except ValueError:
                pass
        return data

    def _is_online(self, cid: str) -> bool:
        try:
            return self.ai._conn_row(cid)["location"] == "online"
        except NotFound:
            return False

    def save(self, patch: dict) -> dict:
        import json

        data = self.config()
        if patch.get("enabled") is not None:
            data["enabled"] = bool(patch["enabled"])
        if patch.get("chain") is not None:
            chain, seen = [], set()
            for item in patch["chain"]:
                cid, model = str(item.get("connection_id") or ""), str(item.get("model") or "").strip()
                if not cid or not model:
                    raise AppError("Setiap cadangan butuh koneksi dan model", code="bad_fallback")
                row = self.ai._conn_row(cid)
                if row["location"] != "online":
                    raise AppError(f"{row['name']} adalah koneksi lokal; cadangan hanya untuk model online",
                                   code="fallback_not_online")
                if (cid, model) in seen:
                    continue
                seen.add((cid, model))
                chain.append({"connection_id": cid, "model": model})
            if len(chain) > MAX_CHAIN:
                raise AppError(f"Maksimal {MAX_CHAIN} model cadangan", code="bad_fallback")
            data["chain"] = chain
        self.ai.db.execute("INSERT OR REPLACE INTO meta(key, value) VALUES(?, ?)", (META_KEY, json.dumps(data)))
        return self.public()

    def public(self) -> dict:
        conf = self.config()
        names = {r["id"]: r["name"] for r in self.ai.connections()}
        now = time.time()
        return {
            "enabled": bool(conf.get("enabled")),
            "chain": [{**c, "connection_name": names.get(c["connection_id"], "(koneksi dihapus)")}
                      for c in conf.get("chain", [])],
            "exhausted": [{"connection_id": k[0], "connection_name": names.get(k[0], k[0]), "model": k[1],
                           "until": v["until"], "seconds_left": int(v["until"] - now), "reason": v["reason"]}
                          for k, v in sorted(self.exhausted.items(), key=lambda kv: kv[1]["until"]) if v["until"] > now],
        }

    def clear(self) -> dict:
        self.exhausted.clear()
        return self.public()

    # ---------- pemakaian ----------
    def available(self, key: tuple[str, str]) -> bool:
        v = self.exhausted.get(key)
        if v and v["until"] <= time.time():
            self.exhausted.pop(key, None)
            return True
        return v is None

    def candidates(self, primary: tuple[str, str]) -> list[tuple[str, str]]:
        """Urutan model yang dicoba: yang masih punya kuota dulu (utama lalu cadangan), yang habis paling akhir.

        Model utama lokal / fitur mati → hanya model utama (perilaku lama)."""
        conf = self.config()
        if not conf.get("enabled") or not self._is_online(primary[0]):
            return [primary]
        chain: list[tuple[str, str]] = [primary]
        for c in conf.get("chain", []):
            key = (c["connection_id"], c["model"])
            if key not in chain and self._is_online(key[0]):
                chain.append(key)
        fresh = [k for k in chain if self.available(k)]
        tired = sorted((k for k in chain if k not in fresh), key=lambda k: self.exhausted[k]["until"])
        return fresh + tired

    def mark(self, key: tuple[str, str], e: BaseException) -> float:
        secs = cooldown_seconds(e)
        self.exhausted[key] = {"until": time.time() + secs, "since": time.time(),
                               "reason": (getattr(e, "message", "") or str(e))[:300]}
        log.info("Model online %s (%s) kuota habis, diistirahatkan %.0f dtk", key[1], key[0], secs)
        return secs

    def label(self, key: tuple[str, str]) -> str:
        try:
            return f"{key[1]} ({self.ai._conn_row(key[0])['name']})"
        except NotFound:
            return key[1]
