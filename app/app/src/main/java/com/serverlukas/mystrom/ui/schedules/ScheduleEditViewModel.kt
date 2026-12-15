package com.serverlukas.mystrom.ui.schedules

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.serverlukas.mystrom.R
import com.serverlukas.mystrom.api.models.ScheduleIn
import com.serverlukas.mystrom.api.models.SchedulePatch
import com.serverlukas.mystrom.data.AppError
import com.serverlukas.mystrom.data.FEATURE_SUN_SCHEDULES
import com.serverlukas.mystrom.data.MyStromRepository
import com.serverlukas.mystrom.data.toAppError
import com.serverlukas.mystrom.ui.common.Names
import com.serverlukas.mystrom.ui.nav.ScheduleEditRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class ScheduleEditState(
    val isNew: Boolean = true,
    val loading: Boolean = true,
    val names: Names = Names(),
    val name: String = "",
    val targetType: String = "device",
    val targetId: Int? = null,
    val action: String = "on",
    val time: String = "07:00",
    val weekdays: Set<Int> = (1..7).toSet(),
    val enabled: Boolean = true,
    val trigger: String = "time",
    val offset: String = "0",
    val sunSupported: Boolean = false,
    val busy: Boolean = false,
    val error: AppError? = null,
    val inputError: Int? = null,
    val done: Boolean = false,
)

fun actionsFor(targetType: String): List<String> = when (targetType) {
    "device" -> listOf("on", "off", "toggle")
    "group" -> listOf("on", "off")
    else -> listOf("activate")
}

@HiltViewModel
class ScheduleEditViewModel @Inject constructor(
    savedState: SavedStateHandle,
    private val repository: MyStromRepository,
) : ViewModel() {
    private val route = savedState.toRoute<ScheduleEditRoute>()
    private val id = route.id.takeIf { it > 0 }
    private val _state = MutableStateFlow(ScheduleEditState())
    val state: StateFlow<ScheduleEditState> = _state

    init {
        viewModelScope.launch {
            runCatching {
                val names = Names(
                    repository.devices.value ?: repository.refreshDevices(),
                    repository.groups.value ?: repository.refreshGroups(),
                    repository.scenes.value ?: repository.refreshScenes(),
                )
                val existing = id?.let { repository.schedule(it) }
                val sun = FEATURE_SUN_SCHEDULES in repository.ensureFeatures()
                _state.update {
                    if (existing != null) {
                        it.copy(
                            isNew = false, loading = false, names = names, name = existing.name,
                            targetType = existing.targetType.value, targetId = existing.targetId,
                            action = existing.action.value, time = existing.time,
                            weekdays = existing.weekdays.toSet(), enabled = existing.enabled,
                            trigger = existing.trigger?.value ?: "time",
                            offset = (existing.offsetMinutes ?: 0).toString(), sunSupported = sun,
                        )
                    } else {
                        it.copy(
                            loading = false, names = names, sunSupported = sun,
                            targetId = route.deviceId.takeIf { d -> d > 0 } ?: names.devices.firstOrNull()?.id,
                        )
                    }
                }
            }.onFailure { e -> _state.update { it.copy(loading = false, error = e.toAppError()) } }
        }
    }

    fun update(change: (ScheduleEditState) -> ScheduleEditState) =
        _state.update { change(it).copy(error = null, inputError = null) }

    fun setTargetType(type: String) = update {
        val firstId = when (type) {
            "device" -> it.names.devices.firstOrNull()?.id
            "group" -> it.names.groups.firstOrNull()?.id
            else -> it.names.scenes.firstOrNull()?.id
        }
        it.copy(targetType = type, targetId = firstId, action = actionsFor(type).first())
    }

    fun toggleDay(day: Int) = update { it.copy(weekdays = if (day in it.weekdays) it.weekdays - day else it.weekdays + day) }

    fun save() {
        val s = _state.value
        val targetId = s.targetId
        when {
            targetId == null -> return _state.update { it.copy(inputError = R.string.schedule_pick_target) }
            s.weekdays.isEmpty() -> return _state.update { it.copy(inputError = R.string.schedule_pick_days) }
        }
        val offset = s.offset.toIntOrNull()?.coerceIn(-240, 240) ?: 0
        _state.update { it.copy(busy = true) }
        viewModelScope.launch {
            runCatching {
                val days = s.weekdays.sorted()
                if (id == null) {
                    repository.createSchedule(
                        ScheduleIn(
                            targetType = ScheduleIn.TargetType.entries.first { it.value == s.targetType },
                            targetId = targetId!!,
                            action = ScheduleIn.Action.entries.first { it.value == s.action },
                            time = s.time, weekdays = days, name = s.name.trim(), enabled = s.enabled,
                            trigger = ScheduleIn.Trigger.entries.first { it.value == s.trigger },
                            offsetMinutes = offset,
                        ),
                    )
                } else {
                    repository.updateSchedule(
                        id,
                        SchedulePatch(
                            name = s.name.trim(),
                            targetType = SchedulePatch.TargetType.entries.first { it.value == s.targetType },
                            targetId = targetId, action = SchedulePatch.Action.entries.first { it.value == s.action },
                            time = s.time, weekdays = days, enabled = s.enabled,
                            // Older servers do not know these fields; only send them where supported.
                            trigger = SchedulePatch.Trigger.entries.first { it.value == s.trigger }.takeIf { s.sunSupported },
                            offsetMinutes = offset.takeIf { s.sunSupported },
                        ),
                    )
                }
            }
                .onSuccess { _state.update { it.copy(busy = false, done = true) } }
                .onFailure { e -> _state.update { it.copy(busy = false, error = e.toAppError()) } }
        }
    }

    fun delete() {
        val scheduleId = id ?: return
        _state.update { it.copy(busy = true) }
        viewModelScope.launch {
            runCatching { repository.deleteSchedule(scheduleId) }
                .onSuccess { _state.update { it.copy(busy = false, done = true) } }
                .onFailure { e -> _state.update { it.copy(busy = false, error = e.toAppError()) } }
        }
    }
}
