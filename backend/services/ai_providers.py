"""Penyedia model AI: lokal (llama-server mode router, Ollama/llama-server biasa) dan online
(OpenAI-compatible: OpenAI, OpenRouter, Groq, DeepSeek, custom; Anthropic; Google Gemini).

Semua penyedia punya antarmuka sama:
  list_models()            -> [{id, status?, context_length?}]
  stream_chat(messages, …) -> async iterator ("delta"|"reasoning", teks)
  load(model) / unload(model) / model_status(model)  (hanya bermakna untuk llama-server router)
"""
from __future__ import annotations

import asyncio
import contextvars
import json
import re
from typing import AsyncIterator, Callable

import httpx

from backend.core.exceptions import AppError
from backend.core.logging import get_logger

log = get_logger("ai_providers")

KINDS = ("llama_router", "openai", "anthropic", "gemini")

# Templat koneksi yang ditawarkan di halaman "Model AI".
PRESETS = [
    {"key": "llama_local", "name": "llama-server lokal (Pi)", "kind": "llama_router", "location": "local",
     "base_url": "http://127.0.0.1:8080", "needs_key": False,
     "note": "llama-server mode router (--models-dir). Model dimuat saat diterapkan & dibongkar saat idle."},
    {"key": "ollama_local", "name": "Ollama lokal", "kind": "openai", "location": "local",
     "base_url": "http://127.0.0.1:11434", "needs_key": False, "note": "Ollama (API kompatibel OpenAI)."},
    {"key": "openai_local", "name": "Server lokal lain (OpenAI-compatible)", "kind": "openai", "location": "local",
     "base_url": "http://192.168.1.10:8080", "needs_key": False, "note": "llama-server/LM Studio/vLLM di PC lain."},
    {"key": "openai", "name": "OpenAI", "kind": "openai", "location": "online", "base_url": "https://api.openai.com",
     "needs_key": True, "note": ""},
    {"key": "openrouter", "name": "OpenRouter", "kind": "openai", "location": "online", "base_url": "https://openrouter.ai/api",
     "needs_key": True, "note": "Banyak model (ada yang gratis)."},
    {"key": "groq", "name": "Groq", "kind": "openai", "location": "online", "base_url": "https://api.groq.com/openai",
     "needs_key": True, "note": ""},
    {"key": "deepseek", "name": "DeepSeek", "kind": "openai", "location": "online", "base_url": "https://api.deepseek.com",
     "needs_key": True, "note": ""},
    {"key": "anthropic", "name": "Anthropic (Claude)", "kind": "anthropic", "location": "online",
     "base_url": "https://api.anthropic.com", "needs_key": True, "note": ""},
    {"key": "gemini", "name": "Google Gemini", "kind": "gemini", "location": "online",
     "base_url": "https://generativelanguage.googleapis.com", "needs_key": True, "note": ""},
    {"key": "custom", "name": "Custom (OpenAI-compatible)", "kind": "openai", "location": "online",
     "base_url": "https://", "needs_key": True, "note": "Isi URL dasar tanpa /v1."},
]


def env_connection_kind(base: str, kind: str = "auto") -> tuple[str, str]:
    """(kind, location) untuk koneksi dari konfigurasi server. ``auto`` menebak dari URL."""
    from ipaddress import ip_address, ip_network
    from urllib.parse import urlparse

    host = (urlparse(base).hostname or "").lower()
    try:
        ip = ip_address(host)
        # 100.64.0.0/10 = CGNAT/Tailscale (mesin sendiri lewat VPN dianggap lokal)
        local = ip.is_private or ip.is_loopback or ip.is_link_local or (
            ip.version == 4 and ip in ip_network("100.64.0.0/10"))
    except ValueError:
        local = host == "localhost" or host.endswith((".local", ".lan", ".home", ".internal", ".ts.net")) or "." not in host
    location = "local" if local else "online"
    k = (kind or "auto").strip().lower()
    if k in ("openai", "llama_router", "anthropic", "gemini"):
        return k, location
    if "anthropic.com" in host:
        return "anthropic", location
    if "generativelanguage.googleapis.com" in host:
        return "gemini", location
    return "openai", location


