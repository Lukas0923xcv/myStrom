package com.serverlukas.mystrom.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.serverlukas.mystrom.BuildConfig
import com.serverlukas.mystrom.R
import com.serverlukas.mystrom.ui.common.CollectMessages
import com.serverlukas.mystrom.ui.common.ConfirmDialog
import com.serverlukas.mystrom.ui.common.Fmt
import com.serverlukas.mystrom.ui.common.HelpText
import com.serverlukas.mystrom.ui.common.NumberField
import com.serverlukas.mystrom.ui.common.SelectField
import com.serverlukas.mystrom.ui.common.SectionTitle
import com.serverlukas.mystrom.ui.common.message
import com.serverlukas.mystrom.ui.setup.ServerFields

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(onBack: () -> Unit, onLoggedOut: () -> Unit, vm: SettingsViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    var confirmLogout by rememberSaveable { mutableStateOf(false) }
    CollectMessages(vm.messages, snackbar)
    LaunchedEffect(s.loggedOut) { if (s.loggedOut) onLoggedOut() }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.settings_title)) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.action_back)) } },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())) {
            SectionTitle(stringResource(R.string.settings_server))
            Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ServerFields(
                    url = s.url, onUrl = vm::setUrl, key = s.key, onKey = vm::setKey,
                    keyLabel = stringResource(R.string.setup_key_label), enabled = !s.busy,
                    keySupporting = stringResource(R.string.settings_key_keep),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedButton(onClick = { vm.test() }, enabled = !s.busy) { Text(stringResource(R.string.setup_test)) }
                    Button(onClick = { vm.save() }, enabled = !s.busy) { Text(stringResource(R.string.action_save)) }
                }
                s.system?.let {
                    Text(
                        stringResource(R.string.settings_info, it.version, it.timezone, Fmt.number(it.pollIntervalSeconds, 0)),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                s.systemError?.let { Text(it.message(), color = MaterialTheme.colorScheme.error) }
            }
            SectionTitle(stringResource(R.string.settings_tile_title))
            Column(Modifier.padding(horizontal = 16.dp)) {
                SelectField(
                    stringResource(R.string.settings_tile_label),
                    listOf<Pair<Int?, String>>(null to stringResource(R.string.settings_tile_none)) + s.devices.map { it.id to it.name },
                    s.tileDeviceId,
                    vm::setTileDevice,
                )
                HelpText(stringResource(R.string.settings_tile_help))
            }
            SectionTitle(stringResource(R.string.settings_price_title))
            Column(Modifier.padding(horizontal = 16.dp)) {
                NumberField(s.price, vm::setPrice, stringResource(R.string.settings_price_label))
                HelpText(stringResource(R.string.settings_price_help))
            }
            SectionTitle(stringResource(R.string.settings_ntfy_title))
            Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.settings_ntfy_text))
                    s.system?.let {
                        Text(
                            stringResource(if (it.ntfyConfigured) R.string.settings_ntfy_configured else R.string.settings_ntfy_missing),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    OutlinedButton(onClick = { vm.testNotification() }, enabled = s.system?.ntfyConfigured == true) {
                        Text(stringResource(R.string.settings_ntfy_test))
                    }
                }
            }
            HorizontalDivider(Modifier.padding(vertical = 16.dp))
            Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { confirmLogout = true },
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) { Text(stringResource(R.string.settings_logout)) }
                Text(stringResource(R.string.settings_app_version, BuildConfig.VERSION_NAME), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
    if (confirmLogout) {
        ConfirmDialog(
            stringResource(R.string.settings_logout_confirm), stringResource(R.string.settings_logout),
            { confirmLogout = false; vm.logout() }, { confirmLogout = false },
        )
    }
}
