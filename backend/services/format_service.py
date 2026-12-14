"""Format kode untuk editor: clang-format (C/C++/Java/C#), ruff (Python), prettier (JS/TS/CSS/HTML/JSON/YAML/MD), gofmt,
rustfmt (Rust), dart format (Dart), zig fmt (Zig), StyLua (Lua), rufo (Ruby), perltidy (Perl).

Formatter membaca isi dari stdin dan menulis hasil ke stdout; tidak ada file yang ditulis. Proses dijalankan di
sandbox bubblewrap (proyek read-only, tanpa jaringan) karena konfigurasi proyek (mis. .prettierrc.js) bisa berisi kode.
Konfigurasi gaya milik proyek (.clang-format, pyproject.toml/ruff.toml, .prettierrc, rustfmt.toml, stylua.toml,
.perltidyrc, …) dihormati; bila tidak ada, dipakai gaya bawaan dengan lebar indentasi editor.
"""
from __future__ import annotations

import asyncio
import os
import re
import shutil
import sys
from dataclasses import dataclass, field
from pathlib import Path

from backend.config import Settings
from backend.core.exceptions import AppError
from backend.core.logging import get_logger
from backend.core.sandbox import Limits, SandboxSpec, make_preexec, wrap
from backend.services import editor_tools as et

log = get_logger("format")

CLANG_EXT = {".c", ".h", ".cpp", ".cc", ".cxx", ".hpp", ".hh", ".hxx", ".java", ".cs", ".proto"}
PRETTIER_EXT = {".js", ".mjs", ".cjs", ".jsx", ".ts", ".tsx", ".json", ".css", ".scss", ".less", ".html", ".htm",
                ".vue", ".yaml", ".yml", ".md", ".markdown", ".graphql"}
PY_EXT = {".py", ".pyi"}
GO_EXT = {".go"}
RUST_EXT = {".rs"}
DART_EXT = {".dart"}
ZIG_EXT = {".zig"}
LUA_EXT = {".lua"}
RUBY_EXT = {".rb", ".rake", ".gemspec", ".ru"}
RUBY_NAMES = {"Gemfile", "Rakefile", "Guardfile", "Podfile"}
PERL_EXT = {".pl", ".pm", ".t"}
CLANG_STYLE_FILES = (".clang-format", "_clang-format")
PRETTIER_CONFIGS = (".prettierrc", ".prettierrc.json", ".prettierrc.yaml", ".prettierrc.yml", ".prettierrc.json5",
                    ".prettierrc.js", ".prettierrc.cjs", ".prettierrc.mjs", ".prettierrc.toml", "prettier.config.js",
                    "prettier.config.cjs", "prettier.config.mjs")
RUSTFMT_CONFIGS = ("rustfmt.toml", ".rustfmt.toml")
STYLUA_CONFIGS = ("stylua.toml", ".stylua.toml")
PERLTIDY_CONFIGS = (".perltidyrc",)
MAX_INPUT = 2 * 1024 * 1024
TIMEOUT = 25


@dataclass
class Tool:
    name: str
    argv: list[str]
    readonly: list[Path]
    env: dict[str, str] = field(default_factory=dict)
    ok_codes: tuple[int, ...] = (0,)

