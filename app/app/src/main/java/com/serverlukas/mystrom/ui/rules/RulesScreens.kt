package com.serverlukas.mystrom.ui.rules

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.serverlukas.mystrom.R
import com.serverlukas.mystrom.ui.common.CollectMessages
import com.serverlukas.mystrom.ui.common.ConfirmDialog
import com.serverlukas.mystrom.ui.common.EmptyHint
import com.serverlukas.mystrom.ui.common.ErrorState
import com.serverlukas.mystrom.ui.common.HelpText
import com.serverlukas.mystrom.ui.common.LoadingBox
import com.serverlukas.mystrom.ui.common.NumberField
import com.serverlukas.mystrom.ui.common.OnResume
import com.serverlukas.mystrom.ui.common.SectionTitle
import com.serverlukas.mystrom.ui.common.SelectField
import com.serverlukas.mystrom.ui.common.dateTime
import com.serverlukas.mystrom.ui.common.message
import com.serverlukas.mystrom.ui.common.ruleStatusLabel
import com.serverlukas.mystrom.ui.common.ruleSummary
import com.serverlukas.mystrom.ui.common.ruleTypeLabel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RulesScreen(onEditRule: (Int) -> Unit, contentPadding: PaddingValues, vm: RulesViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    CollectMessages(vm.messages, snackbar)
    OnResume(vm::refresh)
    Scaffold(
        topBar = { TopAppBar(title = { Text(stringResource(R.string.rules_title)) }) },
        floatingActionButton = {
            val label = stringResource(R.string.rule_new)
            ExtendedFloatingActionButton(
                onClick = { onEditRule(0) },
                icon = { Icon(Icons.Outlined.Add, null) },
                text = { Text(label) },
                // Material hides the label from accessibility services; name the button explicitly.
                modifier = Modifier.semantics { contentDescription = label },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
        modifier = Modifier.padding(contentPadding),
    ) { padding ->
        val rules = s.rules
        PullToRefreshBox(s.refreshing && rules != null, { vm.refresh(userInitiated = true) }, Modifier.fillMaxSize().padding(padding)) {
            when {
                rules == null && s.error != null -> ErrorState(s.error!!, vm::refresh)
                rules == null -> LoadingBox()
                rules.isEmpty() -> LazyColumn(Modifier.fillMaxSize()) { item { EmptyHint(stringResource(R.string.rule_empty)) } }
                else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 96.dp)) {
                    // Grouped by device, in the overview's order.
                    s.devices.forEach { device ->
                        val forDevice = rules.filter { it.deviceId == device.id }
                        if (forDevice.isEmpty()) return@forEach
                        item(key = "d${device.id}") { SectionTitle(device.name) }
                        items(forDevice, key = { "r${it.id}" }) { rule ->
                            ListItem(
                                headlineContent = { Text(rule.name?.takeIf { it.isNotBlank() } ?: ruleTypeLabel(rule.type.value)) },
                                supportingContent = {
                                    Column {
                                        Text(ruleSummary(rule))
                                        val status = ruleStatusLabel(rule.status)
                                        Text(
                                            rule.lastTriggeredAt?.let { "$status · " + stringResource(R.string.rule_last, dateTime(it)) } ?: status,
                                            style = MaterialTheme.typography.bodySmall,
                                        )
                                    }
                                },
                                trailingContent = { Switch(rule.enabled != false, { vm.setEnabled(rule, it) }) },
                                modifier = Modifier.clickable { onEditRule(rule.id) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun RuleEditScreen(onBack: () -> Unit, vm: RuleEditViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(s.done) { if (s.done) onBack() }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(if (s.isNew) R.string.rule_new else R.string.rule_edit)) },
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
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            SelectField(
                stringResource(R.string.rule_device), s.devices.map { it.id to it.name }, s.deviceId,
                { v -> vm.update { it.copy(deviceId = v) } }, enabled = s.isNew,
            )
            Text(stringResource(R.string.rule_type), style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                s.types.forEach { t ->
                    FilterChip(s.type == t, { if (s.isNew) vm.setType(t) }, { Text(ruleTypeLabel(t)) }, enabled = s.isNew || s.type == t)
                }
            }
            Card(Modifier.fillMaxWidth()) {
                Text(
                    stringResource(
                        when (s.type) {
                            "finished" -> R.string.rule_finished_explain
                            "threshold" -> R.string.rule_threshold_explain
                            "temperature" -> R.string.rule_temperature_explain
                            "standby" -> R.string.rule_standby_explain
                            else -> R.string.rule_offline_explain
                        },
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(12.dp),
                )
            }
            when (s.type) {
                "finished" -> {
                    Field(s.powerAbove, { v -> vm.update { it.copy(powerAbove = v) } }, R.string.rule_finished_a, R.string.rule_finished_a_help)
                    Field(s.powerBelow, { v -> vm.update { it.copy(powerBelow = v) } }, R.string.rule_finished_b, R.string.rule_finished_b_help)
                    Field(s.duration, { v -> vm.update { it.copy(duration = v) } }, R.string.rule_finished_c, R.string.rule_finished_c_help)
                }
                "threshold" -> {
                    Field(s.powerAbove, { v -> vm.update { it.copy(powerAbove = v) } }, R.string.rule_threshold_x, R.string.rule_threshold_x_help)
                    Field(s.duration, { v -> vm.update { it.copy(duration = v) } }, R.string.rule_threshold_y, R.string.rule_threshold_y_help)
                }
                "temperature" ->
                    Field(s.temperature, { v -> vm.update { it.copy(temperature = v) } }, R.string.rule_temperature_x, R.string.rule_temperature_x_help)
                "standby" -> {
                    Field(s.powerBelow, { v -> vm.update { it.copy(powerBelow = v) } }, R.string.rule_standby_x, R.string.rule_standby_x_help)
                    Field(s.duration, { v -> vm.update { it.copy(duration = v) } }, R.string.rule_standby_y, R.string.rule_standby_y_help)
                }
                else ->
                    Field(s.duration, { v -> vm.update { it.copy(duration = v) } }, R.string.rule_offline_x, R.string.rule_offline_x_help)
            }
            OutlinedTextField(s.name, { v -> vm.update { it.copy(name = v) } }, label = { Text(stringResource(R.string.rule_name)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            HelpText(stringResource(R.string.rule_name_help))
            SwitchRow(stringResource(R.string.rule_notify), stringResource(R.string.rule_notify_help), s.notify) { v -> vm.update { it.copy(notify = v) } }
            if (s.type == "offline" && s.recoverySupported && s.notify) {
                SwitchRow(stringResource(R.string.rule_recovery), stringResource(R.string.rule_recovery_help), s.notifyRecovery) { v ->
                    vm.update { it.copy(notifyRecovery = v) }
                }
            }
            if (s.type != "offline") {
                SwitchRow(stringResource(R.string.rule_switch_off), stringResource(R.string.rule_switch_off_help), s.switchOff) { v -> vm.update { it.copy(switchOff = v) } }
            }
            if (s.notify) {
                SelectField(
                    stringResource(R.string.rule_priority),
                    listOf(
                        1 to stringResource(R.string.rule_priority_1), 2 to stringResource(R.string.rule_priority_2),
                        3 to stringResource(R.string.rule_priority_3), 4 to stringResource(R.string.rule_priority_4),
                        5 to stringResource(R.string.rule_priority_5),
                    ),
                    s.priority,
                    { v -> vm.update { it.copy(priority = v) } },
                )
            }
            Field(s.cooldown, { v -> vm.update { it.copy(cooldown = v) } }, R.string.rule_cooldown, R.string.rule_cooldown_help, decimals = false)
            SwitchRow(stringResource(R.string.rule_enabled), null, s.enabled) { v -> vm.update { it.copy(enabled = v) } }
            s.inputError?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error) }
            s.error?.let { Text(it.message(), color = MaterialTheme.colorScheme.error) }
            Button(onClick = vm::save, enabled = !s.busy, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.action_save)) }
        }
    }
    if (confirmDelete) {
        ConfirmDialog(stringResource(R.string.delete_rule_confirm), stringResource(R.string.action_delete), { confirmDelete = false; vm.delete() }, { confirmDelete = false })
    }
}

@Composable
private fun Field(value: String, onValue: (String) -> Unit, label: Int, help: Int, decimals: Boolean = true) {
    NumberField(value, onValue, stringResource(label), decimals = decimals)
    HelpText(stringResource(help))
}

@Composable
private fun SwitchRow(title: String, help: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            help?.let { HelpText(it) }
        }
        Switch(checked, onChange)
    }
}
