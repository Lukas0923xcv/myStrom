package com.serverlukas.mystrom.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

data class ServerConfig(val baseUrl: String, val apiKey: String)

@Singleton
class SettingsRepository @Inject constructor(
    private val store: DataStore<Preferences>,
    private val cipher: KeyCipher,
) {
    /** Null until the user finished the setup (or the stored key cannot be decrypted). */
    val config: Flow<ServerConfig?> = store.data
        .map { prefs ->
            val url = prefs[URL] ?: return@map null
            val key = prefs[KEY]?.let(cipher::decrypt) ?: return@map null
            ServerConfig(url, key)
        }
        .distinctUntilChanged()

    suspend fun current(): ServerConfig? = config.first()

    suspend fun save(config: ServerConfig) {
        val encrypted = cipher.encrypt(config.apiKey)
        store.edit {
            it[URL] = config.baseUrl
            it[KEY] = encrypted
        }
    }

    suspend fun clear() {
        store.edit { it.clear() }
    }

    companion object {
        private val URL = stringPreferencesKey("server_url")
        private val KEY = stringPreferencesKey("api_key_encrypted")

        /** Accepts "mystrom.example.com" as well as full URLs; Retrofit needs the trailing slash. */
        fun normalizeUrl(input: String): String? {
            var url = input.trim()
            if (url.isEmpty()) return null
            if (!url.startsWith("http://") && !url.startsWith("https://")) url = "https://$url"
            val parsed = runCatching { java.net.URI(url) }.getOrNull() ?: return null
            if (parsed.host.isNullOrBlank()) return null
            return if (url.endsWith("/")) url else "$url/"
        }
    }
}
