package com.serverlukas.mystrom.data

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import java.io.File
import java.nio.file.Files

/** ApiProvider without Android: forConfig() never touches the settings store. */
fun testProvider(): ApiProvider {
    val dir: File = Files.createTempDirectory("ds").toFile()
    val store = PreferenceDataStoreFactory.create { File(dir, "t.preferences_pb") }
    return ApiProvider(SettingsRepository(store, KeyCipher()))
}
