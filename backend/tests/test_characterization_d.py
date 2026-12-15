"""Tes karakterisasi (golden master) untuk fungsi rank D yang dirapikan tanpa ubah perilaku:
AIService._apply, AuthService.update_user, compat.run_checks, test_detect.detect, AgentService._finish,
AIService.save_agent_models.

Setiap skenario menghasilkan data JSON (keadaan akhir, panggilan, error) yang dibandingkan dengan
``data/characterization_d.json`` — dibuat dari kode SEBELUM refactor. Perbarui golden hanya bila perilaku memang
sengaja diubah: ``CHAR_UPDATE=1 pytest backend/tests/test_characterization_d.py``."""
import asyncio
import collections
import json
import os
from pathlib import Path
from types import SimpleNamespace

import pytest

from backend.core import compat
from backend.core.exceptions import AppError
from backend.services import ai_service as ais
from backend.services import deps_install
from backend.services import test_detect as td
from backend.services.agent_service import AgentService

GOLDEN = Path(__file__).parent / "data" / "characterization_d.json"
_RESULTS: dict = {}


def _golden() -> dict:
    return json.loads(GOLDEN.read_text()) if GOLDEN.is_file() else {}


def check(name: str, value) -> None:
    value = json.loads(json.dumps(value, default=str))
    if os.environ.get("CHAR_UPDATE"):
        data = _golden()
        data[name] = value
        GOLDEN.write_text(json.dumps(data, indent=1, ensure_ascii=False, sort_keys=True) + "\n")
        return
    assert name in _golden(), f"golden {name} belum ada (jalankan dengan CHAR_UPDATE=1 di kode lama)"
    assert value == _golden()[name]


def err(e: Exception) -> dict:
    return {"type": type(e).__name__, "code": getattr(e, "code", None), "message": getattr(e, "message", str(e))}


# ======================================================================= AIService._apply
class LProv:
    def __init__(self, supports_load=True, statuses=(), models=(), fail_unload=False, status_exc=None):
        self.supports_load = supports_load
        self.statuses = list(statuses)
        self.models = list(models)
        self.fail_unload = fail_unload
        self.status_exc = status_exc
        self.log: list = []

    async def model_status(self, model):
        self.log.append(["status", model])
        if self.status_exc:
            raise self.status_exc
        return self.statuses.pop(0)

    async def load(self, model):
        self.log.append(["load", model])

    async def unload(self, model):
        self.log.append(["unload", model])
        if self.fail_unload:
            raise RuntimeError("unload gagal")

    async def list_models(self):
        self.log.append(["list"])
        return [{"id": m} for m in self.models]


class Clock:
    def __init__(self, step):
        self.t, self.step = 1000.0, step

    def time(self):
        self.t += self.step
        return self.t


@pytest.fixture()
def ai(client, monkeypatch):
    svc = client.app.state.services
    a = ais.AIService(svc.settings, svc.db, svc.files)

    async def nosleep(_):
        return None

    monkeypatch.setattr(asyncio, "sleep", nosleep)
    return a


def run_apply(a, monkeypatch, prov, state=None, in_use=(), agent_loaded=(), old_prov=None, step=0.5,
              model="m", cid="c1"):
    a.state.update(state or {})
    for k in in_use:
        a._in_use[tuple(k)] = 1
    for k in agent_loaded:
        a._agent_loaded[tuple(k)] = 1.0
    rooms: list = []

    async def make_room(key):
        rooms.append(list(key))

    a._make_room = make_room
    provided: list = []

    def provider(c):
        provided.append(c)
        if isinstance(old_prov, Exception):
            raise old_prov
        return {"name": "lama"}, old_prov

    a.provider = provider
    monkeypatch.setattr(ais, "time", Clock(step))
    asyncio.run(a._apply({"name": "konek", "base_url": "http://x"}, prov, cid, model))
    st = {k: a.state[k] for k in ("status", "connection_id", "model", "message", "target", "loaded_by_us")}
    return {"state": st, "prov": prov.log, "old": old_prov.log if isinstance(old_prov, LProv) else None,
            "provided": provided, "rooms": rooms, "agent_loaded": sorted(map(list, a._agent_loaded))}


