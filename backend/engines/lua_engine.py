from backend.engines.base_engine import BaseEngine, EngineContext, Step


class LuaEngine(BaseEngine):
    language_id = "lua"
    name = "Lua"
    extensions = (".lua",)
    executables = ("lua5.4", "lua5.5", "lua", "lua5.3")
    version_args = ("-v",)
    address_space_limit = True

    def build_steps(self, ctx: EngineContext) -> list[Step]:
        lua = self.require()
        path = str(ctx.file).replace("]==]", "")
        code = f"local f, e = loadfile([==[{path}]==]) if not f then io.stderr:write(e, '\\n') os.exit(1) end print('Sintaks OK')"
        return [self.step("build", [lua, "-e", code], ctx)]

    def run_steps(self, ctx: EngineContext) -> list[Step]:
        return [self.step("run", [self.require(), str(ctx.file), *ctx.args], ctx)]
