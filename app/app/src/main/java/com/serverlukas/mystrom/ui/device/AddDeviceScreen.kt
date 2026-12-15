package com.serverlukas.mystrom.ui.device

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.serverlukas.mystrom.R
import com.serverlukas.mystrom.ui.common.EmptyHint
import com.serverlukas.mystrom.ui.common.HelpText
import com.serverlukas.mystrom.ui.common.SectionTitle
import com.serverlukas.mystrom.ui.common.message

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddDeviceScreen(onBack: () -> Unit, onAdded: (Int) -> Unit, vm: AddDeviceViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    LaunchedEffect(s.addedId) { s.addedId?.let(onAdded) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.add_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.action_back)) }
                },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SectionTitle(stringResource(R.string.add_discovered), Modifier.weight(1f))
                if (s.searching) {
                    CircularProgressIndicator(Modifier.size(20.dp).padding(end = 16.dp), strokeWidth = 2.dp)
                } else {
                    IconButton(onClick = vm::search) { Icon(Icons.Outlined.Refresh, stringResource(R.string.add_search_again)) }
                }
            }
            val found = s.discovered
            if (found != null && found.isEmpty()) EmptyHint(stringResource(R.string.add_discovered_empty))
            found?.forEach { d ->
                ListItem(
                    headlineContent = { Text(d.typeName ?: d.typeCode.toString()) },
                    supportingContent = { Text("${d.host} · ${d.mac}") },
                    trailingContent = {
                        when {
                            d.deviceId != null -> Text(stringResource(R.string.add_already), style = MaterialTheme.typography.bodySmall)
                            !d.supported -> Text(stringResource(R.string.add_unsupported), style = MaterialTheme.typography.bodySmall)
                            else -> TextButton(onClick = { vm.use(d) }) { Text(stringResource(R.string.add_use)) }
                        }
                    },
                )
            }
            SectionTitle(stringResource(R.string.add_manual))
            Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(s.host, { v -> vm.update { it.copy(host = v) } }, label = { Text(stringResource(R.string.field_host)) }, singleLine = true, modifier = Modifier.weight(3f))
                    OutlinedTextField(
                        s.port, { v -> vm.update { it.copy(port = v.filter(Char::isDigit).take(5)) } },
                        label = { Text(stringResource(R.string.field_port)) }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f),
                    )
                }
                OutlinedTextField(
                    s.name, { v -> vm.update { it.copy(name = v) } },
                    label = { Text(stringResource(R.string.field_name) + " " + stringResource(R.string.optional_suffix)) },
                    singleLine = true, modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    s.token, { v -> vm.update { it.copy(token = v) } },
                    label = { Text(stringResource(R.string.field_token) + " " + stringResource(R.string.optional_suffix)) },
                    singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth(),
                )
                HelpText(stringResource(R.string.add_token_help))
                s.inputError?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error) }
                s.error?.let { Text(it.message(), color = MaterialTheme.colorScheme.error) }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(onClick = vm::add, enabled = !s.busy) { Text(stringResource(R.string.add_submit)) }
                    if (s.busy) CircularProgressIndicator(Modifier.size(24.dp))
                }
            }
        }
    }
}
