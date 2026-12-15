package com.serverlukas.mystrom.ui

import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.printToString
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import com.serverlukas.mystrom.MainActivity
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Drives the real screens against the real server. Each test starts at the
 * setup screen with fresh app data, like a first install.
 */
@HiltAndroidTest
@RunWith(AndroidJUnit4::class)
@Config(application = HiltTestApplication::class, qualifiers = "w411dp-h891dp-xxhdpi")
class AppFlowTest {
    @get:Rule(order = 0)
    val hilt = HiltAndroidRule(this)

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<MainActivity>()

    @Before
    fun init() {
        assumeTrue(server != null)
        hilt.inject()
        server!!.reset()
    }

    /** Writes the visible semantics tree next to the screenshots when a step fails. */
    @get:Rule(order = 2)
    val dumpOnFailure = object : org.junit.rules.TestWatcher() {
        override fun failed(e: Throwable?, description: org.junit.runner.Description) {
            runCatching {
                val tree = compose.onRoot().printToString(maxDepth = 30) + "\n\n=== unmerged ===\n" + compose.onRoot(useUnmergedTree = true).printToString(maxDepth = 40)
                java.io.File("build/outputs/roborazzi").mkdirs()
                java.io.File("build/outputs/roborazzi/${description.methodName}-tree.txt").writeText(tree)
            }
        }
    }

