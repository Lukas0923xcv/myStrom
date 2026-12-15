package com.serverlukas.mystrom.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import android.content.Context
import com.serverlukas.mystrom.R
import com.serverlukas.mystrom.api.models.DeviceOut
import com.serverlukas.mystrom.tile.PlugTileService
import dagger.hilt.android.qualifiers.ApplicationContext
import com.serverlukas.mystrom.api.models.SystemOut
import com.serverlukas.mystrom.data.AppError
import com.serverlukas.mystrom.data.LiveUpdates
import com.serverlukas.mystrom.data.MyStromRepository
import com.serverlukas.mystrom.data.ServerConfig
import com.serverlukas.mystrom.data.SettingsRepository
import com.serverlukas.mystrom.data.toAppError
import com.serverlukas.mystrom.ui.overview.UiMessage
import dagger.hilt.android.lifecycle.HiltViewModel
import com.serverlukas.mystrom.ui.common.toDecimal
import com.serverlukas.mystrom.ui.common.toInput
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class SettingsState(
    val devices: List<DeviceOut> = emptyList(),
    val tileDeviceId: Int? = null,
    val price: String = "",
    val url: String = "",
    val key: String = "",
    val system: SystemOut? = null,
    val systemError: AppError? = null,
    val busy: Boolean = false,
    val loggedOut: Boolean = false,
)

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val settings: SettingsRepository,
    private val repository: MyStromRepository,
    private val live: LiveUpdates,
    @ApplicationContext private val context: Context,
) : ViewModel() {
    private val _state = MutableStateFlow(SettingsState())
    val state: StateFlow<SettingsState> = _state
    private val _messages = MutableSharedFlow<UiMessage>(extraBufferCapacity = 4)
    val messages: SharedFlow<UiMessage> = _messages

    init {
        viewModelScope.launch {
            settings.current()?.let { c -> _state.update { it.copy(url = c.baseUrl.removeSuffix("/")) } }
            settings.pricePerKwhRp.first()?.let { p -> _state.update { it.copy(price = p.toInput()) } }
            val tile = settings.tileDeviceId.first()
            val devices = runCatching { repository.devices.value ?: repository.refreshDevices() }.getOrDefault(emptyList())
            _state.update { it.copy(devices = devices, tileDeviceId = tile) }
            loadSystem()
        }
    }

    private suspend fun loadSystem() {
        runCatching { repository.system() }
            .onSuccess { s -> _state.update { it.copy(system = s, systemError = null) } }
            .onFailure { e -> _state.update { it.copy(systemError = e.toAppError()) } }
    }

    fun setUrl(v: String) = _state.update { it.copy(url = v) }

    fun setTileDevice(id: Int?) {
        _state.update { it.copy(tileDeviceId = id) }
        viewModelScope.launch {
            settings.setTileDevice(id)
            PlugTileService.refresh(context)
        }
    }

    /** Saved as typed; an empty or unreadable value hides costs. */
    fun setPrice(v: String) {
        _state.update { it.copy(price = v) }
        viewModelScope.launch { settings.setPrice(v.toDecimal()?.takeIf { it > 0 }) }
    }
    fun setKey(v: String) = _state.update { it.copy(key = v.trim()) }

    /** An empty key field keeps the stored key, so the URL can change without retyping it. */
    private suspend fun candidate(): ServerConfig? {
        val s = _state.value
        val url = SettingsRepository.normalizeUrl(s.url)
        if (url == null) {
            _messages.tryEmit(UiMessage.Text(R.string.setup_invalid_url))
            return null
        }
        if (!SettingsRepository.isAllowed(url)) {
            _messages.tryEmit(UiMessage.Text(R.string.setup_http_public))
            return null
        }
        val key = s.key.ifBlank { settings.current()?.apiKey.orEmpty() }
        if (key.isBlank()) {
            _messages.tryEmit(UiMessage.Text(R.string.setup_key_missing))
            return null
        }
        if (!SettingsRepository.isValidKey(key)) {
            _messages.tryEmit(UiMessage.Text(R.string.setup_key_invalid))
            return null
        }
        return ServerConfig(url, key)
    }

    fun test() = viewModelScope.launch {
        val cfg = candidate() ?: return@launch
        _state.update { it.copy(busy = true) }
        runCatching { repository.testConnection(cfg) }
            .onSuccess { _messages.tryEmit(UiMessage.Text(R.string.setup_test_ok, listOf(it.version, it.deviceCount))) }
            .onFailure { _messages.tryEmit(UiMessage.Error(it.toAppError())) }
        _state.update { it.copy(busy = false) }
    }

    fun save() = viewModelScope.launch {
        val cfg = candidate() ?: return@launch
        _state.update { it.copy(busy = true) }
        runCatching { repository.testConnection(cfg) }
            .onSuccess {
                settings.save(cfg)
                repository.clearCache()
                live.restart()
                _state.update { s -> s.copy(key = "") }
                loadSystem()
                _messages.tryEmit(UiMessage.Text(R.string.saved))
            }
            .onFailure { _messages.tryEmit(UiMessage.Error(it.toAppError())) }
        _state.update { it.copy(busy = false) }
    }

    fun testNotification() = viewModelScope.launch {
        runCatching { repository.testNotification() }
            .onSuccess { _messages.tryEmit(UiMessage.Text(R.string.settings_ntfy_test_ok)) }
            .onFailure { _messages.tryEmit(UiMessage.Error(it.toAppError())) }
    }

    fun logout() = viewModelScope.launch {
        live.stop()
        settings.clear()
        repository.clearCache()
        _state.update { it.copy(loggedOut = true) }
    }
}
