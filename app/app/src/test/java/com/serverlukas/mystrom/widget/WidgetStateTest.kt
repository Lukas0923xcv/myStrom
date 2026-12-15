package com.serverlukas.mystrom.widget

import androidx.datastore.preferences.core.mutablePreferencesOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WidgetStateTest {
    @Test
    fun roundTripsConfigItemsAndError() {
        val prefs = mutablePreferencesOf()
        WidgetState.writeConfig(prefs, WidgetConfig.Group(4))
        val items = listOf(WidgetItem(1, "Boiler", relay = true, powerW = 2000.0, online = true), WidgetItem(2, "TV", null, null, false))
        WidgetState.writeItems(prefs, items, "Wohnzimmer", 1_800_000_000_000)
        WidgetState.writeError(prefs, WidgetError.UNREACHABLE)

        val data = WidgetState.read(prefs)
        assertEquals(WidgetConfig.Group(4), data.config)
        assertEquals(items, data.items)
        assertEquals("Wohnzimmer", data.title)
        assertEquals(WidgetError.UNREACHABLE, data.error)

        WidgetState.writeError(prefs, null)
        WidgetState.writeConfig(prefs, WidgetConfig.Devices(listOf(3, 1)))
        val again = WidgetState.read(prefs)
        assertNull(again.error)
        assertEquals(WidgetConfig.Devices(listOf(3, 1)), again.config)
    }

    @Test
    fun emptyStateIsUnconfigured() {
        val data = WidgetState.read(mutablePreferencesOf())
        assertNull(data.config)
        assertEquals(emptyList<WidgetItem>(), data.items)
    }
}
