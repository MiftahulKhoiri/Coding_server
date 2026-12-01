from backend.engines.base_engine import BaseEngine, EngineContext, Step


class PerlEngine(BaseEngine):
    language_id = "perl"
    name = "Perl 5"
    extensions = (".pl", ".pm")
    executables = ("perl",)
    version_args = ("-e", "print \"perl $^V\\n\"")
    address_space_limit = True

    def build_steps(self, ctx: EngineContext) -> list[Step]:
        return [self.step("build", [self.require(), "-c", str(ctx.file)], ctx)]

    def run_steps(self, ctx: EngineContext) -> list[Step]:
        return [self.step("run", [self.require(), str(ctx.file), *ctx.args], ctx)]
