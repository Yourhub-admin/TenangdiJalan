package com.tenangjalan

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

class MotionTileService : TileService() {

    companion object {
        private const val ALERT_CHANNEL_ID = "tenangjalan_alert"
        private const val ALERT_NOTIF_ID = 2

        fun requestSync(context: Context) {
            try {
                TileService.requestListeningState(
                    context,
                    ComponentName(context, MotionTileService::class.java)
                )
            } catch (_: Throwable) {
            }
        }
    }

    override fun onStartListening() {
        super.onStartListening()
        updateTile()
    }

    override fun onClick() {
        super.onClick()
        if (isLocked) {
            unlockAndRun { toggleOverlay() }
        } else {
            toggleOverlay()
        }
    }

    private fun toggleOverlay() {
        if (MainActivity.isRunning) {
            stopService(Intent(this, MotionOverlayService::class.java))
            MainActivity.isRunning = false
            updateTile()
            return
        }
        if (!Settings.canDrawOverlays(this)) {
            showPermissionNotification()
            openMainApp()
            updateTile()
            return
        }
        try {
            startForegroundService(Intent(this, MotionOverlayService::class.java))
            MainActivity.isRunning = true
        } catch (_: Throwable) {
            openMainApp()
        }
        updateTile()
    }

    private fun updateTile() {
        val tile = qsTile ?: return
        val hasOverlay = Settings.canDrawOverlays(this)
        if (MainActivity.isRunning) {
            tile.state = Tile.STATE_ACTIVE
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                tile.subtitle = "Aktif"
            }
        } else {
            tile.state = Tile.STATE_INACTIVE
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                tile.subtitle = if (hasOverlay) "Mati" else "Perlu izin"
            }
        }
        tile.updateTile()
    }

    private fun openMainApp() {
        val intent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val pi = PendingIntent.getActivity(
                    this,
                    10,
                    intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                startActivityAndCollapse(pi)
            } else {
                @Suppress("DEPRECATION")
                startActivityAndCollapse(intent)
            }
        } catch (_: Throwable) {
            try {
                startActivity(intent)
            } catch (_: Throwable) {
            }
        }
    }

    private fun showPermissionNotification() {
        try {
            val manager = getSystemService(NotificationManager::class.java)
            val channel = NotificationChannel(
                ALERT_CHANNEL_ID,
                "Peringatan Izin TenangdiJalan",
                NotificationManager.IMPORTANCE_HIGH
            )
            manager.createNotificationChannel(channel)

            val intent = Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            val pi = PendingIntent.getActivity(
                this,
                11,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val notif = Notification.Builder(this, ALERT_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_qs_motion)
                .setContentTitle("Izin overlay diperlukan")
                .setContentText("Ketuk untuk membuka TenangdiJalan dan mengaktifkan izin.")
                .setContentIntent(pi)
                .setAutoCancel(true)
                .build()
            manager.notify(ALERT_NOTIF_ID, notif)
        } catch (_: Throwable) {
        }
    }
}
