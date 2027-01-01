package com.aymen.dexbridge.android.service

import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.aymen.dexbridge.android.GalaxDeckCompanionApp
import com.aymen.dexbridge.shared.domain.ConnectionState

class DexTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        updateTileState()
    }

    override fun onClick() {
        super.onClick()
        val app = application as GalaxDeckCompanionApp
        val prefs = getSharedPreferences("galaxdeck_pairing", MODE_PRIVATE)
        when (app.bridgeClient.connectionState.value) {
            is ConnectionState.Connected, is ConnectionState.Connecting -> {
                prefs.edit().putBoolean("user_disconnected", true).apply()
                app.bridgeClient.disconnect(userInitiated = true)
                app.audioStreamClient.stop()
                BridgeForegroundService.stop(this)
            }
            else -> {
                prefs.edit().putBoolean("user_disconnected", false).apply()
                val token = prefs.getString("token", null)
                val remoteUrl = prefs.getString("remote_url", null)
                val discovered = app.bonjourDiscovery.discoveredHosts.value.firstOrNull()
                val host = discovered?.host ?: prefs.getString("host", null).orEmpty()
                val port = discovered?.port ?: prefs.getInt("port", 47892)
                if (!token.isNullOrBlank() && (host.isNotEmpty() || !remoteUrl.isNullOrBlank())) {
                    BridgeForegroundService.start(this, host, port, token, remoteUrl, userInitiated = true)
                }
            }
        }
        updateTileState()
    }

    private fun updateTileState() {
        val tile = qsTile ?: return
        val state = (application as GalaxDeckCompanionApp).bridgeClient.connectionState.value
        tile.state = when (state) {
            is ConnectionState.Connected -> Tile.STATE_ACTIVE
            is ConnectionState.Connecting, ConnectionState.Discovering -> Tile.STATE_ACTIVE
            else -> Tile.STATE_INACTIVE
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = when (state) {
                is ConnectionState.Connected -> if (state.isRemote) "Cloudflare" else "Wi-Fi"
                is ConnectionState.Connecting -> "Connecting…"
                is ConnectionState.Error -> "Retrying"
                else -> "Offline"
            }
        }
        tile.updateTile()
    }
}
