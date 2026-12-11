"""Pratinjau HTML/CSS/JS statis untuk WebView/browser, dilayani dari ORIGIN TERPISAH.

URL berbentuk /preview/{token}/{project_id}/{path}. Token pratinjau berumur pendek, hanya berlaku untuk satu
proyek, sehingga file pendukung (css/js/gambar) ikut termuat tanpa header.

Halaman pengguna berisi JavaScript bebas. Agar tidak satu origin dengan API (penyimpanan browser, cookie,
service worker, permintaan same-origin), pratinjau dilayani server kecil terpisah di port `CS_PREVIEW_PORT`
(bawaan port API + 1). URL pratinjau di origin API dialihkan (307) ke port itu. Bila port pratinjau dimatikan
(`CS_PREVIEW_PORT=0`) atau gagal dibuka, pratinjau dilayani di origin API seperti dulu.

Origin pratinjau juga menjadi reverse proxy untuk SERVER WEB program pengguna (Flask, FastAPI, http.server, …)
yang berjalan di sandbox tanpa jaringan: ``/__cs_web/{token}`` memasang cookie lalu semua path lain di origin ini
diteruskan lewat Unix socket jembatan (``backend/core/port_bridge.py``) ke port program di dalam sandbox.
Path absolut aplikasi (``/static/...``, redirect ke ``/login``) tetap benar karena aplikasi dilayani di root.
"""
from __future__ import annotations

import asyncio
import contextlib
import mimetypes
import socket

from fastapi import APIRouter, Depends, FastAPI, Request
from fastapi.responses import FileResponse, HTMLResponse, RedirectResponse, StreamingResponse
from starlette.background import BackgroundTask

from backend.core import port_bridge
from backend.core.exceptions import AppError, Forbidden, NotFound, Unauthorized, install_handlers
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
                               ttl_seconds=3600, extra={"pid": project_id, **svc.auth.side_token_claims(user)})
    rel = svc.files.normalize(path)
    url = f"/preview/{tok}/{project_id}/{rel}"
    # port: klien membangun URL di host yang sama dengan port ini (origin terpisah); null = pakai origin API.
    return {"url": url, "path": url, "port": svc.settings.preview_port_active or None, "expires_at": exp}


