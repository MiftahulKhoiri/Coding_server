"""Pratinjau HTML/CSS/JS statis untuk WebView/browser, dilayani dari ORIGIN TERPISAH.

URL berbentuk /preview/{token}/{project_id}/{path}. Token pratinjau berumur pendek, hanya berlaku untuk satu
proyek, sehingga file pendukung (css/js/gambar) ikut termuat tanpa header.

Halaman pengguna berisi JavaScript bebas. Agar tidak satu origin dengan API (penyimpanan browser, cookie,
service worker, permintaan same-origin), pratinjau dilayani server kecil terpisah di port `CS_PREVIEW_PORT`
(bawaan port API + 1). URL pratinjau di origin API dialihkan (307) ke port itu. Bila port pratinjau dimatikan
(`CS_PREVIEW_PORT=0`) atau gagal dibuka, pratinjau dilayani di origin API seperti dulu.
"""
from __future__ import annotations

import asyncio
import contextlib
import mimetypes
import socket

from fastapi import APIRouter, Depends, FastAPI, Request
from fastapi.responses import FileResponse, RedirectResponse

from backend.core.exceptions import Forbidden, NotFound, install_handlers
from backend.core.logging import get_logger
from backend.core.security import create_token, decode_token
from backend.dependencies import Services, project_dir, require, services

router = APIRouter(tags=["preview"])
log = get_logger("preview")
CSP = ("default-src 'self' 'unsafe-inline' data: blob:; connect-src *; img-src * data: blob:; "
       "form-action 'self'; base-uri 'self'")


@router.post("/api/v1/preview/token", summary="Buat URL pratinjau (berlaku 1 jam)")
def preview_token(project_id: str, path: str = "index.html", user: dict = Depends(require("read")),
                  svc: Services = Depends(services)):
    project_dir(svc, project_id, user)
    tok, _, exp = create_token(svc.settings.secret_key, user_id=user["id"], username=user["username"], kind="preview",
                               ttl_seconds=3600, extra={"pid": project_id})
    rel = svc.files.normalize(path)
    url = f"/preview/{tok}/{project_id}/{rel}"
    # port: klien membangun URL di host yang sama dengan port ini (origin terpisah); null = pakai origin API.
    return {"url": url, "path": url, "port": svc.settings.preview_port_active or None, "expires_at": exp}


def _serve(svc: Services, token: str, project_id: str, path: str) -> FileResponse:
    payload = decode_token(svc.settings.secret_key, token, kind="preview")
    if payload.get("pid") != project_id:
        raise Forbidden("Token pratinjau bukan untuk proyek ini")
    root = svc.projects.project_dir(project_id)
    p = svc.files.resolve(root, path or "index.html", must_exist=True)
    if p.is_dir():
        p = p / "index.html"
        if not p.is_file():
            raise NotFound("index.html tidak ada")
    mt = mimetypes.guess_type(p.name)[0] or "application/octet-stream"
    return FileResponse(p, media_type=mt, headers={
        "Content-Security-Policy": CSP, "Cache-Control": "no-store", "X-Content-Type-Options": "nosniff",
        "Referrer-Policy": "no-referrer", "Cross-Origin-Opener-Policy": "same-origin",
    })


@router.get("/preview/{token}/{project_id}/{path:path}", include_in_schema=False)
def preview(token: str, project_id: str, path: str, request: Request):
    svc: Services = request.app.state.services
    port = svc.settings.preview_port_active
    if port:  # origin API tidak melayani halaman pengguna: alihkan ke origin pratinjau
        host = request.url.hostname or "127.0.0.1"
        if ":" in host:
            host = f"[{host}]"
        target = f"{request.url.scheme}://{host}:{port}{request.url.path}"
        if request.url.query:
            target += "?" + request.url.query
        return RedirectResponse(target, status_code=307)
    return _serve(svc, token, project_id, path)


def create_preview_app(svc: Services) -> FastAPI:
    """Aplikasi ASGI kecil untuk origin pratinjau: hanya GET /preview/..., tanpa API, tanpa dokumentasi."""
    app = FastAPI(docs_url=None, redoc_url=None, openapi_url=None)
    app.state.services = svc
    install_handlers(app)

    @app.get("/preview/{token}/{project_id}/{path:path}", include_in_schema=False)
    def serve(token: str, project_id: str, path: str):
        return _serve(svc, token, project_id, path)

    return app


class _QuietServer:
    """Server uvicorn yang tidak memasang penangan sinyal (sinyal tetap milik server API utama)."""

    def __init__(self, app: FastAPI, host: str, port: int):
        import uvicorn

        class Server(uvicorn.Server):
            @contextlib.contextmanager
            def capture_signals(self):
                yield

            def install_signal_handlers(self) -> None:  # uvicorn lama
                return None

        self.server = Server(uvicorn.Config(app, host=host, port=port, log_level="warning", access_log=False,
                                            lifespan="off", ws="none"))
        self.task: asyncio.Task | None = None


def _port_free(host: str, port: int) -> bool:
    fam = socket.AF_INET6 if ":" in host else socket.AF_INET
    with socket.socket(fam, socket.SOCK_STREAM) as s:
        s.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        try:
            s.bind((host, port))
            return True
        except OSError:
            return False


async def start_preview_server(svc: Services) -> _QuietServer | None:
    st = svc.settings
    st.preview_port_active = 0
    if not st.preview_port:
        return None
    if not _port_free(st.host, st.preview_port):
        log.warning("Port pratinjau %s dipakai; pratinjau dilayani di origin API", st.preview_port)
        return None
    qs = _QuietServer(create_preview_app(svc), st.host, st.preview_port)
    qs.task = asyncio.create_task(qs.server.serve())
    for _ in range(100):  # tunggu siap (maks. 5 detik)
        if qs.server.started or qs.task.done():
            break
        await asyncio.sleep(0.05)
    if not qs.server.started:
        log.warning("Server pratinjau gagal dimulai; pratinjau dilayani di origin API")
        qs.server.should_exit = True
        return None
    st.preview_port_active = st.preview_port
    log.info("Pratinjau HTML di origin terpisah: port %s", st.preview_port)
    return qs


async def stop_preview_server(qs: _QuietServer | None, svc: Services) -> None:
    svc.settings.preview_port_active = 0
    if qs is None:
        return
    qs.server.should_exit = True
    if qs.task:
        with contextlib.suppress(Exception):
            await asyncio.wait_for(qs.task, 5)
