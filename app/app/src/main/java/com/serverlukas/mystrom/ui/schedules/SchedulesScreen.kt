package com.serverlukas.mystrom.ui.schedules

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.serverlukas.mystrom.R
import com.serverlukas.mystrom.api.models.TimerOut
import com.serverlukas.mystrom.ui.common.CollectMessages
import com.serverlukas.mystrom.ui.common.EmptyHint
import com.serverlukas.mystrom.ui.common.ErrorState
import com.serverlukas.mystrom.ui.common.Fmt
import com.serverlukas.mystrom.ui.common.LoadingBox
import com.serverlukas.mystrom.ui.common.Names
import com.serverlukas.mystrom.ui.common.NumberField
import com.serverlukas.mystrom.ui.common.OnResume
import com.serverlukas.mystrom.ui.common.SectionTitle
import com.serverlukas.mystrom.ui.common.SelectField
import com.serverlukas.mystrom.ui.common.actionLabel
import com.serverlukas.mystrom.ui.common.dateTime
import com.serverlukas.mystrom.ui.common.scheduleSummary

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SchedulesScreen(
    onEditSchedule: (Int) -> Unit,
    contentPadding: PaddingValues,
    vm: SchedulesViewModel = hiltViewModel(),
) {
    val s by vm.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    var timerDialog by rememberSaveable { mutableStateOf(false) }
    CollectMessages(vm.messages, snackbar)
    OnResume(vm::refresh)
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.schedules_title)) },
                actions = { IconButton(onClick = { timerDialog = true }) { Icon(Icons.Outlined.Timer, stringResource(R.string.timer_new)) } },
            )
        },
        floatingActionButton = {
            val label = stringResource(R.string.schedule_new)
            ExtendedFloatingActionButton(
                onClick = { onEditSchedule(0) },
                // Material hides the label from accessibility services; name the button explicitly.
                modifier = Modifier.semantics { contentDescription = label },
                icon = { Icon(Icons.Outlined.Add, null) },
                text = { Text(stringResource(R.string.schedule_new)) },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
        modifier = Modifier.padding(contentPadding),
    ) { padding ->
        val schedules = s.schedules
        PullToRefreshBox(s.refreshing && schedules != null, { vm.refresh(userInitiated = true) }, Modifier.fillMaxSize().padding(padding)) {
            when {
                schedules == null && s.error != null -> ErrorState(s.error!!, vm::refresh)
                schedules == null -> LoadingBox()
                else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 96.dp)) {
                    item { SectionTitle(stringResource(R.string.timers_section)) }
                    if (s.timers.isEmpty()) item { EmptyHint(stringResource(R.string.timer_none)) }
                    items(s.timers, key = { "t${it.id}" }) { TimerItem(it, s.names, vm::cancelTimer) }
                    item { SectionTitle(stringResource(R.string.schedules_section)) }
                    if (schedules.isEmpty()) item { EmptyHint(stringResource(R.string.schedule_none)) }
                    items(schedules, key = { "s${it.id}" }) { schedule ->
                        ListItem(
                            headlineContent = { Text(scheduleSummary(schedule, s.names)) },
                            supportingContent = {
                                Text(
                                    schedule.nextRunAt?.let { stringResource(R.string.schedule_next, dateTime(it)) }
                                        ?: stringResource(R.string.schedule_disabled),
                                )
                            },
                            trailingContent = { Switch(schedule.enabled, { vm.setEnabled(schedule, it) }) },
                            modifier = Modifier.clickable { onEditSchedule(schedule.id) },
                        )
                    }
                }
            }
        }
    }
    if (timerDialog) {
        TimerDialog(
            names = s.names,
            onDismiss = { timerDialog = false },
            onCreate = { type, id, action, minutes ->
                timerDialog = false
                vm.createTimer(type, id, action, minutes)
            },
        )
    }
}

@Composable
private fun TimerItem(timer: TimerOut, names: Names, onCancel: (TimerOut) -> Unit) {
    val target = names.of(timer.targetType.value, timer.targetId) ?: stringResource(R.string.unknown_target)
    val kind = stringResource(if (timer.kind == TimerOut.Kind.AUTO_OFF) R.string.timer_kind_auto_off else R.string.timer_kind_oneshot)
    ListItem(
        // Timers can run past midnight, so say which day ("Morgen, 00:03").
        headlineContent = { Text(stringResource(R.string.timer_summary, target, actionLabel(timer.action.value), dateTime(timer.dueAt))) },
        supportingContent = { Text(kind) },
        trailingContent = { IconButton(onClick = { onCancel(timer) }) { Icon(Icons.Outlined.Close, stringResource(R.string.cd_cancel_timer)) } },
    )
}

/** "Switch off in ..." for any device or group, without opening the device first. */
@Composable
fun TimerDialog(names: Names, onDismiss: () -> Unit, onCreate: (String, Int, String, Int) -> Unit) {
    val targets = names.devices.map { "device:${it.id}" to it.name } + names.groups.map { "group:${it.id}" to it.name }
    var target by rememberSaveable { mutableStateOf(targets.firstOrNull()?.first) }
    var action by rememberSaveable { mutableStateOf("off") }
    var minutes by rememberSaveable { mutableStateOf("30") }
    val isGroup = target?.startsWith("group") == true
    val actions = listOf("off", "on") + if (isGroup) emptyList() else listOf("toggle")
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.timer_dialog_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SelectField(stringResource(R.string.timer_target), targets, target, { target = it })
                SelectField(stringResource(R.string.schedule_action), actions.map { it to actionLabel(it) }, action, { action = it })
                NumberField(minutes, { minutes = it }, stringResource(R.string.timer_minutes), decimals = false)
            }
        },
        confirmButton = {
            val m = minutes.toIntOrNull()
            TextButton(
                enabled = target != null && m != null && m in 1..1440,
                onClick = {
                    val (type, id) = target!!.split(":")
                    onCreate(type, id.toInt(), if (isGroup && action == "toggle") "off" else action, m!!)
                },
            ) { Text(stringResource(R.string.action_save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}