def normalize_base(url: str) -> str:
    url = (url or "").strip().rstrip("/")
    for suffix in ("/v1/chat/completions", "/v1beta", "/v1"):
        if url.endswith(suffix):
            url = url[: -len(suffix)]
    if not url.startswith(("http://", "https://")):
        raise AppError("URL harus diawali http:// atau https://", code="bad_url")
    return url


def http_client(timeout: float = 30.0) -> httpx.AsyncClient:
    """Dipisah agar bisa diganti transport tiruan saat pengujian."""
    return httpx.AsyncClient(timeout=httpx.Timeout(timeout, read=300.0), trust_env=False)


# ---------- batas pemakaian penyedia online (HTTP 429) ----------
RATE_RETRIES = 4          # coba ulang maksimal setelah 429 (lalu gagal dengan pesan jelas)
RATE_MAX_WAIT = 60.0      # detik maksimal per tunggu
RATE_MIN_WAIT = 1.0       # detik minimal per tunggu
RATE_PAD = 0.5            # cadangan agar jendela per menit penyedia benar-benar lewat
# Pemberitahuan status saat menunggu (diatur pemanggil: agent → current_op, Uji Model → log). Per-task (contextvar).
rate_limit_note: contextvars.ContextVar[Callable[[str], None] | None] = contextvars.ContextVar("rate_limit_note", default=None)
# True bila ada model online cadangan (ai_fallback): jangan menunggu lama saat 429, langsung lempar agar
# pemanggil pindah ke model cadangan. Tunggu singkat (≤ RATE_FAST_WAIT dtk, sekali) tetap dilakukan.
rate_limit_fast_fail: contextvars.ContextVar[bool] = contextvars.ContextVar("rate_limit_fast_fail", default=False)
RATE_FAST_WAIT = 8.0
# Progres pemrosesan prompt dari llama-server (``return_progress: true``): dipanggil dengan dict
# {total, cache, processed, time_ms} selama konteks dibaca, sebelum token pertama. Per-task (contextvar).
prompt_progress_note: contextvars.ContextVar[Callable[[dict], None] | None] = contextvars.ContextVar(
    "prompt_progress_note", default=None)
_RETRY_IN = re.compile(r"(?:try again|retry)\s+in\s+([\d.]+)\s*(ms|s|sec|seconds?)?", re.I)
# Format Groq: "try again in 7m12.5s" / "1h2m3s" (menit/jam; "m" BUKAN detik)
_RETRY_HMS = re.compile(r"(?:try again|retry)\s+in\s+(?:(\d+)h)?(?:(\d+)m(?!s))?(?:([\d.]+)s)?", re.I)
_RETRY_DELAY = re.compile(r'"retryDelay"\s*:\s*"([\d.]+)s"')
_LIMIT_USED = re.compile(r"Limit\s+(\d+),\s*Used\s+(\d+),\s*Requested\s+(\d+)", re.I)
# Groq 413: "... tokens per minute (TPM): Limit 6000, Requested 7340, please reduce your message size"
_LIMIT_REQ = re.compile(r"Limit\s+(\d+)(?:,\s*Used\s+\d+)?,\s*Requested\s+(\d+)", re.I)
TRANSIENT_CODES = ("ai_unreachable",)


class RateLimited(AppError):
    """Penyedia menjawab 429 (kuota per menit). retry_after: detik yang diminta penyedia (None = tidak disebut);
    too_large: satu permintaan saja sudah melebihi batas per menit → menunggu tidak akan menolong;
    limit_tokens: batas token per menit dari pesan penyedia (None = tidak disebut)."""

    def __init__(self, message: str, retry_after: float | None, too_large: bool = False,
                 limit_tokens: int | None = None):
        super().__init__(message, code="ai_rate_limit", status_code=502)
        self.retry_after = retry_after
        self.too_large = too_large
        self.limit_tokens = limit_tokens


