package com.envirovoice.app

import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

class EnviroVoiceTileService : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        updateTileState()
    }

    override fun onClick() {
        super.onClick()
        VoiceService.restoreNotification(this)
        updateTileState()
    }

    private fun updateTileState() {
        qsTile?.state = if (VoiceService.isConnected(this)) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        qsTile?.updateTile()
    }
}
