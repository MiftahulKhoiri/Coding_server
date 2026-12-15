"""Language Server Protocol (LSP) untuk editor: clangd (C/C++), pyright (Python), typescript-language-server
(JavaScript/TypeScript), gopls (Go), intelephense (PHP), vscode-html/css/json-language-server, bash-language-server,
rust-analyzer (Rust), dart language-server (Dart), zls (Zig), lua-language-server (Lua), ruby-lsp (Ruby),
PerlNavigator (Perl). Alat untuk 6 bahasa terakhir dipasang oleh backend/services/editor_tools.py.

Satu proses language server per koneksi WebSocket (/ws/lsp), dijalankan di sandbox bubblewrap:
folder proyek READ-ONLY, jaringan diputus, $HOME kosong. Proxy ini:
* membingkai pesan JSON-RPC (Content-Length) <-> pesan WebSocket (satu JSON per pesan);
* menyamarkan path asli: klien memakai file:///workspace/..., server melihat path proyek sebenarnya;
* melengkapi `initialize` (rootUri, workspaceFolders, opsi clangd) dan menjawab permintaan server ke klien
  yang tidak relevan untuk editor ringan (workspace/configuration, registerCapability, progress).
"""
from __future__ import annotations

import asyncio
import json
import os
import shutil
import sys
import time
from dataclasses import dataclass
from pathlib import Path

from backend.config import Settings
from backend.core.exceptions import AppError, ServiceUnavailable
from backend.core.logging import get_logger
from backend.core.process_manager import memory_guard
from backend.core.sandbox import Limits, SandboxSpec, make_preexec, require_sandbox, wrap
from backend.services import editor_tools as et

log = get_logger("lsp")

VIRTUAL_ROOT = "/workspace"
MAX_MESSAGE = 8 * 1024 * 1024
LANG_SERVER = {"c": "clangd", "cpp": "clangd", "python": "pyright", "javascript": "tsserver", "typescript": "tsserver",
               "go": "gopls", "php": "intelephense", "html": "html", "css": "css", "json": "json", "shell": "bash",
               "rust": "rust-analyzer", "dart": "dart", "zig": "zls", "lua": "lua-ls", "ruby": "ruby-lsp",
               "perl": "perlnavigator"}
# stub bawaan intelephense (fungsi/kelas PHP inti & ekstensi umum)
INTELEPHENSE_STUBS = ["apache", "bcmath", "bz2", "calendar", "com_dotnet", "Core", "ctype", "curl", "date", "dba", "dom",
                      "enchant", "exif", "FFI", "fileinfo", "filter", "fpm", "ftp", "gd", "gettext", "gmp", "hash", "iconv",
                      "imap", "intl", "json", "ldap", "libxml", "mbstring", "meta", "mysqli", "oci8", "odbc", "openssl",
                      "pcntl", "pcre", "PDO", "pdo_mysql", "pdo_pgsql", "pdo_sqlite", "pgsql", "Phar", "posix", "pspell",
                      "random", "readline", "Reflection", "session", "shmop", "SimpleXML", "snmp", "soap", "sockets",
                      "sodium", "SPL", "sqlite3", "standard", "superglobals", "sysvmsg", "sysvsem", "sysvshm", "tidy",
                      "tokenizer", "xml", "xmlreader", "xmlrpc", "xmlwriter", "xsl", "Zend OPcache", "zip", "zlib"]
# server berbasis Node di .lsp/node_modules: id -> (file JS, argumen)
PULL_DIAGNOSTICS = {"ruby-lsp"}
NODE_SERVERS = {
    "tsserver": ("typescript-language-server/lib/cli.mjs", ["--stdio"]),
    "intelephense": ("intelephense/lib/intelephense.js", ["--stdio"]),
    "html": ("vscode-langservers-extracted/bin/vscode-html-language-server", ["--stdio"]),
    "css": ("vscode-langservers-extracted/bin/vscode-css-language-server", ["--stdio"]),
    "json": ("vscode-langservers-extracted/bin/vscode-json-language-server", ["--stdio"]),
    "bash": ("bash-language-server/out/cli.js", ["start"]),
}


