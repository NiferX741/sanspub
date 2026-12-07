package fr.niferx.sanspub

import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.core.content.ContextCompat

class ToggleTileService : TileService() {
    override fun onStartListening() {
        val tile = qsTile ?: return
        tile.state = if (EngineState.running) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = getString(if (EngineState.running) R.string.tile_on else R.string.tile_off)
        }
        tile.updateTile()
    }

    override fun onClick() {
        if (EngineState.running) {
            startService(Intent(this, AdBlockVpnService::class.java).setAction(AdBlockVpnService.ACTION_STOP))
            qsTile?.state = Tile.STATE_INACTIVE
            qsTile?.updateTile()
            return
        }
        if (VpnService.prepare(this) != null) {
            val open = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val pending = android.app.PendingIntent.getActivity(
                this,
                3,
                open,
                android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT,
            )
            if (Build.VERSION.SDK_INT >= 34) startActivityAndCollapse(pending)
            else startActivity(open)
            return
        }
        getSharedPreferences(Prefs.FILE, MODE_PRIVATE).edit().putBoolean(Prefs.ENABLED, true).apply()
        ContextCompat.startForegroundService(
            this,
            Intent(this, AdBlockVpnService::class.java).setAction(AdBlockVpnService.ACTION_START),
        )
        qsTile?.state = Tile.STATE_ACTIVE
        qsTile?.updateTile()
    }
}
