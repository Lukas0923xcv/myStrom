package com.serverlukas.mystrom.data

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import java.io.File
import java.nio.file.Files

/** Plain-text stand-in: the Android Keystore does not exist on the JVM. */
class PlainKeyCipher @javax.inject.Inject constructor() : KeyCipher {
    override fun encrypt(plain: String) = "plain:$plain"
    override fun decrypt(blob: String) = blob.removePrefix("plain:")
}

/** ApiProvider without Android: forConfig() never touches the settings store. */
fun testProvider(): ApiProvider {
    val dir: File = Files.createTempDirectory("ds").toFile()
    val store = PreferenceDataStoreFactory.create { File(dir, "t.preferences_pb") }
    return ApiProvider(SettingsRepository(store, PlainKeyCipher()))
}
