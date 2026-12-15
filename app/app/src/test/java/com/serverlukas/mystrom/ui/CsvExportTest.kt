package com.serverlukas.mystrom.ui

import com.serverlukas.mystrom.api.models.HistoryOut
import com.serverlukas.mystrom.data.MyStromJson
import com.serverlukas.mystrom.ui.device.historyCsv
import org.junit.Assert.assertEquals
import org.junit.Test

class CsvExportTest {
    @Test
    fun localTimesDotDecimalsEmptyForMissing() {
        val data = MyStromJson.json.decodeFromString(
            HistoryOut.serializer(),
            """{"device_id":1,"range":"day","resolution":"5m","start":"2026-03-29T00:00:00+01:00",
            "end":"2026-03-30T00:00:00+02:00","points":[
            {"ts":"2026-03-29T01:55:00Z","power_avg_w":12.5,"power_min_w":0.0,"power_max_w":2000.0,
             "energy_wh":1.25,"temperature_avg_c":null,"on_seconds":300}],
            "totals":{"energy_kwh":0.00125,"power_avg_w":12.5,"power_max_w":2000.0,"on_seconds":300}}""",
        )
        val lines = historyCsv("H", data).removePrefix("\uFEFF").split("\r\n")
        assertEquals("H", lines[0])
        // 01:55 UTC is 03:55 in Zurich after the switch to summer time.
        assertEquals("2026-03-29 03:55;+02:00;12.5;0;2000;1.25;;300", lines[1])
    }
}
