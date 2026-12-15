package com.serverlukas.mystrom.ui.common

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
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

    fun watts(ctx: Context, w: Double?): String {
        if (w == null) return "–"
        val decimals = if (w < 10) 1 else 0
        return ctx.getString(R.string.fmt_watts, number(w, decimals))
    }

    fun kwh(ctx: Context, kwh: Double): String {
        val decimals = when {
            kwh < 10 -> 2
            kwh < 100 -> 1
            else -> 0
        }
        return ctx.getString(R.string.fmt_kwh, number(kwh, decimals))
    }

    fun wh(ctx: Context, wh: Double): String =
        if (wh >= 1000) kwh(ctx, wh / 1000) else ctx.getString(R.string.fmt_wh, number(wh, 0))

    fun celsius(ctx: Context, c: Double?): String =
        if (c == null) "–" else ctx.getString(R.string.fmt_celsius, number(c, 1))

    /** "Heute, 14:05", "Gestern, 22:10" or "12.12.2026, 08:00". */
    fun dateTime(ctx: Context, t: OffsetDateTime): String {
        val local = t.atZoneSameInstant(zone)
        val today = LocalDate.now(zone)
        val day = when (local.toLocalDate()) {
            today -> ctx.getString(R.string.today)
            today.minusDays(1) -> ctx.getString(R.string.yesterday)
            today.plusDays(1) -> ctx.getString(R.string.tomorrow)
            else -> local.format(date)
        }
        return ctx.getString(R.string.fmt_date_time, day, local.format(time))
    }

    fun time(t: OffsetDateTime): String = t.atZoneSameInstant(zone).format(time)
}

@Composable
fun watts(w: Double?): String = Fmt.watts(LocalContext.current, w)

@Composable
fun kwh(v: Double): String = Fmt.kwh(LocalContext.current, v)

@Composable
fun celsius(c: Double?): String = Fmt.celsius(LocalContext.current, c)

@Composable
fun dateTime(t: OffsetDateTime): String = Fmt.dateTime(LocalContext.current, t)
