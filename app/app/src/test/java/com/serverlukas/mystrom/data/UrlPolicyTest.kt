package com.serverlukas.mystrom.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UrlPolicyTest {
    private fun allowed(url: String) = SettingsRepository.isAllowed(url)

    @Test
    fun httpsAlwaysAllowed() {
        assertTrue(allowed("https://mystrom.server-lukas.com/"))
        assertTrue(allowed("https://8.8.8.8/"))
    }

    @Test
    fun httpOnlyForHomeNetwork() {
        assertTrue(allowed("http://192.168.1.50:8080/"))
        assertTrue(allowed("http://10.0.0.5:8080/"))
        assertTrue(allowed("http://172.20.1.1/"))
        assertTrue(allowed("http://100.101.102.103/")) // Tailscale/CGNAT
        assertTrue(allowed("http://mystrom.local:8080/"))
        assertTrue(allowed("http://nas:8080/"))
        assertTrue(allowed("http://[fd00::5]:8080/"))
        assertFalse(allowed("http://mystrom.server-lukas.com/"))
        assertFalse(allowed("http://8.8.8.8/"))
        assertFalse(allowed("http://172.32.0.1/"))
        assertFalse(allowed("http://192.168.1.50.nip.io/"))
        assertFalse(allowed("ftp://192.168.1.5/"))
        // Public addresses in disguise
        assertFalse(allowed("http://3627733018/"))
        assertFalse(allowed("http://0x08080808/"))
        assertFalse(allowed("http://010.0.0.1/"))
        assertFalse(allowed("http://10.1/"))
    }

    @Test
    fun apiKeyCharacters() {
        assertTrue(SettingsRepository.isValidKey("w8RMg6DFLfa_vcSJcWSwDHOUIPtj48hglBw4kmwfiRo"))
        assertFalse(SettingsRepository.isValidKey("abc\ndef"))
        assertFalse(SettingsRepository.isValidKey("schlüssel"))
        assertFalse(SettingsRepository.isValidKey("abc\u200Bdef"))
    }
}