APPLY = {
    "already_loaded": dict(prov=lambda: LProv(statuses=["loaded"])),
    "same_model_ours": dict(prov=lambda: LProv(statuses=["loaded"]),
                            state={"connection_id": "c1", "model": "m", "loaded_by_us": True}),
    "old_in_use_kept": dict(prov=lambda: LProv(statuses=["loaded"]), in_use=[["c0", "old"]],
                            state={"connection_id": "c0", "model": "old", "loaded_by_us": True}),
    "old_unloaded": dict(prov=lambda: LProv(statuses=["loaded"]), old_prov=LProv(),
                         state={"connection_id": "c0", "model": "old", "loaded_by_us": True}),
    "old_unload_fails": dict(prov=lambda: LProv(statuses=["loaded"]), old_prov=LProv(fail_unload=True),
                             state={"connection_id": "c0", "model": "old", "loaded_by_us": True}),
    "old_conn_gone": dict(prov=lambda: LProv(statuses=["loaded"]), old_prov=AppError("koneksi hilang"),
                          state={"connection_id": "c0", "model": "old", "loaded_by_us": True}),
    "old_not_ours": dict(prov=lambda: LProv(statuses=["loaded"]), old_prov=LProv(),
                         state={"connection_id": "c0", "model": "old", "loaded_by_us": False}),
    "missing_model": dict(prov=lambda: LProv(statuses=[None])),
    "load_then_ready": dict(prov=lambda: LProv(statuses=["unloaded", "loading", "loading", "loaded"])),
    "already_loading": dict(prov=lambda: LProv(statuses=["loading", "loaded"])),
    "load_failed": dict(prov=lambda: LProv(statuses=["unloaded", "loading", "failed"])),
    "load_failed_unload_error": dict(prov=lambda: LProv(statuses=["unloaded", "failed"], fail_unload=True)),
    "load_timeout": dict(prov=lambda: LProv(statuses=["unloaded"] + ["loading"] * 5), step=100.0),
    "status_crash": dict(prov=lambda: LProv(status_exc=RuntimeError("router mati"))),
    "online_ok": dict(prov=lambda: LProv(supports_load=False, models=["a", "m"])),
    "online_empty_list": dict(prov=lambda: LProv(supports_load=False, models=[])),
    "online_missing": dict(prov=lambda: LProv(supports_load=False, models=["a", "b"])),
    "was_agent_model": dict(prov=lambda: LProv(statuses=["loaded"]), agent_loaded=[["c1", "m"], ["c9", "z"]]),
}


@pytest.mark.parametrize("name", sorted(APPLY))
def test_apply(ai, monkeypatch, name):
    sc = dict(APPLY[name])
    prov = sc.pop("prov")()
    check(f"apply/{name}", run_apply(ai, monkeypatch, prov, **sc))


# ======================================================================= AuthService.update_user
def _user(svc, name, role="developer"):
    u = svc.auth.db.one("SELECT id FROM users WHERE username=?", (name,))
    if u:
        svc.auth.db.execute("DELETE FROM users WHERE id=?", (u["id"],))
    return svc.auth.create_user(name, name + "-pass-1", role)


