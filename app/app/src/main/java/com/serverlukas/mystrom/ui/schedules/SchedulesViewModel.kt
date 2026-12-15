package com.serverlukas.mystrom.ui.schedules

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.serverlukas.mystrom.R
import com.serverlukas.mystrom.api.models.ScheduleOut
import com.serverlukas.mystrom.api.models.SchedulePatch
import com.serverlukas.mystrom.api.models.TimerIn
import com.serverlukas.mystrom.api.models.TimerOut
import com.serverlukas.mystrom.data.AppError
import com.serverlukas.mystrom.data.LiveUpdates
import com.serverlukas.mystrom.data.isTimerAlreadyFinished
import com.serverlukas.mystrom.data.MyStromRepository
import com.serverlukas.mystrom.data.toAppError
import com.serverlukas.mystrom.ui.common.Fmt
import com.serverlukas.mystrom.ui.common.Names
import com.serverlukas.mystrom.ui.overview.UiMessage
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class SchedulesState(
    val schedules: List<ScheduleOut>? = null,
    val timers: List<TimerOut> = emptyList(),
    val names: Names = Names(),
    val refreshing: Boolean = false,
    val error: AppError? = null,
)

@HiltViewModel
class SchedulesViewModel @Inject constructor(
    private val repository: MyStromRepository,
    live: LiveUpdates,
) : ViewModel() {
    private val local = MutableStateFlow(SchedulesState())
    private val _messages = MutableSharedFlow<UiMessage>(extraBufferCapacity = 4)
    val messages: SharedFlow<UiMessage> = _messages

    val state: StateFlow<SchedulesState> = combine(local, repository.devices, repository.groups, repository.scenes) { l, d, g, s ->
        l.copy(names = Names(d.orEmpty(), g.orEmpty(), s.orEmpty()))
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SchedulesState())

    init {
        // Timers and schedules run on the server; reload when it reports one.
        viewModelScope.launch {
            live.events.collect { e ->
                if (e.source == "timer" || e.source == "schedule" || e.type.startsWith("timer_") || e.type.startsWith("schedule_")) {
                    refresh()
                }
            }
        }
    }

    /** Only a pull by the user shows the spinner; automatic reloads stay quiet. */
    fun refresh(userInitiated: Boolean = false) {
        if (userInitiated) local.update { it.copy(refreshing = true) }
        viewModelScope.launch {
            val result = runCatching {
                if (repository.devices.value == null) repository.refreshDevices()
                if (repository.groups.value == null) repository.refreshGroups()
                if (repository.scenes.value == null) repository.refreshScenes()
                repository.schedules() to repository.timers()
            }
            result.onSuccess { (s, t) ->
                local.update { it.copy(refreshing = false, schedules = s, timers = t, error = null) }
                reloadWhenDue(t)
            }
                .onFailure { e -> local.update { it.copy(refreshing = false, error = e.toAppError()) } }
        }
    }

    private var dueJob: Job? = null

    /** A timer whose action changes nothing sends no event, so also reload once the next one is due. */
    private fun reloadWhenDue(timers: List<TimerOut>) {
        dueJob?.cancel()
        val next = timers.minOfOrNull { it.dueAt.toInstant().toEpochMilli() } ?: return
        // Waiting needs no main thread; refresh() hops back through viewModelScope.
        dueJob = viewModelScope.launch(Dispatchers.Default) {
            delay((next - System.currentTimeMillis()).coerceAtLeast(0) + 3_000)
            refresh()
        }
    }

    fun setEnabled(schedule: ScheduleOut, enabled: Boolean) = viewModelScope.launch {
        runCatching { repository.updateSchedule(schedule.id, SchedulePatch(enabled = enabled)) }
            .onSuccess { updated -> local.update { s -> s.copy(schedules = s.schedules?.map { if (it.id == updated.id) updated else it }) } }
            .onFailure { _messages.tryEmit(UiMessage.Error(it.toAppError())) }
    }

    fun cancelTimer(timer: TimerOut) = viewModelScope.launch {
        runCatching { repository.cancelTimer(timer.id) }
            .onSuccess { local.update { s -> s.copy(timers = s.timers.filterNot { it.id == timer.id }) } }
            .onFailure { e ->
                val error = e.toAppError()
                if (error.isTimerAlreadyFinished()) refresh() else _messages.tryEmit(UiMessage.Error(error))
            }
    }

    fun createTimer(targetType: String, targetId: Int, action: String, minutes: Int) = viewModelScope.launch {
        val body = TimerIn(
            targetId = targetId,
            minutes = minutes,
            targetType = TimerIn.TargetType.entries.first { it.value == targetType },
            action = TimerIn.Action.entries.first { it.value == action },
        )
        runCatching { repository.createTimer(body) }
            .onSuccess { t ->
                local.update { s -> s.copy(timers = (s.timers + t).sortedBy { it.dueAt }) }
                _messages.tryEmit(UiMessage.Text(R.string.timer_set_at, listOf(Fmt.time(t.dueAt))))
            }
            .onFailure { _messages.tryEmit(UiMessage.Error(it.toAppError())) }
    }
}
