package com.serverlukas.mystrom.ui.events

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.serverlukas.mystrom.api.models.DeviceOut
import com.serverlukas.mystrom.api.models.EventOut
import com.serverlukas.mystrom.data.AppError
import com.serverlukas.mystrom.data.LiveUpdates
import com.serverlukas.mystrom.data.MyStromRepository
import com.serverlukas.mystrom.data.isCancellation
import com.serverlukas.mystrom.data.toAppError
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Event types offered in the filter, in the order shown. */
val EVENT_TYPES = listOf(
    "device_switched", "device_offline", "device_online", "rule_triggered", "rule_recovered", "scene_activated",
    "schedule_missed", "schedule_failed", "timer_missed", "timer_failed", "notification_failed",
    "device_added", "device_removed", "device_host_changed",
)

data class EventsState(
    val items: List<EventOut>? = null,
    val nextBeforeId: Int? = null,
    val loadingMore: Boolean = false,
    val refreshing: Boolean = false,
    val error: AppError? = null,
    val deviceFilter: Int? = null,
    val typeFilter: String? = null,
    val devices: List<DeviceOut> = emptyList(),
)

@HiltViewModel
class EventsViewModel @Inject constructor(
    private val repository: MyStromRepository,
    live: LiveUpdates,
) : ViewModel() {
    private val local = MutableStateFlow(EventsState())
    private var loadJob: Job? = null
    private var moreJob: Job? = null

    val state: StateFlow<EventsState> = combine(local, repository.devices) { l, d -> l.copy(devices = d.orEmpty()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), EventsState())

    init {
        refresh()
        // New events arrive over SSE; show them on top if they match the filter.
        viewModelScope.launch {
            live.events.collect { e ->
                val s = local.value
                if ((s.deviceFilter == null || s.deviceFilter == e.deviceId) && (s.typeFilter == null || s.typeFilter == e.type)) {
                    local.update { it.copy(items = it.items?.let { list -> listOf(e) + list.filterNot { x -> x.id == e.id } }) }
                }
            }
        }
    }

    fun setDeviceFilter(id: Int?) {
        local.update { it.copy(deviceFilter = id) }
        refresh()
    }

    fun setTypeFilter(type: String?) {
        local.update { it.copy(typeFilter = type) }
        refresh()
    }

    /** Only a pull by the user shows the spinner; automatic reloads stay quiet. */
    fun refresh(userInitiated: Boolean = false) {
        loadJob?.cancel()
        moreJob?.cancel()
        if (userInitiated) local.update { it.copy(refreshing = true) }
        loadJob = viewModelScope.launch {
            val s = local.value
            runCatching {
                if (repository.devices.value == null) repository.refreshDevices()
                repository.events(null, s.deviceFilter, s.typeFilter)
            }
                .onSuccess { p -> local.update { it.copy(items = p.items, nextBeforeId = p.nextBeforeId, refreshing = false, error = null) } }
                .onFailure { e -> if (!e.isCancellation()) local.update { it.copy(refreshing = false, error = e.toAppError()) } }
        }
    }

    fun loadMore() {
        val s = local.value
        val before = s.nextBeforeId ?: return
        if (s.loadingMore) return
        local.update { it.copy(loadingMore = true) }
        moreJob = viewModelScope.launch {
            runCatching { repository.events(before, s.deviceFilter, s.typeFilter) }
                .onSuccess { p ->
                    local.update {
                        // The filter changed meanwhile: this page belongs to the old list.
                        if (it.deviceFilter != s.deviceFilter || it.typeFilter != s.typeFilter) return@update it.copy(loadingMore = false)
                        it.copy(items = it.items.orEmpty() + p.items, nextBeforeId = p.nextBeforeId, loadingMore = false)
                    }
                }
                .onFailure { e -> if (!e.isCancellation()) local.update { it.copy(loadingMore = false, error = e.toAppError()) } }
        }
    }
}
