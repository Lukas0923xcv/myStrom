package com.serverlukas.mystrom.ui.nav

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.serverlukas.mystrom.ui.common.LoadingBox
import com.serverlukas.mystrom.ui.device.AddDeviceScreen
import com.serverlukas.mystrom.ui.device.DetailLinks
import com.serverlukas.mystrom.ui.device.DeviceDetailScreen
import com.serverlukas.mystrom.ui.device.EditDeviceScreen
import com.serverlukas.mystrom.ui.device.ReorderScreen
import com.serverlukas.mystrom.ui.overview.EnergyScreen
import com.serverlukas.mystrom.ui.groups.GroupEditScreen
import com.serverlukas.mystrom.ui.groups.SceneEditScreen
import com.serverlukas.mystrom.ui.rules.RuleEditScreen
import com.serverlukas.mystrom.ui.schedules.ScheduleEditScreen
import com.serverlukas.mystrom.ui.settings.SettingsScreen
import com.serverlukas.mystrom.ui.setup.SetupScreen

@Composable
fun AppNavHost(nav: NavHostController = rememberNavController(), main: MainViewModel = hiltViewModel()) {
    val configured by main.configured.collectAsStateWithLifecycle()
    when (configured) {
        null -> LoadingBox()
        else -> NavHost(nav, startDestination = if (configured == true) HomeRoute else SetupRoute) {
            composable<SetupRoute> {
                SetupScreen(onDone = {
                    nav.navigate(HomeRoute) { popUpTo(0) { inclusive = true } }
                })
            }
            composable<HomeRoute> {
                HomeScreen(
                    HomeActions(
                        onDevice = { nav.navigate(DeviceRoute(it)) },
                        onAddDevice = { nav.navigate(AddDeviceRoute) },
                        onReorder = { nav.navigate(ReorderRoute) },
                        onEnergy = { nav.navigate(EnergyRoute) },
                        onSettings = { nav.navigate(SettingsRoute) },
                        onEditGroup = { nav.navigate(GroupEditRoute(it)) },
                        onEditScene = { nav.navigate(SceneEditRoute(it)) },
                        onEditSchedule = { nav.navigate(ScheduleEditRoute(it)) },
                        onEditRule = { nav.navigate(RuleEditRoute(it)) },
                    ),
                )
            }
            composable<DeviceRoute> { entry ->
                val deviceId = entry.arguments?.getInt("id") ?: 0
                DeviceDetailScreen(
                    onBack = { nav.popBackStack() },
                    onEdit = { nav.navigate(EditDeviceRoute(it)) },
                    links = DetailLinks(
                        onSchedule = { id -> nav.navigate(ScheduleEditRoute(id = id, deviceId = deviceId)) },
                        onRule = { id -> nav.navigate(RuleEditRoute(id = id, deviceId = deviceId)) },
                    ),
                )
            }
            composable<EditDeviceRoute> {
                EditDeviceScreen(onBack = { nav.popBackStack() }, onDeleted = { nav.popBackStack(HomeRoute, inclusive = false) })
            }
            composable<AddDeviceRoute> {
                AddDeviceScreen(
                    onBack = { nav.popBackStack() },
                    onAdded = { id -> nav.navigate(DeviceRoute(id)) { popUpTo(HomeRoute) } },
                )
            }
            composable<ReorderRoute> { ReorderScreen(onBack = { nav.popBackStack() }) }
            composable<EnergyRoute> { EnergyScreen(onBack = { nav.popBackStack() }, onDevice = { nav.navigate(DeviceRoute(it)) }) }
            composable<SettingsRoute> {
                SettingsScreen(
                    onBack = { nav.popBackStack() },
                    onLoggedOut = { nav.navigate(SetupRoute) { popUpTo(0) { inclusive = true } } },
                )
            }
            composable<GroupEditRoute> { GroupEditScreen(onBack = { nav.popBackStack() }) }
            composable<SceneEditRoute> { SceneEditScreen(onBack = { nav.popBackStack() }) }
            composable<ScheduleEditRoute> { ScheduleEditScreen(onBack = { nav.popBackStack() }) }
            composable<RuleEditRoute> { RuleEditScreen(onBack = { nav.popBackStack() }) }
        }
    }
}
