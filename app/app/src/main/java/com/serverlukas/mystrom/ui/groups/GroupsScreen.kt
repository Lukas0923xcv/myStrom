package com.serverlukas.mystrom.ui.groups

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.serverlukas.mystrom.R
import com.serverlukas.mystrom.ui.common.CollectMessages
import com.serverlukas.mystrom.ui.common.EmptyHint
import com.serverlukas.mystrom.ui.common.ErrorState
import com.serverlukas.mystrom.ui.common.LoadingBox
import com.serverlukas.mystrom.ui.common.OnResume
import com.serverlukas.mystrom.ui.common.SectionTitle

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GroupsScreen(
    onEditGroup: (Int) -> Unit,
    onEditScene: (Int) -> Unit,
    contentPadding: PaddingValues,
    vm: GroupsViewModel = hiltViewModel(),
) {
    val s by vm.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    CollectMessages(vm.messages, snackbar)
    OnResume(vm::refresh)
    Scaffold(
        topBar = { TopAppBar(title = { Text(stringResource(R.string.groups_title)) }) },
        snackbarHost = { SnackbarHost(snackbar) },
        modifier = Modifier.padding(contentPadding),
    ) { padding ->
        val groups = s.groups
        val scenes = s.scenes
        PullToRefreshBox(s.refreshing && groups != null, { vm.refresh(userInitiated = true) }, Modifier.fillMaxSize().padding(padding)) {
            when {
                groups == null && s.error != null -> ErrorState(s.error!!, vm::refresh)
                groups == null || scenes == null -> LoadingBox()
                else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
                    item { Header(stringResource(R.string.groups_section), stringResource(R.string.group_new)) { onEditGroup(0) } }
                    if (groups.isEmpty()) item { EmptyHint(stringResource(R.string.group_empty)) }
                    items(groups, key = { "g${it.id}" }) { g ->
                        ListItem(
                            headlineContent = { Text(g.name) },
                            supportingContent = { Text(pluralStringResource(R.plurals.device_count, g.deviceIds.size, g.deviceIds.size)) },
                            trailingContent = {
                                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    OutlinedButton(onClick = { vm.switchGroup(g, true) }) { Text(stringResource(R.string.action_on)) }
                                    OutlinedButton(onClick = { vm.switchGroup(g, false) }) { Text(stringResource(R.string.action_off)) }
                                }
                            },
                            modifier = Modifier.clickable { onEditGroup(g.id) },
                        )
                    }
                    item { Header(stringResource(R.string.scenes_section), stringResource(R.string.scene_new)) { onEditScene(0) } }
                    if (scenes.isEmpty()) item { EmptyHint(stringResource(R.string.scene_empty)) }
                    items(scenes, key = { "s${it.id}" }) { scene ->
                        ListItem(
                            headlineContent = { Text(scene.name) },
                            supportingContent = { Text(pluralStringResource(R.plurals.device_count, scene.actions.size, scene.actions.size)) },
                            trailingContent = {
                                FilledTonalButton(onClick = { vm.activateScene(scene) }) { Text(stringResource(R.string.action_activate)) }
                            },
                            modifier = Modifier.clickable { onEditScene(scene.id) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun Header(title: String, addLabel: String, onAdd: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        SectionTitle(title, Modifier.weight(1f))
        TextButton(onClick = onAdd, modifier = Modifier.padding(end = 8.dp, top = 8.dp)) {
            Icon(Icons.Outlined.Add, null)
            Text(addLabel)
        }
    }
}
