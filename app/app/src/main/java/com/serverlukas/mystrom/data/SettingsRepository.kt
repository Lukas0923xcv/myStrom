package com.serverlukas.mystrom.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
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

    /** Electricity price in Rappen per kWh, only on this phone; null hides costs. */
    val pricePerKwhRp: Flow<Double?> = store.data.map { it[PRICE] }.distinctUntilChanged()

    suspend fun setPrice(rp: Double?) {
        store.edit { if (rp == null) it.remove(PRICE) else it[PRICE] = rp }
    }

    /** Device switched by the Quick Settings tile. */
    val tileDeviceId: Flow<Int?> = store.data.map { it[TILE_DEVICE] }.distinctUntilChanged()

    suspend fun setTileDevice(id: Int?) {
        store.edit { if (id == null) it.remove(TILE_DEVICE) else it[TILE_DEVICE] = id }
    }

    suspend fun clear() {
        store.edit { it.clear() }
    }

    companion object {
        private val URL = stringPreferencesKey("server_url")
        private val KEY = stringPreferencesKey("api_key_encrypted")
        private val PRICE = doublePreferencesKey("price_rp_per_kwh")
        private val TILE_DEVICE = intPreferencesKey("tile_device_id")

        /**
         * Plain http is only acceptable inside the home network: everywhere
         * else the bearer key would travel readable by anyone on the path.
         * Decided from the address itself, without DNS, so a public name
         * cannot sneak through by resolving to a private address.
         */
        fun isAllowed(url: String): Boolean {
            val uri = runCatching { java.net.URI(url) }.getOrNull() ?: return false
            if (uri.scheme == "https") return true
            if (uri.scheme != "http") return false
            return isHomeNetworkHost(uri.host ?: return false)
        }

        /**
         * The key goes into an HTTP header, which only allows printable ASCII;
         * anything else (a pasted line break, an umlaut) would crash OkHttp.
         */
        fun isValidKey(key: String): Boolean = key.isNotEmpty() && key.all { it in '!'..'~' }

        fun isHomeNetworkHost(rawHost: String): Boolean {
            val host = rawHost.lowercase().trim('[', ']')
            if (!host.contains('.') && !host.contains(':')) {
                // A single label like "nas" is local, but "3627733018" or
                // "0x08080808" are public IPs in disguise.
                val numeric = host.all { it.isDigit() } || host.startsWith("0x")
                return !numeric && host.isNotEmpty()
            }
            if (LOCAL_SUFFIXES.any { host.endsWith(it) }) return true
            val parts = host.split('.')
            // Leading zeros mean octal to some resolvers: "010.0.0.1" may be 8.0.0.1.
            if (parts.all { p -> p.isNotEmpty() && p.all { it.isDigit() } } && parts.any { it.length > 1 && it.startsWith('0') }) {
                return false
            }
            val v4 = parts.mapNotNull { it.toIntOrNull() }.takeIf { it.size == 4 && parts.size == 4 }
            if (v4 != null) {
                val (a, b) = v4
                return a == 10 || a == 127 || (a == 172 && b in 16..31) || (a == 192 && b == 168) ||
                    (a == 169 && b == 254) || (a == 100 && b in 64..127)
            }
            if (host.contains(':')) {
                return host == "::1" || host.startsWith("fc") || host.startsWith("fd") || host.startsWith("fe80")
            }
            return false
        }

        private val LOCAL_SUFFIXES = listOf(".local", ".lan", ".home", ".home.arpa", ".internal", ".localdomain", ".fritz.box")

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
