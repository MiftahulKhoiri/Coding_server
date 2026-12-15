"""Log request (method, path, status, durasi) dan header keamanan dasar."""
import logging
import time

from starlette.middleware.base import BaseHTTPMiddleware

from backend.core.logging import get_logger

log = get_logger("http")
SLOW_MS = 1000.0  # GET yang lebih lambat dari ini tetap dicatat INFO


class RequestLogMiddleware(BaseHTTPMiddleware):
    async def dispatch(self, request, call_next):
        start = time.monotonic()
        response = await call_next(request)
        ms = (time.monotonic() - start) * 1000
        if not request.url.path.startswith("/preview/"):
            response.headers.setdefault("X-Content-Type-Options", "nosniff")
            response.headers.setdefault("X-Frame-Options", "DENY")
        ip = request.client.host if request.client else "-"
        path = request.url.path
        if path.startswith("/preview/"):
            path = "/preview/***/" + "/".join(path.split("/")[3:])
        # GET berhasil yang cepat (polling status APK: /ai/status, /bench, /agent/tasks, …) mencapai ±98% isi
        # server.log dan menenggelamkan log penting → DEBUG. Perubahan data, error, dan permintaan lambat tetap INFO.
        # Error yang memang normal (git/status pada proyek tanpa Git) juga DEBUG: lihat EXPECTED_CODES.
        fine = response.status_code < 400 or getattr(request.state, "expected_error", False)
        quiet = request.method in ("GET", "HEAD") and fine and ms < SLOW_MS
        log.log(logging.DEBUG if quiet else logging.INFO, "%s %s %s %d %.1fms", ip, request.method, path,
                response.status_code, ms)
        return response
