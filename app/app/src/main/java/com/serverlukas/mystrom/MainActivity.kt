package com.serverlukas.mystrom

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.serverlukas.mystrom.ui.nav.AppNavHost
import com.serverlukas.mystrom.ui.theme.MyStromTheme
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MyStromTheme { AppNavHost() }
        }
    }
}
