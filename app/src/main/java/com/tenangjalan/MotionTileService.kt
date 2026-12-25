package com.tenangjalan

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.net.Uri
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
        private const val REQ_OPEN_MAIN = 101
        private const val REQ_OPEN_OVERLAY_SETTINGS = 102
        private const val SYNC_FALLBACK_DELAY_MS = 650L
        private const val CLICK_DEBOUNCE_MS = 450L

        fun requestSync(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return
            val appCtx = context.applicationContext ?: context
            try {
                requestListeningState(
                    appCtx,
                    ComponentName(appCtx, MotionTileService::class.java)
                )
            } catch (_: Throwable) {
            }
        }
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val fallbackSyncRunnable = Runnable { updateTile() }
    private var lastClickElapsedMs = 0L

    override fun onTileAdded() {
        super.onTileAdded()
        updateTile()
    }

    override fun onStartListening() {
        super.onStartListening()
        updateTile()
    }

    override fun onStopListening() {
        mainHandler.removeCallbacks(fallbackSyncRunnable)
        super.onStopListening()
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(fallbackSyncRunnable)
        super.onDestroy()
    }

    override fun onClick() {
        super.onClick()
        val now = SystemClock.elapsedRealtime()
        if (now - lastClickElapsedMs < CLICK_DEBOUNCE_MS) return
        lastClickElapsedMs = now

        mainHandler.removeCallbacks(fallbackSyncRunnable)

        when {
            !MotionOverlayService.isRunning -> handleStartOverlay()
            MotionOverlayService.isPaused -> handleResumeOverlay()
            else -> handleStopOverlay()
        }
    }

    private fun handleStartOverlay() {
        if (!Settings.canDrawOverlays(this)) {
            updateTile(overrideSubtitle = "Butuh izin")
            startActivityAndCollapseCompat(
                intent = buildOverlayPermissionIntent(),
                requestCode = REQ_OPEN_OVERLAY_SETTINGS,
                fallbackIntent = buildMainActivityIntent(),
                fallbackRequestCode = REQ_OPEN_MAIN
            )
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
            applyTileState(
                state = Tile.STATE_ACTIVE,
                subtitle = "Menyalakan...",
                description = "TenangdiJalan sedang diaktifkan."
            )
            scheduleFallbackSync()
        } catch (_: Throwable) {
            // Android 14/15/16 atau OEM bisa menolak start FGS langsung dari TileService
            // saat belum ada window overlay/activity yang visible.
            prefs.edit().putBoolean(MotionConfig.KEY_SERVICE_ENABLED, false).apply()
            applyTileState(
                state = Tile.STATE_INACTIVE,
                subtitle = "Buka app",
                description = "Gagal menyalakan langsung. Membuka TenangdiJalan."
            )
            startActivityAndCollapseCompat(
                intent = buildMainActivityIntent(),
                requestCode = REQ_OPEN_MAIN
            )
        }
    }

    private fun handleResumeOverlay() {
        val resumeIntent = Intent(this, MotionOverlayService::class.java).apply {
            action = MotionConfig.ACTION_TOGGLE_PAUSE
        }
        try {
            startService(resumeIntent)
            applyTileState(
                state = Tile.STATE_ACTIVE,
                subtitle = "Melanjutkan...",
                description = "TenangdiJalan sedang dilanjutkan."
            )
            scheduleFallbackSync()
        } catch (_: Throwable) {
            startActivityAndCollapseCompat(
                intent = buildMainActivityIntent(),
                requestCode = REQ_OPEN_MAIN
            )
        }
    }

    private fun handleStopOverlay() {
        val stopIntent = Intent(this, MotionOverlayService::class.java).apply {
            action = MotionConfig.ACTION_STOP_SERVICE
        }
        try {
            startService(stopIntent)
            applyTileState(
                state = Tile.STATE_INACTIVE,
                subtitle = "Mematikan...",
                description = "TenangdiJalan sedang dihentikan."
            )
            scheduleFallbackSync()
        } catch (_: Throwable) {
            try {
                stopService(Intent(this, MotionOverlayService::class.java))
            } catch (_: Throwable) {
            }
            getSharedPreferences(MotionConfig.PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(MotionConfig.KEY_SERVICE_ENABLED, false)
                .putBoolean(MotionConfig.KEY_PAUSED, false)
                .apply()
            updateTile()
        }
    }

    private fun scheduleFallbackSync() {
        mainHandler.removeCallbacks(fallbackSyncRunnable)
        mainHandler.postDelayed(fallbackSyncRunnable, SYNC_FALLBACK_DELAY_MS)
    }

    private fun updateTile(overrideSubtitle: String? = null) {
        val hasOverlayPerm = Settings.canDrawOverlays(this)
        val running = MotionOverlayService.isRunning
        val paused = MotionOverlayService.isPaused

        when {
            running && paused -> applyTileState(
                state = Tile.STATE_INACTIVE,
                subtitle = overrideSubtitle ?: "Dijeda",
                description = "TenangdiJalan dijeda. Ketuk untuk melanjutkan."
            )
            running -> applyTileState(
                state = Tile.STATE_ACTIVE,
                subtitle = overrideSubtitle ?: "Aktif",
                description = "TenangdiJalan aktif. Ketuk untuk menghentikan."
            )
            !hasOverlayPerm -> applyTileState(
                state = Tile.STATE_INACTIVE,
                subtitle = overrideSubtitle ?: "Butuh izin",
                description = "TenangdiJalan membutuhkan izin tampil di atas aplikasi."
            )
            else -> applyTileState(
                state = Tile.STATE_INACTIVE,
                subtitle = overrideSubtitle ?: "Mati",
                description = "TenangdiJalan mati. Ketuk untuk mengaktifkan."
            )
        }
    }

    private fun applyTileState(state: Int, subtitle: String, description: String) {
        val tile = qsTile ?: return
        tile.state = state
        tile.label = "TenangdiJalan"
        tile.icon = Icon.createWithResource(this, R.drawable.ic_qs_motion)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = subtitle
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            tile.contentDescription = description
        }
        tile.updateTile()
    }

    private fun buildOverlayPermissionIntent(): Intent {
        return Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:$packageName")
        ).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    private fun buildMainActivityIntent(): Intent {
        return Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
    }

    private fun startActivityAndCollapseCompat(
        intent: Intent,
        requestCode: Int,
        fallbackIntent: Intent? = null,
        fallbackRequestCode: Int = REQ_OPEN_MAIN
    ) {
        fun launch(target: Intent, reqCode: Int) {
            target.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val pi = PendingIntent.getActivity(
                    this,
                    reqCode,
                    target,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                startActivityAndCollapse(pi)
            } else {
                @Suppress("DEPRECATION")
                startActivityAndCollapse(target)
            }
        }

        val action = Runnable {
            try {
                launch(intent, requestCode)
            } catch (_: Throwable) {
                if (fallbackIntent != null) {
                    try {
                        launch(fallbackIntent, fallbackRequestCode)
                    } catch (_: Throwable) {
                    }
                }
            }
        }

        if (isLocked) {
            unlockAndRun(action)
        } else {
            action.run()
        }
    }
}