@dataclass
class ServerInfo:
    id: str
    argv: list[str]
    readonly: list[Path]
    env: dict[str, str]


def _clangd_binary(settings: Settings) -> Path | None:
    """Binary clangd asli (paket pip 'clangd' di venv server, atau clangd sistem)."""
    pyver = f"python{sys.version_info.major}.{sys.version_info.minor}"
    for cand in (settings.base_dir / ".venv" / "lib" / pyver / "site-packages" / "clangd" / "data" / "bin" / "clangd",):
        if cand.is_file() and os.access(cand, os.X_OK):
            return cand
    for name in ("clangd", "clangd-19", "clangd-18", "clangd-17", "clangd-16", "clangd-15", "clangd-14"):
        exe = shutil.which(name)
        if exe and not exe.startswith(str(settings.base_dir / ".venv")):
            return Path(os.path.realpath(exe))
    return None


def _pyright(settings: Settings) -> tuple[Path, Path] | None:
    """(node, langserver.index.js) untuk pyright yang dipasang di .lsp/ (npm)."""
    node = shutil.which("node")
    js = settings.base_dir / ".lsp" / "node_modules" / "pyright" / "langserver.index.js"
    if node and js.is_file():
        return Path(os.path.realpath(node)), js
    return None


def _node_ro(node: Path | str | None) -> list[Path]:
    """Folder instalasi node bila berada di $HOME (mis. Pi 3: ~/.local/opt/node/bin/node): harus diikat read-only
    ke sandbox, kalau tidak proses node langsung mati (bwrap tidak menemukan binary/library-nya)."""
    if not node:
        return []
    h = et.home_of(Path(os.path.realpath(node)))
    return [h] if h else []


LSP_EARLY_EXIT = 1.0   # detik: server yang keluar secepat ini hampir pasti gagal start (sandbox/binary)
LSP_STDERR_LINES = 20  # baris stderr terakhir yang disimpan untuk log saat server keluar tak terduga


async def _watch_stderr(proc: asyncio.subprocess.Process, sess: "LspSession", started: float) -> None:
    """Kuras stderr language server (supaya pipe tidak penuh) & simpan beberapa baris terakhir. Bila server keluar
    sendiri (bukan ditutup) — terutama < LSP_EARLY_EXIT dtk setelah mulai — baris itu ditulis ke log."""
    from collections import deque
    tail: deque[str] = deque(maxlen=LSP_STDERR_LINES)
    try:
        if proc.stderr is not None:
            while True:
                line = await proc.stderr.readline()
                if not line:
                    break
                tail.append(line.decode(errors="replace").rstrip()[:300])
        code = await proc.wait()
    except asyncio.CancelledError:
        return
    except Exception:
        return
    secs = time.time() - started
    if secs < LSP_EARLY_EXIT or (code and not sess._stopping):
        log.warning("LSP %s untuk %s keluar sendiri setelah %.1f dtk (kode %s). stderr terakhir:\n%s",
                    sess.info.id, sess.project_id, secs, code, "\n".join(tail) or "(kosong)")


