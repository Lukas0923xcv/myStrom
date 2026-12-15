package com.serverlukas.mystrom.ui.overview

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.serverlukas.mystrom.R
import com.serverlukas.mystrom.api.models.DeviceOut
import com.serverlukas.mystrom.api.models.EnergyTotalsOut
import com.serverlukas.mystrom.api.models.GroupOut
import com.serverlukas.mystrom.api.models.SceneOut
import com.serverlukas.mystrom.data.AppError
import com.serverlukas.mystrom.data.LiveStatus
import com.serverlukas.mystrom.data.LiveUpdates
import com.serverlukas.mystrom.data.MyStromRepository
import com.serverlukas.mystrom.data.SettingsRepository
import com.serverlukas.mystrom.data.SwitchAction
import com.serverlukas.mystrom.data.toAppError
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.async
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

/** One-off messages for a snackbar. */
sealed interface UiMessage {
    data class Error(val error: AppError) : UiMessage
    data class Text(@StringRes val res: Int, val args: List<Any> = emptyList()) : UiMessage
}

data class OverviewState(
    val devices: List<DeviceOut>? = null,
    val groups: List<GroupOut> = emptyList(),
    val scenes: List<SceneOut> = emptyList(),
    val refreshing: Boolean = false,
    val loadError: AppError? = null,
    val busyDevices: Set<Int> = emptySet(),
    val liveOk: Boolean = true,
    val totals: Map<Int, EnergyTotalsOut> = emptyMap(),
    val priceRp: Double? = null,
)

@HiltViewModel
class OverviewViewModel @Inject constructor(
    private val repository: MyStromRepository,
    private val live: LiveUpdates,
    settings: SettingsRepository,
) : ViewModel() {
    private val local = MutableStateFlow(OverviewState())
    private val _messages = MutableSharedFlow<UiMessage>(extraBufferCapacity = 4)
    val messages: SharedFlow<UiMessage> = _messages

    private val extras = combine(repository.totals, settings.pricePerKwhRp) { t, p -> t to p }

    val state: StateFlow<OverviewState> = combine(
        combine(local, repository.devices, repository.groups, repository.scenes, live.status) { l, devices, groups, scenes, status ->
            l.copy(
                devices = devices,
                groups = groups.orEmpty(),
                scenes = scenes.orEmpty(),
                // CONNECTING right after start is normal; only a failed attempt is worth a banner.
                liveOk = status != LiveStatus.DISCONNECTED,
            )
        },
        extras,
    ) { s, (totals, price) -> s.copy(totals = totals, priceRp = price) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), OverviewState())

    /** Only a pull by the user shows the spinner; automatic reloads stay quiet. */
    fun refresh(userInitiated: Boolean = false) {
        if (userInitiated) local.update { it.copy(refreshing = true) }
        viewModelScope.launch {
            val devices = async { runCatching { repository.refreshDevices() } }
            val groups = async { runCatching { repository.refreshGroups() } }
            val scenes = async { runCatching { repository.refreshScenes() } }
            val error = devices.await().exceptionOrNull()?.toAppError()
            groups.await()
            scenes.await()
            local.update { it.copy(refreshing = false, loadError = error) }
            repository.ensureFeatures()
            devices.await().getOrNull()?.let { list -> repository.refreshTotals(list.map { it.id }) }
            if (live.status.value == LiveStatus.DISCONNECTED) live.restart()
        }
    }

    fun toggle(device: DeviceOut) {
        if (device.id in local.value.busyDevices) return
        local.update { it.copy(busyDevices = it.busyDevices + device.id) }
        viewModelScope.launch {
            runCatching { repository.switch(device.id, SwitchAction.TOGGLE) }
                .onFailure { _messages.tryEmit(UiMessage.Error(it.toAppError())) }
            local.update { it.copy(busyDevices = it.busyDevices - device.id) }
        }
    }

    fun switchGroup(group: GroupOut, on: Boolean) {
        viewModelScope.launch {
            runCatching { repository.switchGroup(group.id, on) }
                .onSuccess {
                    _messages.tryEmit(
                        UiMessage.Text(R.string.group_switched, listOf(group.name, it.okCount, it.results.size)),
                    )
                }
                .onFailure { _messages.tryEmit(UiMessage.Error(it.toAppError())) }
        }
    }

    fun activateScene(scene: SceneOut) {
        viewModelScope.launch {
            runCatching { repository.activateScene(scene.id) }
                .onSuccess {
                    val msg = if (it.failedCount == 0) {
                        UiMessage.Text(R.string.scene_activated_msg, listOf(scene.name))
                    } else {
                        UiMessage.Text(R.string.scene_partial, listOf(scene.name, it.failedCount))
                    }
                    _messages.tryEmit(msg)
                }
                .onFailure { _messages.tryEmit(UiMessage.Error(it.toAppError())) }
        }
    }
}