    private fun waitForText(text: String, substring: Boolean = false, timeout: Long = 15_000) {
        compose.waitUntil(timeout) {
            compose.onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun field(label: String) = compose.onNode(hasSetTextAction() and hasText(label, substring = true))

    private fun clickText(text: String) {
        val matcher = (hasText(text) or hasContentDescription(text)) and hasClickAction()
        // Extended buttons animate their label in, so it is not there on the first frame.
        compose.waitUntil(10_000) { compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
        // Buttons below the fold must be scrolled into view first, as a user would.
        runCatching { compose.onNode(matcher).performScrollTo() }
        compose.onNode(matcher).performClick()
    }

    private fun shot(name: String) = compose.onRoot().captureRoboImage("build/outputs/roborazzi/$name.png")

    private fun setup() {
        val s = server!!
        waitForText("Einrichtung")
        shot("01-setup")
        field("Server-Adresse").performTextInput(s.baseUrl)
        field("API-Schlüssel").performTextInput(s.apiKey)
        clickText("Speichern und weiter")
        waitForText("Übersicht")
    }

    @Test
    fun setupAddDeviceAndToggle() {
        val s = server!!
        setup()
        waitForText("Noch keine Geräte")
        shot("02-overview-empty")
        compose.onNode(hasText("Gerät hinzufügen") and hasClickAction()).performClick()
        waitForText("Per IP-Adresse")
        field("IP-Adresse").performTextInput("127.0.0.1")
        // The port field starts with 80; the fake plug listens elsewhere.
        compose.onNode(hasSetTextAction() and hasText("80")).performTextReplacement("${s.plugPorts[0]}")
        field("Name").performTextInput("Kaffeemaschine")
        clickText("Hinzufügen")
        waitForText("Aktuelle Leistung")
        shot("03-device-detail")
        compose.onNode(SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsProperties.ToggleableState)).performClick()
        compose.waitUntil(10_000) { s.plugRelay(0) }
        assertTrue(s.plugRelay(0))
    }

    @Test
    fun scheduleShowsUpAfterSaving() {
        val s = server!!
        s.addPlug(1, "Licht Dalu")
        setup()
        clickText("Zeitpläne")
        waitForText("Noch keine Zeitpläne")
        clickText("Neuer Zeitplan")
        waitForText("Wochentage")
        shot("04-schedule-editor")
        clickText("Speichern")
        // The bug from the field: the list did not reload after saving.
        waitForText("Licht Dalu", substring = true)
        shot("05-schedules-list")
        assertTrue(s.api("GET", "api/v1/schedules").contains("\"target_type\":\"device\""))
    }

    @Test
    fun finishedTimerDisappearsAndRunningTimerCanBeCancelled() {
        val s = server!!
        val id = s.addPlug(1, "Licht Dalu")
        // The situation from the field: a timer that the server runs while the list is open.
        s.api("POST", "api/v1/timers", """{"target_id":$id,"action":"on","minutes":1}""")
        s.api("POST", "api/v1/timers", """{"target_id":$id,"action":"off","minutes":60}""")
        setup()
        clickText("Zeitpläne")
        waitForText("Licht Dalu: Ein um", substring = true)
        waitForText("Licht Dalu: Aus um", substring = true)
        shot("06-timers")
        compose.waitUntil(90_000) {
            compose.onAllNodesWithText("Licht Dalu: Ein um", substring = true).fetchSemanticsNodes().isEmpty()
        }
        assertTrue(s.plugRelay(1))
        clickText("Timer abbrechen")
        waitForText("Keine laufenden Timer")
        assertEquals("[]", s.api("GET", "api/v1/timers?device_id=$id").trim())
    }

    @Test
    fun priceShowsCostsAndOrderCanBeChanged() {
        val s = server!!
        s.addPlug(0, "Aaa Lampe")
        s.addPlug(1, "Bbb Boiler")
        setup()
        waitForText("heute", substring = true)
        clickText("Einstellungen")
        field("Rappen pro kWh").performTextInput("29.5")
        shot("10-settings")
        compose.activity.onBackPressedDispatcher.onBackPressed()
        // Overview header: power, today's kWh and its cost.
        waitForText("CHF", substring = true)
        shot("11-overview-costs")
        compose.onNode(hasText("Zusammen", substring = true) and hasClickAction()).performClick()
        waitForText("Total", substring = true)
        shot("13-energy")
        compose.activity.onBackPressedDispatcher.onBackPressed()
        clickText("Reihenfolge ändern")
        clickText("Bbb Boiler nach oben")
        clickText("Speichern")
        waitForText("Übersicht")
        val devices = org.json.JSONArray(s.api("GET", "api/v1/devices"))
        assertEquals("Bbb Boiler", devices.getJSONObject(0).getString("name"))
    }

    @Test
    fun sunScheduleWhenServerSupportsIt() {
        val s = server!!
        assumeTrue("sun_schedules" in s.features)
        s.addPlug(0, "Gartenlicht")
        setup()
        clickText("Zeitpläne")
        clickText("Neuer Zeitplan")
        clickText("Sonnenuntergang")
        field("Verschiebung").performTextReplacement("-30")
        shot("12-sun-schedule-editor")
        clickText("Speichern")
        waitForText("Sonnenuntergang -30 Min.", substring = true)
        assertTrue(s.api("GET", "api/v1/schedules").contains("\"trigger\":\"sunset\""))
    }

    @Test
    fun oldServerHidesNewOptions() {
        val s = server!!
        assumeTrue(s.features.isEmpty())
        s.addPlug(0, "Lampe")
        setup()
        clickText("Zeitpläne")
        clickText("Neuer Zeitplan")
        waitForText("Wochentage")
        assertTrue(compose.onAllNodesWithText("Sonnenuntergang").fetchSemanticsNodes().isEmpty())
        clickText("Speichern")
        waitForText("Lampe", substring = true)
        compose.activity.onBackPressedDispatcher.onBackPressed()
        clickText("Regeln")
        clickText("Neue Regel")
        waitForText("Fertig-Meldung")
        assertTrue(compose.onAllNodesWithText("Standby-Aus").fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun standbyRuleWhenServerSupportsIt() {
        val s = server!!
        assumeTrue("standby_rule" in s.features)
        s.addPlug(0, "Fernseher")
        setup()
        clickText("Regeln")
        clickText("Neue Regel")
        clickText("Standby-Aus")
        waitForText("Standby unter (W)")
        clickText("Speichern")
        waitForText("Unter 5 W länger als 15 Min.", substring = true)
    }

    @Test
    fun ruleEditorAndEvents() {
        val s = server!!
        s.addPlug(0, "Waschmaschine")
        setup()
        clickText("Regeln")
        waitForText("Noch keine Regeln", substring = true)
        clickText("Neue Regel")
        waitForText("Fertig-Meldung")
        shot("07-rule-editor")
        clickText("Speichern")
        waitForText("Waschmaschine")
        waitForText("Bereit", substring = true)
        shot("08-rules-list")
        clickText("Ereignisse")
        waitForText("Gerät hinzugefügt", substring = true)
        shot("09-events")
    }

    companion object {
        private var server: TestServer? = null

        @BeforeClass
        @JvmStatic
        fun startServer() {
            if (TestServer.available()) server = TestServer.start()
        }

        @AfterClass
        @JvmStatic
        fun stopServer() {
            server?.stop()
        }
    }
}
