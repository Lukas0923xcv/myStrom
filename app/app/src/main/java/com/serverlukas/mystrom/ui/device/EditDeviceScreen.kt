package com.serverlukas.mystrom.ui.device

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.serverlukas.mystrom.R
import com.serverlukas.mystrom.ui.common.ConfirmDialog
import com.serverlukas.mystrom.ui.common.DeviceIcon
import com.serverlukas.mystrom.ui.common.HelpText
import com.serverlukas.mystrom.ui.common.LoadingBox
import com.serverlukas.mystrom.ui.common.message

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun EditDeviceScreen(onBack: () -> Unit, onDeleted: () -> Unit, vm: EditDeviceViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(s.saved) { if (s.saved) onBack() }
    LaunchedEffect(s.deleted) { if (s.deleted) onDeleted() }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.edit_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.action_back)) }
                },
            )
        },
    ) { padding ->
        val device = s.device
        if (device == null) {
            if (s.error != null) Text(s.error!!.message(), Modifier.padding(padding).padding(16.dp)) else LoadingBox(Modifier.padding(padding))
            return@Scaffold
        }
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(s.name, { v -> vm.update { it.copy(name = v) } }, label = { Text(stringResource(R.string.field_name)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(s.category, { v -> vm.update { it.copy(category = v) } }, label = { Text(stringResource(R.string.field_category)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Text(stringResource(R.string.field_icon), style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DeviceIcon.entries.forEach { icon ->
                    FilterChip(
                        selected = s.icon == icon.key,
                        onClick = { vm.update { it.copy(icon = icon.key) } },
                        label = { Text(stringResource(icon.label)) },
                        leadingIcon = { Icon(icon.vector, null) },
                    )
                }
            }
            OutlinedTextField(
                s.autoOff, { v -> vm.update { it.copy(autoOff = v.filter(Char::isDigit).take(4)) } },
                label = { Text(stringResource(R.string.field_auto_off)) }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth(),
            )
            HelpText(stringResource(R.string.field_auto_off_help))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(s.host, { v -> vm.update { it.copy(host = v) } }, label = { Text(stringResource(R.string.field_host)) }, singleLine = true, modifier = Modifier.weight(3f))
                OutlinedTextField(
                    s.port, { v -> vm.update { it.copy(port = v.filter(Char::isDigit).take(5)) } },
                    label = { Text(stringResource(R.string.field_port)) }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f),
                )
            }
            OutlinedTextField(
                s.token, { v -> vm.update { it.copy(token = v, removeToken = false) } },
                label = { Text(stringResource(R.string.field_token)) },
                supportingText = if (device.hasToken) ({ Text(stringResource(R.string.field_token_keep)) }) else null,
                singleLine = true, visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth(),
            )
            if (device.hasToken) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(s.removeToken, { v -> vm.update { it.copy(removeToken = v, token = "") } })
                    Text(stringResource(R.string.field_token_remove))
                }
            }
            s.error?.let { Text(it.message(), color = MaterialTheme.colorScheme.error) }
            Button(onClick = vm::save, enabled = !s.busy, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.action_save)) }
            OutlinedButton(
                onClick = { confirmDelete = true },
                enabled = !s.busy,
                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.delete_device)) }
        }
        if (confirmDelete) {
            ConfirmDialog(
                text = stringResource(R.string.delete_device_confirm, device.name),
                confirmLabel = stringResource(R.string.action_delete),
                onConfirm = { confirmDelete = false; vm.delete() },
                onDismiss = { confirmDelete = false },
            )
        }
    }
}
