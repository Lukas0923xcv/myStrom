package com.serverlukas.mystrom.ui.common

import android.content.res.Resources
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.serverlukas.mystrom.R
import com.serverlukas.mystrom.data.AppError

fun AppError.message(res: Resources): String = when (this) {
    AppError.NotConfigured -> res.getString(R.string.error_not_configured)
    AppError.ServerUnreachable -> res.getString(R.string.error_server_unreachable)
    AppError.Unauthorized -> res.getString(R.string.error_unauthorized)
    is AppError.RateLimited -> retryAfterSeconds?.let {
        res.getString(R.string.error_rate_limited, (it + 59) / 60)
    } ?: res.getString(R.string.error_rate_limited_generic)
    AppError.DeviceUnreachable -> res.getString(R.string.error_device_unreachable)
    AppError.DeviceAuthFailed -> res.getString(R.string.error_device_auth)
    AppError.DeviceExists -> res.getString(R.string.error_device_exists)
    AppError.UnsupportedDevice -> res.getString(R.string.error_unsupported_device)
    AppError.NtfyNotConfigured -> res.getString(R.string.error_ntfy_not_configured)
    is AppError.Validation -> message?.let { res.getString(R.string.error_validation, it) }
        ?: res.getString(R.string.error_validation_generic)
    is AppError.Server -> res.getString(R.string.error_server, status, message ?: code ?: "")
}

@Composable
fun AppError.message(): String = message(LocalResources.current)

/** Full-screen error with a retry button; the icon tells the three common cases apart. */
@Composable
fun ErrorState(error: AppError, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    val icon = when (error) {
        AppError.ServerUnreachable -> Icons.Outlined.CloudOff
        AppError.Unauthorized, is AppError.RateLimited -> Icons.Outlined.Key
        else -> Icons.Outlined.ErrorOutline
    }
    Column(
        modifier = modifier.fillMaxWidth().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.error)
        Text(error.message(), textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyLarge)
        Button(onClick = onRetry) { Text(stringResource(R.string.action_retry)) }
    }
}