class RequestTooLarge(AppError):
    """Penyedia menjawab 413: satu permintaan (prompt + max_tokens) melebihi batas token penyedia.
    Agent memangkas riwayat agar muat di ``limit_tokens``; bila tetap tidak muat, pindah ke model cadangan."""

    too_large = True

    def __init__(self, message: str, limit_tokens: int | None):
        super().__init__(message, code="ai_too_large", status_code=502)
        self.limit_tokens = limit_tokens


def is_transient(e: BaseException) -> bool:
    """Gangguan sesaat (koneksi putus, server penyedia 5xx) yang layak dicoba ulang tanpa mengubah permintaan."""
    if not isinstance(e, AppError) or isinstance(e, (RateLimited, RequestTooLarge)):
        return False
    if e.code in TRANSIENT_CODES:
        return True
    m = re.search(r"menjawab (5\d\d)", e.message or "")
    return bool(m) and m.group(1) in ("500", "502", "503", "504", "529")


def _retry_after(resp: httpx.Response, body: str) -> float | None:
    h = resp.headers.get("retry-after")
    if h:
        try:
            return float(h)
        except ValueError:
            pass
    m = _RETRY_HMS.search(body)
    if m and (m.group(1) or m.group(2)):
        return int(m.group(1) or 0) * 3600 + int(m.group(2) or 0) * 60 + float(m.group(3) or 0)
    m = _RETRY_IN.search(body)
    if m:
        v = float(m.group(1))
        return v / 1000 if (m.group(2) or "").lower() == "ms" else v
    m = _RETRY_DELAY.search(body)
    return float(m.group(1)) if m else None


def _err(resp: httpx.Response, body: str) -> AppError:
    msg = body[:400]
    try:
        j = json.loads(body)
        e = j.get("error", j)
        msg = e.get("message", msg) if isinstance(e, dict) else str(e)
    except Exception:
        pass
    if resp.status_code == 429:
        lu = _LIMIT_USED.search(msg)
        too_large = bool(lu and int(lu.group(3)) > int(lu.group(1)))
        return RateLimited(f"Penyedia AI menjawab 429: {msg}", _retry_after(resp, body), too_large,
                           int(lu.group(1)) if lu else None)
    if resp.status_code == 413:
        lr = _LIMIT_REQ.search(msg)
        return RequestTooLarge(f"Penyedia AI menjawab 413: {msg}", int(lr.group(1)) if lr else None)
    code = "ai_auth" if resp.status_code in (401, 403) else "ai_error"
    return AppError(f"Penyedia AI menjawab {resp.status_code}: {msg}", code=code, status_code=502)


async def _sse_lines(resp: httpx.Response) -> AsyncIterator[str]:
    async for line in resp.aiter_lines():
        line = line.strip()
        if line.startswith("data:"):
            yield line[5:].strip()


def _num(v):
    return v if isinstance(v, (int, float)) and not isinstance(v, bool) else None


