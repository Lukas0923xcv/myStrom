from __future__ import annotations

from typing import Any


class AppError(Exception):
    """An error with a stable machine-readable code; the API turns it into JSON."""

    def __init__(
        self,
        status: int,
        code: str,
        message: str,
        details: dict[str, Any] | None = None,
        headers: dict[str, str] | None = None,
    ) -> None:
        super().__init__(message)
        self.status = status
        self.code = code
        self.message = message
        self.details = details
        self.headers = headers


def not_found(what: str, ident: int | str) -> AppError:
    return AppError(404, "not_found", f"{what} {ident} not found")