class LspService:
    def __init__(self, settings: Settings):
        self.s = settings
        self.active = 0
        # CS_LSP_MAX_SESSIONS (auto: 2 di RAM <2 GB, 4 di 2-8 GB, 6 di >=8 GB)
        self.max_sessions = settings.lsp_max_sessions

    # ---------- ketersediaan ----------
    def server_for(self, language: str) -> ServerInfo | None:
        kind = LANG_SERVER.get(language)
        if kind == "clangd":
            exe = _clangd_binary(self.s)
            if not exe:
                return None
            ro = [exe.parent.parent] if str(exe).startswith(str(Path.home())) else []
            return ServerInfo("clangd", [str(exe), "--background-index=false", "--log=error", "-j=2",
                                         "--pch-storage=memory", "--header-insertion=never",
                                         "--completion-style=bundled", "--limit-results=60"], ro, {})
        if kind == "pyright":
            found = _pyright(self.s)
            if not found:
                return None
            node, js = found
            return ServerInfo("pyright", [str(node), "--max-old-space-size=512", str(js), "--stdio"],
                              [self.s.base_dir / ".lsp", *_node_ro(node)], {})
        if kind in NODE_SERVERS:
            node = shutil.which("node")
            rel, args = NODE_SERVERS[kind]
            js = self.s.base_dir / ".lsp" / "node_modules" / rel
            if not node or not js.is_file():
                return None
            return ServerInfo(kind, [os.path.realpath(node), "--max-old-space-size=512", str(js), *args],
                              [self.s.base_dir / ".lsp", *_node_ro(node)], {})
        if kind == "gopls":
            exe = self.s.base_dir / ".lsp" / "bin" / "gopls"
            go = shutil.which("go")
            if not exe.is_file() or not go:
                return None
            goroot = Path(os.path.realpath(go)).parent.parent
            ro = [self.s.base_dir / ".lsp"] + ([goroot] if str(goroot).startswith(str(Path.home())) else [])
            return ServerInfo("gopls", [str(exe)], ro, {"GOFLAGS": "-mod=mod", "GOPROXY": "off", "GOTOOLCHAIN": "local",
                                                        "PATH": f"{goroot / 'bin'}:/usr/local/bin:/usr/bin:/bin"})
        return self._extra_server(kind)

    def _extra_server(self, kind: str | None) -> ServerInfo | None:
        """Server untuk bahasa yang alatnya dipasang editor_tools (Rust, Dart, Zig, Lua, Ruby, Perl)."""
        lsp = self.s.base_dir / ".lsp"
        cache = self.s.cache_dir / "lsp" / (kind or "-")

        def ro(*exes: Path | None) -> list[Path]:
            out: list[Path] = []
            for e in exes:
                h = et.home_of(e)
                if h and h not in out:
                    out.append(h)
            return out

        if kind == "rust-analyzer":
            ra, rustc = et.rust_analyzer(), et._exe("rustc")
            if not ra or not rustc:
                return None
            return ServerInfo(kind, [str(ra)], ro(ra, rustc, et._exe("cargo")),
                              {"CARGO_HOME": str(cache / "cargo"), "CARGO_TARGET_DIR": str(cache / "target"),
                               "CARGO_NET_OFFLINE": "true"})
        if kind == "dart":
            d = et.dart()
            if not d:
                return None
            return ServerInfo(kind, [str(d), "language-server", "--protocol=lsp", "--client-id=coding-server",
                                     "--suppress-analytics"], ro(d), {"PUB_CACHE": str(cache / "pub")})
        if kind == "zls":
            z, zig = et.zls(), et.zig()
            if not z or not zig:
                return None
            return ServerInfo(kind, [str(z)], ([lsp] if str(z).startswith(str(lsp)) else ro(z)) + ro(zig), {})
        if kind == "lua-ls":
            exe = et.lua_ls()
            if not exe:
                return None
            return ServerInfo(kind, [str(exe), f"--logpath={cache / 'log'}", f"--metapath={cache / 'meta'}"], [lsp], {})
        if kind == "ruby-lsp":
            rb, exe = et.ruby(), et.ruby_lsp()
            if not rb or not exe:
                return None
            gh = str(et.gem_home())
            gemfile = et.gem_home() / "Gemfile"
            if not gemfile.is_file():
                gemfile.write_text("# kosong: ruby-lsp jalan tanpa composed bundle (proyek read-only di sandbox)\n")
            # BUNDLE_GEMFILE terisi = ruby-lsp tidak membuat .ruby-lsp/ di proyek (read-only) & tidak bundle install
            return ServerInfo(kind, [str(rb), str(exe)], [lsp, *ro(rb)],
                              {"GEM_HOME": gh, "GEM_PATH": gh, "BUNDLE_GEMFILE": str(gemfile)})
        if kind == "perlnavigator":
            node, js, pl = shutil.which("node"), et.perlnavigator(), et.perl()
            if not node or not js or not pl:
                return None
            return ServerInfo(kind, [os.path.realpath(node), "--max-old-space-size=512", str(js), "--stdio"],
                              [lsp, *ro(pl), *_node_ro(node)], {})
        return None

    def status(self) -> dict:
        out = {}
        for lang in LANG_SERVER:
            info = self.server_for(lang)
            out[lang] = {"server": LANG_SERVER[lang], "available": info is not None}
        return {"languages": out, "active_sessions": self.active, "max_sessions": self.max_sessions}

    # ---------- sesi ----------
    async def start(self, language: str, project_dir: Path, project_id: str) -> "LspSession":
        info = self.server_for(language)
        if info is None:
            raise ServiceUnavailable(f"Language server untuk {language} belum terpasang (jalankan scripts/install_runtimes.sh)",
                                     code="lsp_unavailable")
        if self.active >= self.max_sessions:
            raise AppError("Terlalu banyak sesi language server aktif; tutup editor lain dulu", code="lsp_busy", status_code=429)
        require_sandbox(self.s)
        cache = self.s.cache_dir / "lsp" / info.id
        cache.mkdir(parents=True, exist_ok=True)
        env = {**info.env, "XDG_CACHE_HOME": str(cache), "HOME": str(cache)}
        spec = SandboxSpec(cwd=project_dir, writable=[cache], readonly=[project_dir, *info.readonly],
                           network=False, env=env)
        argv, env = wrap(info.argv, spec, enabled=self.s.sandbox_enabled)
        # proses hidup lama: batas waktu CPU total 2 jam (sesi idle ditutup jauh sebelum itu)
        limits = Limits(timeout=3600, memory_mb=1024, address_space_limit=False, cpu_seconds=7200, nice=10)
        proc = await asyncio.create_subprocess_exec(
            *argv, stdin=asyncio.subprocess.PIPE, stdout=asyncio.subprocess.PIPE, stderr=asyncio.subprocess.PIPE,
            env=env, cwd=str(project_dir), preexec_fn=make_preexec(limits), limit=MAX_MESSAGE,
        )
        self.active += 1
        log.info("LSP %s mulai untuk %s (pid %s)", info.id, project_id, proc.pid)
        sess = LspSession(self, info, proc, project_dir, project_id, language)
        limit = self.s.session_memory_limit_mb

        def exceeded(rss: float) -> None:
            log.warning("LSP %s untuk %s dihentikan: RAM %.0f MB melebihi batas %s MB (CS_SESSION_MEMORY_LIMIT_MB)",
                        info.id, project_id, rss, limit)

        sess._mem_task = asyncio.create_task(memory_guard(proc.pid, limit, exceeded))
        sess._err_task = asyncio.create_task(_watch_stderr(proc, sess, time.time()))
        return sess


