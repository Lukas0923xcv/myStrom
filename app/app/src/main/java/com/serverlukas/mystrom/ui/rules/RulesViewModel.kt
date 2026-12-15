package com.serverlukas.mystrom.ui.rules

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.serverlukas.mystrom.R
import com.serverlukas.mystrom.api.models.DeviceOut
import com.serverlukas.mystrom.api.models.RuleIn
import com.serverlukas.mystrom.api.models.RuleOut
import com.serverlukas.mystrom.api.models.RulePatch
import com.serverlukas.mystrom.data.AppError
import com.serverlukas.mystrom.data.FEATURE_OFFLINE_RECOVERY
import com.serverlukas.mystrom.data.FEATURE_STANDBY_RULE
import com.serverlukas.mystrom.data.MyStromRepository
import com.serverlukas.mystrom.data.toAppError
import com.serverlukas.mystrom.ui.common.toDecimal
import com.serverlukas.mystrom.ui.common.toInput
import com.serverlukas.mystrom.ui.nav.RuleEditRoute
import com.serverlukas.mystrom.ui.overview.UiMessage
import dagger.hilt.android.lifecycle.HiltViewModel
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

data class RulesState(
    val rules: List<RuleOut>? = null,
    val devices: List<DeviceOut> = emptyList(),
    val refreshing: Boolean = false,
    val error: AppError? = null,
)

@HiltViewModel
class RulesViewModel @Inject constructor(private val repository: MyStromRepository) : ViewModel() {
    private val local = MutableStateFlow(RulesState())
    private val _messages = MutableSharedFlow<UiMessage>(extraBufferCapacity = 4)
    val messages: SharedFlow<UiMessage> = _messages

    val state: StateFlow<RulesState> = combine(local, repository.devices) { l, d -> l.copy(devices = d.orEmpty()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), RulesState())

    /** Only a pull by the user shows the spinner; automatic reloads stay quiet. */
    fun refresh(userInitiated: Boolean = false) {
        if (userInitiated) local.update { it.copy(refreshing = true) }
        viewModelScope.launch {
            runCatching {
                if (repository.devices.value == null) repository.refreshDevices()
                repository.rules()
            }
                .onSuccess { r -> local.update { it.copy(refreshing = false, rules = r, error = null) } }
                .onFailure { e -> local.update { it.copy(refreshing = false, error = e.toAppError()) } }
        }
    }

    fun setEnabled(rule: RuleOut, enabled: Boolean) = viewModelScope.launch {
        runCatching { repository.updateRule(rule.id, RulePatch(enabled = enabled)) }
            .onSuccess { u -> local.update { s -> s.copy(rules = s.rules?.map { if (it.id == u.id) u else it }) } }
            .onFailure { _messages.tryEmit(UiMessage.Error(it.toAppError())) }
    }
}

data class RuleEditState(
    val isNew: Boolean = true,
    val loading: Boolean = true,
    val devices: List<DeviceOut> = emptyList(),
    val deviceId: Int? = null,
    val type: String = "finished",
    val name: String = "",
    val powerAbove: String = "",
    val powerBelow: String = "",
    val duration: String = "",
    val temperature: String = "",
    val notify: Boolean = true,
    val switchOff: Boolean = false,
    val priority: Int = 3,
    val cooldown: String = "30",
    val enabled: Boolean = true,
    val notifyRecovery: Boolean = false,
    val types: List<String> = BASE_RULE_TYPES,
    val recoverySupported: Boolean = false,
    val busy: Boolean = false,
    val error: AppError? = null,
    val inputError: Int? = null,
    val done: Boolean = false,
)

val BASE_RULE_TYPES = listOf("finished", "threshold", "temperature", "offline")