class Provider:
    def __init__(self, base_url: str, api_key: str = ""):
        self.base = normalize_base(base_url)
        self.key = api_key
        # Statistik panggilan stream_chat terakhir (bila penyedia mengirimnya): prompt_tokens,
        # completion_tokens, gen_tps (token/detik generasi), prompt_tps. Dipakai agent & Uji Model.
        self.last_stats: dict = {}

    supports_load = False

    async def list_models(self) -> list[dict]:
        raise NotImplementedError

    async def stream_chat(self, model: str, messages: list[dict], temperature: float | None,
                          max_tokens: int | None, extra: dict | None = None) -> AsyncIterator[tuple[str, str]]:
        """extra: parameter tambahan dari profil model (top_p, top_k, min_p, presence_penalty, repeat_penalty,
        chat_template_kwargs). Penyedia memetakan yang ia dukung saja.

        Bila penyedia online menjawab 429 (batas token/permintaan per menit) SEBELUM jawaban mulai mengalir,
        tunggu sesuai permintaan penyedia lalu coba lagi (maks. RATE_RETRIES kali). llama-server lokal tidak
        pernah mengirim 429, jadi jalur lokal tidak berubah."""
        attempt = 0
        while True:
            started = False
            try:
                async for item in self._stream_once(model, messages, temperature, max_tokens, extra):
                    started = True
                    yield item
                return
            except RateLimited as e:
                fast = rate_limit_fast_fail.get()
                if fast and (attempt >= 1 or e.retry_after is None or e.retry_after > RATE_FAST_WAIT):
                    raise  # ada model cadangan: pindah sekarang daripada menunggu
                if started or e.too_large or attempt >= RATE_RETRIES:
                    if e.too_large:
                        e.message += (" — satu permintaan sudah melebihi batas per menit penyedia; menunggu tidak "
                                      "menolong (perkecil konteks atau naikkan tier penyedia).")
                    raise
                attempt += 1
                wait = min(RATE_MAX_WAIT, max(RATE_MIN_WAIT, e.retry_after if e.retry_after is not None else 2.0 ** (attempt + 1)))
                wait = round(wait + RATE_PAD, 2)
                log.info("Batas penyedia AI (429) untuk %s: tunggu %.1f dtk lalu coba lagi (%d/%d)",
                         model, wait, attempt, RATE_RETRIES)
                note = rate_limit_note.get()
                if note:
                    try:
                        note(f"⏳ Batas pemakaian penyedia AI tercapai — menunggu {wait:.0f} dtk lalu mencoba lagi "
                             f"({attempt}/{RATE_RETRIES})")
                    except Exception:
                        pass
                await asyncio.sleep(wait)

    def _stream_once(self, model: str, messages: list[dict], temperature: float | None,
                     max_tokens: int | None, extra: dict | None = None) -> AsyncIterator[tuple[str, str]]:
        raise NotImplementedError

    async def load(self, model: str) -> None:
        return None

    async def unload(self, model: str) -> None:
        return None

    async def server_info(self, model: str) -> dict:
        """Info server untuk model (dipakai agent): n_ctx (konteks per slot), total_slots, llama_cpp (server
        llama.cpp: mendukung id_slot/cache_prompt/return_progress), tool_response_wrap (templat chat menganggap
        pesan user ``<tool_response>…</tool_response>`` sebagai hasil tool → jawaban assistant lama dirender sama
        persis seperti saat dibuat, cache prompt tidak hilang). {} bila tidak diketahui."""
        return {}

    async def model_status(self, model: str) -> str | None:
        return "loaded"


