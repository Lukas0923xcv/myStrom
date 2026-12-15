package com.serverlukas.mystrom.ui.nav

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Rule
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Workspaces
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import com.serverlukas.mystrom.R
import com.serverlukas.mystrom.ui.events.EventsScreen
import com.serverlukas.mystrom.ui.groups.GroupsScreen
import com.serverlukas.mystrom.ui.overview.OverviewScreen
import com.serverlukas.mystrom.ui.rules.RulesScreen
import com.serverlukas.mystrom.ui.schedules.SchedulesScreen

private enum class Tab(val label: Int, val icon: ImageVector) {
    OVERVIEW(R.string.nav_overview, Icons.Outlined.Dashboard),
    GROUPS(R.string.nav_groups, Icons.Outlined.Workspaces),
    SCHEDULES(R.string.nav_schedules, Icons.Outlined.Schedule),
    RULES(R.string.nav_rules, Icons.Outlined.Rule),
    EVENTS(R.string.nav_events, Icons.Outlined.History),
}

class HomeActions(
    val onDevice: (Int) -> Unit,
    val onAddDevice: () -> Unit,
    val onReorder: () -> Unit,
    val onEnergy: () -> Unit,
    val onSettings: () -> Unit,
    val onEditGroup: (Int) -> Unit,
    val onEditScene: (Int) -> Unit,
    val onEditSchedule: (Int) -> Unit,
    val onEditRule: (Int) -> Unit,
)

@Composable
fun HomeScreen(actions: HomeActions) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    Scaffold(
        contentWindowInsets = WindowInsets(0),
        bottomBar = {
            NavigationBar {
                Tab.entries.forEachIndexed { i, t ->
                    NavigationBarItem(
                        selected = tab == i,
                        onClick = { tab = i },
                        icon = { Icon(t.icon, null) },
                        label = { Text(stringResource(t.label)) },
                    )
                }
            }
        },
    ) { padding ->
        // Each tab has its own Scaffold and top bar; only the bottom bar's space is passed down.
        val inner = PaddingValues(bottom = padding.calculateBottomPadding())
        when (Tab.entries[tab]) {
            Tab.OVERVIEW -> OverviewScreen(actions.onDevice, actions.onAddDevice, actions.onSettings, actions.onReorder, actions.onEnergy, inner)
            Tab.GROUPS -> GroupsScreen(actions.onEditGroup, actions.onEditScene, inner)
            Tab.SCHEDULES -> SchedulesScreen(actions.onEditSchedule, inner)
            Tab.RULES -> RulesScreen(actions.onEditRule, inner)
            Tab.EVENTS -> EventsScreen(inner)
        }
    }
}