def test_update_user(client):
    svc = client.app.state.services
    auth = svc.auth
    root = auth.root()
    auth.update_user(root["id"], display_name="", email="")  # keadaan awal tetap, apa pun urutan tes
    adm = _user(svc, "chr_admin", "admin")
    adm2 = _user(svc, "chr_admin2", "admin")
    dev = _user(svc, "chr_dev")
    view = _user(svc, "chr_view", "viewer")
    actor = lambda u: {**u, "is_root": bool(u.get("is_root"))}  # noqa: E731
    root_actor = actor(auth.public(root) | {"is_root": True})
    cases = [
        ("root_role", root["id"], dict(role="developer", actor=root_actor)),
        ("root_role_admin_ok", root["id"], dict(role="admin", actor=root_actor)),
        ("root_deactivate", root["id"], dict(is_active=False, actor=root_actor)),
        ("root_password", root["id"], dict(password="sandi-baru-123", actor=root_actor)),
        ("root_profile_by_other", root["id"], dict(display_name="X", actor=actor(adm))),
        ("root_email_by_other", root["id"], dict(email="", actor=actor(adm))),
        ("root_profile_self", root["id"], dict(display_name="  Admin   Utama ", actor=root_actor)),
        ("root_no_actor", root["id"], dict(display_name="Admin Utama")),
        ("admin_edits_other_admin", adm2["id"], dict(display_name="Y", actor=actor(adm))),
        ("admin_promotes", dev["id"], dict(role="admin", actor=actor(adm))),
        ("admin_edits_self", adm["id"], dict(display_name="Saya", actor=actor(adm))),
        ("self_deactivate", dev["id"], dict(is_active=False, actor=actor(dev))),
        ("self_role", dev["id"], dict(role="viewer", actor=actor(dev))),
        ("self_same_role", dev["id"], dict(role="developer", is_active=True, actor=actor(dev))),
        ("bad_role", view["id"], dict(role="raja", actor=root_actor)),
        ("weak_password", view["id"], dict(password="pendek", actor=root_actor)),
        ("password_ok", view["id"], dict(password="sandi-panjang-1", actor=root_actor)),
        ("deactivate_other", view["id"], dict(is_active=False, actor=actor(adm))),
        ("reactivate", view["id"], dict(is_active=True, role="developer")),
        ("bad_name", view["id"], dict(display_name="x" * 81, actor=root_actor)),
        ("email_unverified", view["id"], dict(email="a@b.c", actor=root_actor)),
        ("email_clear", view["id"], dict(email="", actor=root_actor)),
        ("nothing", view["id"], dict(actor=root_actor)),
        ("unknown_user", 999999, dict(role="viewer")),
    ]
    out = {}
    for name, uid, kw in cases:
        before = auth.db.one("SELECT token_version FROM users WHERE id=?", (uid,))
        try:
            r = auth.update_user(uid, **kw)
            keep = ("username", "role", "is_active", "display_name", "email", "email_verified", "is_root")
            row = auth.db.one("SELECT token_version FROM users WHERE id=?", (uid,))
            out[name] = {"ok": {k: r.get(k) for k in keep},
                         "token_bumped": (row["token_version"] or 0) - ((before or {}).get("token_version") or 0)}
        except AppError as e:
            out[name] = {"error": err(e)}
    auth.update_user(root["id"], display_name=root.get("display_name") or "", email=root.get("email") or "")
    check("update_user", out)


# ======================================================================= compat.run_checks
V = collections.namedtuple("V", "major minor micro")


class FP(type(Path())):
    files: dict = {}
    dirs: dict = {}
    globs: dict = {}

    def read_text(self, *a, **k):
        v = FP.files.get(str(self))
        if isinstance(v, Exception):
            raise v
        return v if v is not None else super().read_text(*a, **k)

    def is_dir(self, **k):
        return FP.dirs[str(self)] if str(self) in FP.dirs else super().is_dir()

    def glob(self, pat, **k):
        return iter(FP.globs[str(self)]) if str(self) in FP.globs else super().glob(pat)

    @classmethod
    def home(cls):
        return cls("/home/uji")


def env(monkeypatch, *, system="Linux", arch="aarch64", libc="glibc", musl=(), pretty="Debian 13", py=V(3, 13, 1),
        exe="/usr/bin/python3", mem="MemTotal:       16000000 kB\n", free_mb=50_000, disk_err=False, pm="apt",
        systemd=True, which=("systemctl", "git", "gdb"), gdb_prob=None, gdb_ver=(16, 3),
        sandbox=None):
    FP.files = {"/proc/meminfo": mem}
    FP.dirs = {"/run/systemd/system": systemd}
    FP.globs = {"/lib": list(musl)}
    monkeypatch.setattr(compat, "Path", FP)
    monkeypatch.setattr(compat, "platform", SimpleNamespace(system=lambda: system, release=lambda: "6.18",
                                                            machine=lambda: arch, libc_ver=lambda: (libc, "2.41")))
    monkeypatch.setattr(compat, "os_release", lambda: {"PRETTY_NAME": pretty} if pretty else {})
    monkeypatch.setattr(compat, "sys", SimpleNamespace(version_info=py, executable=exe))
    monkeypatch.setattr(compat, "os", SimpleNamespace(path=SimpleNamespace(realpath=lambda p: p),
                                                      cpu_count=lambda: 4))

    def disk_usage(_):
        if disk_err:
            raise OSError("x")
        return SimpleNamespace(free=free_mb * 2**20)

    monkeypatch.setattr(compat, "shutil", SimpleNamespace(disk_usage=disk_usage,
                                                          which=lambda n: f"/usr/bin/{n}" if n in which else None))
    monkeypatch.setattr(compat, "sandbox_check", lambda: sandbox or compat._check("sandbox", "Sandbox", "ok", "ok"))
    monkeypatch.setattr(compat, "package_manager", lambda: pm)
    monkeypatch.setattr(compat, "gdb_problem", lambda g: gdb_prob)
    monkeypatch.setattr(compat, "gdb_version", lambda g: gdb_ver)


