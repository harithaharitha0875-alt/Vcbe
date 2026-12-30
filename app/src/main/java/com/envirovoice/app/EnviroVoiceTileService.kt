package com.envirovoice.app

import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

class EnviroVoiceTileService : TileService() {
    override fun onClick() {
        super.onClick()
        VoiceService.showStandby(this)
        qsTile?.state = Tile.STATE_ACTIVE
        qsTile?.updateTile()
    }
}
