package com.serverlukas.mystrom.ui.common

import androidx.annotation.StringRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Air
import androidx.compose.material.icons.outlined.Computer
import androidx.compose.material.icons.outlined.Coffee
import androidx.compose.material.icons.outlined.DryCleaning
import androidx.compose.material.icons.outlined.ElectricCar
import androidx.compose.material.icons.outlined.Kitchen
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.LocalFireDepartment
import androidx.compose.material.icons.outlined.LocalLaundryService
import androidx.compose.material.icons.outlined.Power
import androidx.compose.material.icons.outlined.Router
import androidx.compose.material.icons.outlined.SolarPower
import androidx.compose.material.icons.outlined.Speaker
import androidx.compose.material.icons.outlined.Tv
import androidx.compose.material.icons.outlined.WaterDrop
import androidx.compose.material.icons.outlined.Countertops
import androidx.compose.ui.graphics.vector.ImageVector
import com.serverlukas.mystrom.R

/** Icon keys are stored on the server as plain strings, so they survive app reinstalls. */
enum class DeviceIcon(val key: String, val vector: ImageVector, @StringRes val label: Int) {
    PLUG("plug", Icons.Outlined.Power, R.string.icon_plug),
    LAMP("lamp", Icons.Outlined.Lightbulb, R.string.icon_lamp),
    WASHING_MACHINE("washing_machine", Icons.Outlined.LocalLaundryService, R.string.icon_washing_machine),
    DRYER("dryer", Icons.Outlined.DryCleaning, R.string.icon_dryer),
    DISHWASHER("dishwasher", Icons.Outlined.Countertops, R.string.icon_dishwasher),
    COFFEE("coffee", Icons.Outlined.Coffee, R.string.icon_coffee),
    TV("tv", Icons.Outlined.Tv, R.string.icon_tv),
    COMPUTER("computer", Icons.Outlined.Computer, R.string.icon_computer),
    HEATER("heater", Icons.Outlined.LocalFireDepartment, R.string.icon_heater),
    FRIDGE("fridge", Icons.Outlined.Kitchen, R.string.icon_fridge),
    FAN("fan", Icons.Outlined.Air, R.string.icon_fan),
    WATER_HEATER("water_heater", Icons.Outlined.WaterDrop, R.string.icon_water_heater),
    ROUTER("router", Icons.Outlined.Router, R.string.icon_router),
    CAR("car", Icons.Outlined.ElectricCar, R.string.icon_car),
    SOLAR("solar", Icons.Outlined.SolarPower, R.string.icon_solar),
    SPEAKER("speaker", Icons.Outlined.Speaker, R.string.icon_speaker),
    ;

    companion object {
        fun of(key: String?): DeviceIcon = entries.firstOrNull { it.key == key } ?: PLUG
    }
}
