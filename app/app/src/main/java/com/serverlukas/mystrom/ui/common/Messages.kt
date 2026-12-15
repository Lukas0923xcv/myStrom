package com.serverlukas.mystrom.ui.common

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalResources
import com.serverlukas.mystrom.ui.overview.UiMessage
import kotlinx.coroutines.flow.Flow

/** Shows a view model's one-off messages in a snackbar. */
@Composable
fun CollectMessages(messages: Flow<UiMessage>, snackbar: SnackbarHostState) {
    val res = LocalResources.current
    LaunchedEffect(messages) {
        messages.collect { msg ->
            snackbar.showSnackbar(
                when (msg) {
                    is UiMessage.Error -> msg.error.message(res)
                    is UiMessage.Text -> res.getString(msg.res, *msg.args.toTypedArray())
                },
            )
        }
    }
}
