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
        private const val ALERT_NOTIF_ID = 3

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
            val prefs = getSharedPreferences(MotionOverlayService.PREFS_NAME, Context.MODE_PRIVATE)

        if (MotionOverlayService.isRunning) {
            if (MotionOverlayService.isPaused) {
                // Jika sedang dijeda dari notifikasi, tap tile langsung melanjutkan
                val resumeIntent = Intent(this, MotionOverlayService::class.java).apply {
                    action = MotionOverlayService.ACTION_TOGGLE_PAUSE
                }
                try {
                    startForegroundService(resumeIntent)
                } catch (_: Throwable) {
                    openMainApp()
                }
            } else {
                // Matikan bersih agar START_STICKY tidak me-restart layanan
                prefs.edit()
                    .putBoolean(MotionOverlayService.KEY_SERVICE_ENABLED, false)
                    .putBoolean(MotionOverlayService.KEY_PAUSED, false)
                    .apply()
                val stopIntent = Intent(this, MotionOverlayService::class.java).apply {
                    action = MotionOverlayService.ACTION_STOP_SERVICE
                }
                try {
                    startService(stopIntent)
                } catch (_: Throwable) {
                    stopService(Intent(this, MotionOverlayService::class.java))
                }
                MotionOverlayService.isRunning = false
                MotionOverlayService.isPaused = false
            }
            updateTile()
            return
        }

        if (!Settings.canDrawOverlays(this)) {
            showPermissionNotification()
            openMainApp()
            updateTile()
            return
        }

        prefs.edit()
            .putBoolean(MotionOverlayService.KEY_SERVICE_ENABLED, true)
            .putBoolean(MotionOverlayService.KEY_PAUSED, false)
            .apply()

        try {
            startForegroundService(Intent(this, MotionOverlayService::class.java))
            MotionOverlayService.isRunning = true
            MotionOverlayService.isPaused = false
        } catch (_: Throwable) {
            openMainApp()
        }
        updateTile()
    }

    private fun updateTile() {
        val tile = qsTile ?: return
        val hasOverlay = Settings.canDrawOverlays(this)
        when {
            MotionOverlayService.isRunning && MotionOverlayService.isPaused -> {
                tile.state = Tile.STATE_INACTIVE
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    tile.subtitle = "Dijeda"
                }
            }
            MotionOverlayService.isRunning -> {
                tile.state = Tile.STATE_ACTIVE
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    tile.subtitle = "Aktif"
                }
            }
            else -> {
                tile.state = Tile.STATE_INACTIVE
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    tile.subtitle = if (hasOverlay) "Mati" else "Perlu izin"
                }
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
