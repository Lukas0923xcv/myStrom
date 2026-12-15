package com.serverlukas.mystrom.data

import com.serverlukas.mystrom.api.models.DeviceCreate
import com.serverlukas.mystrom.api.models.DevicePatch
import com.serverlukas.mystrom.api.models.RuleIn
import com.serverlukas.mystrom.api.models.RulePatch
import com.serverlukas.mystrom.api.models.ScheduleIn
import com.serverlukas.mystrom.api.models.TimerIn
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.time.LocalDate

/**
 * Runs the real Retrofit stack against a running server with a fake plug.
 * Skipped unless MYSTROM_IT_URL, MYSTROM_IT_KEY and MYSTROM_IT_PLUG (host:port) are set.
 */
class ServerContractTest {
    private val url = System.getenv("MYSTROM_IT_URL")
    private val key = System.getenv("MYSTROM_IT_KEY")
    private val plug = System.getenv("MYSTROM_IT_PLUG")

    @Test
    fun endToEnd() = runTest {
        assumeTrue(url != null && key != null && plug != null)
        val provider = testProvider()
        val config = ServerConfig(url!!, key!!)
        val repo = MyStromRepository(provider)
        val apis = provider.forConfig(config)
        // Route every repository call through this config.
        suspend fun <T> api(block: suspend Apis.() -> retrofit2.Response<T>): T = apiCall { apis.block() }

        val system = repo.testConnection(config)
        assertEquals("Europe/Zurich", system.timezone)

        val (host, port) = plug!!.split(":")
        val device = api { devices.addDevice(DeviceCreate(host = host, port = port.toInt(), name = "Vertrag", icon = "coffee")) }
        try {
            assertEquals("coffee", device.icon)
            val on = api { devices.switchDeviceOn(device.id) }
            assertEquals(true, on.state.relay)

            val renamed = api { devices.updateDevice(device.id, DevicePatch(name = "Vertrag 2")) }
            assertEquals("coffee", renamed.icon) // untouched by a rename

            val history = api { devices.getDeviceHistory(device.id, HistoryRange.DAY.api, LocalDate.now(), HistoryResolution.FIVE_MIN.api) }
            assertTrue(history.points.isNotEmpty())
            api { devices.getDeviceTotals(device.id) }

            val timer = api { timers.createTimer(TimerIn(targetId = device.id, minutes = 30)) }
            api { timers.cancelTimer(timer.id) }

            val schedule = api {
                schedules.createSchedule(
                    ScheduleIn(ScheduleIn.TargetType.DEVICE, device.id, ScheduleIn.Action.OFF, "22:30", listOf(1, 2, 3, 4, 5)),
                )
            }
            assertNotNull(schedule.nextRunAt)

            val rule = api {
                rules.createRule(
                    RuleIn(device.id, RuleIn.Type.FINISHED, powerAboveW = 20.0, powerBelowW = 5.0, durationMinutes = 3.0),
                )
            }
            val patched = api { rules.updateRule(rule.id, RulePatch(enabled = false)) }
            assertEquals(false, patched.enabled)
            assertEquals(20.0, patched.powerAboveW!!, 0.0) // untouched by the patch

            val page = api { events.listEvents(limit = 5, deviceId = device.id) }
            assertTrue(page.items.isNotEmpty())
        } finally {
            api { devices.deleteDevice(device.id) }
        }
    }
}
