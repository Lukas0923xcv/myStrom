package com.serverlukas.mystrom.ui.device

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.serverlukas.mystrom.R
import com.serverlukas.mystrom.api.models.DeviceOut
import com.serverlukas.mystrom.api.models.EnergyTotalsOut
import com.serverlukas.mystrom.api.models.HistoryOut
import com.serverlukas.mystrom.api.models.RuleOut
import com.serverlukas.mystrom.api.models.ScheduleOut
import com.serverlukas.mystrom.api.models.TimerIn
import com.serverlukas.mystrom.api.models.TimerOut
import com.serverlukas.mystrom.data.AppError
import com.serverlukas.mystrom.data.HistoryRange
import com.serverlukas.mystrom.data.LiveUpdates
import com.serverlukas.mystrom.data.MyStromRepository
import com.serverlukas.mystrom.data.SettingsRepository
import com.serverlukas.mystrom.data.SwitchAction
import com.serverlukas.mystrom.data.chartResolution
import com.serverlukas.mystrom.data.isCancellation
import com.serverlukas.mystrom.data.isTimerAlreadyFinished
import com.serverlukas.mystrom.data.toAppError
import com.serverlukas.mystrom.ui.common.Fmt
import com.serverlukas.mystrom.ui.nav.DeviceRoute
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
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.time.LocalDate
import javax.inject.Inject

data class LivePoint(val epochSeconds: Long, val watts: Double)

data class HistoryUi(
    val range: HistoryRange = HistoryRange.DAY,
    val date: LocalDate = LocalDate.now(Fmt.zone),
    val loading: Boolean = true,
    val data: HistoryOut? = null,
    val error: AppError? = null,
)

data class DetailState(
    val device: DeviceOut? = null,
    val loadError: AppError? = null,
    val totals: EnergyTotalsOut? = null,
    val live: List<LivePoint> = emptyList(),
    val history: HistoryUi = HistoryUi(),
    val schedules: List<ScheduleOut> = emptyList(),
    val timers: List<TimerOut> = emptyList(),
    val rules: List<RuleOut> = emptyList(),
    val switching: Boolean = false,
    val refreshing: Boolean = false,
    val priceRp: Double? = null,
)

