from backend.engines.base_engine import BaseEngine, EngineContext, Step


class RubyEngine(BaseEngine):
    language_id = "ruby"
    name = "Ruby"
    extensions = (".rb",)
    executables = ("ruby",)

    def _env(self, ctx: EngineContext) -> dict[str, str]:
        return {"GEM_HOME": str(ctx.project_dir / ".gems"), "RUBYOPT": "-W:no-experimental"}

    def build_steps(self, ctx: EngineContext) -> list[Step]:
        return [self.step("build", [self.require(), "-wc", str(ctx.file)], ctx, env=self._env(ctx))]

    def run_steps(self, ctx: EngineContext) -> list[Step]:
        return [self.step("run", [self.require(), str(ctx.file), *ctx.args], ctx, env=self._env(ctx))]
