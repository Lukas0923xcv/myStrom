package com.serverlukas.mystrom.ui.setup

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.serverlukas.mystrom.R
import com.serverlukas.mystrom.api.models.SystemOut
import com.serverlukas.mystrom.data.AppError
import com.serverlukas.mystrom.data.LiveUpdates
import com.serverlukas.mystrom.data.MyStromRepository
import com.serverlukas.mystrom.data.ServerConfig
import com.serverlukas.mystrom.data.SettingsRepository
import com.serverlukas.mystrom.data.toAppError
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class SetupState(
    val url: String = "",
    val key: String = "",
    val busy: Boolean = false,
    val result: SystemOut? = null,
    val error: AppError? = null,
    val inputError: Int? = null,
    val done: Boolean = false,
)

@HiltViewModel
class SetupViewModel @Inject constructor(
    private val settings: SettingsRepository,
    private val repository: MyStromRepository,
    private val live: LiveUpdates,
) : ViewModel() {
    private val _state = MutableStateFlow(SetupState())
    val state: StateFlow<SetupState> = _state

    init {
        viewModelScope.launch {
            settings.current()?.let { cfg -> _state.update { it.copy(url = cfg.baseUrl.removeSuffix("/")) } }
        }
    }

    fun setUrl(v: String) = _state.update { it.copy(url = v, result = null, error = null, inputError = null) }
    fun setKey(v: String) = _state.update { it.copy(key = v.trim(), result = null, error = null, inputError = null) }

    private fun config(): ServerConfig? {
        val s = _state.value
        val url = SettingsRepository.normalizeUrl(s.url)
        val error = when {
            url == null -> R.string.setup_invalid_url
            !SettingsRepository.isAllowed(url) -> R.string.setup_http_public
            s.key.isBlank() -> R.string.setup_key_missing
            !SettingsRepository.isValidKey(s.key) -> R.string.setup_key_invalid
            else -> null
        }
        if (error != null) {
            _state.update { it.copy(inputError = error) }
            return null
        }
        return ServerConfig(url!!, s.key)
    }

    fun test() {
        val cfg = config() ?: return
        _state.update { it.copy(busy = true, error = null, result = null) }
        viewModelScope.launch {
            runCatching { repository.testConnection(cfg) }
                .onSuccess { r -> _state.update { it.copy(busy = false, result = r) } }
                .onFailure { e -> _state.update { it.copy(busy = false, error = e.toAppError()) } }
        }
    }

    /** Saving always tests first, so a typo cannot lock the user into a broken setup. */
    fun save() {
        val cfg = config() ?: return
        _state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            runCatching { repository.testConnection(cfg) }
                .onSuccess {
                    settings.save(cfg)
                    repository.clearCache()
                    live.restart()
                    _state.update { it.copy(busy = false, done = true) }
                }
                .onFailure { e -> _state.update { it.copy(busy = false, error = e.toAppError()) } }
        }
    }
}
