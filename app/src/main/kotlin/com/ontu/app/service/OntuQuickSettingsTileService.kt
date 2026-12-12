package com.ontu.app.service

import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.ontu.app.OntuController

/**
 * HyperOS 4 Control Center Quick Settings Tile for instant ONTU profile cycling without leaving apps.
 */
class OntuQuickSettingsTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        refreshTile()
    }

    override fun onClick() {
        super.onClick()
        OntuController.ensureInitialized(applicationContext)
        OntuController.cycleProfile()
        refreshTile()
    }

    private fun refreshTile() {
        val tile = qsTile ?: return
        val cfg = OntuController.dspConfig.value
        val active = OntuController.captureState.value.active || OntuController.pureDirectState.value.isPlaying
        tile.label = "ONTU"
        tile.subtitle = if (cfg.bypass) "BYPASS" else cfg.profile.label
        tile.state = if (active && !cfg.bypass) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.updateTile()
    }
}
