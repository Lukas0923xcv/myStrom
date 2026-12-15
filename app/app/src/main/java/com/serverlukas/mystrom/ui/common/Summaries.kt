package com.serverlukas.mystrom.ui.common

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.serverlukas.mystrom.R
import com.serverlukas.mystrom.api.models.DeviceOut
import com.serverlukas.mystrom.api.models.GroupOut
import com.serverlukas.mystrom.api.models.RuleOut
import com.serverlukas.mystrom.api.models.SceneOut
import com.serverlukas.mystrom.api.models.ScheduleOut

/** Names for schedule and timer targets, from the cached lists. */
data class Names(
    val devices: List<DeviceOut> = emptyList(),
    val groups: List<GroupOut> = emptyList(),
    val scenes: List<SceneOut> = emptyList(),
) {
    fun of(type: String, id: Int): String? = when (type) {
        "device" -> devices.firstOrNull { it.id == id }?.name
        "group" -> groups.firstOrNull { it.id == id }?.name
        "scene" -> scenes.firstOrNull { it.id == id }?.name
        else -> null
    }
}

@Composable
fun weekdaysLabel(days: List<Int>): String {
    val set = days.toSet()
    return when (set) {
        (1..7).toSet() -> stringResource(R.string.every_day)
        (1..5).toSet() -> stringResource(R.string.workdays)
        setOf(6, 7) -> stringResource(R.string.weekend)
        else -> days.sorted().map { weekdayShort(it) }.joinToString(", ")
    }
}

@Composable
fun actionLabel(action: String): String = stringResource(
    when (action) {
        "on" -> R.string.action_on
        "off" -> R.string.action_off
        "toggle" -> R.string.action_toggle
        else -> R.string.action_activate
    },
)

/** "Sonnenuntergang +15 Min." or just "Sonnenuntergang". */
@Composable
fun sunLabel(trigger: String, offsetMinutes: Int): String {
    val event = stringResource(if (trigger == "sunrise") R.string.trigger_sunrise else R.string.trigger_sunset)
    return if (offsetMinutes == 0) event else stringResource(R.string.sun_with_offset, event, "%+d".format(offsetMinutes))
}

@Composable
fun scheduleSummary(s: ScheduleOut, names: Names): String {
    val target = names.of(s.targetType.value, s.targetId) ?: stringResource(R.string.unknown_target)
    val title = s.name.takeIf { it.isNotBlank() }?.let { "$it · " } ?: ""
    val trigger = s.trigger?.value ?: "time"
    val whenText = if (trigger == "time") s.time else sunLabel(trigger, s.offsetMinutes ?: 0)
    return title + stringResource(R.string.schedule_summary, weekdaysLabel(s.weekdays), whenText, target, actionLabel(s.action.value))
}

@Composable
fun ruleTypeLabel(type: String): String = stringResource(
    when (type) {
        "finished" -> R.string.rule_type_finished
        "threshold" -> R.string.rule_type_threshold
        "temperature" -> R.string.rule_type_temperature
        "standby" -> R.string.rule_type_standby
        else -> R.string.rule_type_offline
    },
)

@Composable
fun ruleSummary(r: RuleOut): String {
    val n = { v: Double? -> Fmt.number(v ?: 0.0, if ((v ?: 0.0) % 1.0 == 0.0) 0 else 1) }
    return when (r.type) {
        RuleOut.Type.FINISHED -> stringResource(
            R.string.rule_summary_finished, watts(r.powerAboveW), watts(r.powerBelowW), n(r.durationMinutes),
        )
        RuleOut.Type.THRESHOLD -> stringResource(R.string.rule_summary_threshold, watts(r.powerAboveW), n(r.durationMinutes))
        RuleOut.Type.TEMPERATURE -> stringResource(R.string.rule_summary_temperature, celsius(r.temperatureAboveC))
        RuleOut.Type.OFFLINE -> stringResource(R.string.rule_summary_offline, n(r.durationMinutes))
        RuleOut.Type.STANDBY -> stringResource(R.string.rule_summary_standby, watts(r.powerBelowW), n(r.durationMinutes))
    }
}

@Composable
fun ruleStatusLabel(status: String): String = stringResource(
    when (status) {
        "running" -> R.string.rule_status_running
        "ending" -> R.string.rule_status_ending
        "above" -> R.string.rule_status_above
        "offline" -> R.string.rule_status_offline
        "standby" -> R.string.rule_status_standby
        else -> R.string.rule_status_idle
    },
)