class LspSession:
    def __init__(self, svc: LspService, info: ServerInfo, proc: asyncio.subprocess.Process, project_dir: Path,
                 project_id: str, language: str):
        self.svc, self.info, self.proc = svc, info, proc
        self.root = str(project_dir)
        self.project_id = project_id
        self.language = language
        self.last_activity = time.time()
        self._closed = False
        self._reaping = False
        self._mem_task: asyncio.Task | None = None
        self._err_task: asyncio.Task | None = None
        self._stopping = False
        # server yang hanya mendukung "pull diagnostics" (textDocument/diagnostic): proxy meminta diagnostik sendiri
        # setelah didOpen/didChange lalu meneruskannya ke editor sebagai publishDiagnostics biasa.
        self._pull = info.id in PULL_DIAGNOSTICS
        self._diag_seq = 0
        self._diag_pending: dict[str, str] = {}
        self._diag_timers: dict[str, asyncio.Task] = {}
        self._write_lock = asyncio.Lock()
        # intelephense menjawab kosong (dan terus kosong untuk dokumen itu) bila diminta sebelum indeks pertama selesai:
        # tahan permintaan klien sampai notifikasi "indexingEnded".
        self._indexed = asyncio.Event()
        if info.id != "intelephense":
            self._indexed.set()

    # ---------- penulisan path ----------
    def to_server(self, text: str) -> str:
        return (text.replace("file://" + VIRTUAL_ROOT + "/", "file://" + self.root + "/")
                    .replace('"file://' + VIRTUAL_ROOT + '"', '"file://' + self.root + '"'))

    def to_client(self, text: str) -> str:
        return text.replace(self.root, VIRTUAL_ROOT)

    def _init_options(self) -> dict:
        lsp_dir = self.svc.s.base_dir / ".lsp" / "node_modules"
        if self.info.id == "tsserver":
            return {"tsserver": {"path": str(lsp_dir / "typescript" / "lib" / "tsserver.js")},
                    "preferences": {"includeCompletionsForModuleExports": True}}
        if self.info.id == "intelephense":
            store = str(self.svc.s.cache_dir / "lsp" / "intelephense")
            return {"storagePath": store, "globalStoragePath": store, "clearCache": False}
        if self.info.id in ("html", "css", "json"):
            return {"provideFormatter": False, "embeddedLanguages": {"css": True, "javascript": True}}
        if self.info.id in ("rust-analyzer", "zls", "lua-ls", "perlnavigator"):
            return self._config_for(self.info.id) or {}
        if self.info.id == "dart":
            return {"onlyAnalyzeProjectsWithOpenFiles": True, "suggestFromUnimportedLibraries": True}
        if self.info.id != "clangd":
            return {}
        # tanpa -std: clangd memilih C/C++ dari ekstensi file (satu sesi melayani .c dan .cpp)
        flags = ["-Wall", "-Wextra", f"-I{self.root}"]
        for name in ("include", "inc", "src"):
            if os.path.isdir(os.path.join(self.root, name)):
                flags.append(f"-I{os.path.join(self.root, name)}")
        opts: dict = {"fallbackFlags": flags, "clangdFileStatus": False}
        db = self._compile_db()
        if db:
            opts["compilationDatabasePath"] = db
        return opts

    def _config_for(self, section: str | None):
        """Jawaban workspace/configuration. intelephense butuh objek pengaturan (null = tanpa stub fungsi bawaan PHP)."""
        if self.info.id == "intelephense" and section in (None, "intelephense"):
            return {"stubs": INTELEPHENSE_STUBS, "files": {"maxSize": 1000000}, "telemetry": {"enabled": False},
                    "completion": {"insertUseDeclaration": True, "fullyQualifyGlobalConstantsAndFunctions": False}}
        sid = self.info.id
        if sid == "rust-analyzer" and section in (None, "rust-analyzer"):
            # proyek read-only & tanpa jaringan: jangan menjalankan cargo check/build script/proc macro
            return {"checkOnSave": False, "check": {"command": "check"}, "cachePriming": {"enable": False},
                    "cargo": {"buildScripts": {"enable": False}}, "procMacro": {"enable": False},
                    "diagnostics": {"enable": True, "disabled": ["unlinked-file"]}, "files": {"watcher": "server"},
                    "showUnlinkedFileNotification": False}
        if sid == "zls" and section in (None, "zls"):
            zig = et.zig()
            return {"zig_exe_path": str(zig) if zig else None, "enable_build_on_save": False,
                    "enable_snippets": False, "enable_argument_placeholders": False}
        if sid == "lua-ls" and section in (None, "Lua"):
            return {"runtime": {"version": "Lua 5.4"}, "telemetry": {"enable": False},
                    "diagnostics": {"libraryFiles": "Disable", "workspaceDelay": -1},
                    "workspace": {"checkThirdParty": False, "maxPreload": 2000}, "window": {"progressBar": False}}
        if sid == "perlnavigator" and section in (None, "perlnavigator"):
            pl = et.perl()
            return {"perlPath": str(pl) if pl else "perl", "enableWarnings": True, "perltidyEnabled": False,
                    "perlcriticEnabled": False, "perlimportsLintEnabled": False, "perlimportsTidyEnabled": False}
        if sid == "dart" and section in (None, "dart"):
            return {"enableSdkFormatter": True, "completeFunctionCalls": False}
        return None

    def _compile_db(self) -> str | None:
        """compile_commands.json dari build CMake terakhir proyek ini (bila ada) atau di akar proyek."""
        if os.path.isfile(os.path.join(self.root, "compile_commands.json")):
            return self.root
        base = self.svc.s.cache_dir / "builds" / self.project_id
        cands = sorted(base.glob("*/_cmake_*/compile_commands.json"), key=lambda p: p.stat().st_mtime, reverse=True) \
            if base.is_dir() else []
        return str(cands[0].parent) if cands else None

    def prepare_from_client(self, msg: dict) -> dict:
        if msg.get("method") == "initialize":
            params = msg.setdefault("params", {})
            params["processId"] = None
            params["rootUri"] = "file://" + VIRTUAL_ROOT
            params["rootPath"] = VIRTUAL_ROOT
            params["workspaceFolders"] = [{"uri": "file://" + VIRTUAL_ROOT, "name": self.project_id}]
            opts = self._init_options()
            if opts:
                params["initializationOptions"] = {**opts, **(params.get("initializationOptions") or {})}
        return msg

    # ---------- IO ----------
    async def send(self, msg: dict) -> None:
        self.last_activity = time.time()
        if (not self._indexed.is_set() and "id" in msg and msg.get("method")
                and msg["method"] not in ("initialize", "shutdown")):
            try:
                await asyncio.wait_for(self._indexed.wait(), 30)
            except asyncio.TimeoutError:
                self._indexed.set()
        msg = self.prepare_from_client(msg)
        body = self.to_server(json.dumps(msg, ensure_ascii=False)).encode()
        if self.proc.stdin is None or self.proc.returncode is not None:
            raise AppError("Language server sudah berhenti", code="lsp_exited")
        async with self._write_lock:
            self.proc.stdin.write(b"Content-Length: %d\r\n\r\n" % len(body) + body)
            await self.proc.stdin.drain()
        if self._pull and msg.get("method") in ("textDocument/didOpen", "textDocument/didChange"):
            uri = ((msg.get("params") or {}).get("textDocument") or {}).get("uri")
            if uri:
                old = self._diag_timers.pop(uri, None)
                if old:
                    old.cancel()
                self._diag_timers[uri] = asyncio.get_running_loop().create_task(self._pull_diagnostics(uri))
        if msg.get("method") == "exit" and not self._reaping:
            # beberapa server (mis. lua-language-server) tidak keluar sendiri setelah `exit`
            self._reaping = True
            asyncio.get_running_loop().create_task(self._reap_after_exit())

    async def _pull_diagnostics(self, uri: str, delay: float = 0.4) -> None:
        try:
            await asyncio.sleep(delay)
            self._diag_seq += 1
            rid = f"cs-diag-{self._diag_seq}"
            self._diag_pending[rid] = uri
            await self.send({"jsonrpc": "2.0", "id": rid, "method": "textDocument/diagnostic",
                             "params": {"textDocument": {"uri": uri}}})
        except (asyncio.CancelledError, AppError):
            pass
        except Exception as e:  # noqa: BLE001
            log.debug("pull diagnostics: %s", e)
        finally:
            if self._diag_timers.get(uri) is asyncio.current_task():
                self._diag_timers.pop(uri, None)

    async def _reap_after_exit(self, grace: float = 3.0) -> None:
        try:
            if self.proc.stdin is not None and not self.proc.stdin.is_closing():
                self.proc.stdin.close()
            await asyncio.wait_for(self.proc.wait(), grace)
        except asyncio.TimeoutError:
            from backend.core.process_manager import kill_tree
            kill_tree(self.proc.pid)
        except Exception as e:  # noqa: BLE001
            log.debug("reap LSP: %s", e)

    async def _read_raw(self) -> dict | None:
        assert self.proc.stdout is not None
        length = None
        while True:
            line = await self.proc.stdout.readline()
            if not line:
                return None
            line = line.strip()
            if not line:
                break
            name, _, value = line.decode("ascii", "replace").partition(":")
            if name.lower() == "content-length":
                length = int(value.strip())
        if length is None or length > MAX_MESSAGE:
            raise AppError("Pesan language server tidak valid", code="lsp_protocol")
        data = await self.proc.stdout.readexactly(length)
        return json.loads(self.to_client(data.decode("utf-8", "replace")))

    async def receive(self) -> dict | None:
        """Pesan berikutnya untuk klien. Permintaan server->klien yang umum dijawab di sini (tidak diteruskan)."""
        while True:
            msg = await self._read_raw()
            if msg is None:
                return None
            method = msg.get("method")
            if not method and str(msg.get("id")) in self._diag_pending:  # jawaban pull diagnostics milik proxy
                uri = self._diag_pending.pop(str(msg.get("id")))
                res = msg.get("result") or {}
                if msg.get("error") or res.get("kind") == "unchanged":
                    continue
                return {"jsonrpc": "2.0", "method": "textDocument/publishDiagnostics",
                        "params": {"uri": uri, "diagnostics": res.get("items") or []}}
            if method and "id" in msg:  # request dari server
                result = None
                if method == "workspace/configuration":
                    result = [self._config_for((it or {}).get("section")) for it in (msg.get("params") or {}).get("items", [])]
                elif method == "workspace/workspaceFolders":
                    result = [{"uri": "file://" + VIRTUAL_ROOT, "name": self.project_id}]
                elif method not in ("client/registerCapability", "client/unregisterCapability",
                                    "window/workDoneProgress/create", "window/showMessageRequest",
                                    "workspace/semanticTokens/refresh", "workspace/inlayHint/refresh",
                                    "workspace/diagnostic/refresh", "workspace/codeLens/refresh"):
                    return msg  # biarkan klien yang memutuskan
                await self.send({"jsonrpc": "2.0", "id": msg["id"], "result": result})
                continue
            if method == "indexingEnded":
                self._indexed.set()
            if method in ("$/progress", "window/logMessage", "telemetry/event", "pyright/beginProgress",
                          "pyright/reportProgress", "pyright/endProgress", "textDocument/clangd.fileStatus"):
                continue
            self.last_activity = time.time()
            return msg

    async def close(self) -> None:
        if self._closed:
            return
        self._closed = True
        if self._mem_task is not None:
            self._mem_task.cancel()
        self._stopping = True  # _err_task selesai sendiri saat stderr EOF (tidak dibatalkan agar log awal tetap tercatat)
        for t in self._diag_timers.values():
            t.cancel()
        self._diag_timers.clear()
        self.svc.active = max(0, self.svc.active - 1)
        try:
            if self.proc.returncode is None and self.proc.stdin is not None:
                try:
                    await asyncio.wait_for(self.send({"jsonrpc": "2.0", "id": "shutdown", "method": "shutdown"}), 1)
                    await asyncio.wait_for(self.send({"jsonrpc": "2.0", "method": "exit"}), 1)
                except Exception:
                    pass
                try:
                    await asyncio.wait_for(self.proc.wait(), 2)
                except asyncio.TimeoutError:
                    from backend.core.process_manager import kill_tree
                    kill_tree(self.proc.pid)
                    await asyncio.wait_for(self.proc.wait(), 3)
        except Exception as e:
            log.warning("Menutup LSP: %s", e)
        log.info("LSP %s untuk %s ditutup", self.info.id, self.project_id)