class FormatService:
    def __init__(self, settings: Settings):
        self.s = settings

    # ---------- lokasi formatter ----------
    def _venv(self) -> Path:
        return self.s.base_dir / ".venv"

    def _clang_format(self) -> Path | None:
        pyver = f"python{sys.version_info.major}.{sys.version_info.minor}"
        cand = self._venv() / "lib" / pyver / "site-packages" / "clang_format" / "data" / "bin" / "clang-format"
        if cand.is_file() and os.access(cand, os.X_OK):
            return cand
        exe = shutil.which("clang-format")
        return Path(os.path.realpath(exe)) if exe else None

    def _ruff(self) -> Path | None:
        cand = self._venv() / "bin" / "ruff"
        if cand.is_file() and os.access(cand, os.X_OK):
            return cand
        exe = shutil.which("ruff")
        return Path(os.path.realpath(exe)) if exe else None

    def _prettier(self) -> tuple[Path, Path] | None:
        node = shutil.which("node")
        js = self.s.base_dir / ".lsp" / "node_modules" / "prettier" / "bin" / "prettier.cjs"
        return (Path(os.path.realpath(node)), js) if node and js.is_file() else None

    @staticmethod
    def _gofmt() -> Path | None:
        exe = shutil.which("gofmt") or ("/usr/lib/go/bin/gofmt" if Path("/usr/lib/go/bin/gofmt").is_file() else None)
        return Path(os.path.realpath(exe)) if exe else None

    def status(self) -> dict:
        pt = et.perltidy()
        return {"clang-format": self._clang_format() is not None, "ruff": self._ruff() is not None,
                "prettier": self._prettier() is not None, "gofmt": self._gofmt() is not None,
                "rustfmt": et.rustfmt() is not None, "dart": et.dart() is not None, "zig": et.zig() is not None,
                "stylua": et.stylua() is not None, "rufo": et.rufo() is not None,
                "perltidy": bool(pt and et.perl()),
                "extensions": sorted(CLANG_EXT | PRETTIER_EXT | PY_EXT | GO_EXT | RUST_EXT | DART_EXT | ZIG_EXT
                                     | LUA_EXT | RUBY_EXT | PERL_EXT)}

    # ---------- pemilihan ----------
    @staticmethod
    def _has_config(root: Path, file: Path, names: tuple[str, ...]) -> bool:
        d = file.parent
        while True:
            if any((d / n).is_file() for n in names):
                return True
            if d == root or root not in d.parents:
                return False
            d = d.parent

    def _tool(self, root: Path, file: Path, tab_size: int) -> Tool:
        ext = file.suffix.lower()
        ro = [root]
        if ext in CLANG_EXT:
            exe = self._clang_format()
            if not exe:
                raise AppError("clang-format belum terpasang (jalankan scripts/install_runtimes.sh)", code="formatter_missing")
            style = ("file" if self._has_config(root, file, CLANG_STYLE_FILES)
                     else "{BasedOnStyle: LLVM, IndentWidth: %d, ColumnLimit: 100, AllowShortFunctionsOnASingleLine: Empty}"
                     % tab_size)
            return Tool("clang-format", [str(exe), f"--style={style}", f"--assume-filename={file}"],
                        ro + [exe.parent.parent.parent])
        if ext in PY_EXT:
            exe = self._ruff()
            if not exe:
                raise AppError("ruff belum terpasang (jalankan scripts/install_runtimes.sh)", code="formatter_missing")
            return Tool("ruff", [str(exe), "format", "--no-cache", "--stdin-filename", str(file), "-"], ro + [exe.parent.parent])
        if ext in PRETTIER_EXT:
            found = self._prettier()
            if not found:
                raise AppError("prettier belum terpasang (jalankan scripts/install_runtimes.sh)", code="formatter_missing")
            node, js = found
            argv = [str(node), str(js), "--stdin-filepath", str(file)]
            if not self._has_config(root, file, PRETTIER_CONFIGS):
                argv += ["--tab-width", str(tab_size)]
            return Tool("prettier", argv, ro + [self.s.base_dir / ".lsp"])
        if ext in GO_EXT:
            exe = self._gofmt()
            if not exe:
                raise AppError("gofmt belum terpasang (sudo apt install golang)", code="formatter_missing")
            return Tool("gofmt", [str(exe)], ro)
        extra = self._extra_tool(root, file, ext, tab_size)
        if extra is not None:
            return extra
        raise AppError(f"Belum ada formatter untuk file {ext or file.name}", code="formatter_unsupported")

    @staticmethod
    def _missing(name: str, lang: str) -> AppError:
        return AppError(f"{name} belum terpasang (Monitor › Bahasa pemrograman › pasang ulang {lang}, atau "
                        f"python -m backend.services.editor_tools install {lang.lower()})", code="formatter_missing")

    def _extra_tool(self, root: Path, file: Path, ext: str, tab_size: int) -> Tool | None:
        """Formatter bahasa yang alatnya dipasang editor_tools."""
        for exts, names, build in self._EXTRA_TOOLS:
            if ext in exts or file.name in names:
                return build(self, root, file, tab_size)
        return None

    # ---------- formatter per bahasa (alat dari editor_tools) ----------
    @staticmethod
    def _homes(*exes) -> list[Path]:
        """Folder instalasi runtime yang perlu terlihat (read-only) di sandbox."""
        return [p for p in (et.home_of(x) for x in exes) if p]

    def _fmt_rust(self, root: Path, file: Path, tab_size: int) -> Tool:
        exe = et.rustfmt()
        if not exe:
            raise self._missing("rustfmt", "Rust")
        argv = [str(exe), "--edition", self._rust_edition(root, file)]
        if not self._has_config(root, file, RUSTFMT_CONFIGS):
            argv += ["--config", f"tab_spaces={tab_size}"]
        return Tool("rustfmt", argv, [root] + self._homes(exe))

    def _fmt_dart(self, root: Path, file: Path, tab_size: int) -> Tool:
        exe = et.dart()
        if not exe:
            raise self._missing("Dart SDK", "Dart")
        return Tool("dart format", [str(exe), "format", "--suppress-analytics"],
                    [root] + self._homes(exe), {"PUB_CACHE": str(self.s.cache_dir / "format" / "pub")})

    def _fmt_zig(self, root: Path, file: Path, tab_size: int) -> Tool:
        exe = et.zig()
        if not exe:
            raise self._missing("Zig", "Zig")
        return Tool("zig fmt", [str(exe), "fmt", "--stdin"], [root] + self._homes(exe))

    def _fmt_lua(self, root: Path, file: Path, tab_size: int) -> Tool:
        exe = et.stylua()
        if not exe:
            raise self._missing("StyLua", "Lua")
        argv = [str(exe), "--stdin-filepath", str(file)]
        if not self._has_config(root, file, STYLUA_CONFIGS):
            argv += ["--indent-type", "Spaces", "--indent-width", str(tab_size)]
        return Tool("stylua", argv + ["-"], [root, self.s.base_dir / ".lsp"] + self._homes(exe))

    def _fmt_ruby(self, root: Path, file: Path, tab_size: int) -> Tool:
        rb, exe = et.ruby(), et.rufo()
        if not rb or not exe:
            raise self._missing("rufo", "Ruby")
        gh = str(et.gem_home())
        # rufo: keluar 3 = isi berubah (bukan galat)
        return Tool("rufo", [str(rb), str(exe), "--filename", str(file)],
                    [root, self.s.base_dir / ".lsp"] + self._homes(rb),
                    {"GEM_HOME": gh, "GEM_PATH": gh}, ok_codes=(0, 3))

    def _fmt_perl(self, root: Path, file: Path, tab_size: int) -> Tool:
        pl, found = et.perl(), et.perltidy()
        if not pl or not found:
            raise self._missing("perltidy", "Perl")
        script, lib = found
        argv = [str(pl), f"-I{lib}", str(script), "-st", "-se", "-nlog"]
        if not self._has_config(root, file, PERLTIDY_CONFIGS):
            argv += ["-npro", f"-i={tab_size}"]
        return Tool("perltidy", argv, [root, self.s.base_dir / ".lsp"] + self._homes(pl))

    # (ekstensi, nama file, pembuat Tool) — diperiksa berurutan
    _EXTRA_TOOLS = (
        (RUST_EXT, (), _fmt_rust),
        (DART_EXT, (), _fmt_dart),
        (ZIG_EXT, (), _fmt_zig),
        (LUA_EXT, (), _fmt_lua),
        (RUBY_EXT, RUBY_NAMES, _fmt_ruby),
        (PERL_EXT, (), _fmt_perl),
    )

    @staticmethod
    def _rust_edition(root: Path, file: Path) -> str:
        """Edisi dari Cargo.toml terdekat (bawaan 2021)."""
        d = file.parent
        while True:
            cargo = d / "Cargo.toml"
            if cargo.is_file():
                m = re.search(r'^\s*edition\s*=\s*"(\d{4})"', cargo.read_text(errors="replace"), re.M)
                return m.group(1) if m else "2021"
            if d == root or root not in d.parents:
                return "2021"
            d = d.parent

    # ---------- jalankan ----------
    async def format(self, root: Path, file: Path, content: str, tab_size: int = 4) -> dict:
        data = content.encode("utf-8")
        if len(data) > MAX_INPUT:
            raise AppError("File terlalu besar untuk diformat", code="file_too_large")
        tab_size = max(1, min(8, int(tab_size or 4)))
        tool = self._tool(root, file, tab_size)
        home = Path.home()
        # Hanya folder di $HOME yang perlu diikat (sistem /usr sudah read-only di sandbox); jangan pernah mengikat "/".
        tool.readonly = list(dict.fromkeys(p for p in tool.readonly if p == root or home in p.parents))
        cache = self.s.cache_dir / "format"
        cache.mkdir(parents=True, exist_ok=True)
        spec = SandboxSpec(cwd=file.parent if file.parent.is_dir() else root, writable=[cache],
                           readonly=[p for p in tool.readonly if p.exists()], network=False,
                           env={"HOME": str(cache), "XDG_CACHE_HOME": str(cache), "NO_COLOR": "1", **tool.env})
        argv, env = wrap(tool.argv, spec, enabled=self.s.sandbox_enabled)
        limits = Limits(timeout=TIMEOUT, memory_mb=768, address_space_limit=False, cpu_seconds=TIMEOUT * 2, nice=5)
        proc = await asyncio.create_subprocess_exec(
            *argv, stdin=asyncio.subprocess.PIPE, stdout=asyncio.subprocess.PIPE, stderr=asyncio.subprocess.PIPE,
            env=env, cwd=str(root), preexec_fn=make_preexec(limits))
        try:
            out, err = await asyncio.wait_for(proc.communicate(data), TIMEOUT)
        except asyncio.TimeoutError:
            proc.kill()
            await proc.wait()
            raise AppError(f"{tool.name} terlalu lama (> {TIMEOUT} dtk)", code="formatter_timeout")
        if proc.returncode not in tool.ok_codes or (proc.returncode != 0 and not out):
            msg = (err or out).decode("utf-8", "replace").strip()
            msg = msg.replace(str(root) + "/", "").replace(str(root), ".")[-1500:]
            raise AppError(f"{tool.name} gagal: {msg or 'kode keluar ' + str(proc.returncode)}", code="format_failed")
        result = out.decode("utf-8", "replace")
        return {"content": result, "changed": result != content, "formatter": tool.name}
