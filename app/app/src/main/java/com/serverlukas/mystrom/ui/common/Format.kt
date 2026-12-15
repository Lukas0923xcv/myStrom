package com.serverlukas.mystrom.ui.common

import android.content.res.Resources
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalResources
import com.serverlukas.mystrom.R
import java.text.NumberFormat
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Swiss formats: 15.12.2026, 24-hour time, Swiss number grouping. */
object Fmt {
    val locale: Locale = Locale.forLanguageTag("de-CH")
    val zone: ZoneId = ZoneId.of("Europe/Zurich")
    val date: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM.yyyy", locale)
    val shortDate: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM.", locale)
    val time: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", locale)
    val monthYear: DateTimeFormatter = DateTimeFormatter.ofPattern("LLLL yyyy", locale)
    val monthShort: DateTimeFormatter = DateTimeFormatter.ofPattern("LLL", locale)
    val weekdayShort: DateTimeFormatter = DateTimeFormatter.ofPattern("EE", locale)

    fun number(value: Double, decimals: Int): String =
        NumberFormat.getNumberInstance(locale).apply {
            minimumFractionDigits = decimals
            maximumFractionDigits = decimals
        }.format(value)

    fun watts(res: Resources, w: Double?): String {
        if (w == null) return "–"
        // Whole numbers without decimals: "0 W", "5 W" (thresholds), but "2.4 W" for small loads.
        val decimals = if (w < 10 && w % 1.0 != 0.0) 1 else 0
        return res.getString(R.string.fmt_watts, number(w, decimals))
    }

    fun kwh(res: Resources, kwh: Double): String {
        val decimals = when {
            kwh < 10 -> 2
            kwh < 100 -> 1
            else -> 0
        }
        return res.getString(R.string.fmt_kwh, number(kwh, decimals))
    }

    fun wh(res: Resources, wh: Double): String =
        if (wh >= 1000) kwh(res, wh / 1000) else res.getString(R.string.fmt_wh, number(wh, 0))

    /** Francs with Rappen, e.g. "CHF 1.25". */
    fun chf(res: Resources, francs: Double): String = res.getString(R.string.fmt_chf, number(francs, 2))

    fun celsius(res: Resources, c: Double?): String =
        if (c == null) "–" else res.getString(R.string.fmt_celsius, number(c, 1))

    /** "Heute, 14:05", "Gestern, 22:10" or "12.12.2026, 08:00". */
    fun dateTime(res: Resources, t: OffsetDateTime): String {
        val local = t.atZoneSameInstant(zone)
        val today = LocalDate.now(zone)
        val day = when (local.toLocalDate()) {
            today -> res.getString(R.string.today)
            today.minusDays(1) -> res.getString(R.string.yesterday)
            today.plusDays(1) -> res.getString(R.string.tomorrow)
            else -> local.format(date)
        }
        return res.getString(R.string.fmt_date_time, day, local.format(time))
    }

    fun time(t: OffsetDateTime): String = t.atZoneSameInstant(zone).format(time)
}

@Composable
fun watts(w: Double?): String = Fmt.watts(LocalResources.current, w)

@Composable
fun kwh(v: Double): String = Fmt.kwh(LocalResources.current, v)

/** Cost of [kwh] at [priceRp] Rappen per kWh, or null when no price is set. */
@Composable
fun cost(kwh: Double, priceRp: Double?): String? =
    priceRp?.let { Fmt.chf(LocalResources.current, kwh * it / 100.0) }

@Composable
fun celsius(c: Double?): String = Fmt.celsius(LocalResources.current, c)

@Composable
fun dateTime(t: OffsetDateTime): String = Fmt.dateTime(LocalResources.current, t)
