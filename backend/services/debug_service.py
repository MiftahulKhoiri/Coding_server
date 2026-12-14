"""Debugger (Debug Adapter Protocol) untuk editor: Python (debugpy) serta C, C++, dan Rust (gdb -i=dap).

Satu sesi debug per koneksi WebSocket (/ws/debug). Program dijalankan di sandbox bubblewrap yang sama dengan
Jalankan biasa (proyek bisa ditulis, tanpa jaringan, $HOME kosong). Server yang mengatur alur DAP
(initialize → launch → setBreakpoints → configurationDone) sehingga klien cukup mengirim perintah sederhana:

  klien → server  {"cmd": "start", "breakpoints": {"src/main.c": [4, 9]}, "args": [], "env": {}, "cwd": ""}
                  {"cmd": "breakpoints", "path": "src/main.c", "lines": [4]}
                  {"cmd": "continue" | "next" | "stepIn" | "stepOut" | "pause" | "stop"}
                  {"cmd": "frame", "frameId": 2}            → scope & variabel frame itu
                  {"cmd": "variables", "ref": 7}            → isi variabel bertingkat
                  {"cmd": "evaluate", "expression": "x+1", "frameId": 2}
  server → klien  {"type": "status", "state": "compiling|starting|running|stopped"}
                  {"type": "output", "category": "stdout|stderr|console", "text": "..."}
                  {"type": "stopped", "reason", "threadId", "frames": [...], "frameId", "scopes": [...]}
                  {"type": "variables" | "evaluate" | "breakpoints" | "exited" | "error" | "end", ...}

Path di pesan klien selalu relatif terhadap akar proyek; path asli server tidak pernah dikirim.
"""
from __future__ import annotations

import asyncio
import json
import os
import time
from pathlib import Path
from typing import Awaitable, Callable

from backend.config import Settings, build_memory_limit_mb
from backend.core.exceptions import AppError, ServiceUnavailable
from backend.core.compat import gdb_problem, gdb_version
from backend.core.logging import get_logger
from backend.core.process_manager import memory_guard
from backend.core.sandbox import Limits, SandboxSpec, make_preexec, require_sandbox, runtime_root, wrap

log = get_logger("debug")

ADAPTER = {"python": "debugpy", "c": "gdb", "cpp": "gdb", "rust": "gdb"}
EXT = {".py": "python", ".c": "c", ".cpp": "cpp", ".cc": "cpp", ".cxx": "cpp", ".rs": "rust"}
MAX_MESSAGE = 8 * 1024 * 1024
MAX_VARS = 200
MAX_VALUE = 500
SESSION_SECONDS = 30 * 60
Emit = Callable[[dict], Awaitable[None]]


def debugpy_dir(settings: Settings) -> Path | None:
    venv = settings.base_dir / ".venv"
    for cand in sorted(venv.glob("lib/python3*/site-packages/debugpy")):
        if (cand / "adapter").is_dir():
            return cand
    return None


def _which(name: str) -> str | None:
    from backend.engines.base_engine import find_executable

    return find_executable(name)


class DebugService:
    def __init__(self, settings: Settings, registry):
        self.s = settings
        self.registry = registry
        self.active = 0
        self.max_sessions = int(os.environ.get("CS_DEBUG_MAX_SESSIONS", "2"))

    def status(self) -> dict:
        gdb = _which("gdb")
        problem = gdb_problem(gdb)
        ok = problem is None
        dp = debugpy_dir(self.s) is not None
        langs = {"python": dp and _which("python3") is not None, "c": bool(ok and _which("gcc")),
                 "cpp": bool(ok and _which("g++")), "rust": bool(ok and _which("rustc"))}
        ver = gdb_version(gdb)
        return {"languages": langs, "gdb": ok, "gdb_version": f"{ver[0]}.{ver[1]}" if ver else None,
                "gdb_problem": problem, "debugpy": dp, "active_sessions": self.active,
                "max_sessions": self.max_sessions}

    def language_of(self, file: Path) -> str:
        lang = EXT.get(file.suffix.lower())
        if lang is None:
            raise AppError(f"Debugger belum mendukung file {file.suffix or file.name} (Python, C, C++, Rust)",
                           code="debug_unsupported")
        st = self.status()
        if not st["languages"].get(lang):
            need = ("pip install debugpy (scripts/install.sh)" if lang == "python"
                    else st.get("gdb_problem") or "butuh gdb dan compiler bahasa ini")
            raise ServiceUnavailable(f"Debugger {lang} belum siap di server ({need})", code="debug_unavailable")
        return lang

    def session(self, user: dict, project_id: str, root: Path, file: Path, emit: Emit) -> "DebugSession":
        if self.active >= self.max_sessions:
            raise AppError("Terlalu banyak sesi debug aktif; hentikan yang lain dulu", code="debug_busy", status_code=429)
        require_sandbox(self.s)
        lang = self.language_of(file)
        self.active += 1
        return DebugSession(self, user, project_id, root.resolve(), file.resolve(), lang, emit)


