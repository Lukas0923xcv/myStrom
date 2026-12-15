package com.serverlukas.mystrom.ui.device

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.serverlukas.mystrom.R
import com.serverlukas.mystrom.api.models.DeviceOut
import com.serverlukas.mystrom.api.models.DevicePatch
import com.serverlukas.mystrom.data.AppError
import com.serverlukas.mystrom.data.MyStromRepository
import com.serverlukas.mystrom.data.toAppError
import com.serverlukas.mystrom.ui.common.DeviceIcon
import com.serverlukas.mystrom.ui.common.LoadingBox
import com.serverlukas.mystrom.ui.common.message
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class ReorderState(
    val devices: List<DeviceOut>? = null,
    val busy: Boolean = false,
    val error: AppError? = null,
    val done: Boolean = false,
)

@HiltViewModel
class ReorderViewModel @Inject constructor(private val repository: MyStromRepository) : ViewModel() {
    private val _state = MutableStateFlow(ReorderState())
    val state: StateFlow<ReorderState> = _state

    init {
        viewModelScope.launch {
            runCatching { repository.refreshDevices() }
                .onSuccess { d -> _state.update { it.copy(devices = d) } }
                .onFailure { e -> _state.update { it.copy(error = e.toAppError()) } }
        }
    }

    fun move(index: Int, delta: Int) = _state.update { s ->
        val list = s.devices?.toMutableList() ?: return@update s
        val target = index + delta
        if (target !in list.indices) return@update s
        list.add(target, list.removeAt(index))
        s.copy(devices = list)
    }

    /** Steps of 10 leave room; only devices whose position changed are sent. */
    fun save() {
        val list = _state.value.devices ?: return
        _state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            runCatching {
                list.forEachIndexed { i, d ->
                    val order = (i + 1) * 10
                    if (d.sortOrder != order) repository.updateDevice(d.id, DevicePatch(sortOrder = order))
                }
            }
                .onSuccess { _state.update { it.copy(busy = false, done = true) } }
                .onFailure { e -> _state.update { it.copy(busy = false, error = e.toAppError()) } }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReorderScreen(onBack: () -> Unit, vm: ReorderViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    LaunchedEffect(s.done) { if (s.done) onBack() }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.reorder_title)) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.action_back)) } },
            )
        },
    ) { padding ->
        val devices = s.devices
        if (devices == null) {
            if (s.error != null) Text(s.error!!.message(), Modifier.padding(padding).padding(16.dp)) else LoadingBox(Modifier.padding(padding))
            return@Scaffold
        }
        Column(Modifier.fillMaxSize().padding(padding)) {
            LazyColumn(Modifier.weight(1f)) {
                itemsIndexed(devices, key = { _, d -> d.id }) { i, d ->
                    ListItem(
                        leadingContent = { Icon(DeviceIcon.of(d.icon).vector, null) },
                        headlineContent = { Text(d.name) },
                        trailingContent = {
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                IconButton(onClick = { vm.move(i, -1) }, enabled = i > 0) {
                                    Icon(Icons.Outlined.KeyboardArrowUp, stringResource(R.string.cd_move_up, d.name))
                                }
                                IconButton(onClick = { vm.move(i, 1) }, enabled = i < devices.lastIndex) {
                                    Icon(Icons.Outlined.KeyboardArrowDown, stringResource(R.string.cd_move_down, d.name))
                                }
                            }
                        },
                        modifier = Modifier.animateItem(),
                    )
                }
            }
            s.error?.let { Text(it.message(), color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(16.dp)) }
            Button(onClick = vm::save, enabled = !s.busy, modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                Text(stringResource(R.string.action_save))
            }
        }
    }
}
