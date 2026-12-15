package com.serverlukas.mystrom.widget

import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.glance.state.PreferencesGlanceStateDefinition
import com.serverlukas.mystrom.R
import com.serverlukas.mystrom.api.models.DeviceOut
import com.serverlukas.mystrom.api.models.GroupOut
import com.serverlukas.mystrom.data.AppError
import com.serverlukas.mystrom.data.MyStromRepository
import com.serverlukas.mystrom.data.toAppError
import com.serverlukas.mystrom.ui.common.ErrorState
import com.serverlukas.mystrom.ui.common.LoadingBox
import com.serverlukas.mystrom.ui.common.SectionTitle
import com.serverlukas.mystrom.ui.theme.MyStromTheme
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Configuration screen for both widgets. The small widget picks exactly one
 * plug; the larger one picks several plugs or a group.
 */
@AndroidEntryPoint
class WidgetConfigActivity : ComponentActivity() {
    @Inject lateinit var repository: MyStromRepository
    @Inject lateinit var updater: WidgetUpdater

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val appWidgetId = intent?.extras?.getInt(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
            ?: AppWidgetManager.INVALID_APPWIDGET_ID
        // Leaving without saving must not leave an empty widget on the home screen.
        setResult(RESULT_CANCELED, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId))
        if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            finish()
            return
        }
        val provider = AppWidgetManager.getInstance(this).getAppWidgetInfo(appWidgetId)?.provider
        // The activity is exported for the launcher; only configure our own widgets.
        if (provider == null || provider.packageName != packageName) {
            finish()
            return
        }
        val single = provider.className == SmallPlugWidgetReceiver::class.java.name
        setContent {
            MyStromTheme {
                val scope = rememberCoroutineScope()
                ConfigScreen(single, repository) { config ->
                    scope.launch {
                        val glanceId = GlanceAppWidgetManager(this@WidgetConfigActivity).getGlanceIdBy(appWidgetId)
                        updateAppWidgetState(this@WidgetConfigActivity, PreferencesGlanceStateDefinition, glanceId) { prefs ->
                            prefs.toMutablePreferences().apply { WidgetState.writeConfig(this, config) }
                        }
                        updater.schedulePeriodicRefresh()
                        updater.refreshAll()
                        setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId))
                        finish()
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ConfigScreen(single: Boolean, repository: MyStromRepository, onSave: (WidgetConfig) -> Unit) {
    var devices by remember { mutableStateOf<List<DeviceOut>?>(null) }
    var groups by remember { mutableStateOf<List<GroupOut>>(emptyList()) }
    var error by remember { mutableStateOf<AppError?>(null) }
    var reload by remember { mutableStateOf(0) }
    var selected by remember { mutableStateOf(setOf<Int>()) }
    var groupMode by remember { mutableStateOf(false) }
    var groupId by remember { mutableStateOf<Int?>(null) }
    var hint by remember { mutableStateOf(false) }
    LaunchedEffect(reload) {
        error = null
        runCatching { repository.refreshDevices() to repository.refreshGroups() }
            .onSuccess { (d, g) -> devices = d; groups = g }
            .onFailure { error = it.toAppError() }
    }
    Scaffold(topBar = { TopAppBar(title = { Text(stringResource(R.string.widget_config_title)) }) }) { padding ->
        val list = devices
        when {
            error == AppError.NotConfigured -> Text(stringResource(R.string.widget_setup_app_first), Modifier.padding(padding).padding(16.dp))
            error != null -> ErrorState(error!!, { reload++ }, Modifier.padding(padding))
            list == null -> LoadingBox(Modifier.padding(padding))
            else -> Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())) {
                if (!single && groups.isNotEmpty()) {
                    Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(!groupMode, { groupMode = false }, { Text(stringResource(R.string.widget_mode_devices)) })
                        FilterChip(groupMode, { groupMode = true }, { Text(stringResource(R.string.widget_mode_group)) })
                    }
                }
                if (groupMode) {
                    SectionTitle(stringResource(R.string.widget_or_group))
                    groups.forEach { g ->
                        Row(
                            Modifier.fillMaxWidth().selectable(groupId == g.id) { groupId = g.id }.padding(horizontal = 16.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(groupId == g.id, { groupId = g.id })
                            Text(g.name)
                        }
                    }
                } else {
                    SectionTitle(stringResource(if (single) R.string.widget_pick_device else R.string.widget_pick_devices))
                    list.forEach { d ->
                        val checked = d.id in selected
                        Row(
                            Modifier.fillMaxWidth().selectable(checked) {
                                selected = if (single) setOf(d.id) else if (checked) selected - d.id else selected + d.id
                            }.padding(horizontal = 16.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (single) RadioButton(checked, { selected = setOf(d.id) }) else Checkbox(checked, null)
                            Text(d.name)
                        }
                    }
                }
                if (hint) Text(stringResource(R.string.widget_pick_something), color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(16.dp))
                Button(
                    onClick = {
                        val config = when {
                            groupMode && groupId != null -> WidgetConfig.Group(groupId!!)
                            !groupMode && selected.isNotEmpty() ->
                                WidgetConfig.Devices(list.map { it.id }.filter { it in selected })
                            else -> null
                        }
                        if (config == null) hint = true else onSave(config)
                    },
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                ) { Text(stringResource(R.string.widget_create)) }
            }
        }
    }
}