class OpenAIProvider(Provider):
    def headers(self) -> dict:
        h = {"Content-Type": "application/json"}
        if self.key:
            h["Authorization"] = f"Bearer {self.key}"
        if "openrouter.ai" in self.base:
            h["X-Title"] = "CODING_SERVER"
        return h

    async def _models_raw(self) -> list[dict]:
        async with http_client(15) as c:
            try:
                r = await c.get(f"{self.base}/v1/models", headers=self.headers())
            except httpx.HTTPError as e:
                raise AppError(f"Tidak bisa menghubungi {self.base}: {e}", code="ai_unreachable", status_code=502)
        if not r.is_success:
            raise _err(r, r.text)
        data = r.json()
        return data.get("data") or data.get("models") or []

    async def server_info(self, model: str) -> dict:
        info: dict = {}
        try:
            async with http_client(8) as c:
                r = await c.get(f"{self.base}/props", params={"model": model}, headers=self.headers())
            j = r.json() if r.is_success else {}
        except (httpx.HTTPError, ValueError):
            j = {}
        if isinstance(j, dict) and ("default_generation_settings" in j or "total_slots" in j):
            dgs = j.get("default_generation_settings") or {}
            n_ctx = _num(dgs.get("n_ctx")) or _num(j.get("n_ctx"))
            if n_ctx and n_ctx > 0:
                info["n_ctx"] = int(n_ctx)
            if _num(j.get("total_slots")) and j["total_slots"] > 0:
                info["total_slots"] = int(j["total_slots"])
            if j.get("role") != "router" or info:  # router tanpa model termuat: bukan info model
                info["llama_cpp"] = True
            tpl = j.get("chat_template") or ""
            if isinstance(tpl, str) and "<tool_response>" in tpl and "last_query_index" in tpl:
                info["tool_response_wrap"] = True
        if "n_ctx" not in info:
            try:
                for m in await self._models_raw():
                    if (m.get("id") or m.get("name")) == model and _num(m.get("context_length")):
                        info["n_ctx"] = int(m["context_length"])
                        break
            except AppError:
                pass
        return info

    async def list_models(self) -> list[dict]:
        out = []
        for m in await self._models_raw():
            mid = m.get("id") or m.get("name")
            if not mid:
                continue
            st = m.get("status")
            out.append({"id": mid, "status": st.get("value") if isinstance(st, dict) else None,
                        "context_length": m.get("context_length")})
        return sorted(out, key=lambda x: x["id"].lower())

    async def _stream_once(self, model, messages, temperature, max_tokens, extra=None):
        self.last_stats = {}
        body = {"model": model, "messages": messages, "stream": True}
        if temperature is not None:
            body["temperature"] = temperature
        if max_tokens:
            body["max_tokens"] = max_tokens
        if extra:
            body.update({k: v for k, v in extra.items() if v is not None})
        async with http_client() as c:
            try:
                async with c.stream("POST", f"{self.base}/v1/chat/completions", headers=self.headers(), json=body) as r:
                    if not r.is_success:
                        raise _err(r, (await r.aread()).decode(errors="replace"))
                    async for data in _sse_lines(r):
                        if data == "[DONE]":
                            break
                        try:
                            j = json.loads(data)
                        except json.JSONDecodeError:
                            continue
                        if j.get("error"):
                            raise AppError(f"Penyedia AI: {j['error']}", code="ai_error", status_code=502)
                        self._collect_stats(j)
                        if isinstance(j.get("prompt_progress"), dict):
                            note = prompt_progress_note.get()
                            if note:
                                try:
                                    note(j["prompt_progress"])
                                except Exception:
                                    pass
                        for ch in j.get("choices") or []:
                            d = ch.get("delta") or {}
                            if d.get("reasoning_content"):
                                yield "reasoning", d["reasoning_content"]
                            elif d.get("reasoning"):
                                yield "reasoning", d["reasoning"]
                            if d.get("content"):
                                yield "delta", d["content"]
            except httpx.HTTPError as e:
                raise AppError(f"Koneksi ke penyedia AI terputus: {e}", code="ai_unreachable", status_code=502)


    def _collect_stats(self, j: dict) -> None:
        """prompt_tokens = token prompt yang BARU diproses (llama-server: prompt_n, di luar cache); cache_tokens =
        token prompt yang diambil dari cache (cache_n / cached_tokens); prompt_ms & gen_ms = waktu baca prompt &
        menulis jawaban dari server."""
        t = j.get("timings") if isinstance(j.get("timings"), dict) else {}   # llama-server
        u = j.get("usage") if isinstance(j.get("usage"), dict) else {}       # OpenAI-compatible
        details = u.get("prompt_tokens_details") if isinstance(u.get("prompt_tokens_details"), dict) else {}
        for key, val in (("prompt_tokens", _num(t.get("prompt_n")) or _num(u.get("prompt_tokens"))),
                         ("completion_tokens", _num(t.get("predicted_n")) or _num(u.get("completion_tokens"))),
                         ("gen_tps", _num(t.get("predicted_per_second"))),
                         ("prompt_tps", _num(t.get("prompt_per_second"))),
                         ("prompt_ms", _num(t.get("prompt_ms"))),
                         ("gen_ms", _num(t.get("predicted_ms")))):
            if val:
                self.last_stats[key] = val
        cache = _num(t.get("cache_n")) if "cache_n" in t else _num(details.get("cached_tokens"))
        if cache is not None:
            self.last_stats["cache_tokens"] = cache


