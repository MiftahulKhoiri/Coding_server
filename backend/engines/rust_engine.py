"""Rust: satu file dengan rustc, atau proyek Cargo (Cargo.toml) dengan cargo."""
from __future__ import annotations

from pathlib import Path

from backend.engines.base_engine import BaseEngine, EngineContext, Step, find_executable


def _cargo_root(ctx: EngineContext) -> Path | None:
    d = ctx.file.parent
    while True:
        if (d / "Cargo.toml").is_file():
            return d
        if d == ctx.project_dir or ctx.project_dir not in d.parents:
            return None
        d = d.parent


class RustEngine(BaseEngine):
    language_id = "rust"
    name = "Rust (rustc/cargo)"
    extensions = (".rs",)
    executables = ("rustc",)

    def _env(self, ctx: EngineContext) -> dict[str, str]:
        return {"CARGO_HOME": str(ctx.cache_dir / "cargo"), "CARGO_TARGET_DIR": str(ctx.build_dir / "target"),
                "CARGO_TERM_COLOR": "never", "CARGO_NET_OFFLINE": "false" if ctx.network else "true",
                "RUST_BACKTRACE": "1"}

    def _cargo(self) -> str:
        exe = find_executable("cargo")
        if not exe:
            from backend.core.exceptions import ServiceUnavailable

            raise ServiceUnavailable("cargo belum terpasang di server", code="engine_unavailable")
        return exe

    def build_steps(self, ctx: EngineContext) -> list[Step]:
        rustc = self.require()
        root = _cargo_root(ctx)
        if root:
            return [self.step("build", [self._cargo(), "build", "--quiet"], ctx, cwd=root, env=self._env(ctx))]
        out = str(ctx.build_dir / "app")
        return [self.step("build", [rustc, "--edition", "2021", "-C", "debuginfo=1", "-o", out, str(ctx.file)], ctx,
                          env=self._env(ctx))]

    def run_steps(self, ctx: EngineContext) -> list[Step]:
        root = _cargo_root(ctx)
        if root:
            self.require()
            return [self.step("run", [self._cargo(), "run", "--quiet", "--", *ctx.args], ctx, cwd=root,
                              env=self._env(ctx))]
        return self.build_steps(ctx) + [self.step("run", [str(ctx.build_dir / "app"), *ctx.args], ctx)]
