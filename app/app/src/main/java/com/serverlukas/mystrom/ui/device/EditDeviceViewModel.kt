package com.serverlukas.mystrom.ui.device

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.serverlukas.mystrom.api.models.DeviceOut
import com.serverlukas.mystrom.api.models.DevicePatch
import com.serverlukas.mystrom.data.AppError
import com.serverlukas.mystrom.data.MyStromRepository
import com.serverlukas.mystrom.data.toAppError
import com.serverlukas.mystrom.ui.nav.EditDeviceRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class EditDeviceState(
    val device: DeviceOut? = null,
    val name: String = "",
    val icon: String = "plug",
    val category: String = "",
    val host: String = "",
    val port: String = "80",
    val token: String = "",
    val removeToken: Boolean = false,
    val autoOff: String = "",
    val busy: Boolean = false,
    val error: AppError? = null,
    val saved: Boolean = false,
    val deleted: Boolean = false,
)

@HiltViewModel
class EditDeviceViewModel @Inject constructor(
    savedState: SavedStateHandle,
    private val repository: MyStromRepository,
) : ViewModel() {
    private val id = savedState.toRoute<EditDeviceRoute>().id
    private val _state = MutableStateFlow(EditDeviceState())
    val state: StateFlow<EditDeviceState> = _state

    init {
        viewModelScope.launch {
            runCatching { repository.device(id) ?: repository.getDevice(id) }
                .onSuccess { d ->
                    _state.update {
                        it.copy(
                            device = d, name = d.name, icon = d.icon ?: "plug", category = d.category ?: "",
                            host = d.host, port = d.port.toString(), autoOff = d.autoOffMinutes?.toString() ?: "",
                        )
                    }
                }
                .onFailure { e -> _state.update { it.copy(error = e.toAppError()) } }
        }
    }

    fun update(change: (EditDeviceState) -> EditDeviceState) = _state.update { change(it).copy(error = null) }

    fun save() {
        val s = _state.value
        val d = s.device ?: return
        // Only send what changed: host/port/token changes make the server
        // contact the plug, which should not happen on a simple rename.
        val autoOff = s.autoOff.toIntOrNull() ?: 0
        val patch = DevicePatch(
            name = s.name.trim().takeIf { it.isNotEmpty() && it != d.name },
            icon = s.icon.takeIf { it != (d.icon ?: "plug") },
            category = s.category.trim().takeIf { it != (d.category ?: "") },
            host = s.host.trim().takeIf { it.isNotEmpty() && it != d.host },
            port = s.port.toIntOrNull()?.takeIf { it != d.port },
            token = when {
                s.removeToken -> ""
                s.token.isNotBlank() -> s.token.trim()
                else -> null
            },
            autoOffMinutes = autoOff.takeIf { it != (d.autoOffMinutes ?: 0) },
        )
        _state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            runCatching { repository.updateDevice(id, patch) }
                .onSuccess { _state.update { it.copy(busy = false, saved = true) } }
                .onFailure { e -> _state.update { it.copy(busy = false, error = e.toAppError()) } }
        }
    }

    fun delete() {
        _state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            runCatching { repository.deleteDevice(id) }
                .onSuccess { _state.update { it.copy(busy = false, deleted = true) } }
                .onFailure { e -> _state.update { it.copy(busy = false, error = e.toAppError()) } }
        }
    }
}