class LlamaRouterProvider(OpenAIProvider):
    """llama-server mode router: tiap model punya status unloaded/loading/loaded, bisa dimuat/dibongkar."""

    supports_load = True

    async def model_status(self, model: str) -> str | None:
        for m in await self.list_models():
            if m["id"] == model:
                return m["status"] or "loaded"  # server satu-model: tanpa status = selalu siap
        return None

    async def _post(self, path: str, model: str) -> httpx.Response:
        async with http_client(30) as c:
            try:
                return await c.post(f"{self.base}{path}", headers=self.headers(), json={"model": model})
            except httpx.HTTPError as e:
                raise AppError(f"Tidak bisa menghubungi llama-server: {e}", code="ai_unreachable", status_code=502)

    async def load(self, model: str) -> None:
        r = await self._post("/models/load", model)
        if not r.is_success and r.status_code != 400:
            raise _err(r, r.text)

    async def unload(self, model: str, wait: float = 15.0) -> None:
        r = await self._post("/models/unload", model)
        if not r.is_success and r.status_code != 400:  # 400 = memang tidak termuat
            raise _err(r, r.text)
        # Pembongkaran di llama-server bersifat asinkron: tunggu sampai benar-benar lepas dari RAM.
        end = asyncio.get_running_loop().time() + wait
        while asyncio.get_running_loop().time() < end:
            if await self.model_status(model) in ("unloaded", None):
                return
            await asyncio.sleep(0.5)


class AnthropicProvider(Provider):
    def headers(self) -> dict:
        return {"x-api-key": self.key, "anthropic-version": "2023-06-01", "content-type": "application/json"}

    async def list_models(self) -> list[dict]:
        async with http_client(15) as c:
            try:
                r = await c.get(f"{self.base}/v1/models?limit=100", headers=self.headers())
            except httpx.HTTPError as e:
                raise AppError(f"Tidak bisa menghubungi Anthropic: {e}", code="ai_unreachable", status_code=502)
        if not r.is_success:
            raise _err(r, r.text)
        return [{"id": m["id"], "status": None, "context_length": None} for m in r.json().get("data", [])]

    async def _stream_once(self, model, messages, temperature, max_tokens, extra=None):
        system = "\n\n".join(m["content"] for m in messages if m["role"] == "system")
        msgs = [{"role": m["role"], "content": m["content"]} for m in messages if m["role"] in ("user", "assistant")]
        body = {"model": model, "messages": msgs, "max_tokens": max_tokens or 4096, "stream": True}
        for k in ("top_p", "top_k"):
            if extra and extra.get(k) is not None:
                body[k] = extra[k]
        self.last_stats = {}
        if system:
            body["system"] = system
        if temperature is not None:
            body["temperature"] = temperature
        async with http_client() as c:
            try:
                async with c.stream("POST", f"{self.base}/v1/messages", headers=self.headers(), json=body) as r:
                    if not r.is_success:
                        raise _err(r, (await r.aread()).decode(errors="replace"))
                    async for data in _sse_lines(r):
                        try:
                            j = json.loads(data)
                        except json.JSONDecodeError:
                            continue
                        if j.get("type") == "error":
                            raise AppError(f"Anthropic: {j.get('error', {}).get('message')}", code="ai_error", status_code=502)
                        usage = (j.get("message") or {}).get("usage") or j.get("usage") or {}
                        if _num(usage.get("input_tokens")):
                            self.last_stats["prompt_tokens"] = usage["input_tokens"]
                        if _num(usage.get("output_tokens")):
                            self.last_stats["completion_tokens"] = usage["output_tokens"]
                        if j.get("type") == "content_block_delta":
                            d = j.get("delta", {})
                            if d.get("type") == "text_delta":
                                yield "delta", d.get("text", "")
                            elif d.get("type") == "thinking_delta":
                                yield "reasoning", d.get("thinking", "")
            except httpx.HTTPError as e:
                raise AppError(f"Koneksi ke Anthropic terputus: {e}", code="ai_unreachable", status_code=502)