RUN_CHECKS = {
    "pi5_ok": {},
    "mac": dict(system="Darwin", pretty=""),
    "armv7_musl": dict(arch="armv7l", libc="", musl=["/lib/ld-musl-armhf.so.1"]),
    "riscv": dict(arch="riscv64"),
    "old_python_home": dict(py=V(3, 9, 2)),
    "python_in_home": dict(exe="/home/uji/.pyenv/bin/python3"),
    "small_ram_low_disk": dict(mem="MemTotal:   800000 kB\n", free_mb=300),
    "mid_disk": dict(free_mb=1500),
    "no_meminfo_disk_error": dict(mem=OSError("tidak ada"), disk_err=True),
    "other_pm_no_systemd_no_git": dict(pm="dnf", systemd=False, which=("gdb",)),
    "no_pm_no_gdb": dict(pm=None, which=("systemctl", "git"), gdb_prob="gdb belum terpasang"),
    "old_gdb": dict(gdb_prob="gdb 15.1 terlalu lama"),
    "sandbox_fail": dict(sandbox=compat._check("sandbox", "Sandbox", "fail", "bwrap ditolak", "perbaiki", "Run")),
}


@pytest.mark.parametrize("name", sorted(RUN_CHECKS))
def test_run_checks(monkeypatch, name):
    env(monkeypatch, **RUN_CHECKS[name])
    checks = compat.run_checks(Path("/srv/cs"))
    check(f"run_checks/{name}", {"checks": checks, "summary": compat.summary(checks)})


# ======================================================================= test_detect.detect
def _mk(root: Path, files: dict[str, str]) -> None:
    for rel, text in files.items():
        p = root / rel
        p.parent.mkdir(parents=True, exist_ok=True)
        p.write_text(text)


DETECT = {
    "empty": dict(files={}),
    "py_system_pytest": dict(files={"test_a.py": "x"}, pytest=True),
    "py_system_no_pytest": dict(files={"a_test.py": "x"}, pytest=False),
    "py_conftest_only": dict(files={"conftest.py": "", "app.py": ""}, pytest=True),
    "py_venv_pytest": dict(files={"tests/test_x.py": ""}, venv=True, venv_pytest=True),
    "py_venv_no_pytest": dict(files={"pytest.ini": "", "a.py": ""}, venv=True, venv_pytest=False),
    "py_no_tests": dict(files={"a.py": ""}),
    "py_skipped_dirs": dict(files={".venv/test_x.py": "", "node_modules/test_y.py": "", "a.py": ""}),
    "py_no_python": dict(files={"test_a.py": ""}, tools=()),
    "go": dict(files={"go.mod": "module x"}),
    "go_missing_tool": dict(files={"go.mod": "module x"}, tools=("cargo",)),
    "cargo_zig_prove": dict(files={"Cargo.toml": "", "build.zig": "", "t/a.t": "ok"}),
    "prove_no_t_files": dict(files={"t/readme": ""}),
    "npm_script": dict(files={"package.json": json.dumps({"scripts": {"test": "jest --ci"}})}),
    "npm_default_script": dict(files={"package.json": json.dumps({"scripts": {"test": "echo \"Error: no test specified\""}})}),
    "npm_no_scripts": dict(files={"package.json": json.dumps({"name": "x"})}),
    "npm_bad_json": dict(files={"package.json": "{bukan json"}),
    "make_test": dict(files={"Makefile": "all:\n\tcc a.c\ntest:\n\t./t\n"}),
    "make_no_test": dict(files={"Makefile": "all:\n\tcc a.c\n"}),
    "everything": dict(files={"test_a.py": "", "go.mod": "", "Cargo.toml": "", "build.zig": "", "t/x.t": "",
                              "package.json": json.dumps({"scripts": {"test": "mocha"}}), "Makefile": "test:\n\tx\n"},
                       pytest=True),
}

