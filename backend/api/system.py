import time

from fastapi import APIRouter, Depends
from pydantic import BaseModel, ConfigDict, Field

from backend.config import VERSION
from backend.dependencies import Services, current_user, require, services

router = APIRouter(prefix="/system", tags=["system"])


@router.get("/health", summary="Status backend (tanpa autentikasi)")
def health(svc: Services = Depends(services)):
    try:
        svc.db.one("SELECT 1 AS ok")
        db_ok = True
    except Exception:
        db_ok = False
    return {"status": "ok" if db_ok else "degraded", "version": VERSION, "time": time.time(), "database": db_ok,
            "sandbox": svc.settings.sandbox_enabled, "name": "CODING_SERVER"}


@router.get("/info")
def info(_: dict = Depends(current_user), svc: Services = Depends(services)):
    return svc.monitor.info()


@router.get("/resources")
def resources(_: dict = Depends(current_user), svc: Services = Depends(services)):
    r = svc.monitor.resources()
    r["jobs"] = svc.execution.queue.stats()
    return r


@router.get("/engines", summary="Status setiap engine bahasa (diperiksa nyata)")
def engines(refresh: bool = False, _: dict = Depends(current_user), svc: Services = Depends(services)):
    return {"engines": svc.registry.statuses(refresh=refresh)}


_compat_cache: tuple[float, dict] | None = None


@router.get("/compat", summary="Kompatibilitas mesin: fitur yang jalan / terbatas / diblokir + cara memperbaiki")
def compat(refresh: bool = False, _: dict = Depends(current_user), svc: Services = Depends(services)):
    """Laporan sama dengan `python3 -m backend.core.compat` (dipakai install.sh). Disimpan 5 menit."""
    global _compat_cache
    from backend.core.compat import report

    now = time.time()
    if refresh or _compat_cache is None or now - _compat_cache[0] > 300:
        _compat_cache = (now, report(svc.settings.base_dir))
    return {**_compat_cache[1], "checked_at": _compat_cache[0]}


class RuntimeInstall(BaseModel):
    engine_ids: list[str] = Field(min_length=1, max_length=20)
    method: str | None = Field(default=None, pattern="^(user|apt)$")


@router.get("/runtimes", summary="Bahasa pemrograman: terpasang atau belum + cara pasang + job berjalan")
def runtimes(_: dict = Depends(current_user), svc: Services = Depends(services)):
    return svc.runtimes.list()


@router.post("/runtimes/install", summary="Pasang bahasa yang dipilih (latar belakang, satu job sekaligus)")
def runtimes_install(body: RuntimeInstall, user: dict = Depends(require("system")), svc: Services = Depends(services)):
    svc.db.audit("runtime.install", user=user, target=",".join(body.engine_ids))
    return svc.runtimes.start("install", body.engine_ids, body.method)


@router.post("/runtimes/{engine_id}/remove", summary="Hapus runtime yang dipasang CODING_SERVER (cara user)")
def runtimes_remove(engine_id: str, user: dict = Depends(require("system")), svc: Services = Depends(services)):
    svc.db.audit("runtime.remove", user=user, target=engine_id)
    return svc.runtimes.start("remove", [engine_id])


@router.post("/runtimes/{engine_id}/tools", summary="Pasang/ulang alat editor (LSP & formatter) untuk satu bahasa")
def runtimes_tools(engine_id: str, user: dict = Depends(require("system")), svc: Services = Depends(services)):
    svc.db.audit("runtime.tools", user=user, target=engine_id)
    return svc.runtimes.start("tools", [engine_id])


@router.get("/runtimes/job", summary="Status & log job pemasangan terakhir")
def runtimes_job(_: dict = Depends(current_user), svc: Services = Depends(services)):
    return {"job": svc.runtimes.job_public()}


@router.get("/processes")
def processes(_: dict = Depends(require("system")), svc: Services = Depends(services)):
    return {"processes": svc.monitor.processes(), "jobs": svc.execution.active(),
            "terminals": len(svc.terminal.sessions)}


@router.get("/audit")
def audit(limit: int = 100, _: dict = Depends(require("system")), svc: Services = Depends(services)):
    return {"entries": svc.db.all("SELECT * FROM audit_log ORDER BY id DESC LIMIT ?", (min(limit, 1000),))}


# ---------- pengaturan sandbox & eksekusi (khusus admin utama) ----------
class SandboxSettingsIn(BaseModel):
    model_config = ConfigDict(extra="forbid")  # mis. "sandbox" (mematikan sandbox) ditolak, bukan diabaikan
    run_timeout: int | None = None
    build_timeout: int | None = None
    install_timeout: int | None = None
    memory_limit_mb: int | None = None
    sandbox_network: bool | None = None
    install_network: bool | None = None
    terminal_network: bool | None = None


@router.get("/sandbox", summary="Pengaturan sandbox & eksekusi (khusus admin utama)")
def sandbox_get(_: dict = Depends(require("system")), svc: Services = Depends(services)):
    from backend.core import runtime_settings

    return runtime_settings.state(svc.settings)


@router.put("/sandbox", summary="Ubah pengaturan sandbox & eksekusi; berlaku langsung tanpa restart")
def sandbox_put(body: SandboxSettingsIn, user: dict = Depends(require("system")), svc: Services = Depends(services)):
    from backend.core import runtime_settings
    from backend.core.exceptions import AppError

    changes = body.model_dump(exclude_none=True)
    try:
        applied = runtime_settings.update(svc.settings, changes)
    except ValueError as e:
        raise AppError(str(e), code="bad_setting", status_code=422)
    if applied:
        svc.db.audit("sandbox.settings", user=user, target="runtime_settings", detail=applied)
    return runtime_settings.state(svc.settings)


@router.post("/sandbox/reset", summary="Kembalikan pengaturan sandbox & eksekusi ke nilai file konfigurasi")
def sandbox_reset(user: dict = Depends(require("system")), svc: Services = Depends(services)):
    from backend.core import runtime_settings

    runtime_settings.reset(svc.settings)
    svc.db.audit("sandbox.settings_reset", user=user, target="runtime_settings")
    return runtime_settings.state(svc.settings)
