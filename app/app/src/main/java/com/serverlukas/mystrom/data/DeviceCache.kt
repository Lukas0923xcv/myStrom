package com.serverlukas.mystrom.data

import android.content.Context
import com.serverlukas.mystrom.api.models.DeviceOut
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.serialization.builtins.ListSerializer
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Last known devices, so the overview still shows something useful (marked
 * as not current) while the server cannot be reached.
 */
interface DeviceCache {
    fun load(): List<DeviceOut>?
    fun save(devices: List<DeviceOut>)
    fun clear()

    /** For tests and code paths without Android storage. */
    object None : DeviceCache {
        override fun load(): List<DeviceOut>? = null
        override fun save(devices: List<DeviceOut>) = Unit
        override fun clear() = Unit
    }
}

@Singleton
class FileDeviceCache @Inject constructor(@ApplicationContext context: Context) : DeviceCache {
    // App-private storage; backups are disabled for the whole app.
    private val file = File(context.filesDir, "devices-cache.json")
    private val serializer = ListSerializer(DeviceOut.serializer())

    override fun load(): List<DeviceOut>? =
        runCatching { MyStromJson.json.decodeFromString(serializer, file.readText()) }.getOrNull()

    override fun save(devices: List<DeviceOut>) {
        runCatching {
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(MyStromJson.json.encodeToString(serializer, devices))
            tmp.renameTo(file)
        }
    }

    override fun clear() {
        file.delete()
    }
}
