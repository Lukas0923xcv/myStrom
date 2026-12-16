package com.serverlukas.mystrom.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.glance.action.actionParametersOf
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.glance.state.PreferencesGlanceStateDefinition
import androidx.hilt.work.HiltWorkerFactory
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.Configuration
import androidx.work.testing.WorkManagerTestInitHelper
import com.serverlukas.mystrom.data.ServerConfig
import com.serverlukas.mystrom.data.SettingsRepository
import com.serverlukas.mystrom.ui.TestServer
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import kotlinx.coroutines.runBlocking
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.Executor
import javax.inject.Inject

/**
 * Places a small widget, then taps it the way the launcher does, against the
 * real server and a fake plug. WorkManager never runs a job here, as on a
 * phone that holds back background work: the widget must still redraw.
 */
@HiltAndroidTest
@RunWith(AndroidJUnit4::class)
@Config(application = HiltTestApplication::class)
class WidgetFlowTest {
    @get:Rule
    val hilt = HiltAndroidRule(this)

    @Inject lateinit var settings: SettingsRepository
    @Inject lateinit var updater: WidgetUpdater
    @Inject lateinit var workerFactory: HiltWorkerFactory

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val manager = AppWidgetManager.getInstance(context)
    private val widgetId = 7

    @Before
    fun init() {
        assumeTrue(server != null)
        hilt.inject()
        server!!.reset()
        val config = Configuration.Builder()
            .setWorkerFactory(workerFactory)
            // Jobs are accepted but never started, like deferred background work.
            .setExecutor(Executor { })
            .setWorkerCoroutineContext(kotlinx.coroutines.Dispatchers.Unconfined)
            .build()
        WorkManagerTestInitHelper.initializeTestWorkManager(context, config)
        val provider = ComponentName(context, SmallPlugWidgetReceiver::class.java)
        shadowOf(manager).addInstalledProvider(AppWidgetProviderInfo().apply { this.provider = provider })
        shadowOf(manager).bindAppWidgetId(widgetId, provider)
        runBlocking { settings.save(ServerConfig(server!!.baseUrl, server!!.apiKey)) }
    }

    private fun shownText(): String {
        val texts = mutableListOf<String>()
        fun walk(v: View) {
            if (v is TextView && v.visibility == View.VISIBLE) texts += v.text.toString()
            if (v is ViewGroup) (0 until v.childCount).forEach { walk(v.getChildAt(it)) }
        }
        walk(shadowOf(manager).getViewFor(widgetId))
        return texts.joinToString(" | ")
    }

    @Test
    fun tapSwitchesPlugAndRedrawsAtOnce() = runBlocking {
        val deviceId = server!!.addPlug(0, "Kaffeemaschine")
        server!!.api("POST", "api/v1/devices/$deviceId/off", "")
        val glanceId = GlanceAppWidgetManager(context).getGlanceIdBy(widgetId)
        updateAppWidgetState(context, PreferencesGlanceStateDefinition, glanceId) { prefs ->
            prefs.toMutablePreferences().apply { WidgetState.writeConfig(this, WidgetConfig.Devices(listOf(deviceId))) }
        }

        updater.refreshAll()
        assertTrue(shownText(), shownText().contains("Kaffeemaschine"))
        assertTrue(shownText(), shownText().contains("Aus"))

        ToggleDeviceAction().onAction(context, glanceId, actionParametersOf(DEVICE_ID to deviceId))
        assertEquals(true, server!!.plugRelay(0))
        assertTrue(shownText(), shownText().contains("Ein"))

        ToggleDeviceAction().onAction(context, glanceId, actionParametersOf(DEVICE_ID to deviceId))
        assertEquals(false, server!!.plugRelay(0))
        assertTrue(shownText(), shownText().contains("Aus"))
    }

    @Test
    fun staleWidgetSwitchesToWhatItShows() = runBlocking {
        val deviceId = server!!.addPlug(0, "Lampe")
        server!!.api("POST", "api/v1/devices/$deviceId/off", "")
        val glanceId = GlanceAppWidgetManager(context).getGlanceIdBy(widgetId)
        updateAppWidgetState(context, PreferencesGlanceStateDefinition, glanceId) { prefs ->
            prefs.toMutablePreferences().apply { WidgetState.writeConfig(this, WidgetConfig.Devices(listOf(deviceId))) }
        }
        updater.refreshAll()
        // Someone switches the plug on elsewhere; the widget still shows "Aus".
        server!!.api("POST", "api/v1/devices/$deviceId/on", "")

        ToggleDeviceAction().onAction(context, glanceId, actionParametersOf(DEVICE_ID to deviceId))
        // The user tapped an "Aus" widget to switch on, so the plug must stay on.
        assertEquals(true, server!!.plugRelay(0))
        assertTrue(shownText(), shownText().contains("Ein"))
    }

    companion object {
        private var server: TestServer? = null

        @BeforeClass
        @JvmStatic
        fun startServer() {
            if (TestServer.available()) server = TestServer.start(plugs = 1)
        }

        @AfterClass
        @JvmStatic
        fun stopServer() {
            server?.stop()
        }
    }
}
