package com.serverlukas.mystrom.ui.groups

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.serverlukas.mystrom.R
import com.serverlukas.mystrom.api.models.GroupOut
import com.serverlukas.mystrom.api.models.SceneOut
import com.serverlukas.mystrom.data.AppError
import com.serverlukas.mystrom.data.MyStromRepository
import com.serverlukas.mystrom.data.toAppError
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

data class GroupsState(
    val groups: List<GroupOut>? = null,
    val scenes: List<SceneOut>? = null,
    val refreshing: Boolean = false,
    val error: AppError? = null,
)

@HiltViewModel
class GroupsViewModel @Inject constructor(private val repository: MyStromRepository) : ViewModel() {
    private val local = MutableStateFlow(GroupsState())
    private val _messages = MutableSharedFlow<UiMessage>(extraBufferCapacity = 4)
    val messages: SharedFlow<UiMessage> = _messages

    val state: StateFlow<GroupsState> = combine(local, repository.groups, repository.scenes) { l, g, s ->
        l.copy(groups = g, scenes = s)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), GroupsState())

    /** Only a pull by the user shows the spinner; automatic reloads stay quiet. */
    fun refresh(userInitiated: Boolean = false) {
        if (userInitiated) local.update { it.copy(refreshing = true) }
        viewModelScope.launch {
            val error = runCatching {
                repository.refreshGroups()
                repository.refreshScenes()
                if (repository.devices.value == null) repository.refreshDevices()
            }.exceptionOrNull()?.toAppError()
            local.update { it.copy(refreshing = false, error = error) }
        }
    }

    fun switchGroup(group: GroupOut, on: Boolean) = viewModelScope.launch {
        runCatching { repository.switchGroup(group.id, on) }
            .onSuccess { _messages.tryEmit(UiMessage.Text(R.string.group_switched, listOf(group.name, it.okCount, it.results.size))) }
            .onFailure { _messages.tryEmit(UiMessage.Error(it.toAppError())) }
    }

    fun activateScene(scene: SceneOut) = viewModelScope.launch {
        runCatching { repository.activateScene(scene.id) }
            .onSuccess {
                _messages.tryEmit(
                    if (it.failedCount == 0) UiMessage.Text(R.string.scene_activated_msg, listOf(scene.name))
                    else UiMessage.Text(R.string.scene_partial, listOf(scene.name, it.failedCount)),
                )
            }
            .onFailure { _messages.tryEmit(UiMessage.Error(it.toAppError())) }
    }
}
