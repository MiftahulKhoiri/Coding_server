"""Dart: dikompilasi ke kernel (.dill) untuk cek error, lalu dijalankan dengan VM Dart."""
from __future__ import annotations

from backend.engines.base_engine import BaseEngine, EngineContext, Step


class DartEngine(BaseEngine):
    language_id = "dart"
    name = "Dart"
    extensions = (".dart",)
    executables = ("dart",)

    def _env(self, ctx: EngineContext) -> dict[str, str]:
        home = ctx.cache_dir / "dart-home"
        home.mkdir(parents=True, exist_ok=True)
        return {"HOME": str(home), "PUB_CACHE": str(ctx.cache_dir / "pub-cache"), "DART_SUPPRESS_ANALYTICS": "true"}

    def build_steps(self, ctx: EngineContext) -> list[Step]:
        dart = self.require()
        argv = [dart, "--suppress-analytics", "compile", "kernel", str(ctx.file), "-o", str(ctx.build_dir / "app.dill")]
        return [self.step("build", argv, ctx, env=self._env(ctx))]

    def run_steps(self, ctx: EngineContext) -> list[Step]:
        dart = self.require()
        return self.build_steps(ctx) + [
            self.step("run", [dart, "--suppress-analytics", "run", str(ctx.build_dir / "app.dill"), *ctx.args], ctx,
                      env=self._env(ctx))]
