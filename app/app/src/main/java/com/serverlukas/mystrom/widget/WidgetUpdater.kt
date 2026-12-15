package com.serverlukas.mystrom.widget

import android.content.Context
import androidx.glance.GlanceId
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.state.getAppWidgetState
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.glance.state.PreferencesGlanceStateDefinition
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.serverlukas.mystrom.api.models.DeviceOut
import com.serverlukas.mystrom.api.models.GroupOut
import com.serverlukas.mystrom.data.AppError
import com.serverlukas.mystrom.data.LiveUpdates
import com.serverlukas.mystrom.data.MyStromRepository
import com.serverlukas.mystrom.data.SwitchAction
import com.serverlukas.mystrom.data.toAppError
import com.serverlukas.mystrom.di.AppScope
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class WidgetUpdater @Inject constructor(
    @ApplicationContext private val context: Context,
    private val repository: MyStromRepository,
    private val live: LiveUpdates,
    @AppScope private val scope: CoroutineScope,
) {
    // Glance state writes for one widget must not interleave (refresh vs. tap).
    private val lock = Mutex()

    private val widgets: List<GlanceAppWidget> = listOf(SmallPlugWidget(), MultiPlugWidget())

    private suspend fun allIds(): List<Pair<GlanceAppWidget, GlanceId>> {
        val manager = GlanceAppWidgetManager(context)
        return widgets.flatMap { w -> manager.getGlanceIds(w.javaClass).map { w to it } }
    }

    /** While the app is open, SSE updates flow into the widgets as well. */
    @OptIn(FlowPreview::class)
    fun startLiveSync() {
        scope.launch {
            live.deviceUpdates.debounce(2_000).collect { renderFromCache() }
        }
    }

    /** Called by the periodic worker, on app start and after changes. */
    suspend fun refreshAll() {
        val ids = allIds()
        if (ids.isEmpty()) return
        val result = runCatching {
            val devices = repository.refreshDevices()
            // Always reload: group membership may have changed on another phone.
            val groups = if (needsGroups(ids)) repository.refreshGroups() else repository.groups.value.orEmpty()
            devices to groups
        }
        val error = result.exceptionOrNull()?.toAppError()?.toWidgetError()
        val (devices, groups) = result.getOrNull() ?: (repository.devices.value.orEmpty() to repository.groups.value.orEmpty())
        ids.forEach { (widget, id) -> render(widget, id, devices, groups, error, System.currentTimeMillis().takeIf { error == null }) }
    }

    private suspend fun renderFromCache() {
        val devices = repository.devices.value ?: return
        val groups = repository.groups.value
        allIds().forEach { (widget, id) ->
            // Without the group list a group widget would be drawn empty; wait for refreshAll.
            if (groups == null && configOf(id) is WidgetConfig.Group) return@forEach
            render(widget, id, devices, groups.orEmpty(), null, System.currentTimeMillis())
        }
    }

    private suspend fun configOf(id: GlanceId): WidgetConfig? =
        WidgetState.read(getAppWidgetState(context, PreferencesGlanceStateDefinition, id)).config

    private suspend fun needsGroups(ids: List<Pair<GlanceAppWidget, GlanceId>>): Boolean =
        ids.any { (_, id) -> configOf(id) is WidgetConfig.Group }

    private suspend fun render(
        widget: GlanceAppWidget,
        id: GlanceId,
        devices: List<DeviceOut>,
        groups: List<GroupOut>,
        error: WidgetError?,
        updatedAt: Long?,
    ) = lock.withLock {
        updateAppWidgetState(context, PreferencesGlanceStateDefinition, id) { prefs ->
            prefs.toMutablePreferences().apply {
                val config = WidgetState.read(this).config ?: return@apply
                val (title, deviceIds) = when (config) {
                    is WidgetConfig.Devices -> null to config.ids
                    is WidgetConfig.Group -> groups.firstOrNull { it.id == config.id }.let { it?.name to it?.deviceIds.orEmpty() }
                }
                val byId = devices.associateBy { it.id }
                val items = deviceIds.mapNotNull { byId[it]?.toItem() }
                if (error == null || items.isNotEmpty()) WidgetState.writeItems(this, items, title, updatedAt)
                WidgetState.writeError(this, error)
            }
        }
        widget.update(context, id)
    }

    suspend fun toggle(widgetId: GlanceId, deviceId: Int) {
        val widget = widgetFor(widgetId) ?: return
        // Show the new state right away; the server answer replaces it a moment later.
        setItems(widget, widgetId) { items ->
            items.map { if (it.id == deviceId) it.copy(relay = it.relay != true, busy = true) else it }
        }
        val result = runCatching { repository.switch(deviceId, SwitchAction.TOGGLE) }
        result.onSuccess { d ->
            setItems(widget, widgetId, error = null) { items -> items.map { if (it.id == d.id) d.toItem() else it } }
        }.onFailure { e ->
            val err = e.toAppError().toWidgetError() ?: WidgetError.SWITCH_FAILED
            setItems(widget, widgetId, error = err) { items ->
                items.map { if (it.id == deviceId) it.copy(relay = it.relay != true, busy = false) else it }
            }
        }
    }

    suspend fun switchGroup(widgetId: GlanceId, groupId: Int, on: Boolean) {
        val widget = widgetFor(widgetId) ?: return
        setItems(widget, widgetId) { items -> items.map { it.copy(busy = true) } }
        val error = runCatching { repository.switchGroup(groupId, on) }.exceptionOrNull()
        if (error != null) {
            setItems(widget, widgetId, error = error.toAppError().toWidgetError() ?: WidgetError.SWITCH_FAILED) { items ->
                items.map { it.copy(busy = false) }
            }
            return
        }
        refreshAll()
    }

    private suspend fun widgetFor(id: GlanceId): GlanceAppWidget? = allIds().firstOrNull { it.second == id }?.first

    private suspend fun setItems(
        widget: GlanceAppWidget,
        id: GlanceId,
        error: WidgetError? = null,
        change: (List<WidgetItem>) -> List<WidgetItem>,
    ) = lock.withLock {
        updateAppWidgetState(context, PreferencesGlanceStateDefinition, id) { prefs ->
            prefs.toMutablePreferences().apply {
                val data = WidgetState.read(this)
                WidgetState.writeItems(this, change(data.items), data.title, System.currentTimeMillis())
                WidgetState.writeError(this, error)
            }
        }
        widget.update(context, id)
    }

    /** Android allows at most one periodic run per 15 minutes; taps and the open app fill the gaps. */
    fun schedulePeriodicRefresh() {
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            WidgetRefreshWorker.NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<WidgetRefreshWorker>(15, TimeUnit.MINUTES).build(),
        )
    }

    suspend fun cancelPeriodicRefreshIfUnused() {
        if (allIds().isEmpty()) WorkManager.getInstance(context).cancelUniqueWork(WidgetRefreshWorker.NAME)
    }
}

private fun DeviceOut.toItem() = WidgetItem(
    id = id, name = name, relay = state.relay, powerW = state.powerW, online = state.online,
)

private fun AppError.toWidgetError(): WidgetError? = when (this) {
    AppError.ServerUnreachable, AppError.NotConfigured -> WidgetError.UNREACHABLE
    AppError.Unauthorized -> WidgetError.UNAUTHORIZED
    is AppError.RateLimited -> WidgetError.RATE_LIMITED
    else -> null
}
