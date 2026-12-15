"""Exception aplikasi + handler FastAPI dengan format error seragam."""
from __future__ import annotations

from fastapi import FastAPI, Request
from fastapi.exceptions import RequestValidationError
from fastapi.responses import JSONResponse


class AppError(Exception):
    status_code = 400
    code = "bad_request"

    def __init__(self, message: str, *, code: str | None = None, status_code: int | None = None, details=None):
        super().__init__(message)
        self.message = message
        if code:
            self.code = code
        if status_code:
            self.status_code = status_code
        self.details = details


class NotFound(AppError):
    status_code = 404
    code = "not_found"


class Forbidden(AppError):
    status_code = 403
    code = "forbidden"


class Unauthorized(AppError):
    status_code = 401
    code = "unauthorized"


class Conflict(AppError):
    status_code = 409
    code = "conflict"


class TooManyRequests(AppError):
    status_code = 429
    code = "too_many_requests"


class ServiceUnavailable(AppError):
    status_code = 503
    code = "service_unavailable"


class PathSecurityError(Forbidden):
    code = "path_forbidden"


def _body(code: str, message: str, details=None) -> dict:
    return {"error": {"code": code, "message": message, "details": details}}


# Jawaban "error" yang sebenarnya keadaan normal (dipolling APK): tidak dicatat di server.log pada level INFO.
EXPECTED_CODES = {"not_a_repo"}


def install_handlers(app: FastAPI) -> None:
    @app.exception_handler(AppError)
    async def _app_error(request: Request, exc: AppError):
        if exc.code in EXPECTED_CODES:
            request.state.expected_error = True  # dibaca RequestLogMiddleware
        headers = {"WWW-Authenticate": "Bearer"} if exc.status_code == 401 else None
        return JSONResponse(_body(exc.code, exc.message, exc.details), status_code=exc.status_code, headers=headers)

    @app.exception_handler(RequestValidationError)
    async def _validation(_: Request, exc: RequestValidationError):
        errs = [{"loc": list(e.get("loc", [])), "msg": e.get("msg")} for e in exc.errors()]
        return JSONResponse(_body("validation_error", "Request tidak valid", errs), status_code=422)

    # Error tak tertangani diubah jadi JSON 500 DI DALAM tumpukan middleware. Handler Exception milik Starlette
    # (ServerErrorMiddleware) mengirim respons lalu me-raise ulang, sehingga uvicorn memutus koneksi keep-alive
    # dan permintaan berikutnya di koneksi yang sama gagal "Connection reset".
    app.add_middleware(CatchUnhandledMiddleware)


class CatchUnhandledMiddleware:
    def __init__(self, app):
        self.app = app

    async def __call__(self, scope, receive, send):
        if scope["type"] != "http":
            await self.app(scope, receive, send)
            return
        started = False

        async def _send(message):
            nonlocal started
            if message["type"] == "http.response.start":
                started = True
            await send(message)

        try:
            await self.app(scope, receive, _send)
        except Exception as exc:
            if started:  # respons sudah setengah terkirim: tidak bisa diganti
                raise
            import logging

            logging.getLogger("coding_server").exception("Unhandled error: %s", exc)
            resp = JSONResponse(_body("internal_error", "Terjadi kesalahan internal server"), status_code=500)
            await resp(scope, receive, send)