class GeminiProvider(Provider):
    def headers(self) -> dict:
        return {"x-goog-api-key": self.key, "Content-Type": "application/json"}

    async def list_models(self) -> list[dict]:
        async with http_client(15) as c:
            try:
                r = await c.get(f"{self.base}/v1beta/models?pageSize=200", headers=self.headers())
            except httpx.HTTPError as e:
                raise AppError(f"Tidak bisa menghubungi Gemini: {e}", code="ai_unreachable", status_code=502)
        if not r.is_success:
            raise _err(r, r.text)
        out = []
        for m in r.json().get("models", []):
            if "generateContent" in (m.get("supportedGenerationMethods") or []):
                out.append({"id": m["name"].removeprefix("models/"), "status": None,
                            "context_length": m.get("inputTokenLimit")})
        return out

    async def _stream_once(self, model, messages, temperature, max_tokens, extra=None):
        system = "\n\n".join(m["content"] for m in messages if m["role"] == "system")
        contents = [{"role": "model" if m["role"] == "assistant" else "user", "parts": [{"text": m["content"]}]}
                    for m in messages if m["role"] in ("user", "assistant")]
        body: dict = {"contents": contents, "generationConfig": {}}
        if system:
            body["systemInstruction"] = {"parts": [{"text": system}]}
        if temperature is not None:
            body["generationConfig"]["temperature"] = temperature
        if max_tokens:
            body["generationConfig"]["maxOutputTokens"] = max_tokens
        for k, g in (("top_p", "topP"), ("top_k", "topK")):
            if extra and extra.get(k) is not None:
                body["generationConfig"][g] = extra[k]
        url = f"{self.base}/v1beta/models/{model}:streamGenerateContent?alt=sse"
        self.last_stats = {}
        async with http_client() as c:
            try:
                async with c.stream("POST", url, headers=self.headers(), json=body) as r:
                    if not r.is_success:
                        raise _err(r, (await r.aread()).decode(errors="replace"))
                    async for data in _sse_lines(r):
                        try:
                            j = json.loads(data)
                        except json.JSONDecodeError:
                            continue
                        um = j.get("usageMetadata") or {}
                        if _num(um.get("promptTokenCount")):
                            self.last_stats["prompt_tokens"] = um["promptTokenCount"]
                        if _num(um.get("candidatesTokenCount")):
                            self.last_stats["completion_tokens"] = um["candidatesTokenCount"]
                        for cand in j.get("candidates") or []:
                            for part in (cand.get("content") or {}).get("parts") or []:
                                if part.get("text"):
                                    yield ("reasoning" if part.get("thought") else "delta"), part["text"]
            except httpx.HTTPError as e:
                raise AppError(f"Koneksi ke Gemini terputus: {e}", code="ai_unreachable", status_code=502)


def make_provider(kind: str, base_url: str, api_key: str = "") -> Provider:
    cls = {"llama_router": LlamaRouterProvider, "openai": OpenAIProvider, "anthropic": AnthropicProvider,
           "gemini": GeminiProvider}.get(kind)
    if cls is None:
        raise AppError(f"Jenis penyedia tidak dikenal: {kind}", code="bad_kind")
    return cls(base_url, api_key)
