package com.serverlukas.mystrom.widget

import android.appwidget.AppWidgetManager
import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.datastore.preferences.core.Preferences
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.LocalContext
import androidx.glance.action.actionParametersOf
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.Switch
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.lazy.LazyColumn
import androidx.glance.appwidget.lazy.items
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.currentState
import androidx.glance.layout.Alignment
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.width
import androidx.glance.state.PreferencesGlanceStateDefinition
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import com.serverlukas.mystrom.MainActivity
import com.serverlukas.mystrom.R
import com.serverlukas.mystrom.ui.common.Fmt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.time.Instant

// -- small: one plug -------------------------------------------------------------

class SmallPlugWidget : GlanceAppWidget() {
    override val stateDefinition = PreferencesGlanceStateDefinition
    override val sizeMode = SizeMode.Single

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        provideContent { GlanceTheme { SmallContent() } }
    }
}

@Composable
private fun SmallContent() {
    val ctx = LocalContext.current
    val data = WidgetState.read(currentState<Preferences>())
    val item = data.items.firstOrNull()
    val on = item?.relay == true
    val online = item?.online != false
    val colors = GlanceTheme.colors
    val action = when {
        data.config == null -> actionStartActivity<MainActivity>()
        item == null -> actionRunCallback<RefreshAction>()
        else -> actionRunCallback<ToggleDeviceAction>(actionParametersOf(DEVICE_ID to item.id))
    }
    Column(
        modifier = GlanceModifier.fillMaxSize().cornerRadius(16.dp)
            .background(if (on) colors.primaryContainer else colors.surfaceVariant)
            .padding(12.dp).clickable(action),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val text = if (on) colors.onPrimaryContainer else colors.onSurfaceVariant
        when {
            data.config == null -> Text(ctx.getString(R.string.widget_not_configured), style = TextStyle(color = text))
            item == null -> Text(ctx.getString(R.string.widget_device_gone), style = TextStyle(color = text))
            else -> {
                Row(modifier = GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        item.name, maxLines = 1, modifier = GlanceModifier.defaultWeight(),
                        style = TextStyle(color = text, fontWeight = FontWeight.Medium, fontSize = 14.sp),
                    )
                    // The age of the values, so old numbers are recognisable as such.
                    data.updatedAt?.let {
                        Text(Fmt.time(Instant.ofEpochMilli(it).atZone(Fmt.zone).toOffsetDateTime()), style = TextStyle(color = text, fontSize = 11.sp))
                    }
                }
                Text(
                    when {
                        !online -> ctx.getString(R.string.badge_offline)
                        else -> "${Fmt.watts(ctx.resources, item.powerW)} · ${ctx.getString(if (on) R.string.action_on else R.string.action_off)}"
                    },
                    style = TextStyle(color = text, fontSize = 20.sp, fontWeight = FontWeight.Bold),
                )
                ErrorLine(data)
            }
        }
    }
}

// -- multi: several plugs or a group ---------------------------------------------

class MultiPlugWidget : GlanceAppWidget() {
    override val stateDefinition = PreferencesGlanceStateDefinition
    override val sizeMode = SizeMode.Responsive(setOf(DpSize(180.dp, 110.dp), DpSize(250.dp, 180.dp)))

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        provideContent { GlanceTheme { MultiContent() } }
    }
}

