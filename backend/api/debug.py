"""Debugger lewat WebSocket: breakpoint, step, stack, variabel, evaluasi (Python, C, C++, Rust)."""
import asyncio
import json

import psutil
from fastapi import APIRouter, Depends, WebSocket, WebSocketDisconnect

from backend.core.exceptions import AppError
from backend.dependencies import Services, current_user, project_dir, services, ws_user
from backend.services.file_service import FileService

router = APIRouter(prefix="/debug", tags=["debug"])
ws_router = APIRouter(tags=["websocket"])
IDLE_SECONDS = 15 * 60


@router.get("/status", summary="Bahasa yang bisa di-debug di server ini")
def status(_: dict = Depends(current_user), svc: Services = Depends(services)):
    return svc.debug.status()


@ws_router.websocket("/ws/debug")
async def ws_debug(ws: WebSocket, project_id: str, path: str, token: str | None = None):
    """Satu sesi debug. Pesan pertama klien wajib {"cmd": "start", ...}; lihat backend/services/debug_service.py."""
    await ws.accept()
    svc: Services = ws.app.state.services
    lock = asyncio.Lock()

    async def emit(msg: dict) -> None:
        async with lock:
            try:
                await ws.send_text(json.dumps(msg, ensure_ascii=False, default=str))
            except (RuntimeError, WebSocketDisconnect):
                pass

    session = None
    try:
        user = ws_user(ws, token)
        if "execute" not in user["perms"] or "read" not in user["perms"]:
            raise AppError("Butuh izin read & execute untuk debug", code="permission_denied", status_code=403)
        root = project_dir(svc, project_id, user)
        file = FileService(svc.settings, svc.db).resolve(root, path, must_exist=True, allow_root=False)
        if not file.is_file():
            raise AppError("Target debug harus berupa file", code="not_a_file")
        if psutil.virtual_memory().available < svc.settings.min_free_memory_mb * 1024 * 1024:
            raise AppError("RAM server hampir habis; debugger tidak dijalankan", code="low_memory", status_code=503)
        session = svc.debug.session(user, project_id, root, file, emit)
        await emit({"type": "ready", "language": session.lang})
        first = json.loads(await asyncio.wait_for(ws.receive_text(), 60))
        if first.get("cmd") != "start":
            raise AppError("Pesan pertama harus {cmd: start}", code="bad_debug_cmd")
        svc.db.audit("debug", user=user, target=f"{project_id}:{path}")
        await session.start(first.get("breakpoints") or {}, first.get("args") or [], first.get("env") or {},
                            first.get("cwd") or None)
        while True:
            text = await asyncio.wait_for(ws.receive_text(), IDLE_SECONDS)
            try:
                msg = json.loads(text)
            except ValueError:
                continue
            if not isinstance(msg, dict):
                continue
            try:
                await session.handle(msg)
            except AppError as e:
                await emit({"type": "error", "code": e.code, "message": e.message})
            if msg.get("cmd") == "stop":
                break
    except AppError as e:
        await emit({"type": "error", "code": e.code, "message": e.message})
    except (WebSocketDisconnect, asyncio.TimeoutError, RuntimeError):
        pass
    finally:
        if session is not None:
            await session.close()
        await emit({"type": "end"})
        try:
            await ws.close()
        except RuntimeError:
            pass
