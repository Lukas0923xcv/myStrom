package com.serverlukas.mystrom.tile

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.serverlukas.mystrom.MainActivity
import com.serverlukas.mystrom.R
import com.serverlukas.mystrom.api.models.DeviceOut
import com.serverlukas.mystrom.data.MyStromRepository
import com.serverlukas.mystrom.data.SettingsRepository
import com.serverlukas.mystrom.data.SwitchAction
import com.serverlukas.mystrom.ui.common.Fmt
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Quick Settings tile that shows and switches one device chosen in the settings. */
@AndroidEntryPoint
class PlugTileService : TileService() {
    @Inject lateinit var repository: MyStromRepository
    @Inject lateinit var settings: SettingsRepository

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onStartListening() {
        super.onStartListening()
        scope.launch {
            val id = settings.tileDeviceId.first()
            if (id == null || settings.current() == null) {
                render(null, null)
                return@launch
            }
            render(repository.device(id), id)
            runCatching { repository.getDevice(id) }
                .onSuccess { render(it, id) }
                .onFailure { render(null, id, offline = true) }
        }
    }

    override fun onClick() {
        super.onClick()
        // Switching a plug must not be possible from a locked phone.
        if (isLocked) unlockAndRun { toggle() } else toggle()
    }

    private fun toggle() {
        scope.launch {
            val id = settings.tileDeviceId.first()
            if (id == null || settings.current() == null) {
                openApp()
                return@launch
            }
            val current = repository.device(id)
            qsTile?.let {
                it.state = if (current?.state?.relay == true) Tile.STATE_INACTIVE else Tile.STATE_ACTIVE
                it.updateTile()
            }
            runCatching { repository.switch(id, SwitchAction.TOGGLE) }
                .onSuccess { render(it, id) }
                .onFailure { render(current, id, offline = true) }
        }
    }

    private fun render(device: DeviceOut?, id: Int?, offline: Boolean = false) {
        val tile = qsTile ?: return
        tile.icon = Icon.createWithResource(this, R.drawable.ic_tile_plug)
        when {
            id == null -> {
                tile.label = getString(R.string.tile_label)
                tile.state = Tile.STATE_INACTIVE
                setSubtitle(tile, getString(R.string.tile_not_set))
            }
            device == null || offline || device.state.online == false -> {
                tile.label = device?.name ?: getString(R.string.tile_label)
                // Not STATE_UNAVAILABLE: Android ignores taps on unavailable tiles,
                // so one timeout would leave the tile dead until the shade reopens.
                tile.state = Tile.STATE_INACTIVE
                setSubtitle(tile, getString(R.string.badge_offline))
            }
            else -> {
                tile.label = device.name
                tile.state = if (device.state.relay == true) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
                setSubtitle(tile, Fmt.watts(resources, device.state.powerW))
            }
        }
        tile.updateTile()
    }

    private fun setSubtitle(tile: Tile, text: String) {
        tile.subtitle = text
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    private fun openApp() {
        val intent = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE))
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        /** Ask the system to redraw the tile, e.g. after another device was chosen. */
        fun refresh(context: Context) {
            requestListeningState(context, ComponentName(context, PlugTileService::class.java))
        }
    }
}
