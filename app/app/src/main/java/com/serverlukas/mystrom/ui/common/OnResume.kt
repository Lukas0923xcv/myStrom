package com.serverlukas.mystrom.ui.common

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.lifecycle.compose.LifecycleResumeEffect

/**
 * Runs [action] whenever the screen becomes visible again: after returning
 * from an editor, switching tabs or bringing the app back to the front.
 * Lists loaded only once went stale and made saved items look lost.
 */
@Composable
fun OnResume(action: () -> Unit) {
    val current by rememberUpdatedState(action)
    LifecycleResumeEffect(Unit) {
        current()
        onPauseOrDispose { }
    }
}
