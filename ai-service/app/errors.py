from datetime import datetime, timezone

from fastapi import FastAPI, HTTPException, Request
from fastapi.exceptions import RequestValidationError
from fastapi.responses import JSONResponse


class ApiException(Exception):
    def __init__(self, status: int, code: str, message: str):
        super().__init__(message)
        self.status, self.code, self.message = status, code, message


def _body(status: int, code: str, message: str, request: Request, field_errors=None) -> dict:
    # Same error shape as the Java services, so the frontend has one parser
    return {
        "timestamp": datetime.now(timezone.utc).isoformat(),
        "status": status,
        "code": code,
        "message": message,
        "path": request.url.path,
        "fieldErrors": field_errors or {},
    }


def install_error_handlers(app: FastAPI) -> None:
    @app.exception_handler(ApiException)
    async def api_exception(request: Request, exc: ApiException):
        return JSONResponse(_body(exc.status, exc.code, exc.message, request), status_code=exc.status)

    @app.exception_handler(HTTPException)
    async def http_exception(request: Request, exc: HTTPException):
        code = {401: "UNAUTHORIZED", 403: "FORBIDDEN", 404: "NOT_FOUND"}.get(exc.status_code, "ERROR")
        return JSONResponse(_body(exc.status_code, code, str(exc.detail), request),
                            status_code=exc.status_code, headers=exc.headers)

    @app.exception_handler(RequestValidationError)
    async def validation(request: Request, exc: RequestValidationError):
        fields = {".".join(str(p) for p in e["loc"][1:]) or "body": e["msg"] for e in exc.errors()}
        return JSONResponse(_body(400, "VALIDATION_FAILED", "Request validation failed", request, fields),
                            status_code=400)
