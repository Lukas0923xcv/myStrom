package com.serverlukas.mystrom.ui.nav

import kotlinx.serialization.Serializable

@Serializable object SetupRoute
@Serializable object HomeRoute
@Serializable object SettingsRoute
@Serializable object AddDeviceRoute
@Serializable object ReorderRoute
@Serializable object EnergyRoute
@Serializable data class DeviceRoute(val id: Int)
@Serializable data class EditDeviceRoute(val id: Int)
@Serializable data class GroupEditRoute(val id: Int = 0)
@Serializable data class SceneEditRoute(val id: Int = 0)
@Serializable data class ScheduleEditRoute(val id: Int = 0, val deviceId: Int = 0)
@Serializable data class RuleEditRoute(val id: Int = 0, val deviceId: Int = 0)
