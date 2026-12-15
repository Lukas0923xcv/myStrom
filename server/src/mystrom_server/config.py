from __future__ import annotations

import hashlib
import hmac
import ipaddress
import tomllib
from pathlib import Path
from zoneinfo import ZoneInfo

from pydantic import BaseModel, Field, field_validator


class ServerSection(BaseModel):
    host: str = "0.0.0.0"
    port: int = Field(8080, ge=1, le=65535)
    api_key_sha256: str = ""
    trusted_proxies: list[str] = ["127.0.0.1", "::1"]

    @field_validator("api_key_sha256")
    @classmethod
    def _check_hash(cls, v: str) -> str:
        v = v.strip().lower()
        if v and (len(v) != 64 or any(c not in "0123456789abcdef" for c in v)):
            raise ValueError("api_key_sha256 must be 64 hex characters")
        return v

    @field_validator("trusted_proxies")
    @classmethod
    def _check_proxies(cls, v: list[str]) -> list[str]:
        for entry in v:
            ipaddress.ip_network(entry, strict=False)
        return v


class DatabaseSection(BaseModel):
    path: str = "/var/lib/mystrom-server/mystrom.db"


class PollingSection(BaseModel):
    interval_seconds: float = Field(30, ge=1)
    timeout_seconds: float = Field(5, gt=0)
    offline_after_failures: int = Field(3, ge=1)


class DiscoverySection(BaseModel):
    enabled: bool = True
    port: int = Field(7979, ge=0, le=65535)


class AuthSection(BaseModel):
    max_failures: int = Field(10, ge=1)
    window_seconds: float = Field(600, gt=0)
    block_seconds: float = Field(900, gt=0)


class LocationSection(BaseModel):
    timezone: str = "Europe/Zurich"
    # For sunrise/sunset schedules; default is Zurich. A few km off changes
    # the times by seconds, so the city is precise enough.
    latitude: float = Field(47.3769, ge=-90, le=90)
    longitude: float = Field(8.5417, ge=-180, le=180)

    @field_validator("timezone")
    @classmethod
    def _check_tz(cls, v: str) -> str:
        ZoneInfo(v)
        return v


class ReportSection(BaseModel):
    weekly: bool = False
    weekday: int = Field(7, ge=1, le=7)
    time: str = Field("19:00", pattern=r"^([01]\d|2[0-3]):[0-5]\d$")
    price_rp_per_kwh: float = Field(0, ge=0)


class NtfySection(BaseModel):
    url: str = ""
    topic: str = ""
    token: str = ""

    @property
    def configured(self) -> bool:
        return bool(self.url and self.topic)


class Settings(BaseModel):
    server: ServerSection = ServerSection()
    database: DatabaseSection = DatabaseSection()
    polling: PollingSection = PollingSection()
    discovery: DiscoverySection = DiscoverySection()
    auth: AuthSection = AuthSection()
    location: LocationSection = LocationSection()
    ntfy: NtfySection = NtfySection()
    report: ReportSection = ReportSection()

    @property
    def tz(self) -> ZoneInfo:
        return ZoneInfo(self.location.timezone)

    @property
    def trusted_networks(self) -> list[ipaddress.IPv4Network | ipaddress.IPv6Network]:
        return [ipaddress.ip_network(p, strict=False) for p in self.server.trusted_proxies]

    def check_api_key(self, presented: str) -> bool:
        if not self.server.api_key_sha256:
            return False
        digest = hashlib.sha256(presented.encode("utf-8")).hexdigest()
        # Comparing fixed-length digests keeps the comparison time independent
        # of how much of the key an attacker guessed right.
        return hmac.compare_digest(digest, self.server.api_key_sha256)


def hash_api_key(key: str) -> str:
    return hashlib.sha256(key.encode("utf-8")).hexdigest()


def load_settings(path: str | Path) -> Settings:
    with open(path, "rb") as f:
        data = tomllib.load(f)
    return Settings.model_validate(data)
