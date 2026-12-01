"""Zig: satu file (zig build-exe) atau proyek dengan build.zig (zig build run)."""
from __future__ import annotations

from pathlib import Path

from backend.engines.base_engine import BaseEngine, EngineContext, Step


def _build_root(ctx: EngineContext) -> Path | None:
    d = ctx.file.parent
    while True:
        if (d / "build.zig").is_file():
            return d
        if d == ctx.project_dir or ctx.project_dir not in d.parents:
            return None
        d = d.parent


class ZigEngine(BaseEngine):
    language_id = "zig"
    name = "Zig"
    extensions = (".zig",)
    executables = ("zig",)
    version_args = ("version",)

    def _cache(self, ctx: EngineContext) -> list[str]:
        return ["--cache-dir", str(ctx.cache_dir / "zig-local"), "--global-cache-dir", str(ctx.cache_dir / "zig-global")]

    def build_steps(self, ctx: EngineContext) -> list[Step]:
        zig = self.require()
        root = _build_root(ctx)
        if root:
            return [self.step("build", [zig, "build", *self._cache(ctx), "--prefix", str(ctx.build_dir / "zig-out")],
                              ctx, cwd=root)]
        out = ctx.build_dir / "app"
        return [self.step("build", [zig, "build-exe", str(ctx.file), f"-femit-bin={out}", *self._cache(ctx)], ctx,
                          cwd=ctx.build_dir)]

    def run_steps(self, ctx: EngineContext) -> list[Step]:
        zig = self.require()
        root = _build_root(ctx)
        if root:
            argv = [zig, "build", "run", *self._cache(ctx), "--prefix", str(ctx.build_dir / "zig-out")]
            if ctx.args:
                argv += ["--", *ctx.args]
            return [self.step("run", argv, ctx, cwd=root)]
        return self.build_steps(ctx) + [self.step("run", [str(ctx.build_dir / "app"), *ctx.args], ctx)]
