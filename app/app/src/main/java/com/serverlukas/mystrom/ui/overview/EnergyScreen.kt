package com.serverlukas.mystrom.ui.overview

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.serverlukas.mystrom.R
import com.serverlukas.mystrom.api.models.EnergyTotalsOut
import com.serverlukas.mystrom.ui.common.DeviceIcon
import com.serverlukas.mystrom.ui.common.EmptyHint
import com.serverlukas.mystrom.ui.common.OnResume
import com.serverlukas.mystrom.ui.common.cost
import com.serverlukas.mystrom.ui.common.kwh

private enum class Period(val label: Int, val pick: (EnergyTotalsOut) -> Double) {
    TODAY(R.string.energy_today, { it.todayKwh }),
    WEEK(R.string.energy_week, { it.weekKwh }),
    MONTH(R.string.energy_month, { it.monthKwh }),
    YEAR(R.string.energy_year, { it.yearKwh }),
}

/** Which device uses how much: the overview's totals, sorted, with share and cost. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EnergyScreen(onBack: () -> Unit, onDevice: (Int) -> Unit, vm: OverviewViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    var period by rememberSaveable { mutableIntStateOf(0) }
    OnResume(vm::refresh)
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.energy_title)) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.action_back)) } },
            )
        },
    ) { padding ->
        val p = Period.entries[period]
        val rows = s.devices.orEmpty()
            .mapNotNull { d -> s.totals[d.id]?.let { d to p.pick(it) } }
            .sortedByDescending { it.second }
        val total = rows.sumOf { it.second }
        Column(Modifier.fillMaxSize().padding(padding)) {
            PrimaryTabRow(selectedTabIndex = period) {
                Period.entries.forEachIndexed { i, e ->
                    Tab(selected = i == period, onClick = { period = i }, text = { Text(stringResource(e.label)) })
                }
            }
            if (rows.isEmpty()) {
                EmptyHint(stringResource(R.string.energy_empty))
                return@Column
            }
            Text(
                listOfNotNull(stringResource(R.string.energy_total, kwh(total)), cost(total, s.priceRp)).joinToString(" · "),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(16.dp),
            )
            LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
                items(rows, key = { it.first.id }) { (device, value) ->
                    val share = if (total > 0) value / total else 0.0
                    Column(
                        Modifier.fillMaxWidth().clickable { onDevice(device.id) }.padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Icon(DeviceIcon.of(device.icon).vector, null)
                            Text(device.name, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                            Text(
                                listOfNotNull(kwh(value), cost(value, s.priceRp)).joinToString(" · "),
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            LinearProgressIndicator(progress = { share.toFloat() }, modifier = Modifier.weight(1f))
                            Text(stringResource(R.string.energy_share, Math.round(share * 100).toInt()), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }
    }
}