def _serve(svc: Services, token: str, project_id: str, path: str) -> FileResponse:
    payload = decode_token(svc.settings.secret_key, token, kind="preview")
    if payload.get("pid") != project_id:
        raise Forbidden("Token pratinjau bukan untuk proyek ini")
    svc.auth.check_side_token(payload)  # akun nonaktif / sandi diganti / logout → tautan ikut mati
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

    @app.get("/__cs_web/{token}", include_in_schema=False)
    def web_enter(token: str):
        svc.auth.check_side_token(decode_token(svc.settings.secret_key, token, kind="webapp"))  # validasi dulu
        resp = RedirectResponse("/", status_code=303)
        resp.set_cookie(WEB_COOKIE, token, max_age=3600, path="/", httponly=True, samesite="lax")
        return resp

    @app.api_route("/{path:path}", methods=["GET", "HEAD", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"],
                   include_in_schema=False)
    async def web_proxy(path: str, request: Request):
        return await _proxy(svc, request)

    return app


# ---------- reverse proxy server web program pengguna ----------
WEB_COOKIE = "__cs_web"
_HOP = {"connection", "keep-alive", "proxy-authenticate", "proxy-authorization", "te", "trailer", "trailers",
        "transfer-encoding", "upgrade"}


def _web_error(status: int, msg: str) -> HTMLResponse:
    body = (f"<!doctype html><meta charset=utf-8><meta name=viewport content='width=device-width'>"
            f"<title>Coding Server</title><body style='font-family:sans-serif;padding:1.5em'>"
            f"<h3>Pratinjau web tidak tersedia</h3><p>{msg}</p>"
            f"<p style='color:#777'>Jalankan programnya lagi lalu ketuk <b>Buka web</b> di Build Output.</p></body>")
    return HTMLResponse(body, status_code=status, headers={"Cache-Control": "no-store"})


def _strip_cookie(value: str) -> str:
    parts = [p for p in (x.strip() for x in value.split(";")) if p and not p.startswith(WEB_COOKIE + "=")]
    return "; ".join(parts)


def _rewrite_location(value: str, port: int) -> str:
    for host in ("127.0.0.1", "localhost", "0.0.0.0", "[::1]"):
        for scheme in ("http", "https"):
            prefix = f"{scheme}://{host}:{port}"
            if value.startswith(prefix):
                return value[len(prefix):] or "/"
    return value


async def _proxy(svc: Services, request: Request):
    import httpx

    token = request.cookies.get(WEB_COOKIE)
    if not token:
        return _web_error(404, "Halaman ini hanya bisa dibuka lewat tombol <b>Buka web</b> di aplikasi.")
    try:
        payload = decode_token(svc.settings.secret_key, token, kind="webapp")
        svc.auth.check_side_token(payload)
    except (Unauthorized, AppError):
        return _web_error(401, "Tautan pratinjau sudah kedaluwarsa atau sesi sudah berakhir.")
    job = svc.execution.jobs.get(str(payload.get("job", "")))
    port = int(payload.get("port") or 0)
    if job is None or str(job.user_id) != str(payload.get("sub")) or job.status != "RUNNING" or job.bridge_dir is None:
        return _web_error(410, "Program sudah berhenti.")
    sock = port_bridge.socket_path(job.bridge_dir, port)
    if not sock.exists():
        return _web_error(502, f"Program tidak (lagi) mendengarkan port {port}.")

    headers = []
    for k, v in request.headers.items():
        lk = k.lower()
        if lk in _HOP or lk == "content-length":
            continue
        if lk == "cookie":
            v = _strip_cookie(v)
            if not v:
                continue
        headers.append((k, v))
    headers.append(("X-Forwarded-Proto", request.url.scheme))
    if request.client:
        headers.append(("X-Forwarded-For", request.client.host))

    client = httpx.AsyncClient(transport=httpx.AsyncHTTPTransport(uds=str(sock)),
                               timeout=httpx.Timeout(connect=5.0, read=300.0, write=60.0, pool=5.0))
    url = f"http://127.0.0.1:{port}{request.url.path}"
    if request.url.query:
        url += "?" + request.url.query
    # Body dibaca utuh agar Content-Length jelas (server dev seperti Werkzeug tidak selalu menerima chunked),
    # dengan batas ukuran agar unggahan besar tidak menghabiskan RAM server.
    body = b""
    if request.method not in ("GET", "HEAD"):
        limit = svc.settings.web_proxy_max_body_mb * 1024 * 1024
        declared = request.headers.get("content-length", "")
        if declared.isdigit() and int(declared) > limit:
            return _web_error(413, f"Data yang dikirim terlalu besar (maks. {svc.settings.web_proxy_max_body_mb} MB).")
        buf = bytearray()
        async for chunk in request.stream():
            buf += chunk
            if len(buf) > limit:
                return _web_error(413, f"Data yang dikirim terlalu besar (maks. {svc.settings.web_proxy_max_body_mb} MB).")
        body = bytes(buf)
    try:
        req = client.build_request(request.method, url, headers=headers, content=body or None)
        upstream = await client.send(req, stream=True)
    except httpx.HTTPError as e:
        await client.aclose()
        return _web_error(502, f"Tidak bisa terhubung ke program (port {port}): {type(e).__name__}")

    async def _close() -> None:
        await upstream.aclose()
        await client.aclose()

    resp = StreamingResponse(upstream.aiter_raw(), status_code=upstream.status_code, background=BackgroundTask(_close))
    for k, v in upstream.headers.multi_items():
        lk = k.lower()
        if lk in _HOP:
            continue
        if lk == "location":
            v = _rewrite_location(v, port)
        resp.raw_headers.append((lk.encode("latin-1"), v.encode("latin-1", errors="replace")))
    return resp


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
