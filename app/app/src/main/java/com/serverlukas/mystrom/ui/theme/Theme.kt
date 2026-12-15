package com.serverlukas.mystrom.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

private val Light = lightColorScheme(
    primary = Color(0xFF1B6C3A),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFA4F4B4),
    onPrimaryContainer = Color(0xFF00210C),
    secondary = Color(0xFF506352),
    tertiary = Color(0xFF3A646F),
    error = Color(0xFFBA1A1A),
)

private val Dark = darkColorScheme(
    primary = Color(0xFF89D79A),
    onPrimary = Color(0xFF00391A),
    primaryContainer = Color(0xFF005228),
    onPrimaryContainer = Color(0xFFA4F4B4),
    secondary = Color(0xFFB7CCB7),
    tertiary = Color(0xFFA2CDDA),
    error = Color(0xFFFFB4AB),
)

/** Follows the system dark mode; uses wallpaper colours on Android 12+. */
@Composable
fun MyStromTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val context = LocalContext.current
    val scheme = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        dark -> Dark
        else -> Light
    }
    MaterialTheme(colorScheme = scheme, content = content)
}
