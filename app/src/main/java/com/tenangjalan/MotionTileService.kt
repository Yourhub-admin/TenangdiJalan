package com.tenangjalan

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.drawable.Icon
import android.os.Build
import android.provider.Settings
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.core.content.ContextCompat
import java.util.Locale

class MotionTileService : TileService() {

    companion object {
        private const val TILE_LABEL = "TenangdiJalan"
        private const val STATUS_ACTIVE = "Aktif"
        private const val STATUS_STARTING = "Memulai..."
        private const val STATUS_PAUSED = "Dijeda"
        private const val STATUS_OFF = "Mati"
        private const val STATUS_NO_OVERLAY = "Perlu izin overlay"

        fun requestSync(context: Context) {
            try {
                requestListeningState(
                    context.applicationContext,
                    ComponentName(context.applicationContext, MotionTileService::class.java)
                )
            } catch (_: Throwable) {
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
        val running = MotionOverlayService.isRunning

        if (running) {
            val willPause = !MotionOverlayService.isPaused
            applyTileState(
                state = if (willPause) Tile.STATE_INACTIVE else Tile.STATE_ACTIVE,
                statusText = if (willPause) STATUS_PAUSED else STATUS_ACTIVE
            )
            try {
                // Pakai startService() karena foreground service sudah hidup;
                // cabang ACTION_TOGGLE_PAUSE tidak memanggil ulang startForeground().
                val toggleIntent = Intent(this, MotionOverlayService::class.java).apply {
                    action = MotionOverlayService.ACTION_TOGGLE_PAUSE
                }
                startService(toggleIntent)
            } catch (_: Throwable) {
                syncTile()
                openMainActivity()
            }
            return
        }

        if (!Settings.canDrawOverlays(this)) {
            applyTileState(Tile.STATE_INACTIVE, STATUS_NO_OVERLAY)
            openMainActivity()
            return
        }

        val prefs = getSharedPreferences(MotionOverlayService.PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putBoolean(MotionOverlayService.KEY_SERVICE_ENABLED, true)
            .putBoolean(MotionOverlayService.KEY_PAUSED, false)
            .apply()

        applyTileState(Tile.STATE_ACTIVE, STATUS_STARTING)

        try {
            val startIntent = Intent(this, MotionOverlayService::class.java)
            ContextCompat.startForegroundService(this, startIntent)
        } catch (_: Throwable) {
            prefs.edit()
                .putBoolean(MotionOverlayService.KEY_SERVICE_ENABLED, false)
                .apply()
            syncTile()
            openMainActivity()
        }
    }

    private fun syncTile() {
        val prefs = getSharedPreferences(MotionOverlayService.PREFS_NAME, Context.MODE_PRIVATE)
        val running = MotionOverlayService.isRunning
        val paused = if (running) {
            MotionOverlayService.isPaused
        } else {
            safeGetBoolean(prefs, MotionOverlayService.KEY_PAUSED, false)
        }

        when {
            running && !paused -> applyTileState(Tile.STATE_ACTIVE, STATUS_ACTIVE)
            running && paused -> applyTileState(Tile.STATE_INACTIVE, STATUS_PAUSED)
            !Settings.canDrawOverlays(this) -> applyTileState(Tile.STATE_INACTIVE, STATUS_NO_OVERLAY)
            else -> applyTileState(Tile.STATE_INACTIVE, STATUS_OFF)
        }
    }

    private fun applyTileState(state: Int, statusText: String) {
        val tile = qsTile ?: return
        tile.label = TILE_LABEL
        // Pakai ikon bawaan sistem yang sama dengan notifikasi service agar bebas error drawable hilang.
        tile.icon = Icon.createWithResource(this, android.R.drawable.ic_menu_compass)
        tile.state = state
        tile.contentDescription = "$TILE_LABEL: $statusText"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = statusText
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            tile.stateDescription = statusText
        }
        tile.updateTile()
    }

    private fun openMainActivity() {
        val action = {
            val launchIntent = Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    val pi = PendingIntent.getActivity(
                        this,
                        101,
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
                } catch (_: Throwable) {
                }
            }
        }
        if (isLocked) {
            unlockAndRun(action)
        } else {
            action()
        }
    }

    private fun safeGetBoolean(prefs: SharedPreferences, key: String, default: Boolean): Boolean {
        return try {
            prefs.getBoolean(key, default)
        } catch (_: ClassCastException) {
            when (val raw = prefs.all[key]) {
                is Boolean -> raw
                is Number -> raw.toInt() != 0
                is String -> when (raw.trim().lowercase(Locale.ROOT)) {
                    "true", "1" -> true
                    "false", "0" -> false
                    else -> default
                }
                else -> default
            }
        }
    }
}
