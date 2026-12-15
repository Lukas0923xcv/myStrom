package com.serverlukas.mystrom.ui.device

import androidx.compose.runtime.Composable
import com.serverlukas.mystrom.api.models.HistoryOut
import com.serverlukas.mystrom.data.HistoryRange
import com.serverlukas.mystrom.ui.common.ColumnChart
import com.serverlukas.mystrom.ui.common.Fmt
import com.serverlukas.mystrom.ui.common.LineChart
import java.time.LocalDate
import java.time.format.TextStyle

/** Day: power line over 24 h. Week/month/year: kWh per day or month, with empty buckets filled in. */
@Composable
fun HistoryChart(data: HistoryOut) {
    val range = HistoryRange.valueOf(data.range.name)
    val startLocal = data.start.atZoneSameInstant(Fmt.zone)
    if (range == HistoryRange.DAY) {
        val start = data.start.toEpochSecond()
        val xs = data.points.map { (it.ts.toEpochSecond() - start) / 3600.0 }
        val ys = data.points.map { it.powerAvgW ?: 0.0 }
        LineChart(
            xs = xs,
            ys = ys,
            xLabel = { h -> Fmt.time(data.start.plusSeconds((h * 3600).toLong())) },
            yLabel = { v -> Fmt.number(v, 0) },
            xStep = 1.0,
            labelEvery = 6,
        )
        return
    }
    val startDate = startLocal.toLocalDate()
    val buckets: List<LocalDate>
    val labels: List<String>
    val byKey: Map<LocalDate, Double>
    if (range == HistoryRange.YEAR) {
        buckets = (0 until 12).map { startDate.plusMonths(it.toLong()) }
        labels = buckets.map { it.month.getDisplayName(TextStyle.SHORT, Fmt.locale) }
        byKey = data.points.associate {
            it.ts.atZoneSameInstant(Fmt.zone).toLocalDate().withDayOfMonth(1) to it.energyWh / 1000
        }
    } else {
        val endDate = data.end.atZoneSameInstant(Fmt.zone).toLocalDate()
        buckets = generateSequence(startDate) { it.plusDays(1) }.takeWhile { it.isBefore(endDate) }.toList()
        labels = if (range == HistoryRange.WEEK) {
            buckets.map { it.dayOfWeek.getDisplayName(TextStyle.SHORT, Fmt.locale) }
        } else {
            buckets.map { it.dayOfMonth.toString() }
        }
        byKey = data.points.associate { it.ts.atZoneSameInstant(Fmt.zone).toLocalDate() to it.energyWh / 1000 }
    }
    ColumnChart(
        values = buckets.map { byKey[it] ?: 0.0 },
        labels = labels,
        yLabel = { v -> Fmt.number(v, if (v < 10) 1 else 0) },
        labelEvery = if (range == HistoryRange.MONTH) 5 else 1,
    )
}
