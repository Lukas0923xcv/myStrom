package com.serverlukas.mystrom.ui.events

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.CloudQueue
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.PowerSettingsNew
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.serverlukas.mystrom.R
import com.serverlukas.mystrom.api.models.EventOut
import com.serverlukas.mystrom.ui.common.EmptyHint
import com.serverlukas.mystrom.ui.common.ErrorState
import com.serverlukas.mystrom.ui.common.LoadingBox
import com.serverlukas.mystrom.ui.common.SelectField
import com.serverlukas.mystrom.ui.common.dateTime

@StringRes
fun eventTypeLabel(type: String): Int? = when (type) {
    "device_switched" -> R.string.event_type_device_switched
    "device_online" -> R.string.event_type_device_online
    "device_offline" -> R.string.event_type_device_offline
    "rule_triggered" -> R.string.event_type_rule_triggered
    "rule_recovered" -> R.string.event_type_rule_recovered
    "device_added" -> R.string.event_type_device_added
    "device_removed" -> R.string.event_type_device_removed
    "device_host_changed" -> R.string.event_type_device_host_changed
    "scene_activated" -> R.string.event_type_scene_activated
    "schedule_missed" -> R.string.event_type_schedule_missed
    "schedule_failed" -> R.string.event_type_schedule_failed
    "timer_missed" -> R.string.event_type_timer_missed
    "timer_failed" -> R.string.event_type_timer_failed
    "notification_failed" -> R.string.event_type_notification_failed
    else -> null
}

@StringRes
fun sourceLabel(source: String): Int = when (source) {
    "app" -> R.string.source_app
    "schedule" -> R.string.source_schedule
    "timer" -> R.string.source_timer
    "rule" -> R.string.source_rule
    "device" -> R.string.source_device
    else -> R.string.source_system
}

private fun eventIcon(type: String): ImageVector = when {
    type == "device_switched" -> Icons.Outlined.PowerSettingsNew
    type == "device_offline" -> Icons.Outlined.CloudOff
    type == "device_online" -> Icons.Outlined.CloudQueue
    type == "rule_triggered" -> Icons.Outlined.NotificationsActive
    type == "rule_recovered" -> Icons.Outlined.CloudQueue
    type == "scene_activated" -> Icons.Outlined.AutoAwesome
    type.startsWith("schedule") || type.startsWith("timer") -> Icons.Outlined.Schedule
    type.endsWith("failed") -> Icons.Outlined.ErrorOutline
    else -> Icons.Outlined.Info
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EventsScreen(contentPadding: PaddingValues, vm: EventsViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    Scaffold(
        topBar = { TopAppBar(title = { Text(stringResource(R.string.events_title)) }) },
        modifier = Modifier.padding(contentPadding),
    ) { padding ->
        PullToRefreshBox(s.refreshing && s.items != null, { vm.refresh(userInitiated = true) }, Modifier.fillMaxSize().padding(padding)) {
            val items = s.items
            val listState = rememberLazyListState()
            val nearEnd by remember {
                derivedStateOf {
                    val last = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
                    last >= listState.layoutInfo.totalItemsCount - 5
                }
            }
            LaunchedEffect(nearEnd, items?.size) { if (nearEnd) vm.loadMore() }
            LazyColumn(Modifier.fillMaxSize(), state = listState) {
                item { Filters(s, vm) }
                when {
                    items == null && s.error != null -> item { ErrorState(s.error!!, vm::refresh) }
                    items == null -> item { LoadingBox(Modifier.padding(top = 48.dp)) }
                    items.isEmpty() -> item { EmptyHint(stringResource(R.string.events_empty)) }
                    else -> items(items, key = { it.id }) { EventRow(it) }
                }
                if (s.loadingMore) {
                    item { Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() } }
                }
            }
        }
    }
}

@Composable
private fun Filters(s: EventsState, vm: EventsViewModel) {
    val all = stringResource(R.string.filter_all)
    Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        SelectField(
            stringResource(R.string.events_filter_device),
            listOf<Pair<Int?, String>>(null to all) + s.devices.map { it.id to it.name },
            s.deviceFilter,
            vm::setDeviceFilter,
            modifier = Modifier.weight(1f),
        )
        SelectField(
            stringResource(R.string.events_filter_type),
            listOf<Pair<String?, String>>(null to all) + EVENT_TYPES.map { it to stringResource(eventTypeLabel(it)!!) },
            s.typeFilter,
            vm::setTypeFilter,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun EventRow(e: EventOut) {
    // The message already says what happened; the second line adds when and who.
    ListItem(
        leadingContent = { Icon(eventIcon(e.type), null) },
        headlineContent = { Text(e.message) },
        supportingContent = { Text("${dateTime(e.ts)} · ${stringResource(sourceLabel(e.source))}") },
    )
}
