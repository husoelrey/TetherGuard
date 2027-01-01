package dev.husoelrey.tetherguard.service

import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import dev.husoelrey.tetherguard.TetherGuardApp
import dev.husoelrey.tetherguard.model.SpeedFormat

class TetherTileService : TileService() {
  override fun onStartListening() {
    super.onStartListening()
    refreshTile()
  }

  override fun onClick() {
    super.onClick()
    val app = application as TetherGuardApp
    if (!app.controller.uiState.value.serviceRunning) {
      TetherGuardService.start(this)
    }
    app.controller.toggleMasterLimit()
    refreshTile()
  }

  private fun refreshTile() {
    val tile = qsTile ?: return
    val state = (application as TetherGuardApp).controller.uiState.value
    val p = state.settings.policy
    tile.state = if (p.masterEnabled) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
    tile.label = "TetherGuard"
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      tile.subtitle = if (p.masterEnabled) {
        SpeedFormat.formatLimit(p.globalLimitKbps, state.settings.speedUnit)
      } else {
        "Unlimited"
      }
    }
    tile.updateTile()
  }
}
