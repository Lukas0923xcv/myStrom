package com.serverlukas.mystrom.data

import com.serverlukas.mystrom.api.models.DevicePatch
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.time.LocalDate

class ApiClientTest {
    private lateinit var server: MockWebServer
    private lateinit var repo: MyStromRepository
    private lateinit var provider: ApiProvider
    private lateinit var config: ServerConfig

    private val device = """{"id":1,"mac":"AA","host":"h","port":80,"name":"P","type_code":106,"type_name":null,
        "firmware":null,"icon":null,"category":null,"has_token":false,"has_energy_counter":true,"auto_off_minutes":null,
        "sort_order":0,"state":{"online":true,"relay":false,"power_w":0.0,"temperature_c":null,"energy_total_kwh":0.0,
        "last_seen_at":null,"relay_on_since":null}}"""

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        config = ServerConfig(server.url("/").toString(), "secret-key")
        provider = testProvider()
        repo = MyStromRepository(provider)
    }

    @After
    fun tearDown() = server.close()

    private fun json(code: Int, body: String) =
        MockResponse.Builder().code(code).addHeader("Content-Type", "application/json").body(body).build()

    @Test
    fun sendsBearerKeyAndEnumQueryValues() = runTest {
        server.enqueue(json(200, """{"device_id":1,"range":"week","resolution":"1d","start":"2026-12-14T00:00:00+01:00",
            "end":"2026-12-21T00:00:00+01:00","points":[],"totals":{"energy_kwh":0.0,"power_avg_w":null,"power_max_w":null,"on_seconds":0}}"""))
        val apis = provider.forConfig(config)
        apiCall { apis.devices.getDeviceHistory(1, HistoryRange.WEEK.api, LocalDate.of(2026, 12, 15), HistoryResolution.DAY.api) }
        val req = server.takeRequest()
        assertEquals("Bearer secret-key", req.headers["Authorization"])
        assertEquals("/api/v1/devices/1/history?range=week&date=2026-12-15&resolution=1d", req.target)
    }

    @Test
    fun patchSendsOnlyChangedFields() = runTest {
        server.enqueue(json(200, device))
        apiCall { provider.forConfig(config).devices.updateDevice(1, DevicePatch(name = "Neu")) }
        assertEquals("""{"name":"Neu"}""", server.takeRequest().body!!.utf8())
    }

    @Test
    fun mapsErrors() = runTest {
        val apis = provider.forConfig(config)
        suspend fun expect(code: Int, body: String, check: (AppError) -> Boolean) {
            server.enqueue(json(code, body))
            try {
                apiCall { apis.devices.switchDeviceOn(1) }
                fail("expected an error")
            } catch (e: ApiException) {
                assertTrue("got ${e.error}", check(e.error))
            }
        }
        expect(401, """{"error":{"code":"unauthorized","message":"x","details":null}}""") { it == AppError.Unauthorized }
        expect(504, """{"error":{"code":"device_unreachable","message":"x","details":{"reason":"timeout"}}}""") { it == AppError.DeviceUnreachable }
        expect(502, """{"error":{"code":"device_auth_failed","message":"x","details":null}}""") { it == AppError.DeviceAuthFailed }
        expect(502, "<html>Cloudflare</html>") { it == AppError.ServerUnreachable }
        server.enqueue(MockResponse.Builder().code(429).addHeader("Retry-After", "840").body("""{"error":{"code":"too_many_failed_attempts","message":"x","details":null}}""").build())
        try {
            apiCall { apis.devices.switchDeviceOn(1) }
            fail()
        } catch (e: ApiException) {
            assertEquals(AppError.RateLimited(840), e.error)
        }
    }

    @Test
    fun unreachableServer() = runTest {
        val dead = ServerConfig("http://127.0.0.1:1/", "k")
        try {
            repo.testConnection(dead)
            fail()
        } catch (e: ApiException) {
            assertEquals(AppError.ServerUnreachable, e.error)
        }
    }
}
