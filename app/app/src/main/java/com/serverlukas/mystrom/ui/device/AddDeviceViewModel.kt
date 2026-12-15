package com.serverlukas.mystrom.ui.device

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.serverlukas.mystrom.R
import com.serverlukas.mystrom.api.models.DeviceCreate
import com.serverlukas.mystrom.api.models.DiscoveredOut
import com.serverlukas.mystrom.data.AppError
import com.serverlukas.mystrom.data.MyStromRepository
import com.serverlukas.mystrom.data.toAppError
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class AddDeviceState(
    val discovered: List<DiscoveredOut>? = null,
    val searching: Boolean = false,
    val host: String = "",
    val port: String = "80",
    val token: String = "",
    val name: String = "",
    val busy: Boolean = false,
    val error: AppError? = null,
    val inputError: Int? = null,
    val addedId: Int? = null,
)

@HiltViewModel
class AddDeviceViewModel @Inject constructor(private val repository: MyStromRepository) : ViewModel() {
    private val _state = MutableStateFlow(AddDeviceState())
    val state: StateFlow<AddDeviceState> = _state

    init {
        search()
    }

    fun search() {
        _state.update { it.copy(searching = true) }
        viewModelScope.launch {
            val found = runCatching { repository.discovered() }.getOrElse { emptyList() }
            _state.update { it.copy(searching = false, discovered = found) }
        }
    }

    fun update(change: (AddDeviceState) -> AddDeviceState) = _state.update { change(it).copy(error = null, inputError = null) }

    fun use(d: DiscoveredOut) = update { it.copy(host = d.host, port = "80") }

    fun add() {
        val s = _state.value
        if (s.host.isBlank()) {
            _state.update { it.copy(inputError = R.string.add_host_missing) }
            return
        }
        _state.update { it.copy(busy = true) }
        viewModelScope.launch {
            runCatching {
                repository.addDevice(
                    DeviceCreate(
                        host = s.host.trim(),
                        port = s.port.toIntOrNull() ?: 80,
                        token = s.token.trim().ifEmpty { null },
                        name = s.name.trim().ifEmpty { null },
                    ),
                )
            }
                .onSuccess { d -> _state.update { it.copy(busy = false, addedId = d.id) } }
                .onFailure { e -> _state.update { it.copy(busy = false, error = e.toAppError()) } }
        }
    }
}
