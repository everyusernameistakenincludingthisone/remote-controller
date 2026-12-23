package com.example.tiles

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.example.MainActivity
import com.example.security.AppSecurityManager

/**
 * Quick Settings Tile 1 of 3: Emergency Kill Switch.
 * Immediately cuts all active bridges, sockets, FCast streams, screen mirror, and torrent sessions.
 */
class EmergencyKillTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        qsTile?.apply {
            state = Tile.STATE_ACTIVE
            label = "RC Kill"
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                subtitle = "Cut all links"
            }
            updateTile()
        }
    }

    override fun onClick() {
        super.onClick()
        AppSecurityManager.triggerKillSwitch("Emergency Kill Switch (Quick Tile)")
        qsTile?.apply {
            state = Tile.STATE_INACTIVE
            label = "RC Killed"
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                subtitle = "All links stopped"
            }
            updateTile()
        }
    }
}

/**
 * Quick Settings Tile 2 of 3: Open RC Remote instantly from anywhere.
 */
class QuickRemoteTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        qsTile?.apply {
            state = Tile.STATE_INACTIVE
            label = "RC Remote"
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                subtitle = "Open controller"
            }
            updateTile()
        }
    }

    override fun onClick() {
        super.onClick()
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(EXTRA_LAUNCH_TAB, "remote")
        }
        launchTileActivityCompat(this, intent, 201)
    }

    companion object {
        const val EXTRA_LAUNCH_TAB = "com.example.extra.LAUNCH_TAB"
    }
}

/**
 * Quick Settings Tile 3 of 3: Open RC FCast v4 Receiver / Media Center.
 */
class FCastReceiverTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        qsTile?.apply {
            state = Tile.STATE_INACTIVE
            label = "FCast / Media"
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                subtitle = "Cast & mpv"
            }
            updateTile()
        }
    }

    override fun onClick() {
        super.onClick()
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(QuickRemoteTileService.EXTRA_LAUNCH_TAB, "cast")
        }
        launchTileActivityCompat(this, intent, 202)
    }
}

private fun launchTileActivityCompat(service: TileService, intent: Intent, requestCode: Int) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        val pi = PendingIntent.getActivity(
            service,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        service.startActivityAndCollapse(pi)
    } else {
        @Suppress("DEPRECATION", "StartActivityAndCollapseDeprecated")
        service.startActivityAndCollapse(intent)
    }
}
