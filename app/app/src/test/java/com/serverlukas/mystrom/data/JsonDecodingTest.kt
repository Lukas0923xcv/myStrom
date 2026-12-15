package com.serverlukas.mystrom.data

import com.serverlukas.mystrom.api.models.DeviceOut
import com.serverlukas.mystrom.api.models.DevicePatch
import com.serverlukas.mystrom.api.models.EventPage
import com.serverlukas.mystrom.api.models.HistoryOut
import com.serverlukas.mystrom.api.models.RuleOut
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Payloads copied from the running server, to catch mismatches with the generated models. */
class JsonDecodingTest {
    private val json = MyStromJson.json

    @Test
    fun decodesDeviceWithNullsAndOffsets() {
        val raw = """{"id":1,"mac":"64002D7D1F72","host":"127.0.0.1","port":18081,"name":"Testplug","type_code":106,
            "type_name":"Switch CH v2","firmware":"4.0.10","icon":null,"category":null,"has_token":false,
            "has_energy_counter":true,"auto_off_minutes":null,"sort_order":0,"state":{"online":true,"relay":true,
            "power_w":100.0,"temperature_c":24.5,"energy_total_kwh":0.000139,
            "last_seen_at":"2026-12-15T21:26:36+01:00","relay_on_since":"2026-12-15T21:26:36.123456+01:00"}}"""
        val d = json.decodeFromString(DeviceOut.serializer(), raw)
        assertEquals(100.0, d.state.powerW!!, 0.0)
        assertEquals(1797366396L, d.state.lastSeenAt!!.toEpochSecond()) // 2026-12-15T20:26:36Z
        assertNull(d.icon)
    }

    @Test
    fun decodesEventPageWithFreeFormData() {
        val raw = """{"items":[{"id":7,"ts":"2026-12-15T06:30:01+01:00","device_id":1,"type":"device_switched",
            "source":"schedule","message":"Boiler eingeschaltet","data":{"relay":true,"nested":{"a":[1,2]}}},
            {"id":6,"ts":"2026-12-15T06:00:00+01:00","device_id":null,"type":"device_removed","source":"app",
            "message":"Gerät entfernt: X","data":{}}],"next_before_id":6}"""
        val page = json.decodeFromString(EventPage.serializer(), raw)
        assertEquals("true", page.items[0].data["relay"]!!.jsonPrimitive.content)
        assertNull(page.items[1].deviceId)
        assertEquals(6, page.nextBeforeId)
    }

    @Test
    fun decodesHistoryAndRule() {
        val history = """{"device_id":1,"range":"day","resolution":"5m","start":"2026-03-29T00:00:00+01:00",
            "end":"2026-03-30T00:00:00+02:00","points":[{"ts":"2026-03-29T03:00:00+02:00","power_avg_w":100.0,
            "power_min_w":100.0,"power_max_w":100.0,"energy_wh":8.33,"temperature_avg_c":null,"on_seconds":300}],
            "totals":{"energy_kwh":2.29,"power_avg_w":100.0,"power_max_w":100.0,"on_seconds":82800}}"""
        val h = json.decodeFromString(HistoryOut.serializer(), history)
        assertEquals(HistoryOut.Range.DAY, h.range)
        assertEquals(HistoryOut.Resolution._5M, h.resolution)
        val rule = """{"device_id":1,"type":"finished","name":"","enabled":true,"notify":true,"switch_off":false,
            "priority":4,"cooldown_minutes":30,"power_above_w":20.0,"power_below_w":5.0,"duration_minutes":3.0,
            "temperature_above_c":null,"id":3,"status":"running","last_triggered_at":null}"""
        val r = json.decodeFromString(RuleOut.serializer(), rule)
        assertEquals(RuleOut.Type.FINISHED, r.type)
        assertEquals("running", r.status)
    }

    @Test
    fun patchOmitsNullFields() {
        val body = json.encodeToString(DevicePatch.serializer(), DevicePatch(name = "Boiler"))
        assertEquals("""{"name":"Boiler"}""", body)
        val clear = json.encodeToString(DevicePatch.serializer(), DevicePatch(token = "", autoOffMinutes = 0))
        assertTrue(clear.contains("\"token\":\"\""))
        assertFalse(clear.contains("name"))
    }

    @Test
    fun normalizesServerUrl() {
        assertEquals("https://mystrom.example.org/", SettingsRepository.normalizeUrl(" mystrom.example.org "))
        assertEquals("http://192.168.1.5:8080/", SettingsRepository.normalizeUrl("http://192.168.1.5:8080"))
        assertNull(SettingsRepository.normalizeUrl(""))
        assertNull(SettingsRepository.normalizeUrl("https://"))
    }
}
