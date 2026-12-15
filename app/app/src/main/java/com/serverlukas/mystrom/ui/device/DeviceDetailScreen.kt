package com.serverlukas.mystrom.ui.device

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.serverlukas.mystrom.R
import com.serverlukas.mystrom.api.models.DeviceOut
import com.serverlukas.mystrom.api.models.HistoryOut
import com.serverlukas.mystrom.api.models.TimerOut
import com.serverlukas.mystrom.data.HistoryRange
import com.serverlukas.mystrom.ui.common.DeviceIcon
import com.serverlukas.mystrom.ui.common.EmptyHint
import com.serverlukas.mystrom.ui.common.ErrorState
import com.serverlukas.mystrom.ui.common.Fmt
import com.serverlukas.mystrom.ui.common.LineChart
import com.serverlukas.mystrom.ui.common.LoadingBox
import com.serverlukas.mystrom.ui.common.Names
import com.serverlukas.mystrom.ui.common.OnResume
import com.serverlukas.mystrom.ui.common.ruleSummary
import com.serverlukas.mystrom.ui.common.ruleTypeLabel
import com.serverlukas.mystrom.ui.common.scheduleSummary
import com.serverlukas.mystrom.ui.common.SectionTitle
import com.serverlukas.mystrom.ui.common.celsius
import com.serverlukas.mystrom.ui.common.cost
import com.serverlukas.mystrom.ui.common.dateTime
import com.serverlukas.mystrom.ui.common.kwh
import com.serverlukas.mystrom.ui.common.message
import com.serverlukas.mystrom.ui.common.watts
import com.serverlukas.mystrom.ui.overview.UiMessage
import java.time.temporal.IsoFields

/** Navigation targets that only exist once the matching screens are in the app. */
class DetailLinks(
    val onSchedule: ((scheduleId: Int) -> Unit)? = null,
    val onRule: ((ruleId: Int) -> Unit)? = null,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DeviceDetailScreen(
    onBack: () -> Unit,
    onEdit: (Int) -> Unit,
    links: DetailLinks = DetailLinks(),
    vm: DeviceDetailViewModel = hiltViewModel(),
) {
    val s by vm.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    OnResume(vm::refresh)
    val res = LocalResources.current
    LaunchedEffect(Unit) {
        vm.messages.collect { msg ->
            snackbar.showSnackbar(
                when (msg) {
                    is UiMessage.Error -> msg.error.message(res)
                    is UiMessage.Text -> res.getString(msg.res, *msg.args.toTypedArray())
                },
            )
        }
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(s.device?.name ?: "") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.action_back))
                    }
                },
                actions = {
                    IconButton(onClick = { onEdit(vm.deviceId) }) {
                        Icon(Icons.Outlined.Edit, stringResource(R.string.action_edit))
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        val device = s.device
        PullToRefreshBox(
            isRefreshing = s.refreshing && device != null,
            onRefresh = { vm.refresh(userInitiated = true) },
            modifier = Modifier.fillMaxSize().padding(padding),
        ) {
            when {
                device == null && s.loadError != null -> ErrorState(s.loadError!!, vm::refresh)
                device == null -> LoadingBox()
                else -> DetailContent(s, device, vm, links)
            }
        }
    }
}

