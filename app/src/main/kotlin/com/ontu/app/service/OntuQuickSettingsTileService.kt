package com.ontu.app.service

import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/**
 * Permanently locked Quick Settings Tile reflecting ONTU's sealed Hall-of-Shame status.
 */
class OntuQuickSettingsTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        lockTile()
    }

    override fun onClick() {
        super.onClick()
        lockTile()
    }

    private fun lockTile() {
        val tile = qsTile ?: return
        tile.label = "ONTU [封印]"
        tile.subtitle = "GEMINI 4 NEON 最大の恥"
        tile.state = Tile.STATE_UNAVAILABLE
        tile.updateTile()
    }
}