@Composable
private fun MultiContent() {
    val ctx = LocalContext.current
    val data = WidgetState.read(currentState<Preferences>())
    val colors = GlanceTheme.colors
    Column(GlanceModifier.fillMaxSize().cornerRadius(16.dp).background(colors.widgetBackground).padding(12.dp)) {
        if (data.config == null) {
            Text(
                ctx.getString(R.string.widget_not_configured),
                style = TextStyle(color = colors.onSurface),
                modifier = GlanceModifier.clickable(actionStartActivity<MainActivity>()),
            )
            return@Column
        }
        Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                data.title ?: ctx.getString(R.string.app_name),
                maxLines = 1,
                style = TextStyle(color = colors.onSurface, fontWeight = FontWeight.Bold, fontSize = 15.sp),
                modifier = GlanceModifier.defaultWeight().clickable(actionStartActivity<MainActivity>()),
            )
            val group = data.config as? WidgetConfig.Group
            if (group != null) {
                GroupButton(ctx.getString(R.string.action_on), group.id, true)
                Spacer(GlanceModifier.width(6.dp))
                GroupButton(ctx.getString(R.string.action_off), group.id, false)
            }
        }
        ErrorLine(data)
        Spacer(GlanceModifier.height(6.dp))
        LazyColumn(GlanceModifier.defaultWeight()) {
            items(data.items, itemId = { it.id.toLong() }) { item ->
                val online = item.online != false
                Row(
                    GlanceModifier.fillMaxWidth().padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(GlanceModifier.defaultWeight()) {
                        Text(item.name, maxLines = 1, style = TextStyle(color = colors.onSurface, fontSize = 14.sp))
                        Text(
                            if (online) Fmt.watts(ctx.resources, item.powerW) else ctx.getString(R.string.badge_offline),
                            style = TextStyle(color = if (online) colors.onSurfaceVariant else colors.error, fontSize = 12.sp),
                        )
                    }
                    Switch(
                        checked = item.relay == true,
                        onCheckedChange = if (online && !item.busy) {
                            actionRunCallback<ToggleDeviceAction>(actionParametersOf(DEVICE_ID to item.id))
                        } else {
                            null
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun GroupButton(label: String, groupId: Int, on: Boolean) {
    val colors = GlanceTheme.colors
    Text(
        label,
        style = TextStyle(color = colors.onPrimary, fontWeight = FontWeight.Medium, fontSize = 13.sp),
        modifier = GlanceModifier.cornerRadius(12.dp).background(colors.primary).padding(horizontal = 10.dp, vertical = 4.dp)
            .clickable(actionRunCallback<SwitchGroupAction>(actionParametersOf(GROUP_ID to groupId, GROUP_ON to on))),
    )
}

@Composable
private fun ErrorLine(data: WidgetData) {
    val ctx = LocalContext.current
    val colors = GlanceTheme.colors
    val error = data.error
    val text = when {
        error == WidgetError.UNREACHABLE -> ctx.getString(R.string.widget_error_unreachable)
        error == WidgetError.UNAUTHORIZED -> ctx.getString(R.string.widget_error_unauthorized)
        error == WidgetError.RATE_LIMITED -> ctx.getString(R.string.widget_error_rate_limited)
        error == WidgetError.SWITCH_FAILED -> ctx.getString(R.string.widget_error_failed)
        else -> null
    }
    if (text != null) {
        val stamp = data.updatedAt?.let { " · " + ctx.getString(R.string.widget_updated, Fmt.time(Instant.ofEpochMilli(it).atZone(Fmt.zone).toOffsetDateTime())) } ?: ""
        Text(text + stamp, maxLines = 1, style = TextStyle(color = colors.error, fontSize = 11.sp))
    }
}

// -- receivers -------------------------------------------------------------------

/** Shared lifecycle: keep the periodic refresh alive while any widget exists. */
abstract class BaseWidgetReceiver : GlanceAppWidgetReceiver() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        super.onUpdate(context, appWidgetManager, appWidgetIds)
        // The system asks for a redraw after an app update or reboot; the stored
        // values may be hours old by then.
        context.widgetUpdater().requestRefresh()
    }

    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        context.widgetUpdater().schedulePeriodicRefresh()
    }

    override fun onDisabled(context: Context) {
        super.onDisabled(context)
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
            try {
                context.widgetUpdater().cancelPeriodicRefreshIfUnused()
            } finally {
                pending.finish()
            }
        }
    }
}

class SmallPlugWidgetReceiver : BaseWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = SmallPlugWidget()
}

class MultiPlugWidgetReceiver : BaseWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = MultiPlugWidget()
}
