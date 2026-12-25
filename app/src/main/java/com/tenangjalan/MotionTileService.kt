package com.tenangjalan

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.provider.Settings
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.core.content.ContextCompat

class MotionTileService : TileService() {

    companion object {
        private const val REQ_OPEN_MAIN = 301

        fun requestSync(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return
            val appCtx = context.applicationContext
            try {
                requestListeningState(
                    appCtx,
                    ComponentName(appCtx, MotionTileService::class.java)
                )
            } catch (_: Throwable) {
                // Abaikan jika ROM membatasi sinkronisasi tile saat proses tidak aktif
            }
        }
    }

    override fun onTileAdded() {
        super.onTileAdded()
        syncTile()
    }

    override fun onStartListening() {
        super.onStartListening()
        syncTile()
    }

    override fun onClick() {
        super.onClick()
        if (isLocked) {
            try {
                unlockAndRun { handleTileClick() }
            } catch (_: Throwable) {
                handleTileClick()
            }
        } else {
            handleTileClick()
        }
    }

    private fun handleTileClick() {
        val running = MotionOverlayService.isRunning
        val paused = MotionOverlayService.isPaused

        if (!running) {
            if (!Settings.canDrawOverlays(this)) {
                openMainForPermission()
                return
            }
            val prefs = getSharedPreferences(MotionConfig.PREFS_NAME, Context.MODE_PRIVATE)
            prefs.edit()
                .putBoolean(MotionConfig.KEY_SERVICE_ENABLED, true)
                .putBoolean(MotionConfig.KEY_PAUSED, false)
                .apply()

            val startIntent = Intent(this, MotionOverlayService::class.java)
            try {
                ContextCompat.startForegroundService(this, startIntent)
                renderTile(running = true, paused = false, overlayGranted = true)
            } catch (_: Throwable) {
                prefs.edit().putBoolean(MotionConfig.KEY_SERVICE_ENABLED, false).apply()
                renderTile(running = false, paused = false, overlayGranted = true)
                openMainForPermission()
            }
            return
        }

        if (paused) {
            val resumeIntent = Intent(this, MotionOverlayService::class.java).apply {
                action = MotionConfig.ACTION_TOGGLE_PAUSE
            }
            try {
                startService(resumeIntent)
                renderTile(running = true, paused = false, overlayGranted = true)
            } catch (_: Throwable) {
                try {
                    ContextCompat.startForegroundService(this, resumeIntent)
                    renderTile(running = true, paused = false, overlayGranted = true)
                } catch (_: Throwable) {
                    syncTile()
                }
            }
            return
        }

        // Overlay aktif penuh -> hentikan bersih lewat ACTION_STOP_SERVICE
        val stopIntent = Intent(this, MotionOverlayService::class.java).apply {
            action = MotionConfig.ACTION_STOP_SERVICE
        }
        try {
            startService(stopIntent)
            renderTile(
                running = false,
                paused = false,
                overlayGranted = Settings.canDrawOverlays(this)
            )
        } catch (_: Throwable) {
            // Jangan panggil startForegroundService hanya untuk menghentikan service
            syncTile()
        }
    }

    private fun openMainForPermission() {
        val launchIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val pi = PendingIntent.getActivity(
                    this,
                    REQ_OPEN_MAIN,
                    launchIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                startActivityAndCollapse(pi)
            } else {
                @Suppress("DEPRECATION")
                startActivityAndCollapse(launchIntent)
            }
        } catch (_: Throwable) {
            try {
                startActivity(launchIntent)
            } catch (_: Throwable) {}
        }
    }

    private fun syncTile() {
        renderTile(
            running = MotionOverlayService.isRunning,
            paused = MotionOverlayService.isPaused,
            overlayGranted = Settings.canDrawOverlays(this)
        )
    }

    private fun renderTile(running: Boolean, paused: Boolean, overlayGranted: Boolean) {
        val tile = qsTile ?: return
        val prefs = getSharedPreferences(MotionConfig.PREFS_NAME, Context.MODE_PRIVATE)
        val presetId = try {
            prefs.getString(MotionConfig.KEY_PRESET, MotionConfig.PRESET_CAR_MOTO)
                ?: MotionConfig.PRESET_CAR_MOTO
        } catch (_: ClassCastException) {
            MotionConfig.PRESET_CAR_MOTO
        }
        val presetLabel = MotionConfig.profileById(presetId)?.label ?: "Kustom"

        val subtitleText: String
        when {
            running && paused -> {
                tile.state = Tile.STATE_INACTIVE
                subtitleText = "Dijeda"
            }
            running -> {
                tile.state = Tile.STATE_ACTIVE
                subtitleText = "Aktif · $presetLabel"
            }
            !overlayGranted -> {
                tile.state = Tile.STATE_INACTIVE
                subtitleText = "Perlu izin overlay"
            }
            else -> {
                tile.state = Tile.STATE_INACTIVE
                subtitleText = "Nonaktif"
            }
        }

        tile.label = "TenangdiJalan"
        tile.icon = Icon.createWithResource(this, android.R.drawable.ic_menu_compass)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = subtitleText
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            tile.stateDescription = subtitleText
            tile.contentDescription = "TenangdiJalan, $subtitleText"
        }
        try {
            tile.updateTile()
        } catch (_: Throwable) {}
    }
}