ALL_TOOLS = ("python3", "go", "cargo", "zig", "prove", "npm", "make")


@pytest.mark.parametrize("name", sorted(DETECT))
def test_detect(tmp_path, monkeypatch, name):
    sc = DETECT[name]
    root = tmp_path / "p"
    root.mkdir()
    _mk(root, sc["files"])
    tools = sc.get("tools", ALL_TOOLS)
    monkeypatch.setattr(td, "find_executable",
                        lambda *names: next((f"/bin/{n}" for n in names if n in tools), None))
    monkeypatch.setattr(td, "_python_has_pytest", lambda py: sc.get("pytest", False))
    venv = root / ".venv/bin/python" if sc.get("venv") else None
    monkeypatch.setattr(deps_install, "project_python", lambda r: venv)
    monkeypatch.setattr(deps_install, "venv_has_module", lambda v, m: sc.get("venv_pytest", False))
    out = td.detect(root, Path("/cache"))
    norm = lambda s: s.replace(str(root), "<root>")  # noqa: E731
    check(f"detect/{name}", [{"id": t.id, "framework": t.framework, "argv": [norm(a) for a in t.argv],
                              "env": t.env, "note": t.note} for t in out])


# ======================================================================= AgentService._finish
class _DB:
    def __init__(self, props):
        self.props = props

    def all(self, sql, args):
        return self.props


@pytest.mark.parametrize("incomplete", [None, "Batas 3 langkah tercapai"])
def test_finish_report(client, incomplete):
    svc = client.app.state.services
    props = [{"id": 1, "path": "b.py", "action": "write", "status": "approved", "risk": "LOW", "additions": 1,
              "deletions": 0},
             {"id": 2, "path": "a.py", "action": "write", "status": "approved", "risk": "MEDIUM", "additions": 2,
              "deletions": 1},
             {"id": 3, "path": "c.py", "action": "write", "status": "pending", "risk": "HIGH", "additions": 3,
              "deletions": 3},
             {"id": 4, "path": "b.py", "action": "write", "status": "rejected", "risk": "LOW", "additions": 0,
              "deletions": 0}]
    runs = [{"kind": "test", "status": "COMPLETED", "exit_code": 0}, {"kind": "test", "status": "COMPLETED", "exit_code": 1},
            {"kind": "test", "status": "FAILED", "exit_code": None}, {"kind": "run", "status": "COMPLETED", "exit_code": 0},
            {"kind": "test", "status": "COMPLETED", "exit_code": 0}]
    a = AgentService(svc.settings, _DB(props), lambda: svc)
    upd, evs = [], []
    a._update = lambda tid, **f: upd.append({k: v for k, v in f.items() if k != "finished_at"})
    a._event = lambda tid, kind, data: evs.append([kind, data])
    task = {"_runs": runs, "_plan": [{"id": "1", "description": "x", "status": "done"},
                                     {"id": "2", "description": "y", "status": "pending"}]}
    a._finish("t", task, 4, {"summary": "beres", "limitations": "-", "extra": "abaikan"}, incomplete=incomplete)
    a._finish("t", {}, 0, {}, incomplete=incomplete)
    check(f"finish/{incomplete or 'ok'}", {"update": upd, "events": evs})


