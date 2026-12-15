package com.serverlukas.mystrom.ui.groups

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.serverlukas.mystrom.R
import com.serverlukas.mystrom.api.models.DeviceOut
import com.serverlukas.mystrom.api.models.GroupIn
import com.serverlukas.mystrom.api.models.SceneAction
import com.serverlukas.mystrom.api.models.SceneIn
import com.serverlukas.mystrom.data.AppError
import com.serverlukas.mystrom.data.MyStromRepository
import com.serverlukas.mystrom.data.toAppError
import com.serverlukas.mystrom.ui.nav.GroupEditRoute
import com.serverlukas.mystrom.ui.nav.SceneEditRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Shared editor state for groups and scenes. A group stores which devices
 * belong to it; a scene stores on/off per device (absent = "do not change").
 */
data class CollectionEditState(
    val isNew: Boolean = true,
    val loading: Boolean = true,
    val name: String = "",
    val devices: List<DeviceOut> = emptyList(),
    val members: Set<Int> = emptySet(),
    val sceneStates: Map<Int, Boolean> = emptyMap(),
    val busy: Boolean = false,
    val error: AppError? = null,
    val inputError: Int? = null,
    val done: Boolean = false,
)

abstract class CollectionEditViewModel(protected val repository: MyStromRepository) : ViewModel() {
    protected val _state = MutableStateFlow(CollectionEditState())
    val state: StateFlow<CollectionEditState> = _state

    protected suspend fun devices(): List<DeviceOut> = repository.devices.value ?: repository.refreshDevices()

    fun setName(v: String) = _state.update { it.copy(name = v, inputError = null, error = null) }

    protected fun run(block: suspend () -> Unit) {
        if (_state.value.name.isBlank()) {
            _state.update { it.copy(inputError = R.string.group_name_missing) }
            return
        }
        _state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            runCatching { block() }
                .onSuccess { _state.update { it.copy(busy = false, done = true) } }
                .onFailure { e -> _state.update { it.copy(busy = false, error = e.toAppError()) } }
        }
    }

    abstract fun save()
    abstract fun delete()
}

@HiltViewModel
class GroupEditViewModel @Inject constructor(
    savedState: SavedStateHandle,
    repository: MyStromRepository,
) : CollectionEditViewModel(repository) {
    private val id = savedState.toRoute<GroupEditRoute>().id.takeIf { it > 0 }

    init {
        viewModelScope.launch {
            runCatching {
                val devices = devices()
                val group = id?.let { gid -> (repository.groups.value ?: repository.refreshGroups()).first { it.id == gid } }
                _state.update {
                    it.copy(
                        isNew = id == null, loading = false, devices = devices,
                        name = group?.name ?: "", members = group?.deviceIds?.toSet() ?: emptySet(),
                    )
                }
            }.onFailure { e -> _state.update { it.copy(loading = false, error = e.toAppError()) } }
        }
    }

    fun toggleMember(deviceId: Int) = _state.update {
        it.copy(members = if (deviceId in it.members) it.members - deviceId else it.members + deviceId)
    }

    override fun save() = run {
        val s = _state.value
        // Keep the overview's device order inside the group.
        val ordered = s.devices.map { it.id }.filter { it in s.members }
        repository.saveGroup(id, GroupIn(name = s.name.trim(), deviceIds = ordered))
    }

    override fun delete() = run { id?.let { repository.deleteGroup(it) } }
}

@HiltViewModel
class SceneEditViewModel @Inject constructor(
    savedState: SavedStateHandle,
    repository: MyStromRepository,
) : CollectionEditViewModel(repository) {
    private val id = savedState.toRoute<SceneEditRoute>().id.takeIf { it > 0 }

    init {
        viewModelScope.launch {
            runCatching {
                val devices = devices()
                val scene = id?.let { sid -> (repository.scenes.value ?: repository.refreshScenes()).first { it.id == sid } }
                _state.update {
                    it.copy(
                        isNew = id == null, loading = false, devices = devices, name = scene?.name ?: "",
                        sceneStates = scene?.actions?.associate { a -> a.deviceId to a.relay } ?: emptyMap(),
                    )
                }
            }.onFailure { e -> _state.update { it.copy(loading = false, error = e.toAppError()) } }
        }
    }

    /** null = leave this device alone. */
    fun setDeviceState(deviceId: Int, relay: Boolean?) = _state.update {
        it.copy(sceneStates = if (relay == null) it.sceneStates - deviceId else it.sceneStates + (deviceId to relay))
    }

    override fun save() = run {
        val s = _state.value
        repository.saveScene(id, SceneIn(name = s.name.trim(), actions = s.sceneStates.map { (d, r) -> SceneAction(d, r) }))
    }

    override fun delete() = run { id?.let { repository.deleteScene(it) } }
}
