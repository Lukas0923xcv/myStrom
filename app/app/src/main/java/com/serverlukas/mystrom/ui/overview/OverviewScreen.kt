package com.serverlukas.mystrom.ui.overview

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Badge
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.serverlukas.mystrom.R
import com.serverlukas.mystrom.api.models.DeviceOut
import com.serverlukas.mystrom.api.models.GroupOut
import com.serverlukas.mystrom.api.models.SceneOut
import com.serverlukas.mystrom.ui.common.Banner
import com.serverlukas.mystrom.ui.common.DeviceIcon
import com.serverlukas.mystrom.ui.common.ErrorState
import com.serverlukas.mystrom.ui.common.LoadingBox
import com.serverlukas.mystrom.ui.common.OnResume
import com.serverlukas.mystrom.ui.common.SectionTitle
import com.serverlukas.mystrom.ui.common.message
import com.serverlukas.mystrom.ui.common.watts
import com.serverlukas.mystrom.ui.common.cost
import com.serverlukas.mystrom.ui.common.kwh

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OverviewScreen(
    onDevice: (Int) -> Unit,
    onAddDevice: () -> Unit,
    onSettings: () -> Unit,
    onReorder: () -> Unit,
    onEnergy: () -> Unit,
    contentPadding: PaddingValues = PaddingValues(),
    vm: OverviewViewModel = hiltViewModel(),
) {
    val s by vm.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    OnResume(vm::refresh)
    val res = LocalResources.current
    LaunchedEffect(Unit) {
        vm.messages.collect { msg ->
            val text = when (msg) {
                is UiMessage.Error -> msg.error.message(res)
                is UiMessage.Text -> res.getString(msg.res, *msg.args.toTypedArray())
            }
            snackbar.showSnackbar(text)
        }
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.nav_overview)) },
                actions = {
                    IconButton(onClick = onAddDevice) {
                        Icon(Icons.Outlined.Add, stringResource(R.string.overview_add_device))
                    }
                    IconButton(onClick = onSettings) {
                        Icon(Icons.Outlined.Settings, stringResource(R.string.cd_settings))
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
        modifier = Modifier.padding(contentPadding),
    ) { padding ->
        val devices = s.devices
        PullToRefreshBox(
            isRefreshing = s.refreshing && devices != null,
            onRefresh = { vm.refresh(userInitiated = true) },
            modifier = Modifier.fillMaxSize().padding(padding),
        ) {
            when {
                devices == null && s.loadError != null -> ErrorState(s.loadError!!, vm::refresh)
                devices == null -> LoadingBox()
                else -> DeviceList(s, devices, onDevice, onAddDevice, onReorder, onEnergy, vm)
            }
        }
    }
}

@Composable
private fun DeviceList(
    s: OverviewState,
    devices: List<DeviceOut>,
    onDevice: (Int) -> Unit,
    onAddDevice: () -> Unit,
    onReorder: () -> Unit,
    onEnergy: () -> Unit,
    vm: OverviewViewModel,
) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        if (!s.liveOk) item { Banner(stringResource(R.string.live_disconnected)) }
        s.loadError?.let { error -> item { Banner(error.message()) } }
        if (s.groups.isNotEmpty() || s.scenes.isNotEmpty()) {
            item { SectionTitle(stringResource(R.string.overview_quick)) }
            item { QuickActions(s.groups, s.scenes, vm::switchGroup, vm::activateScene) }
        }
        item {
            val total = devices.mapNotNull { it.state.powerW }.sum()
            val todayTotal = devices.mapNotNull { s.totals[it.id]?.todayKwh }.takeIf { it.isNotEmpty() }?.sum()
            Row(verticalAlignment = Alignment.CenterVertically) {
                SectionTitle(stringResource(R.string.overview_devices), Modifier.weight(1f))
                if (devices.isNotEmpty()) {
                    val text = if (todayTotal == null) {
                        stringResource(R.string.overview_total_power, watts(total))
                    } else {
                        val today = listOfNotNull(kwh(todayTotal), cost(todayTotal, s.priceRp)).joinToString(" · ")
                        stringResource(R.string.overview_total_today, watts(total), today)
                    }
                    val openLabel = stringResource(R.string.cd_open_energy)
                    Text(
                        text,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .padding(end = 8.dp, top = 12.dp)
                            .clickable(onClickLabel = openLabel, onClick = onEnergy)
                            .padding(8.dp),
                    )
                }
            }
        }
        if (devices.isEmpty()) {
            item {
                Column(
                    Modifier.fillMaxWidth().padding(32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(stringResource(R.string.overview_empty), style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(R.string.overview_empty_hint))
                    Button(onClick = onAddDevice) { Text(stringResource(R.string.overview_add_device)) }
                }
            }
        }
        items(devices, key = { it.id }) { device ->
            DeviceCard(
                device = device,
                todayKwh = s.totals[device.id]?.todayKwh,
                busy = device.id in s.busyDevices,
                onClick = { onDevice(device.id) },
                onToggle = { vm.toggle(device) },
            )
        }
        if (devices.size > 1) {
            item {
                TextButton(onClick = onReorder, modifier = Modifier.padding(horizontal = 8.dp)) {
                    Text(stringResource(R.string.overview_reorder))
                }
            }
        }
    }
}

@Composable
private fun QuickActions(
    groups: List<GroupOut>,
    scenes: List<SceneOut>,
    onGroup: (GroupOut, Boolean) -> Unit,
    onScene: (SceneOut) -> Unit,
) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(groups, key = { "g${it.id}" }) { g ->
            Card {
                Column(Modifier.padding(12.dp)) {
                    Text(g.name, style = MaterialTheme.typography.titleSmall, maxLines = 1)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { onGroup(g, true) }) { Text(stringResource(R.string.action_on)) }
                        OutlinedButton(onClick = { onGroup(g, false) }) { Text(stringResource(R.string.action_off)) }
                    }
                }
            }
        }
        items(scenes, key = { "s${it.id}" }) { scene ->
            AssistChip(
                onClick = { onScene(scene) },
                label = { Text(scene.name) },
                leadingIcon = { Icon(Icons.Outlined.AutoAwesome, null) },
                modifier = Modifier.padding(top = 20.dp),
            )
        }
    }
}

@Composable
fun DeviceCard(device: DeviceOut, todayKwh: Double?, busy: Boolean, onClick: () -> Unit, onToggle: () -> Unit) {
    val online = device.state.online != false
    val switchLabel = stringResource(R.string.cd_device_switch, device.name)
    ElevatedCard(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).clickable(onClick = onClick),
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(
                DeviceIcon.of(device.icon).vector,
                contentDescription = null,
                tint = if (device.state.relay == true) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(32.dp),
            )
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        device.name,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (!online) {
                        Spacer(Modifier.width(8.dp))
                        Badge(containerColor = MaterialTheme.colorScheme.error) {
                            Text(stringResource(R.string.badge_offline))
                        }
                    }
                }
                val sub = listOfNotNull(
                    device.category,
                    if (online) watts(device.state.powerW) else null,
                    todayKwh?.let { stringResource(R.string.today_short, kwh(it)) },
                )
                if (sub.isNotEmpty()) {
                    Text(
                        sub.joinToString(" · "),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Box(contentAlignment = Alignment.Center) {
                Switch(
                    checked = device.state.relay == true,
                    onCheckedChange = { onToggle() },
                    enabled = online && !busy,
                    modifier = Modifier.semantics { contentDescription = switchLabel },
                )
                if (busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            }
        }
    }
}
