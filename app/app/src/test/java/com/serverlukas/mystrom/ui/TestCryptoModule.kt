package com.serverlukas.mystrom.ui

import com.serverlukas.mystrom.data.KeyCipher
import com.serverlukas.mystrom.data.PlainKeyCipher
import com.serverlukas.mystrom.di.CryptoModule
import dagger.Binds
import dagger.Module
import dagger.hilt.components.SingletonComponent
import dagger.hilt.testing.TestInstallIn

@Module
@TestInstallIn(components = [SingletonComponent::class], replaces = [CryptoModule::class])
abstract class TestCryptoModule {
    @Binds
    abstract fun keyCipher(impl: PlainKeyCipher): KeyCipher
}
