package com.tenangjalan

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.core.content.ContextCompat

class MotionTileService : TileService() {

    companion object {
        private const val SYNC_VERIFY_DELAY_MS = 350L
        private const val CLICK_DEBOUNCE_MS = 400L

        fun requestSync(context: Context) {
            val appCtx = context.applicationContext
            try {
                requestListeningState(
                    appCtx,
                    ComponentName(appCtx, MotionTileService::class.java)
                )
            } catch (_: Throwable) {
                // Aman jika tile belum ditambahkan atau dibatasi ROM OEM
            }
        }
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val syncRunnable = Runnable { refreshTileState() }
    private var lastClickElapsedMs = 0L

    override fun onTileAdded() {
        super.onTileAdded()
        refreshTileState()
    }

    override fun onStartListening() {
        super.onStartListening()
        refreshTileState()
    }

    override fun onStopListening() {
        mainHandler.removeCallbacks(syncRunnable)
        super.onStopListening()
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(syncRunnable)
        super.onDestroy()
    }

    override fun onClick() {
        super.onClick()
        val now = SystemClock.elapsedRealtime()
        if (now - lastClickElapsedMs < CLICK_DEBOUNCE_MS) return
        lastClickElapsedMs = now

        if (isLocked) {
            unlockAndRun { handleToggle() }
        } else {
            handleToggle()
        }
    }

    private fun handleToggle() {
        val prefs = getSharedPreferences(MotionConfig.PREFS_NAME, Context.MODE_PRIVATE)
        val presetLabel = currentPresetLabel()

        // 1. Service belum jalan -> cek izin overlay dulu, baru nyalakan
        if (!MotionOverlayService.isRunning) {
            if (!Settings.canDrawOverlays(this)) {
                applyTileVisual(
                    state = Tile.STATE_INACTIVE,
                    subtitle = "Butuh izin",
                    description = "TenangdiJalan butuh izin tampil di atas aplikasi"
                )
                openMainActivityAndCollapse()
                return
            }

            prefs.edit()
                .putBoolean(MotionConfig.KEY_SERVICE_ENABLED, true)
                .putBoolean(MotionConfig.KEY_PAUSED, false)
                .apply()

            val startIntent = Intent(this, MotionOverlayService::class.java)
            try {
                ContextCompat.startForegroundService(this, startIntent)
            } catch (_: Throwable) {
                prefs.edit()
                    .putBoolean(MotionConfig.KEY_SERVICE_ENABLED, false)
                    .putBoolean(MotionConfig.KEY_PAUSED, false)
                    .apply()
                openMainActivityAndCollapse()
                refreshTileState()
                return
            }

            applyTileVisual(
                state = Tile.STATE_ACTIVE,
                subtitle = "Aktif · $presetLabel",
                description = "TenangdiJalan aktif, ketuk untuk berhenti"
            )
            scheduleVerifySync()
            return
        }

        // 2. Service jalan tapi dijeda -> lanjutkan
        if (MotionOverlayService.isPaused) {
            val resumeIntent = Intent(this, MotionOverlayService::class.java).apply {
                action = MotionConfig.ACTION_TOGGLE_PAUSE
            }
            try {
                startService(resumeIntent)
            } catch (_: Throwable) {
                refreshTileState()
                return
            }

            applyTileVisual(
                state = Tile.STATE_ACTIVE,
                subtitle = "Aktif · $presetLabel",
                description = "TenangdiJalan aktif, ketuk untuk berhenti"
            )
            scheduleVerifySync()
            return
        }

        // 3. Service jalan & aktif -> hentikan bersih
        val stopIntent = Intent(this, MotionOverlayService::class.java).apply {
            action = MotionConfig.ACTION_STOP_SERVICE
        }
        try {
            startService(stopIntent)
        } catch (_: Throwable) {
            refreshTileState()
            return
        }

        applyTileVisual(
            state = Tile.STATE_INACTIVE,
            subtitle = "Nonaktif",
            description = "TenangdiJalan nonaktif, ketuk untuk mulai"
        )
        scheduleVerifySync()
    }

    private fun scheduleVerifySync() {
        mainHandler.removeCallbacks(syncRunnable)
        mainHandler.postDelayed(syncRunnable, SYNC_VERIFY_DELAY_MS)
    }

    private fun refreshTileState() {
        val overlayGranted = Settings.canDrawOverlays(this)
        val running = MotionOverlayService.isRunning
        val paused = MotionOverlayService.isPaused
        val presetLabel = currentPresetLabel()

        when {
            !overlayGranted && !running -> applyTileVisual(
                state = Tile.STATE_INACTIVE,
                subtitle = "Butuh izin",
                description = "TenangdiJalan butuh izin tampil di atas aplikasi"
            )
            running && !paused -> applyTileVisual(
                state = Tile.STATE_ACTIVE,
                subtitle = "Aktif · $presetLabel",
                description = "TenangdiJalan aktif, ketuk untuk berhenti"
            )
            running && paused -> applyTileVisual(
                state = Tile.STATE_INACTIVE,
                subtitle = "Dijeda",
                description = "TenangdiJalan dijeda, ketuk untuk melanjutkan"
            )
            else -> applyTileVisual(
                state = Tile.STATE_INACTIVE,
                subtitle = "Nonaktif",
                description = "TenangdiJalan nonaktif, ketuk untuk mulai"
            )
        }
    }

    private fun applyTileVisual(state: Int, subtitle: String, description: String) {
        val tile = qsTile ?: return
        tile.icon = Icon.createWithResource(this, android.R.drawable.ic_menu_compass)
        tile.label = "TenangdiJalan"
        tile.state = state
        tile.contentDescription = description
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = subtitle
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            tile.stateDescription = subtitle
        }
        tile.updateTile()
    }

    private fun currentPresetLabel(): String {
        val prefs = getSharedPreferences(MotionConfig.PREFS_NAME, Context.MODE_PRIVATE)
        val presetId = MotionConfig.safeGetString(
            prefs,
            MotionConfig.KEY_PRESET,
            MotionConfig.PRESET_CAR_MOTO
        )
        return MotionConfig.profileById(presetId)?.label ?: "Kustom"
    }

    private fun openMainActivityAndCollapse() {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val pending = PendingIntent.getActivity(
                    this,
                    0,
                    intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                startActivityAndCollapse(pending)
            } else {
                @Suppress("DEPRECATION")
                startActivityAndCollapse(intent)
            }
        } catch (_: Throwable) {
            // Aman jika SystemUI menolak collapse saat transisi shade
        }
    }
}
