"""A fake myStrom WiFi Switch for tests and local development.

Mimics /report, /relay, /toggle, /api/v1/info and /info.json, the optional
Token header and the CORS rule of newer firmware. Supports simulated reboots
(new boot_id, counter back to zero) and outages.

Run standalone:  python -m tests.fakeplug --port 8081 [--type 106] [--token x]
"""

from __future__ import annotations

import argparse
import asyncio
import json
import secrets
import time
from dataclasses import dataclass, field
from urllib.parse import parse_qs, urlsplit


@dataclass
class SeenRequest:
    method: str
    path: str
    query: dict[str, list[str]]
    headers: dict[str, str]


@dataclass
class FakePlug:
    type_code: int | str = 106
    firmware: str = "4.0.10"
    mac: str = field(default_factory=lambda: "64002D" + secrets.token_hex(3).upper())
    token: str | None = None
    legacy_info: bool = False
    energy_counter: bool = True
    temperature: bool = True
    enforce_cors: bool = True
    relay: bool = False
    power_on_w: float = 100.0
    temperature_c: float = 24.5
    energy_ws: float = 0.0
    boot_id: str = field(default_factory=lambda: secrets.token_hex(4).upper())
    offline: bool = False
    host: str = "127.0.0.1"
    port: int = 0
    requests: list[SeenRequest] = field(default_factory=list)

    def __post_init__(self) -> None:
        self._server: asyncio.base_events.Server | None = None
        self._boot_time = time.monotonic()

    # -- control from tests --------------------------------------------

    @property
    def power(self) -> float:
        return self.power_on_w if self.relay else 0.0

    def consume(self, seconds: float) -> None:
        """Advance the plug's own energy counter as if `seconds` had passed."""
        self.energy_ws += self.power * seconds

    def reboot(self) -> None:
        self.boot_id = secrets.token_hex(4).upper()
        self.energy_ws = 0.0
        self._boot_time = time.monotonic()

    def press_button(self) -> None:
        """The physical button on the plug, bypassing the API."""
        self.relay = not self.relay

    async def start(self) -> FakePlug:
        self._server = await asyncio.start_server(self._handle, self.host, self.port)
        self.port = self._server.sockets[0].getsockname()[1]
        return self

    async def stop(self) -> None:
        if self._server is not None:
            self._server.close()
            await self._server.wait_closed()
            self._server = None

    async def __aenter__(self) -> FakePlug:
        return await self.start()

    async def __aexit__(self, *exc: object) -> None:
        await self.stop()

    # -- HTTP ------------------------------------------------------------

    async def _handle(self, reader: asyncio.StreamReader, writer: asyncio.StreamWriter) -> None:
        try:
            if self.offline:
                return  # close without answering: looks like a dead plug
            request_line = await reader.readline()
            if not request_line:
                return
            method, target, _ = request_line.decode("latin-1").split(" ", 2)
            headers: dict[str, str] = {}
            while True:
                line = await reader.readline()
                if line in (b"\r\n", b"\n", b""):
                    break
                k, _, v = line.decode("latin-1").partition(":")
                headers[k.strip().lower()] = v.strip()
            url = urlsplit(target)
            query = parse_qs(url.query)
            self.requests.append(SeenRequest(method, url.path, query, headers))
            status, body = self._route(method, url.path, query, headers)
            payload = b"" if body is None else json.dumps(body).encode()
            reason = {200: "OK", 400: "Bad Request", 401: "Unauthorized", 403: "Forbidden", 404: "Not Found"}[status]
            writer.write(
                f"HTTP/1.1 {status} {reason}\r\nContent-Type: application/json\r\n"
                f"Content-Length: {len(payload)}\r\nConnection: close\r\n\r\n".encode() + payload
            )
            await writer.drain()
        except (ConnectionError, ValueError):
            pass
        finally:
            writer.close()

    def _route(self, method: str, path: str, query: dict, headers: dict[str, str]) -> tuple[int, object]:
        if self.token and headers.get("token") != self.token:
            return 401, {"error": "unauthorized"}
        if self.enforce_cors and "accept-encoding" in headers:
            origin = headers.get("referer") or headers.get("origin") or ""
            if not origin.startswith(f"http://{self.host}"):
                return 403, {"error": "cors"}
        if method != "GET":
            return 404, None
        if path == "/report":
            return 200, self._report()
        if path == "/relay":
            state = query.get("state", [""])[0]
            if state not in ("0", "1"):
                return 400, None
            self.relay = state == "1"
            return 200, None
        if path == "/toggle":
            self.relay = not self.relay
            return 200, {"relay": self.relay}
        if path == "/api/v1/info" and not self.legacy_info:
            return 200, self._info()
        if path == "/info.json":
            return 200, self._info()
        return 404, None

    def _report(self) -> dict:
        data: dict[str, object] = {"power": round(self.power, 2), "relay": self.relay}
        if self.energy_counter:
            data["Ws"] = round(self.power, 2)
        if self.temperature:
            data["temperature"] = self.temperature_c
        if self.energy_counter:
            data["boot_id"] = self.boot_id
            data["energy_since_boot"] = round(self.energy_ws, 2)
            data["time_since_boot"] = int(time.monotonic() - self._boot_time)
        return data

    def _info(self) -> dict:
        return {
            "version": self.firmware,
            "mac": self.mac,
            "type": self.type_code,
            "ssid": "homelab",
            "ip": self.host,
            "mask": "255.255.255.0",
            "gw": "192.168.1.1",
            "dns": "192.168.1.1",
            "static": False,
            "connected": True,
            "signal": 80,
        }


def announcement_packet(mac: str, type_code: int, flags: int = 0) -> bytes:
    return bytes.fromhex(mac) + bytes([type_code, flags])


async def _main() -> None:
    p = argparse.ArgumentParser()
    p.add_argument("--host", default="127.0.0.1")
    p.add_argument("--port", type=int, default=8081)
    p.add_argument("--type", type=int, default=106)
    p.add_argument("--token")
    p.add_argument("--power", type=float, default=100.0)
    a = p.parse_args()
    plug = FakePlug(type_code=a.type, token=a.token, host=a.host, port=a.port, power_on_w=a.power)
    await plug.start()
    print(f"fake plug {plug.mac} on http://{plug.host}:{plug.port}")
    while True:
        await asyncio.sleep(1)
        plug.consume(1)


if __name__ == "__main__":
    asyncio.run(_main())
