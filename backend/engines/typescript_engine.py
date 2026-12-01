"""TypeScript: cek tipe dengan tsc (--noEmit), dijalankan dengan tsx di atas Node.js.

Runtime dipasang runtime_service ke ~/.local/opt/typescript (npm: typescript, tsx, @types/node).
Node.js 22+ bisa menjalankan .ts sendiri (strip-only) tetapi menolak enum/namespace; tsx tidak.
"""
from __future__ import annotations

import subprocess
from pathlib import Path

from backend.engines.base_engine import BaseEngine, EngineContext, Step, find_executable
from backend.core.sandbox import runtime_root

TS_HOME = Path.home() / ".local" / "opt" / "typescript"


def _up(start: Path, root: Path, name: str) -> Path | None:
    d = start
    while True:
        if (d / name).is_file():
            return d / name
        if d == root or root not in d.parents:
            return None
        d = d.parent


class TypeScriptEngine(BaseEngine):
    language_id = "typescript"
    name = "TypeScript (tsx + tsc)"
    extensions = (".ts", ".mts", ".cts")
    executables = ("node", "nodejs")

    def _tsc(self) -> Path:
        return TS_HOME / "node_modules" / "typescript" / "bin" / "tsc"

    def _tsx(self) -> Path:
        return TS_HOME / "node_modules" / "tsx" / "dist" / "cli.mjs"

    def executable(self) -> str | None:
        node = find_executable(*self.executables)
        if node and self._tsc().is_file() and self._tsx().is_file():
            return node
        return None

    def get_version(self) -> str | None:
        node = self.executable()
        if not node:
            return None
        try:
            r = subprocess.run([node, str(self._tsc()), "--version"], capture_output=True, text=True, timeout=30)
            n = subprocess.run([node, "--version"], capture_output=True, text=True, timeout=10)
        except Exception as e:  # noqa: BLE001
            return f"error: {e}"
        ts = (r.stdout or r.stderr).strip()
        return f"{ts} · Node.js {n.stdout.strip()}" if ts else None

    def runtime_dirs(self) -> list[Path]:
        out = [TS_HOME] if TS_HOME.is_dir() else []
        node = self.executable()
        root = runtime_root(node) if node else None
        if root:
            out.append(root)
        return out

    def _env(self, ctx: EngineContext) -> dict[str, str]:
        (ctx.cache_dir / "tmp").mkdir(parents=True, exist_ok=True)
        return {"NODE_OPTIONS": f"--max-old-space-size={max(64, ctx.memory_mb - 128)}",
                "TMPDIR": str(ctx.cache_dir / "tmp")}

    def build_steps(self, ctx: EngineContext) -> list[Step]:
        node = self.require()
        tsc = str(self._tsc())
        cfg = _up(ctx.file.parent, ctx.project_dir, "tsconfig.json")
        if cfg:
            argv = [node, tsc, "-p", str(cfg), "--noEmit", "--pretty", "false"]
            return [self.step("build", argv, ctx, cwd=cfg.parent, env=self._env(ctx))]
        types = TS_HOME / "node_modules" / "@types"
        argv = [node, tsc, "--noEmit", "--pretty", "false", "--target", "es2022", "--module", "nodenext",
                "--moduleResolution", "nodenext", "--skipLibCheck", "--allowImportingTsExtensions",
                "--esModuleInterop", "--typeRoots", str(types), "--types", "node", str(ctx.file)]
        return [self.step("build", argv, ctx, env=self._env(ctx))]

    def run_steps(self, ctx: EngineContext) -> list[Step]:
        node = self.require()
        return [self.step("run", [node, str(self._tsx()), str(ctx.file), *ctx.args], ctx, env=self._env(ctx))]
