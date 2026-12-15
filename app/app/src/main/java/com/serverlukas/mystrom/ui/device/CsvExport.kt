package com.serverlukas.mystrom.ui.device

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.serverlukas.mystrom.R
import com.serverlukas.mystrom.api.models.HistoryOut
import com.serverlukas.mystrom.ui.common.Fmt
import java.io.File
import java.time.format.DateTimeFormatter

private val CSV_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

/**
 * Semicolon-separated with a dot as decimal separator: Excel and LibreOffice
 * with Swiss settings open that directly. Times are local (Europe/Zurich).
 */
fun historyCsv(header: String, data: HistoryOut): String = buildString {
    append('\uFEFF') // BOM so Excel recognises UTF-8 (°C)
    append(header).append("\r\n")
    fun n(v: Double?) = v?.let { "%.3f".format(java.util.Locale.ROOT, it).trimEnd('0').trimEnd('.') } ?: ""
    for (p in data.points) {
        val local = p.ts.atZoneSameInstant(Fmt.zone)
        append(local.format(CSV_TIME)).append(';')
        // The offset tells the two 02:00-03:00 hours of the autumn DST change apart.
        append(local.offset.id.replace("Z", "+00:00")).append(';')
        append(n(p.powerAvgW)).append(';')
        append(n(p.powerMinW)).append(';')
        append(n(p.powerMaxW)).append(';')
        append(n(p.energyWh)).append(';')
        append(n(p.temperatureAvgC)).append(';')
        append(p.onSeconds).append("\r\n")
    }
}

fun shareHistoryCsv(context: Context, deviceName: String, data: HistoryOut) {
    val dir = File(context.cacheDir, "exports").apply { mkdirs() }
    // Old exports are not needed once shared; keep the cache small.
    dir.listFiles()?.forEach { it.delete() }
    val safeName = deviceName.replace(Regex("[^A-Za-z0-9ÄÖÜäöü_-]+"), "_").trim('_').ifEmpty { "geraet" }
    val start = data.start.atZoneSameInstant(Fmt.zone).toLocalDate()
    val file = File(dir, "${safeName}_${data.range.value}_$start.csv")
    file.writeText(historyCsv(context.getString(R.string.export_csv_header), data), Charsets.UTF_8)
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.exports", file)
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/csv"
        putExtra(Intent.EXTRA_STREAM, uri)
        putExtra(Intent.EXTRA_SUBJECT, file.name)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(send, context.getString(R.string.export_chooser)))
}