@Composable
private fun DetailContent(s: DetailState, device: DeviceOut, vm: DeviceDetailViewModel, links: DetailLinks) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 32.dp)) {
        item { StatusCard(s, device, vm::toggle) }
        item {
            SectionTitle(stringResource(R.string.detail_live))
            LiveChart(s.live)
        }
        item {
            val ctx = LocalContext.current
            HistorySection(s.history, s.priceRp, vm::setRange, vm::shiftPeriod) { data -> shareHistoryCsv(ctx, device.name, data) }
        }
        item { SectionTitle(stringResource(R.string.detail_timers)) }
        if (s.timers.isEmpty()) item { EmptyHint(stringResource(R.string.timer_none)) }
        items(s.timers, key = { "t${it.id}" }) { TimerRow(it, vm::cancelTimer) }
        item { QuickTimers(device, vm::switchOffIn) }
        if (links.onSchedule != null) {
            item { SectionHeaderWithAdd(stringResource(R.string.detail_schedules), stringResource(R.string.detail_add_schedule)) { links.onSchedule.invoke(0) } }
            if (s.schedules.isEmpty()) item { EmptyHint(stringResource(R.string.none)) }
            items(s.schedules, key = { "s${it.id}" }) { schedule ->
                ListItem(
                    headlineContent = { Text(scheduleSummary(schedule, Names(listOf(device)))) },
                    supportingContent = {
                        Text(
                            schedule.nextRunAt?.let { stringResource(R.string.schedule_next, dateTime(it)) }
                                ?: stringResource(R.string.schedule_disabled),
                        )
                    },
                    modifier = Modifier.clickable { links.onSchedule.invoke(schedule.id) },
                )
            }
        }
        if (links.onRule != null) {
            item { SectionHeaderWithAdd(stringResource(R.string.detail_rules), stringResource(R.string.detail_add_rule)) { links.onRule.invoke(0) } }
            if (s.rules.isEmpty()) item { EmptyHint(stringResource(R.string.none)) }
            items(s.rules, key = { "r${it.id}" }) { rule ->
                ListItem(
                    headlineContent = { Text(rule.name?.takeIf { it.isNotBlank() } ?: ruleTypeLabel(rule.type.value)) },
                    supportingContent = { Text(ruleSummary(rule)) },
                    trailingContent = { Switch(checked = rule.enabled != false, onCheckedChange = null) },
                    modifier = Modifier.clickable { links.onRule.invoke(rule.id) },
                )
            }
        }
    }
}

