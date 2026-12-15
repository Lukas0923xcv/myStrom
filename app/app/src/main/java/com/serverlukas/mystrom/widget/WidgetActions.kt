package com.serverlukas.mystrom.widget

import android.content.Context
import androidx.glance.GlanceId
import androidx.glance.action.ActionParameters
import androidx.glance.appwidget.action.ActionCallback
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent

@EntryPoint
@InstallIn(SingletonComponent::class)
interface WidgetEntryPoint {
    fun widgetUpdater(): WidgetUpdater
}

fun Context.widgetUpdater(): WidgetUpdater =
    EntryPointAccessors.fromApplication(applicationContext, WidgetEntryPoint::class.java).widgetUpdater()

val DEVICE_ID = ActionParameters.Key<Int>("device_id")
val GROUP_ID = ActionParameters.Key<Int>("group_id")
val GROUP_ON = ActionParameters.Key<Boolean>("group_on")

class ToggleDeviceAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val id = parameters[DEVICE_ID] ?: return
        context.widgetUpdater().toggle(glanceId, id)
    }
}

class SwitchGroupAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val id = parameters[GROUP_ID] ?: return
        context.widgetUpdater().switchGroup(glanceId, id, parameters[GROUP_ON] == true)
    }
}

class RefreshAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        context.widgetUpdater().refreshAll()
    }
}
