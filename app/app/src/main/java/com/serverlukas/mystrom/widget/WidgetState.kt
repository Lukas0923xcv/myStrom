package com.serverlukas.mystrom.widget

import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/** What a widget shows: one or more devices, or all devices of a group. */
@Serializable
sealed interface WidgetConfig {
    @Serializable
    data class Devices(val ids: List<Int>) : WidgetConfig

    @Serializable
    data class Group(val id: Int) : WidgetConfig
}

@Serializable
data class WidgetItem(
    val id: Int,
    val name: String,
    val relay: Boolean?,
    val powerW: Double?,
    val online: Boolean?,
    val busy: Boolean = false,
)

enum class WidgetError { UNREACHABLE, UNAUTHORIZED, RATE_LIMITED, SWITCH_FAILED }

data class WidgetData(
    val config: WidgetConfig?,
    val title: String?,
    val items: List<WidgetItem>,
    val updatedAt: Long?,
    val error: WidgetError?,
)

/**
 * Each widget keeps its own copy of the values it shows in Glance's
 * per-widget preferences, so it can redraw without network access.
 */
object WidgetState {
    private val json = Json { ignoreUnknownKeys = true }
    private val CONFIG = stringPreferencesKey("config")
    private val TITLE = stringPreferencesKey("title")
    private val ITEMS = stringPreferencesKey("items")
    private val UPDATED = longPreferencesKey("updated")
    private val ERROR = stringPreferencesKey("error")
    private val itemList = ListSerializer(WidgetItem.serializer())

    fun read(p: Preferences): WidgetData = WidgetData(
        config = p[CONFIG]?.let { runCatching { json.decodeFromString(WidgetConfig.serializer(), it) }.getOrNull() },
        title = p[TITLE],
        items = p[ITEMS]?.let { runCatching { json.decodeFromString(itemList, it) }.getOrNull() } ?: emptyList(),
        updatedAt = p[UPDATED],
        error = p[ERROR]?.let { runCatching { WidgetError.valueOf(it) }.getOrNull() },
    )

    fun writeConfig(p: MutablePreferences, config: WidgetConfig) {
        p[CONFIG] = json.encodeToString(WidgetConfig.serializer(), config)
    }

    fun writeItems(p: MutablePreferences, items: List<WidgetItem>, title: String?, updatedAt: Long?) {
        p[ITEMS] = json.encodeToString(itemList, items)
        if (title != null) p[TITLE] = title else p.remove(TITLE)
        if (updatedAt != null) p[UPDATED] = updatedAt
    }

    fun writeError(p: MutablePreferences, error: WidgetError?) {
        if (error != null) p[ERROR] = error.name else p.remove(ERROR)
    }
}