# ======================================================================= AIService.save_agent_models
def test_save_agent_models(client):
    svc = client.app.state.services
    a = svc.ai
    before = a.settings().get("agent_models")
    a.save_settings({"agent_models": {}})  # keadaan awal tetap, apa pun urutan tes
    cid = "chr-conn"  # koneksi khusus tes: hasil tidak bergantung pada koneksi lain di database
    a.db.execute("DELETE FROM ai_connections WHERE id=?", (cid,))
    a.db.execute("INSERT INTO ai_connections(id, name, kind, location, base_url, api_key, created_at) "
                 "VALUES(?,?,?,?,?,?,?)", (cid, "Uji Karakter", "openai", "local", "http://chr.test", "", 0))
    prompt = a.prompts.create("planner", "Uji karakter", "Rencanakan.")["id"]
    patches = {
        "roles": {"planner": {"connection_id": cid, "model": "  qwen  "}, "executor": None, "reviewer": {}},
        "no_model": {"executor": {"connection_id": cid, "model": "  "}},
        "bad_conn": {"executor": {"connection_id": "tidak-ada", "model": "m"}},
        "numbers_low": {"allow_online": 0, "escalate_after_failures": -5, "max_loaded_models": 0, "max_steps": 1},
        "numbers_high": {"allow_online": "ya", "escalate_after_failures": 99, "max_loaded_models": 9,
                         "max_steps": 10_000},
        "nones_ignored": {"allow_online": None, "escalate_after_failures": None, "max_loaded_models": None,
                          "max_steps": None, "approval_mode": None, "prompts": None, "lain": 1},
        "approval_ok": {"approval_mode": "penuh"},
        "approval_bad": {"approval_mode": "liar"},
        "prompt_set": {"prompts": {"planner": prompt}},
        "prompt_reset_builtin": {"prompts": {"planner": None, "reviewer": None}},
        "prompt_bad_role": {"prompts": {"juru_masak": prompt}},
        "prompt_wrong_role": {"prompts": {"reviewer": prompt}},
        "prompt_unknown": {"prompts": {"planner": "prompt_planner_tidak_ada"}},
    }
    out = {}
    try:
        for name, patch in patches.items():
            try:
                r = a.save_agent_models(patch)
                keep = ("planner", "executor", "reviewer", "allow_online", "escalate_after_failures",
                        "max_loaded_models", "max_steps", "approval_mode")
                out[name] = {"ok": {k: r.get(k) for k in keep},
                             "prompts": {k: (v == prompt) for k, v in (a.agent_models().get("prompts") or {}).items()}}
            except AppError as e:
                out[name] = {"error": err(e) | {"message": e.message.replace(prompt, "<id>")}}
    finally:
        a.save_settings({"agent_models": before or {}})
        a.prompts.delete(prompt)
        a.db.execute("DELETE FROM ai_connections WHERE id=?", (cid,))
    for v in out.values():  # id koneksi bawaan bisa beda per mesin
        for role in ("planner", "executor", "reviewer"):
            if isinstance(v.get("ok", {}).get(role), dict):
                v["ok"][role] = {**v["ok"][role]}
    check("save_agent_models", out)


# ======================================================================= ModelBench.public
def _bench_row(**k):
    row = {"id": "r1", "connection_id": "c", "model": "m", "connection_name": "n", "location": "local",
           "status": "RUNNING", "current": "Kasus 1", "error": "", "created_at": 1.0, "started_at": 2.0,
           "finished_at": None, "results": None, "variants": None, "mode": None, "cases": None, "summary": None,
           "profile": None, "log": None}
    row.update(k)
    return row


BENCH_ROWS = {
    "fresh": {},
    "selected_cases": dict(cases=json.dumps(["langkah_pertama", "jujur"]), mode="cepat"),
    "completed_old_history": dict(status="COMPLETED", results=json.dumps([{"id": "a"}, {"id": "b"}]),
                                  summary=json.dumps({"score": 50}), log=json.dumps([{"text": "x"}])),
    "completed_empty_results": dict(status="COMPLETED", results="[]"),
    "calibration": dict(mode="kalibrasi", variants=json.dumps([
        {"key": "A", "label": "a", "params": {"t": 1}, "summary": {"score": 1}, "describe": "d", "results": [{"id": 1}]},
        {"key": "B", "label": "b", "params": {}, "results": None}])),
    "profile_decision": dict(profile=json.dumps({"saved": True, "status": "ok", "saran": ["x"], "pilihan": {"a": 1},
                                                 "draft": {"rahasia": 1}})),
    "with_live": dict(id="live1"),
}


@pytest.mark.parametrize("name", sorted(BENCH_ROWS))
@pytest.mark.parametrize("detail", [False, True])
def test_bench_public(client, monkeypatch, name, detail):
    b = client.app.state.services.bench
    row = _bench_row(**BENCH_ROWS[name])
    if name == "with_live":
        monkeypatch.setitem(b._live, "live1", {"phase": "prompt", "started": 0.0, "_prompt": "p", "_parts": ["ab"]})
        monkeypatch.setattr(b, "_live_public", lambda live: {"phase": live["phase"], "answer": "".join(live["_parts"])})
    out = b.public(row, detail=detail)
    out.pop("context_rev", None)  # ditambahkan 1.28.0 (sebelum karakterisasi), diuji terpisah
    check(f"bench_public/{name}/{detail}", out)
