package com.mimore.app.context

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.mimore.app.MainActivity

/**
 * Quick Settings Tile labeled "Mimore Context".
 * Allows summoning the Context Launch Sheet directly from inside an open WhatsApp chat.
 * Uses startActivityAndCollapse(PendingIntent) on API 34+ (Android 14+ safe).
 */
class MimoreContextTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        qsTile?.apply {
            label = "Mimore Context"
            state = Tile.STATE_INACTIVE
            updateTile()
        }
    }

    override fun onClick() {
        super.onClick()
        val intent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            putExtra(EXTRA_OPEN_CONTEXT_FROM_TILE, true)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val pi = PendingIntent.getActivity(
                this,
                REQUEST_CODE,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            startActivityAndCollapse(pi)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }

    companion object {
        const val EXTRA_OPEN_CONTEXT_FROM_TILE = "com.mimore.app.EXTRA_OPEN_CONTEXT_FROM_TILE"
        private const val REQUEST_CODE = 4201
    }
}
