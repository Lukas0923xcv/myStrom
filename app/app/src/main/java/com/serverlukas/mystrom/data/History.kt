package com.serverlukas.mystrom.data

import com.serverlukas.mystrom.api.apis.DevicesApi

enum class HistoryRange(val api: DevicesApi.RangeGetDeviceHistory) {
    DAY(DevicesApi.RangeGetDeviceHistory.DAY),
    WEEK(DevicesApi.RangeGetDeviceHistory.WEEK),
    MONTH(DevicesApi.RangeGetDeviceHistory.MONTH),
    YEAR(DevicesApi.RangeGetDeviceHistory.YEAR),
}

enum class HistoryResolution(val api: DevicesApi.ResolutionGetDeviceHistory) {
    RAW(DevicesApi.ResolutionGetDeviceHistory.RAW),
    FIVE_MIN(DevicesApi.ResolutionGetDeviceHistory._5M),
    HOUR(DevicesApi.ResolutionGetDeviceHistory._1H),
    DAY(DevicesApi.ResolutionGetDeviceHistory._1D),
    MONTH(DevicesApi.ResolutionGetDeviceHistory._1MO),
}

/** Day: power curve. Longer ranges: energy per bucket, which is what people compare. */
fun HistoryRange.chartResolution(): HistoryResolution = when (this) {
    HistoryRange.DAY -> HistoryResolution.FIVE_MIN
    HistoryRange.WEEK -> HistoryResolution.DAY
    HistoryRange.MONTH -> HistoryResolution.DAY
    HistoryRange.YEAR -> HistoryResolution.MONTH
}
