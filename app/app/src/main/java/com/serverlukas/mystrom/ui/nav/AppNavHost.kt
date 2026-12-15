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
import com.serverlukas.mystrom.ui.device.DeviceDetailScreen
import com.serverlukas.mystrom.ui.device.EditDeviceScreen
import com.serverlukas.mystrom.ui.overview.OverviewScreen
import com.serverlukas.mystrom.ui.setup.SetupScreen

@Composable
fun AppNavHost(nav: NavHostController = rememberNavController(), main: MainViewModel = hiltViewModel()) {
    val configured by main.configured.collectAsStateWithLifecycle()
    when (configured) {
        null -> LoadingBox()
        else -> NavHost(nav, startDestination = if (configured == true) HomeRoute else SetupRoute) {
            composable<SetupRoute> {
                SetupScreen(onDone = {
                    nav.navigate(HomeRoute) { popUpTo(SetupRoute) { inclusive = true } }
                })
            }
            composable<HomeRoute> {
                OverviewScreen(
                    onDevice = { nav.navigate(DeviceRoute(it)) },
                    onAddDevice = { nav.navigate(AddDeviceRoute) },
                    onSettings = { nav.navigate(SetupRoute) },
                )
            }
            composable<DeviceRoute> {
                DeviceDetailScreen(
                    onBack = { nav.popBackStack() },
                    onEdit = { nav.navigate(EditDeviceRoute(it)) },
                )
            }
            composable<EditDeviceRoute> {
                EditDeviceScreen(
                    onBack = { nav.popBackStack() },
                    onDeleted = { nav.popBackStack(HomeRoute, inclusive = false) },
                )
            }
            composable<AddDeviceRoute> {
                AddDeviceScreen(
                    onBack = { nav.popBackStack() },
                    onAdded = { id -> nav.navigate(DeviceRoute(id)) { popUpTo(HomeRoute) } },
                )
            }
        }
    }
}