@HiltViewModel
class DeviceDetailViewModel @Inject constructor(
    savedState: SavedStateHandle,
    private val repository: MyStromRepository,
    private val live: LiveUpdates,
    settings: SettingsRepository,
) : ViewModel() {
    val deviceId: Int = savedState.toRoute<DeviceRoute>().id

    private val local = MutableStateFlow(DetailState())
    private val _messages = MutableSharedFlow<UiMessage>(extraBufferCapacity = 4)
    val messages: SharedFlow<UiMessage> = _messages
    private var historyJob: Job? = null

    val state: StateFlow<DetailState> = combine(local, repository.devices, settings.pricePerKwhRp) { l, devices, price ->
        l.copy(device = devices?.firstOrNull { it.id == deviceId } ?: l.device, priceRp = price)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DetailState())

    init {
        loadLiveSeed()
        viewModelScope.launch {
            live.deviceUpdates.filter { it.id == deviceId }.collect { addLivePoint(it) }
        }
        // Totals and timers change on the server without an SSE message of their own.
        viewModelScope.launch(Dispatchers.Default) {
            while (isActive) {
                delay(60_000)
                loadExtras()
            }
        }
    }

    /** Only a pull by the user shows the spinner; automatic reloads stay quiet. */
    fun refresh(userInitiated: Boolean = false) {
        if (userInitiated) local.update { it.copy(refreshing = true) }
        viewModelScope.launch {
            runCatching { repository.getDevice(deviceId) }
                .onSuccess { d -> local.update { it.copy(device = d, loadError = null) } }
                .onFailure { e -> local.update { it.copy(loadError = e.toAppError()) } }
            loadExtras()
            loadHistory()
            local.update { it.copy(refreshing = false) }
        }
    }

    private suspend fun loadExtras() {
        runCatching { repository.totals(deviceId) }.onSuccess { t -> local.update { it.copy(totals = t) } }
        runCatching { repository.timers(deviceId) }.onSuccess { t -> local.update { it.copy(timers = t) } }
        runCatching { repository.schedules(deviceId) }.onSuccess { s -> local.update { it.copy(schedules = s) } }
        runCatching { repository.rules(deviceId) }.onSuccess { r -> local.update { it.copy(rules = r) } }
    }

    /** The last 15 minutes from raw history, so the live chart is not empty on open. */
    private fun loadLiveSeed() {
        viewModelScope.launch {
            val today = LocalDate.now(Fmt.zone)
            val raw = runCatching {
                repository.history(deviceId, HistoryRange.DAY, today, com.serverlukas.mystrom.data.HistoryResolution.RAW)
            }.getOrNull() ?: return@launch
            val cutoff = System.currentTimeMillis() / 1000 - LIVE_WINDOW_S
            val seed = raw.points
                .map { LivePoint(it.ts.toEpochSecond(), it.powerAvgW ?: 0.0) }
                .filter { it.epochSeconds >= cutoff }
            local.update { s -> s.copy(live = (seed + s.live).distinctBy { it.epochSeconds }.sortedBy { it.epochSeconds }) }
        }
    }

    private fun addLivePoint(device: DeviceOut) {
        val ts = device.state.lastSeenAt?.toEpochSecond() ?: return
        val watts = device.state.powerW ?: return
        val cutoff = System.currentTimeMillis() / 1000 - LIVE_WINDOW_S
        local.update { s ->
            if (s.live.lastOrNull()?.epochSeconds == ts) return@update s
            s.copy(live = (s.live + LivePoint(ts, watts)).filter { it.epochSeconds >= cutoff })
        }
    }

    fun setRange(range: HistoryRange) {
        local.update { it.copy(history = it.history.copy(range = range)) }
        loadHistory()
    }

    fun shiftPeriod(forward: Boolean) {
        val h = local.value.history
        val step = if (forward) 1L else -1L
        val next = when (h.range) {
            HistoryRange.DAY -> h.date.plusDays(step)
            HistoryRange.WEEK -> h.date.plusWeeks(step)
            HistoryRange.MONTH -> h.date.plusMonths(step)
            HistoryRange.YEAR -> h.date.plusYears(step)
        }
        if (next.isAfter(LocalDate.now(Fmt.zone)) && forward) return
        local.update { it.copy(history = it.history.copy(date = next)) }
        loadHistory()
    }

    private fun loadHistory() {
        historyJob?.cancel()
        val h = local.value.history
        local.update { it.copy(history = it.history.copy(loading = true, error = null)) }
        historyJob = viewModelScope.launch {
            runCatching { repository.history(deviceId, h.range, h.date, h.range.chartResolution()) }
                .onSuccess { d -> local.update { it.copy(history = it.history.copy(loading = false, data = d, error = null)) } }
                .onFailure { e ->
                    // A newer request replaced this one; its result will arrive instead.
                    if (e.isCancellation()) return@onFailure
                    local.update { it.copy(history = it.history.copy(loading = false, error = e.toAppError())) }
                }
        }
    }

    fun toggle() {
        if (local.value.switching) return
        local.update { it.copy(switching = true) }
        viewModelScope.launch {
            runCatching { repository.switch(deviceId, SwitchAction.TOGGLE) }
                .onSuccess { d -> addLivePoint(d) }
                .onFailure { _messages.tryEmit(UiMessage.Error(it.toAppError())) }
            local.update { it.copy(switching = false) }
            runCatching { repository.timers(deviceId) }.onSuccess { t -> local.update { it.copy(timers = t) } }
        }
    }

    fun switchOffIn(minutes: Int) {
        viewModelScope.launch {
            runCatching {
                repository.createTimer(
                    TimerIn(targetId = deviceId, minutes = minutes, targetType = TimerIn.TargetType.DEVICE, action = TimerIn.Action.OFF),
                )
            }
                .onSuccess { t ->
                    _messages.tryEmit(UiMessage.Text(R.string.timer_created, listOf(Fmt.time(t.dueAt))))
                    local.update { it.copy(timers = (it.timers + t).sortedBy { x -> x.dueAt }) }
                }
                .onFailure { _messages.tryEmit(UiMessage.Error(it.toAppError())) }
        }
    }

    fun cancelTimer(timer: TimerOut) {
        viewModelScope.launch {
            runCatching { repository.cancelTimer(timer.id) }
                .onSuccess { local.update { it.copy(timers = it.timers.filterNot { t -> t.id == timer.id }) } }
                .onFailure { e ->
                    val error = e.toAppError()
                    if (error.isTimerAlreadyFinished()) {
                        local.update { it.copy(timers = it.timers.filterNot { t -> t.id == timer.id }) }
                    } else {
                        _messages.tryEmit(UiMessage.Error(error))
                    }
                }
        }
    }

    private companion object {
        const val LIVE_WINDOW_S = 15 * 60
    }
}