@Composable
private fun StatusCard(s: DetailState, device: DeviceOut, onToggle: () -> Unit) {
    val online = device.state.online != false
    Card(Modifier.fillMaxWidth().padding(16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(DeviceIcon.of(device.icon).vector, null, Modifier.size(40.dp))
                Column(Modifier.weight(1f).padding(start = 16.dp)) {
                    Text(stringResource(R.string.detail_power), style = MaterialTheme.typography.labelMedium)
                    Text(
                        if (online) watts(device.state.powerW) else "–",
                        style = MaterialTheme.typography.headlineMedium,
                    )
                }
                Box(contentAlignment = Alignment.Center) {
                    Switch(checked = device.state.relay == true, onCheckedChange = { onToggle() }, enabled = online && !s.switching)
                    if (s.switching) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                }
            }
            if (!online) {
                Text(
                    stringResource(R.string.detail_offline_since, device.state.lastSeenAt?.let { dateTime(it) } ?: "–"),
                    color = MaterialTheme.colorScheme.error,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                Metric(stringResource(R.string.detail_temperature), celsius(device.state.temperatureC))
                Metric(stringResource(R.string.detail_today), s.totals?.let { kwh(it.todayKwh) } ?: "–", s.totals?.let { cost(it.todayKwh, s.priceRp) })
                Metric(stringResource(R.string.detail_month), s.totals?.let { kwh(it.monthKwh) } ?: "–", s.totals?.let { cost(it.monthKwh, s.priceRp) })
            }
            Text(
                stringResource(R.string.detail_info, device.typeName ?: "?", device.firmware ?: "?", device.host),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun Metric(label: String, value: String, sub: String? = null) {
    Column {
        Text(label, style = MaterialTheme.typography.labelMedium)
        Text(value, style = MaterialTheme.typography.titleMedium)
        sub?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

@Composable
private fun LiveChart(points: List<LivePoint>) {
    if (points.size < 2) {
        EmptyHint(stringResource(R.string.detail_live_waiting))
        return
    }
    val base = points.first().epochSeconds
    LineChart(
        xs = points.map { (it.epochSeconds - base) / 60.0 },
        ys = points.map { it.watts },
        xLabel = { m -> Fmt.time(java.time.Instant.ofEpochSecond(base + (m * 60).toLong()).atOffset(java.time.ZoneOffset.UTC)) },
        yLabel = { v -> Fmt.number(v, 0) },
        xStep = 1.0,
        labelEvery = 5,
        modifier = Modifier.padding(horizontal = 8.dp),
        height = 160.dp,
    )
}

@Composable
private fun HistorySection(
    h: HistoryUi,
    priceRp: Double?,
    onRange: (HistoryRange) -> Unit,
    onShift: (Boolean) -> Unit,
    onExport: (HistoryOut) -> Unit,
) {
    SectionTitle(stringResource(R.string.detail_history))
    val ranges = HistoryRange.entries
    PrimaryTabRow(selectedTabIndex = ranges.indexOf(h.range)) {
        ranges.forEach { r ->
            Tab(
                selected = r == h.range,
                onClick = { onRange(r) },
                text = {
                    Text(
                        stringResource(
                            when (r) {
                                HistoryRange.DAY -> R.string.range_day
                                HistoryRange.WEEK -> R.string.range_week
                                HistoryRange.MONTH -> R.string.range_month
                                HistoryRange.YEAR -> R.string.range_year
                            },
                        ),
                    )
                },
            )
        }
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { onShift(false) }) { Icon(Icons.Outlined.ChevronLeft, stringResource(R.string.cd_previous_period)) }
        Text(periodLabel(h), Modifier.weight(1f), textAlign = TextAlign.Center, style = MaterialTheme.typography.titleSmall)
        IconButton(onClick = { onShift(true) }) { Icon(Icons.Outlined.ChevronRight, stringResource(R.string.cd_next_period)) }
        val exportable = h.data?.takeIf { it.points.isNotEmpty() }
        IconButton(onClick = { exportable?.let(onExport) }, enabled = exportable != null) {
            Icon(Icons.Outlined.Share, stringResource(R.string.export_csv))
        }
    }
    val data = h.data
    when {
        h.loading && data == null -> Box(Modifier.fillMaxWidth().height(200.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        h.error != null -> EmptyHint(h.error.message())
        data == null || data.points.isEmpty() -> EmptyHint(stringResource(R.string.history_empty))
        else -> {
            Box(Modifier.padding(horizontal = 8.dp)) { HistoryChart(data) }
            val t = data.totals
            Text(
                listOfNotNull(
                    stringResource(R.string.history_total, kwh(t.energyKwh)),
                    cost(t.energyKwh, priceRp),
                    t.powerAvgW?.let { stringResource(R.string.history_avg, watts(it)) },
                    t.powerMaxW?.let { stringResource(R.string.history_max, watts(it)) },
                ).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }
    }
}

@Composable
private fun periodLabel(h: HistoryUi): String = when (h.range) {
    HistoryRange.DAY -> h.date.format(Fmt.date)
    HistoryRange.WEEK -> {
        val monday = h.date.minusDays((h.date.dayOfWeek.value - 1).toLong())
        stringResource(
            R.string.week_label,
            monday.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR),
            monday.format(Fmt.shortDate),
            monday.plusDays(6).format(Fmt.shortDate),
        )
    }
    HistoryRange.MONTH -> h.date.format(Fmt.monthYear).replaceFirstChar { it.uppercase() }
    HistoryRange.YEAR -> h.date.year.toString()
}

@Composable
private fun TimerRow(timer: TimerOut, onCancel: (TimerOut) -> Unit) {
    val kind = stringResource(if (timer.kind == TimerOut.Kind.AUTO_OFF) R.string.timer_kind_auto_off else R.string.timer_kind_oneshot)
    ListItem(
        headlineContent = { Text(stringResource(R.string.timer_due, kind, dateTime(timer.dueAt))) },
        trailingContent = {
            IconButton(onClick = { onCancel(timer) }) { Icon(Icons.Outlined.Close, stringResource(R.string.cd_cancel_timer)) }
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun QuickTimers(device: DeviceOut, onMinutes: (Int) -> Unit) {
    if (device.state.relay != true) return
    Column(Modifier.padding(horizontal = 16.dp)) {
        Text(stringResource(R.string.detail_switch_off_in), style = MaterialTheme.typography.labelLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(15, 30, 60, 120).forEach { m ->
                OutlinedButton(onClick = { onMinutes(m) }) {
                    Text(if (m < 60) stringResource(R.string.fmt_minutes, m) else stringResource(R.string.fmt_hours, m / 60))
                }
            }
        }
    }
}

@Composable
private fun SectionHeaderWithAdd(title: String, addLabel: String, onAdd: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        SectionTitle(title, Modifier.weight(1f))
        TextButton(onClick = onAdd, modifier = Modifier.padding(end = 8.dp, top = 8.dp)) {
            Icon(Icons.Outlined.Add, null)
            Text(addLabel)
        }
    }
}
