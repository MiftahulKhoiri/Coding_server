"""AI Coding Agent: task persisten (rencana, log, checkpoint, persetujuan, laporan)."""
import asyncio
import json

from fastapi import APIRouter, Depends, Query, WebSocket, WebSocketDisconnect

from backend.core.exceptions import AppError
from backend.dependencies import Services, current_user, project_dir, require, services, ws_user
from backend.schemas.models import AgentTaskCreate, OkResponse

router = APIRouter(prefix="/agent", tags=["agent"])
ws_router = APIRouter(tags=["websocket"])
TERMINAL = {"COMPLETED", "FAILED", "CANCELLED"}


@router.get("/tools", summary="Daftar tool agen + apakah diizinkan untuk pengguna ini")
def tools(user: dict = Depends(current_user), svc: Services = Depends(services)):
    return {"tools": svc.agent.tools_for(user)}


# Endpoint yang memulai/melanjutkan task harus async: task dijalankan di event loop server.
@router.post("/tasks", status_code=201, summary="Buat task agen (langsung masuk antrean)")
async def create(body: AgentTaskCreate, user: dict = Depends(require("execute")), svc: Services = Depends(services)):
    project_dir(svc, body.project_id, user)
    return svc.agent.create(user, body.project_id, body.description, body.title, body.auto_apply, body.max_steps,
                            body.mode)


@router.get("/tasks")
def list_tasks(project_id: str | None = None, status: str | None = None, limit: int = Query(100, le=500),
               user: dict = Depends(require("read")), svc: Services = Depends(services)):
    return {"tasks": svc.agent.list(user, project_id, status, limit)}


@router.get("/tasks/{task_id}")
def get_task(task_id: str, user: dict = Depends(require("read")), svc: Services = Depends(services)):
    return svc.agent.get(user, task_id)


@router.get("/tasks/{task_id}/events", summary="Log task (polling: kirim after = id event terakhir)")
def events(task_id: str, after: int = 0, limit: int = Query(200, le=1000), user: dict = Depends(require("read")),
           svc: Services = Depends(services)):
    return {"events": svc.agent.events(user, task_id, after, limit)}


@router.get("/tasks/{task_id}/context", summary="Konteks ASLI (utuh) yang dikirim ke model pada panggilan terakhir: "
                                               "meta + pesan berlabel, penanda pesan yang dipangkas/dibuang")
def task_context(task_id: str, user: dict = Depends(require("read")), svc: Services = Depends(services)):
    return svc.agent.context(user, task_id)


@router.get("/tasks/{task_id}/proposals", summary="Proposal perubahan file milik task ini")
def task_proposals(task_id: str, user: dict = Depends(require("read")), svc: Services = Depends(services)):
    t = svc.agent.get(user, task_id)
    return {"proposals": svc.ai.proposals(t["project_id"], None, None, task_id)}


@router.post("/tasks/{task_id}/cancel")
async def cancel(task_id: str, user: dict = Depends(require("execute")), svc: Services = Depends(services)):
    return await svc.agent.cancel(user, task_id)


@router.post("/tasks/{task_id}/pause")
async def pause(task_id: str, user: dict = Depends(require("execute")), svc: Services = Depends(services)):
    return svc.agent.pause(user, task_id)


@router.post("/tasks/{task_id}/resume", summary="Lanjutkan (PAUSED / WAITING_APPROVAL) atau ulangi (FAILED / CANCELLED)")
async def resume(task_id: str, user: dict = Depends(require("execute")), svc: Services = Depends(services)):
    return svc.agent.resume(user, task_id)


@router.delete("/tasks/{task_id}", response_model=OkResponse)
def delete(task_id: str, user: dict = Depends(require("execute")), svc: Services = Depends(services)):
    svc.agent.delete(user, task_id)
    return {"ok": True}


@ws_router.websocket("/ws/agent/{task_id}")
async def ws_agent(ws: WebSocket, task_id: str, token: str | None = None, after: int = 0):
    """Pantau task agen tanpa polling. Server mengirim {type: task|events|proposals|end}; perubahan didorong begitu
    terjadi (event/status baru), dengan pemeriksaan cadangan tiap 2 detik. Ditutup server saat task selesai."""
    await ws.accept()
    svc: Services = ws.app.state.services
    try:
        user = ws_user(ws, token)
        if "read" not in user["perms"]:
            raise AppError("Butuh izin read", code="permission_denied", status_code=403)
        svc.agent.get(user, task_id)  # cek kepemilikan task
    except AppError as e:
        await ws.send_json({"type": "error", "code": e.code, "message": e.message})
        await ws.close(code=4401 if e.status_code == 401 else 4403)
        return
    wake = svc.agent.watch(task_id)
    last_id, last_task, last_props = after, None, None

    async def push() -> bool:
        nonlocal last_id, last_task, last_props
        t = svc.agent.get(user, task_id)
        key = json.dumps({k: v for k, v in t.items() if k not in ("duration",)}, sort_keys=True, default=str)
        if key != last_task:
            last_task = key
            await ws.send_json({"type": "task", "task": t})
        while True:
            evs = svc.agent.events(user, task_id, last_id, 200)
            if not evs:
                break
            last_id = evs[-1]["id"]
            await ws.send_json({"type": "events", "events": evs})
        props = svc.ai.proposals(t["project_id"], None, None, task_id)
        pkey = json.dumps([(p.get("id"), p.get("status")) for p in props])
        if pkey != last_props:
            last_props = pkey
            await ws.send_json({"type": "proposals", "proposals": props})
        return t["status"] in TERMINAL

    async def reader():  # klien cukup menutup koneksi; pesan "ping" diabaikan
        while True:
            await ws.receive_text()

    rd = asyncio.create_task(reader())
    try:
        while not rd.done():
            wake.clear()
            if await push():
                await ws.send_json({"type": "end", "task": svc.agent.get(user, task_id)})
                break
            waiter = asyncio.create_task(wake.wait())
            await asyncio.wait({waiter, rd}, timeout=2.0, return_when=asyncio.FIRST_COMPLETED)
            waiter.cancel()
    except (WebSocketDisconnect, RuntimeError, AppError):
        pass
    finally:
        rd.cancel()
        svc.agent.unwatch(task_id, wake)
        try:
            await ws.close()
        except RuntimeError:
            pass