@HiltViewModel
class RuleEditViewModel @Inject constructor(
    savedState: SavedStateHandle,
    private val repository: MyStromRepository,
) : ViewModel() {
    private val route = savedState.toRoute<RuleEditRoute>()
    private val id = route.id.takeIf { it > 0 }
    private val _state = MutableStateFlow(RuleEditState())
    val state: StateFlow<RuleEditState> = _state

    init {
        viewModelScope.launch {
            runCatching {
                val devices = repository.devices.value ?: repository.refreshDevices()
                val r = id?.let { repository.rule(it) }
                val features = repository.ensureFeatures()
                val types = BASE_RULE_TYPES + listOfNotNull("standby".takeIf { FEATURE_STANDBY_RULE in features })
                _state.update {
                    val base = it.copy(types = types, recoverySupported = FEATURE_OFFLINE_RECOVERY in features)
                    if (r == null) {
                        base.copy(loading = false, devices = devices, deviceId = route.deviceId.takeIf { d -> d > 0 } ?: devices.firstOrNull()?.id)
                            .withDefaults("finished")
                    } else {
                        base.copy(
                            isNew = false, loading = false, devices = devices, deviceId = r.deviceId, type = r.type.value,
                            notifyRecovery = r.notifyRecovery == true,
                            name = r.name.orEmpty(), powerAbove = r.powerAboveW?.toInput() ?: "",
                            powerBelow = r.powerBelowW?.toInput() ?: "", duration = r.durationMinutes?.toInput() ?: "",
                            temperature = r.temperatureAboveC?.toInput() ?: "", notify = r.notify != false,
                            switchOff = r.switchOff == true, priority = r.priority ?: 3,
                            cooldown = (r.cooldownMinutes ?: 30).toString(), enabled = r.enabled != false,
                        )
                    }
                }
            }.onFailure { e -> _state.update { it.copy(loading = false, error = e.toAppError()) } }
        }
    }

    fun update(change: (RuleEditState) -> RuleEditState) = _state.update { change(it).copy(error = null, inputError = null) }

    /** Sensible starting values, so the form explains itself by example. */
    fun setType(type: String) = update { it.copy(type = type).withDefaults(type) }

    private fun RuleEditState.withDefaults(type: String): RuleEditState = when (type) {
        "finished" -> copy(powerAbove = "20", powerBelow = "5", duration = "5", switchOff = false, notify = true)
        "threshold" -> copy(powerAbove = "1500", powerBelow = "", duration = "30", switchOff = false, notify = true)
        "temperature" -> copy(temperature = "60", switchOff = true, notify = true)
        "standby" -> copy(powerBelow = "5", duration = "15", switchOff = true, notify = false)
        else -> copy(duration = "10", switchOff = false, notify = true)
    }

    fun save() {
        val s = _state.value
        val above = s.powerAbove.toDecimal()
        val below = s.powerBelow.toDecimal()
        val duration = s.duration.toDecimal()
        val temp = s.temperature.toDecimal()
        val missing = when (s.type) {
            "finished" -> above == null || below == null || duration == null
            "threshold" -> above == null || duration == null
            "temperature" -> temp == null
            "standby" -> below == null || duration == null
            else -> duration == null
        }
        val inputError = when {
            s.deviceId == null -> R.string.rule_error_device
            missing -> R.string.rule_error_missing
            s.type == "finished" && below!! >= above!! -> R.string.rule_error_below
            !s.notify && !(s.switchOff && s.type != "offline") -> R.string.rule_error_no_action
            else -> null
        }
        if (inputError != null) return _state.update { it.copy(inputError = inputError) }

        val uses = { field: String ->
            when (s.type) {
                "finished" -> field in setOf("above", "below", "duration")
                "threshold" -> field in setOf("above", "duration")
                "temperature" -> field == "temp"
                "standby" -> field in setOf("below", "duration")
                else -> field == "duration"
            }
        }
        val switchOff = s.switchOff && s.type != "offline"
        val cooldown = s.cooldown.toIntOrNull() ?: 30
        _state.update { it.copy(busy = true) }
        viewModelScope.launch {
            runCatching {
                if (id == null) {
                    repository.createRule(
                        RuleIn(
                            deviceId = s.deviceId!!, type = RuleIn.Type.entries.first { it.value == s.type },
                            name = s.name.trim(), enabled = s.enabled, notify = s.notify, switchOff = switchOff,
                            priority = s.priority, cooldownMinutes = cooldown,
                            powerAboveW = above.takeIf { uses("above") }, powerBelowW = below.takeIf { uses("below") },
                            durationMinutes = duration.takeIf { uses("duration") }, temperatureAboveC = temp.takeIf { uses("temp") },
                            notifyRecovery = s.notifyRecovery && s.type == "offline",
                        ),
                    )
                } else {
                    repository.updateRule(
                        id,
                        RulePatch(
                            name = s.name.trim(), enabled = s.enabled, notify = s.notify, switchOff = switchOff,
                            priority = s.priority, cooldownMinutes = cooldown,
                            powerAboveW = above.takeIf { uses("above") }, powerBelowW = below.takeIf { uses("below") },
                            durationMinutes = duration.takeIf { uses("duration") }, temperatureAboveC = temp.takeIf { uses("temp") },
                            notifyRecovery = (s.notifyRecovery && s.type == "offline").takeIf { s.recoverySupported },
                        ),
                    )
                }
            }
                .onSuccess { _state.update { it.copy(busy = false, done = true) } }
                .onFailure { e -> _state.update { it.copy(busy = false, error = e.toAppError()) } }
        }
    }

    fun delete() {
        val ruleId = id ?: return
        _state.update { it.copy(busy = true) }
        viewModelScope.launch {
            runCatching { repository.deleteRule(ruleId) }
                .onSuccess { _state.update { it.copy(busy = false, done = true) } }
                .onFailure { e -> _state.update { it.copy(busy = false, error = e.toAppError()) } }
        }
    }
}