class DebugSession:
    def __init__(self, svc: DebugService, user: dict, project_id: str, root: Path, file: Path, lang: str, emit: Emit):
        self.svc, self.s = svc, svc.s
        self.user, self.project_id, self.root, self.file, self.lang = user, project_id, root, file, lang
        self.emit = emit
        self.proc: asyncio.subprocess.Process | None = None
        self.seq = 0
        self.pending: dict[int, asyncio.Future] = {}
        self.events: asyncio.Queue = asyncio.Queue()
        self.thread_id: int | None = None
        self.state = "idle"
        self.breakpoints: dict[str, list[int]] = {}
        self._reader: asyncio.Task | None = None
        self._mem_task: asyncio.Task | None = None
        self._pump: asyncio.Task | None = None
        self._closed = False
        self.build_dir = self.s.cache_dir / "builds" / project_id / "debug" / file.stem
        self.cache = self.s.cache_dir / "debug"

    # ---------- path ----------
    def real(self, rel: str) -> Path:
        from backend.services.file_service import FileService

        return FileService(self.s, None).resolve(self.root, rel, must_exist=False, allow_root=False)

    def rel(self, path: str | None) -> tuple[str | None, bool]:
        """(path relatif proyek, eksternal?) untuk path dari adapter."""
        if not path:
            return None, True
        try:
            return str(Path(path).resolve().relative_to(self.root)), False
        except (ValueError, OSError):
            return Path(path).name, True

    # ---------- proses ----------
    def _spec(self, cwd: Path, env: dict[str, str], extra_ro: list[Path]) -> SandboxSpec:
        ro: list[Path] = []
        for p in extra_ro:
            if p and p.exists() and p not in ro:
                ro.append(p)
        return SandboxSpec(cwd=cwd, writable=[self.root, self.build_dir, self.cache], readonly=ro,
                           network=False, env={"HOME": str(self.cache), "PYTHONDONTWRITEBYTECODE": "1", **env})

    def _runtime_dirs(self, *exes: str | None) -> list[Path]:
        out = []
        for e in exes:
            r = runtime_root(e) if e else None
            if r and r not in out:
                out.append(r)
        return out

    async def _compile(self) -> Path:
        """Bangun biner debug (-g -O0) untuk C/C++/Rust; output compiler dikirim sebagai output konsol."""
        await self.emit({"type": "status", "state": "compiling"})
        self.build_dir.mkdir(parents=True, exist_ok=True)
        out = self.build_dir / (self.file.stem + "-debug")
        if self.lang == "c":
            cc = _which("gcc")
            argv = [cc, "-g", "-O0", "-std=c17", "-Wall", str(self.file), "-o", str(out), "-lm"]
        elif self.lang == "cpp":
            cc = _which("g++")
            argv = [cc, "-g", "-O0", "-std=c++17", "-Wall", str(self.file), "-o", str(out)]
        else:
            cc = _which("rustc")
            argv = [cc, "-g", "-C", "opt-level=0", "--edition", "2021", str(self.file), "-o", str(out)]
        spec = self._spec(self.file.parent, {}, self._runtime_dirs(cc))
        wargv, env = wrap(argv, spec, enabled=self.s.sandbox_enabled)
        build_mb = build_memory_limit_mb(self.s)
        limits = Limits(timeout=self.s.build_timeout, memory_mb=build_mb, address_space_limit=False)
        p = await asyncio.create_subprocess_exec(*wargv, stdout=asyncio.subprocess.PIPE, stderr=asyncio.subprocess.STDOUT,
                                                 env=env, cwd=str(self.file.parent), preexec_fn=make_preexec(limits))
        over: list[float] = []
        guard = asyncio.create_task(memory_guard(p.pid, build_mb, over.append, interval=0.5))
        try:
            data, _ = await asyncio.wait_for(p.communicate(), self.s.build_timeout)
        except asyncio.TimeoutError:
            p.kill()
            raise AppError("Kompilasi debug terlalu lama", code="debug_build_timeout")
        finally:
            guard.cancel()
        if over:
            raise AppError(f"Kompilasi debug memakai {over[0]:.0f} MB RAM, melebihi batas {build_mb} MB",
                           code="debug_build_memory")
        text = data.decode("utf-8", "replace").replace(str(self.root) + "/", "")
        if text.strip():
            await self.emit({"type": "output", "category": "console", "text": text})
        if p.returncode != 0 or not out.is_file():
            raise AppError("Kompilasi gagal — perbaiki error di atas lalu debug lagi", code="debug_build_failed")
        return out

    async def _spawn(self, argv: list[str], ro: list[Path], env: dict[str, str], cwd: Path) -> None:
        spec = self._spec(cwd, env, ro)
        wargv, wenv = wrap(argv, spec, enabled=self.s.sandbox_enabled)
        limits = Limits(timeout=SESSION_SECONDS, memory_mb=max(self.s.memory_limit_mb, 1024), address_space_limit=False,
                        cpu_seconds=SESSION_SECONDS, nice=5)
        self.proc = await asyncio.create_subprocess_exec(
            *wargv, stdin=asyncio.subprocess.PIPE, stdout=asyncio.subprocess.PIPE, stderr=asyncio.subprocess.PIPE,
            env=wenv, cwd=str(cwd), preexec_fn=make_preexec(limits), limit=MAX_MESSAGE)
        self._reader = asyncio.create_task(self._read_loop())
        limit = self.s.session_memory_limit_mb

        async def exceeded(rss: float) -> None:
            log.warning("Debug %s dihentikan: RAM %.0f MB melebihi batas %s MB", self.file.name, rss, limit)
            await self.emit({"type": "output", "category": "stderr",
                             "text": f"\n[coding_server] Sesi debug dihentikan: RAM {rss:.0f} MB melebihi batas {limit} MB\n"})

        self._mem_task = asyncio.create_task(memory_guard(self.proc.pid, limit, exceeded))
        log.info("Debug %s mulai: %s (pid %s)", self.lang, self.file.name, self.proc.pid)

    async def _read_loop(self) -> None:
        assert self.proc and self.proc.stdout
        try:
            while True:
                length = None
                while True:
                    line = await self.proc.stdout.readline()
                    if not line:
                        return
                    line = line.strip()
                    if not line:
                        break
                    name, _, value = line.decode("ascii", "replace").partition(":")
                    if name.lower() == "content-length":
                        length = int(value.strip())
                if length is None or length > MAX_MESSAGE:
                    continue
                msg = json.loads((await self.proc.stdout.readexactly(length)).decode("utf-8", "replace"))
                if msg.get("type") == "response":
                    fut = self.pending.pop(msg.get("request_seq"), None)
                    if fut and not fut.done():
                        fut.set_result(msg)
                elif msg.get("type") == "event":
                    await self.events.put(msg)
        except (asyncio.IncompleteReadError, ValueError) as e:
            log.debug("debug read: %s", e)
        finally:
            for fut in self.pending.values():
                if not fut.done():
                    fut.set_exception(AppError("Debugger berhenti", code="debug_exited"))
            self.pending.clear()
            await self.events.put(None)

    async def request(self, command: str, args: dict | None = None, timeout: float = 30, wait: bool = True):
        if not self.proc or not self.proc.stdin or self.proc.returncode is not None:
            raise AppError("Debugger tidak berjalan", code="debug_exited")
        self.seq += 1
        seq = self.seq
        fut = asyncio.get_running_loop().create_future()
        self.pending[seq] = fut
        body = json.dumps({"seq": seq, "type": "request", "command": command, "arguments": args or {}}).encode()
        self.proc.stdin.write(b"Content-Length: %d\r\n\r\n" % len(body) + body)
        await self.proc.stdin.drain()
        if not wait:
            return fut
        msg = await asyncio.wait_for(fut, timeout)
        if not msg.get("success", False):
            raise AppError(f"{command}: {msg.get('message') or (msg.get('body') or {}).get('error', {}).get('format') or 'gagal'}",
                           code="debug_request_failed")
        return msg.get("body") or {}

    async def _wait_event(self, name: str, timeout: float) -> dict:
        """Tunggu event tertentu; event lain selama menunggu diteruskan seperti biasa."""
        end = time.time() + timeout
        while True:
            left = end - time.time()
            if left <= 0:
                raise AppError(f"Debugger tidak mengirim '{name}'", code="debug_timeout")
            ev = await asyncio.wait_for(self.events.get(), left)
            if ev is None:
                raise AppError("Debugger berhenti sebelum siap", code="debug_exited")
            if ev.get("event") == name:
                return ev
            await self._on_event(ev)

    # ---------- alur ----------
    async def start(self, breakpoints: dict[str, list[int]], args: list[str], env: dict[str, str], cwd: str | None) -> None:
        from backend.services.run_profiles import check_env

        env = check_env(env)
        run_cwd = self.real(cwd) if cwd else self.file.parent
        if not run_cwd.is_dir():
            raise AppError("Folder kerja (cwd) harus folder di dalam proyek", code="bad_cwd")
        args = [str(a) for a in (args or [])][:64]
        self.cache.mkdir(parents=True, exist_ok=True)
        self.build_dir.mkdir(parents=True, exist_ok=True)
        if self.lang == "python":
            from backend.services.deps_install import project_python

            dp = debugpy_dir(self.s)
            venv = self.s.base_dir / ".venv"
            adapter = [str(venv / "bin" / "python"), "-m", "debugpy.adapter"]
            py = project_python(self.root)
            debuggee = str(py) if py else _which("python3")
            ro = [venv, *( [p for p in [runtime_root(str(py))] if p] if py else [])]
            launch = {"program": str(self.file), "python": [debuggee], "cwd": str(run_cwd), "args": args, "env": env,
                      "console": "internalConsole", "justMyCode": True, "redirectOutput": True,
                      "showReturnValue": True, "subProcess": False}
            await self.emit({"type": "status", "state": "starting"})
            await self._spawn(adapter, ro + ([dp.parent] if dp else []), {}, run_cwd)
            adapter_id = "debugpy"
        else:
            binary = await self._compile()
            gdb = _which("gdb")
            adapter = [gdb, "-q", "-nx", "-i=dap"]
            launch = {"program": str(binary), "cwd": str(run_cwd), "args": args, "env": env}
            await self.emit({"type": "status", "state": "starting"})
            await self._spawn(adapter, self._runtime_dirs(gdb, _which("rustc")), {}, run_cwd)
            adapter_id = "gdb"
        await self.request("initialize", {"clientID": "coding-server", "clientName": "CODING_SERVER",
                                          "adapterID": adapter_id, "linesStartAt1": True, "columnsStartAt1": True,
                                          "pathFormat": "path", "supportsVariableType": True, "locale": "id"})
        launch_fut = await self.request("launch", launch, wait=False)
        await self._wait_event("initialized", 30)
        for rel, lines in (breakpoints or {}).items():
            await self.set_breakpoints(rel, lines)
        await self.request("configurationDone")
        msg = await asyncio.wait_for(launch_fut, 60)
        if not msg.get("success", False):
            raise AppError(f"Gagal memulai program: {msg.get('message') or 'launch gagal'}", code="debug_launch_failed")
        if self.state not in ("stopped", "exited"):
            self.state = "running"
            await self.emit({"type": "status", "state": "running"})
        self._pump = asyncio.create_task(self._event_loop())

    async def set_breakpoints(self, rel: str, lines: list[int]) -> None:
        path = self.real(rel)
        lines = sorted({int(n) for n in lines if int(n) > 0})[:200]
        body = await self.request("setBreakpoints", {"source": {"path": str(path), "name": path.name},
                                                     "breakpoints": [{"line": n} for n in lines]})
        self.breakpoints[rel] = lines
        verified = [b.get("line") for b in body.get("breakpoints", []) if b.get("verified")]
        await self.emit({"type": "breakpoints", "path": rel, "lines": lines, "verified": [v for v in verified if v]})

    async def _event_loop(self) -> None:
        while True:
            ev = await self.events.get()
            if ev is None:
                if self.state != "exited":
                    self.state = "exited"
                    await self.emit({"type": "exited", "exitCode": None})
                return
            await self._on_event(ev)

    async def _on_event(self, ev: dict) -> None:
        name, body = ev.get("event"), ev.get("body") or {}
        if name == "output":
            cat = body.get("category") or "console"
            if cat in ("telemetry", "important") or not body.get("output"):
                return
            text = str(body["output"]).replace(str(self.root) + "/", "")
            await self.emit({"type": "output", "category": cat, "text": text})
        elif name == "stopped":
            self.state = "stopped"
            self.thread_id = body.get("threadId") or self.thread_id or 1
            asyncio.create_task(self._send_stopped(body.get("reason") or "", body.get("description") or body.get("text")))
        elif name == "continued":
            self.state = "running"
            await self.emit({"type": "status", "state": "running"})
        elif name == "exited":
            self.state = "exited"
            await self.emit({"type": "exited", "exitCode": body.get("exitCode")})
        elif name == "terminated":
            if self.state != "exited":
                self.state = "exited"
                await self.emit({"type": "exited", "exitCode": None})
        elif name == "thread" and body.get("reason") == "started" and self.thread_id is None:
            self.thread_id = body.get("threadId")

    async def _send_stopped(self, reason: str, description: str | None) -> None:
        try:
            st = await self.request("stackTrace", {"threadId": self.thread_id, "startFrame": 0, "levels": 40})
            frames = []
            for f in st.get("stackFrames", []):
                rel, ext = self.rel((f.get("source") or {}).get("path"))
                frames.append({"id": f["id"], "name": f.get("name", "?"), "path": rel, "line": f.get("line", 0),
                               "column": f.get("column", 0), "external": ext})
            top = next((f for f in frames if not f["external"]), frames[0] if frames else None)
            scopes = await self._scopes(top["id"]) if top else []
            await self.emit({"type": "stopped", "reason": reason, "description": description, "threadId": self.thread_id,
                             "frames": frames, "frameId": top["id"] if top else None, "scopes": scopes})
        except AppError as e:
            await self.emit({"type": "error", "message": e.message})

    async def _scopes(self, frame_id: int) -> list[dict]:
        body = await self.request("scopes", {"frameId": frame_id})
        out, loaded = [], 0
        for sc in body.get("scopes", []):
            item = {"name": sc.get("name", ""), "ref": sc.get("variablesReference", 0), "variables": None}
            # Lokal dimuat langsung; scope lain (Globals, Register, …) dimuat saat diketuk.
            if loaded == 0 and not sc.get("expensive") and item["ref"]:
                item["variables"] = await self.variables(item["ref"])
                loaded += 1
            out.append(item)
        return out

    async def variables(self, ref: int) -> list[dict]:
        body = await self.request("variables", {"variablesReference": int(ref)})
        out = []
        for v in body.get("variables", [])[:MAX_VARS]:
            if v.get("name") in ("special variables", "function variables", "class variables"):
                continue
            val = str(v.get("value", ""))
            out.append({"name": v.get("name", ""), "value": val[:MAX_VALUE] + ("…" if len(val) > MAX_VALUE else ""),
                        "type": v.get("type") or "", "ref": v.get("variablesReference", 0)})
        return out

    async def handle(self, msg: dict) -> None:
        cmd = msg.get("cmd")
        tid = self.thread_id or 1
        if cmd in ("continue", "next", "stepIn", "stepOut"):
            if self.state != "stopped":
                raise AppError("Program sedang berjalan", code="debug_not_stopped")
            self.state = "running"
            await self.emit({"type": "status", "state": "running"})
            await self.request(cmd, {"threadId": tid})
        elif cmd == "pause":
            await self.request("pause", {"threadId": tid})
        elif cmd == "breakpoints":
            await self.set_breakpoints(str(msg.get("path") or ""), list(msg.get("lines") or []))
        elif cmd == "frame":
            await self.emit({"type": "scopes", "frameId": msg.get("frameId"), "scopes": await self._scopes(int(msg["frameId"]))})
        elif cmd == "variables":
            await self.emit({"type": "variables", "ref": msg.get("ref"), "variables": await self.variables(int(msg["ref"]))})
        elif cmd == "evaluate":
            expr = str(msg.get("expression") or "")[:2000]
            try:
                body = await self.request("evaluate", {"expression": expr, "frameId": msg.get("frameId"), "context": "watch"})
                await self.emit({"type": "evaluate", "expression": expr, "result": str(body.get("result", ""))[:MAX_VALUE * 4],
                                 "ref": body.get("variablesReference", 0)})
            except AppError as e:
                await self.emit({"type": "evaluate", "expression": expr, "error": e.message})
        elif cmd == "stop":
            await self.close()
        else:
            raise AppError(f"Perintah debug tidak dikenal: {cmd}", code="bad_debug_cmd")

    async def close(self) -> None:
        if self._closed:
            return
        self._closed = True
        self.svc.active = max(0, self.svc.active - 1)
        try:
            if self.proc and self.proc.returncode is None:
                try:
                    await asyncio.wait_for(self.request("disconnect", {"terminateDebuggee": True}), 3)
                except Exception:  # noqa: BLE001
                    pass
                try:
                    await asyncio.wait_for(self.proc.wait(), 2)
                except asyncio.TimeoutError:
                    from backend.core.process_manager import kill_tree
                    kill_tree(self.proc.pid)
        finally:
            for t in (self._pump, self._reader, self._mem_task):
                if t and not t.done():
                    t.cancel()
            log.info("Debug %s selesai: %s", self.lang, self.file.name)
