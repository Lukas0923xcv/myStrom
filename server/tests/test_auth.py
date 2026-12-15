from .conftest import API_KEY


async def test_healthz_needs_no_key(harness):
    async with harness.client_from("192.168.1.50") as c:
        r = await c.get("/healthz")
    assert r.status_code == 200
    assert r.json() == {"status": "ok"}


async def test_missing_and_wrong_key(harness):
    async with harness.client_from("192.168.1.50") as c:
        r = await c.get("/api/v1/devices")
        assert r.status_code == 401
        assert r.json()["error"]["code"] == "unauthorized"
        assert r.headers["www-authenticate"] == "Bearer"
        r = await c.get("/api/v1/devices", headers={"Authorization": "Bearer nope"})
        assert r.status_code == 401
        r = await c.get("/api/v1/devices", headers={"Authorization": f"Bearer {API_KEY}"})
        assert r.status_code == 200


async def test_rate_limit_blocks_ip_after_failures(harness):
    bad = {"Authorization": "Bearer wrong"}
    async with harness.client_from("192.168.1.66", bad) as c:
        for _ in range(5):
            assert (await c.get("/api/v1/devices")).status_code == 401
        r = await c.get("/api/v1/devices")
        assert r.status_code == 429
        assert r.json()["error"]["code"] == "too_many_failed_attempts"
        assert int(r.headers["retry-after"]) == 900
        harness.clock.advance(901)
        assert (await c.get("/api/v1/devices")).status_code == 401


async def test_cf_connecting_ip_trusted_only_from_proxy(harness):
    bad = {"Authorization": "Bearer wrong"}
    # From the trusted proxy (10.0.0.5 in the test config), the header decides
    # which IP gets blocked.
    async with harness.client_from("10.0.0.5", {**bad, "CF-Connecting-IP": "203.0.113.9"}) as c:
        for _ in range(5):
            await c.get("/api/v1/devices")
        assert (await c.get("/api/v1/devices")).status_code == 429
    async with harness.client_from(
        "10.0.0.5", {"Authorization": f"Bearer {API_KEY}", "CF-Connecting-IP": "203.0.113.10"}
    ) as c:
        assert (await c.get("/api/v1/devices")).status_code == 200

    # From anywhere else the header is ignored, so rotating it does not help.
    async with harness.client_from("192.168.1.77", bad) as c:
        for i in range(5):
            await c.get("/api/v1/devices", headers={"CF-Connecting-IP": f"198.51.100.{i}"})
        r = await c.get("/api/v1/devices", headers={"CF-Connecting-IP": "198.51.100.99"})
        assert r.status_code == 429


async def test_unknown_route_uses_error_format(harness):
    r = await harness.client.get("/api/v1/nope")
    assert r.status_code == 404
    assert r.json()["error"]["code"] == "not_found"


async def test_system_info(harness):
    r = await harness.client.get("/api/v1/system")
    assert r.status_code == 200
    body = r.json()
    assert body["timezone"] == "Europe/Zurich"
    assert body["device_count"] == 0
    assert body["server_time"].endswith("+01:00")  # December in Zurich


async def test_correct_key_works_even_from_blocked_ip(harness):
    # Otherwise anyone could lock the owner out, e.g. behind one tunnel address.
    async with harness.client_from("192.168.1.90", {"Authorization": "Bearer wrong"}) as c:
        for _ in range(5):
            await c.get("/api/v1/devices")
        assert (await c.get("/api/v1/devices")).status_code == 429
        r = await c.get("/api/v1/devices", headers={"Authorization": f"Bearer {API_KEY}"})
        assert r.status_code == 200
        # Wrong guesses stay blocked.
        assert (await c.get("/api/v1/devices")).status_code == 429


async def test_security_headers_and_body_limit(harness):
    r = await harness.client.get("/api/v1/devices")
    assert r.headers["cache-control"] == "no-store"
    assert r.headers["x-content-type-options"] == "nosniff"
    r = await harness.client.post("/api/v1/devices", content=b"x" * (65 * 1024), headers={"Content-Type": "application/json"})
    assert r.status_code == 413
    assert r.json()["error"]["code"] == "payload_too_large"
