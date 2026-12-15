package com.serverlukas.mystrom.ui.groups

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.serverlukas.mystrom.R
import com.serverlukas.mystrom.ui.common.ConfirmDialog
import com.serverlukas.mystrom.ui.common.DeviceIcon
import com.serverlukas.mystrom.ui.common.LoadingBox
import com.serverlukas.mystrom.ui.common.message

@Composable
fun GroupEditScreen(onBack: () -> Unit, vm: GroupEditViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    EditScaffold(
        s = s,
        title = stringResource(if (s.isNew) R.string.group_new else R.string.group_edit),
        deleteText = stringResource(R.string.delete_group_confirm, s.name),
        vm = vm,
        onBack = onBack,
    ) {
        Text(stringResource(R.string.group_devices), style = MaterialTheme.typography.labelLarge)
        s.devices.forEach { d ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(d.id in s.members, { vm.toggleMember(d.id) })
                Icon(DeviceIcon.of(d.icon).vector, null, Modifier.padding(end = 8.dp))
                Text(d.name)
            }
        }
    }
}

@Composable
fun SceneEditScreen(onBack: () -> Unit, vm: SceneEditViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    EditScaffold(
        s = s,
        title = stringResource(if (s.isNew) R.string.scene_new else R.string.scene_edit),
        deleteText = stringResource(R.string.delete_scene_confirm, s.name),
        vm = vm,
        onBack = onBack,
    ) {
        Text(stringResource(R.string.scene_actions), style = MaterialTheme.typography.labelLarge)
        s.devices.forEach { d ->
            val current = s.sceneStates[d.id]
            Column(Modifier.padding(vertical = 4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(DeviceIcon.of(d.icon).vector, null, Modifier.padding(end = 8.dp))
                    Text(d.name, style = MaterialTheme.typography.bodyLarge)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(current == true, { vm.setDeviceState(d.id, true) }, { Text(stringResource(R.string.scene_device_on)) })
                    FilterChip(current == false, { vm.setDeviceState(d.id, false) }, { Text(stringResource(R.string.scene_device_off)) })
                    FilterChip(current == null, { vm.setDeviceState(d.id, null) }, { Text(stringResource(R.string.scene_device_skip)) })
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EditScaffold(
    s: CollectionEditState,
    title: String,
    deleteText: String,
    vm: CollectionEditViewModel,
    onBack: () -> Unit,
    content: @Composable () -> Unit,
) {
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(s.done) { if (s.done) onBack() }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.action_back)) } },
                actions = {
                    if (!s.isNew) IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Outlined.Delete, stringResource(R.string.action_delete)) }
                },
            )
        },
    ) { padding ->
        if (s.loading) {
            LoadingBox(Modifier.padding(padding))
            return@Scaffold
        }
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(s.name, vm::setName, label = { Text(stringResource(R.string.field_name)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            s.inputError?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error) }
            content()
            s.error?.let { Text(it.message(), color = MaterialTheme.colorScheme.error) }
            Button(onClick = vm::save, enabled = !s.busy, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.action_save)) }
        }
        if (confirmDelete) {
            ConfirmDialog(deleteText, stringResource(R.string.action_delete), { confirmDelete = false; vm.delete() }, { confirmDelete = false })
        }
    }
}
