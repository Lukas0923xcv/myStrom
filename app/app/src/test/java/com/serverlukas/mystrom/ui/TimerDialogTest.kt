package com.serverlukas.mystrom.ui

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.serverlukas.mystrom.ui.common.Names
import com.serverlukas.mystrom.ui.schedules.TimerDialog
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TimerDialogTest {
    @get:Rule val compose = createComposeRule()

    @Test fun timerDialogWithGroup() {
        val g = com.serverlukas.mystrom.api.models.GroupOut(1, "Wohnzimmer", null, 0, emptyList())
        compose.setContent { TimerDialog(Names(groups = listOf(g)), {}, { _, _, _, _ -> }) }
        compose.onNodeWithText("Wohnzimmer").assertExists()
    }

    @Test fun timerDialog() {
        compose.setContent { TimerDialog(Names(), {}, { _, _, _, _ -> }) }
        compose.onNodeWithText("Timer stellen").assertExists()
    }
}
