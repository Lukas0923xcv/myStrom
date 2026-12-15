package com.serverlukas.mystrom.ui.schedules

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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberTimePickerState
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
import com.serverlukas.mystrom.ui.common.HelpText
import com.serverlukas.mystrom.ui.common.LoadingBox
import com.serverlukas.mystrom.ui.common.NumberField
import com.serverlukas.mystrom.ui.common.SelectField
import com.serverlukas.mystrom.ui.common.WeekdayChips
import com.serverlukas.mystrom.ui.common.actionLabel
import com.serverlukas.mystrom.ui.common.message

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScheduleEditScreen(onBack: () -> Unit, vm: ScheduleEditViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    var pickTime by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(s.done) { if (s.done) onBack() }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(if (s.isNew) R.string.schedule_new else R.string.schedule_edit)) },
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
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            OutlinedTextField(s.name, { v -> vm.update { it.copy(name = v) } }, label = { Text(stringResource(R.string.schedule_name)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Text(stringResource(R.string.schedule_target), style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("device" to R.string.target_device, "group" to R.string.target_group, "scene" to R.string.target_scene).forEach { (type, label) ->
                    FilterChip(s.targetType == type, { vm.setTargetType(type) }, { Text(stringResource(label)) })
                }
            }
            val options = when (s.targetType) {
                "device" -> s.names.devices.map { it.id to it.name }
                "group" -> s.names.groups.map { it.id to it.name }
                else -> s.names.scenes.map { it.id to it.name }
            }
            val targetLabel = stringResource(
                when (s.targetType) {
                    "device" -> R.string.target_device
                    "group" -> R.string.target_group
                    else -> R.string.target_scene
                },
            )
            SelectField(targetLabel, options, s.targetId, { v -> vm.update { it.copy(targetId = v) } })
            SelectField(
                stringResource(R.string.schedule_action),
                actionsFor(s.targetType).map { it to actionLabel(it) },
                s.action,
                { v -> vm.update { it.copy(action = v) } },
            )
            if (s.sunSupported) {
                Text(stringResource(R.string.schedule_trigger), style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("time" to R.string.trigger_time, "sunrise" to R.string.trigger_sunrise, "sunset" to R.string.trigger_sunset)
                        .forEach { (t, label) ->
                            FilterChip(s.trigger == t, { vm.update { it.copy(trigger = t) } }, { Text(stringResource(label)) })
                        }
                }
            }
            if (s.trigger == "time") {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(stringResource(R.string.schedule_time), style = MaterialTheme.typography.labelLarge)
                    OutlinedButton(onClick = { pickTime = true }) { Text(s.time, style = MaterialTheme.typography.titleMedium) }
                }
            } else {
                NumberField(
                    s.offset, { v -> vm.update { it.copy(offset = v) } }, stringResource(R.string.schedule_offset),
                    decimals = false, allowNegative = true,
                )
                HelpText(stringResource(R.string.schedule_offset_help))
            }
            Text(stringResource(R.string.schedule_weekdays), style = MaterialTheme.typography.labelLarge)
            WeekdayChips(s.weekdays, vm::toggleDay)
            if (s.trigger == "time") HelpText(stringResource(R.string.schedule_dst_note))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.schedule_enabled), Modifier.weight(1f))
                Switch(s.enabled, { v -> vm.update { it.copy(enabled = v) } })
            }
            s.inputError?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error) }
            s.error?.let { Text(it.message(), color = MaterialTheme.colorScheme.error) }
            Button(onClick = vm::save, enabled = !s.busy, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.action_save)) }
        }
    }
    if (pickTime) {
        val (h, m) = s.time.split(":").map { it.toInt() }
        val state = rememberTimePickerState(initialHour = h, initialMinute = m, is24Hour = true)
        AlertDialog(
            onDismissRequest = { pickTime = false },
            text = { TimePicker(state) },
            confirmButton = {
                TextButton(onClick = {
                    pickTime = false
                    vm.update { it.copy(time = "%02d:%02d".format(state.hour, state.minute)) }
                }) { Text(stringResource(R.string.action_save)) }
            },
            dismissButton = { TextButton(onClick = { pickTime = false }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
    if (confirmDelete) {
        ConfirmDialog(stringResource(R.string.delete_schedule_confirm), stringResource(R.string.action_delete), { confirmDelete = false; vm.delete() }, { confirmDelete = false })
    }
}
