from __future__ import annotations

from typing import Any

import httpx

from .base import DeviceAuthError, DevicePathNotFound, DeviceProtocolError, DeviceUnreachable


class MyStromHttp:
    """Thin HTTP wrapper for one plug's local API."""

    def __init__(
        self,
        http: httpx.AsyncClient,
        host: str,
        port: int = 80,
        token: str | None = None,
        timeout: float = 5.0,
    ) -> None:
        self.http = http
        self.host = host
        self.port = port
        self.token = token or None
        self.timeout = timeout
        authority = host if port == 80 else f"{host}:{port}"
        self.base = f"http://{authority}"

    def _headers(self) -> dict[str, str]:
        # Newer firmware rejects requests that carry Accept-Encoding (httpx
        # always sends it) unless Referer or Origin points at the plug itself.
        headers = {"Referer": f"{self.base}/"}
        if self.token:
            headers["Token"] = self.token
        return headers

    async def get(self, path: str, params: dict[str, str] | None = None) -> Any:
        """GET path and return parsed JSON, or None for an empty body."""
        try:
            resp = await self.http.get(
                self.base + path, params=params, headers=self._headers(), timeout=self.timeout
            )
        except httpx.TimeoutException as e:
            raise DeviceUnreachable(f"{self.host}: timeout") from e
        except httpx.TransportError as e:
            raise DeviceUnreachable(f"{self.host}: {e.__class__.__name__}") from e

        if resp.status_code in (401, 403):
            raise DeviceAuthError(f"{self.host}{path}: HTTP {resp.status_code}")
        if resp.status_code == 404:
            raise DevicePathNotFound(f"{self.host}{path}: not found")
        if resp.status_code >= 400:
            raise DeviceProtocolError(f"{self.host}{path}: HTTP {resp.status_code}")
        if not resp.content.strip():
            return None
        try:
            return resp.json()
        except ValueError as e:
            raise DeviceProtocolError(f"{self.host}{path}: response is not JSON") from e
