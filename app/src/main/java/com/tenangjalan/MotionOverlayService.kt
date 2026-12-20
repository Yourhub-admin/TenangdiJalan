package com.tenangjalan

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Region
import android.graphics.drawable.Icon
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.display.DisplayManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.view.Display
import android.view.Surface
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

class MotionOverlayService : Service(), SensorEventListener, LocationListener {

    companion object {
        const val KEY_OPACITY = "dot_opacity"
        const val KEY_SIZE = "dot_size"
        const val KEY_SENSITIVITY = "dot_sensitivity"
        const val KEY_PRESET = "motion_preset"
        const val KEY_PATTERN = "dot_pattern"
        const val KEY_AREA_MODE = "dot_area_mode"
        const val KEY_DENSITY = "dot_density"
        const val KEY_SIDE_COUNT = "side_dot_count"
        const val KEY_SHAPE = "dot_shape"
        const val KEY_SMART_PAUSE = "smart_pause_enabled"
        const val KEY_AUTO_START = "auto_start_vehicle"
        const val KEY_SERVICE_ENABLED = "service_enabled"
        const val KEY_PAUSED = "service_paused"

        const val PRESET_SMOOTH = "halus"
        const val PRESET_BALANCED = "seimbang"
        const val PRESET_RESPONSIVE = "responsif"
        const val PRESET_CUSTOM = "kustom"

        const val PATTERN_REGULAR = "regular"
        const val PATTERN_DYNAMIC = "dynamic"

        const val AREA_SIDES = "pinggir"
        const val AREA_NO_TOP = "tanpa_atas"
        const val AREA_FULL = "full"

        const val DENSITY_LOW = "sedikit"
        const val DENSITY_NORMAL = "normal"
        const val DENSITY_HIGH = "banyak"

        const val SIDE_COUNT_ONE = "satu"
        const val SIDE_COUNT_TWO = "dua"
        const val SIDE_COUNT_AUTO = "otomatis"

        const val SHAPE_CIRCLE = "circle"
        const val SHAPE_SQUARE = "square"
        const val SHAPE_TRIANGLE = "triangle"
        const val SHAPE_DIAMOND = "diamond"
        const val SHAPE_STAR = "star"

        const val ACTION_TOGGLE_PAUSE = "com.tenangjalan.ACTION_TOGGLE_PAUSE"
        const val ACTION_STOP_SERVICE = "com.tenangjalan.ACTION_STOP_SERVICE"

        private const val NOTIF_CHANNEL_ID = "tenangjalan_channel"
        private const val NOTIF_ID = 1
        private const val AUTO_STOP_NOTIF_ID = 2
        private const val REQ_PAUSE = 101
        private const val REQ_STOP = 102

        private const val SOFT_PAUSE_MS = 3L * 60L * 1000L
        private const val AUTO_STOP_MS = 15L * 60L * 1000L
        private const val SMART_CHECK_MS = 10_000L
        private const val WAKE_EFF_THRESHOLD = 0.06f
        private const val AUTO_START_SPEED_KMH = 10f

        const val MIN_DOT_SIZE = 40
        const val MAX_DOT_SIZE = 500

        @Volatile
        var isPaused: Boolean = false
    }

    private lateinit var windowManager: WindowManager
    private lateinit var overlayView: InfiniteSheetDotsView
    private lateinit var sensorManager: SensorManager
    private var locationManager: LocationManager? = null
    private var isGpsMonitoring = false

    private var accelSensor: Sensor? = null
    private var gravitySensor: Sensor? = null
    private var gyroSensor: Sensor? = null
    private var usingFallbackAccel = false
    private var currentSensorDelay = -1

    // Vektor gravitasi (untuk ekstraksi fallback & proyeksi yaw gyroscope 3D)
    private var gravX = 0f
    private var gravY = 0f
    private var gravZ = 0f
    private var hasGravity = false

    // Sinyal gyroscope yaw terhadap gravitasi (rad/s: + = belok kiri, - = belok kanan)
    private var latestYaw = 0f
    private var smoothedYaw = 0f
    private var lastGyroMs = 0L

    // State gerak satu lembaran kontinu (satuan piksel)
    private var velXPx = 0f
    private var velYPx = 0f
    private var worldOffsetX = 0f
    private var worldOffsetY = 0f
    private var shapeAngle = 0f
    private var dynamicPhase = 0f
    private var quietXTime = 0f
    private var quietYTime = 0f
    private var motionEnergy = 0f

    // Parameter fisika dinamis sesuai preset (dalam satuan dp/s & dp/s^2)
    private var deadzoneX = 0.16f
    private var deadzoneY = 0.34f
    private var deadzoneYaw = 0.06f
    private var gainXDp = 260f
    private var gainYDp = 160f
    private var yawGainDp = 880f
    private var dampingX = 3.2f
    private var dampingY = 3.2f
    private var maxSpeedDp = 580f
    private var smartPauseEnabled = true
    private var autoStartEnabled = false

    private var lastTimestampMs = 0L
    private var lastMotionMs = 0L
    private var isSettled = false
    private var manualPaused = false
    private var softPaused = false
    private var stoppedExplicitly = false

    private val mainHandler = Handler(Looper.getMainLooper())
    private var fadeAnimator: ValueAnimator? = null

    private val smartPauseRunnable = object : Runnable {
        override fun run() {
            checkSmartPause()
            mainHandler.postDelayed(this, SMART_CHECK_MS)
        }
    }

    private var receiverRegistered = false
    private val styleReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            loadTuningPreferences()
            updateAutoStartMonitor()
            if (::overlayView.isInitialized) {
                val prevLayout = overlayView.getLayoutSignature()
                overlayView.reloadPreferences()
                if (prevLayout != overlayView.getLayoutSignature()) {
                    worldOffsetX = 0f
                    worldOffsetY = 0f
                    quietXTime = 0f
                    quietYTime = 0f
                } else {
                    worldOffsetX = wrapMod(worldOffsetX, overlayView.getTileW())
                    worldOffsetY = wrapMod(worldOffsetY, overlayView.getTileH())
                }
                isSettled = false
                if (!manualPaused && softPaused) {
                    exitSoftPause()
                } else {
                    lastMotionMs = SystemClock.elapsedRealtime()
                    overlayView.updateMotion(
                        worldOffsetX,
                        worldOffsetY,
                        motionEnergy,
                        shapeAngle,
                        dynamicPhase
                    )
                }
            }
            updateNotification()
        }
    }

    override fun onCreate() {
        super.onCreate()
        val prefs = getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE)
        manualPaused = prefs.getBoolean(KEY_PAUSED, false)
        isPaused = manualPaused

        ensureNotificationChannel()
        startForeground(
            NOTIF_ID,
            buildForegroundNotification(),
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            } else {
                0
            }
        )

        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        locationManager = getSystemService(Context.LOCATION_SERVICE) as? LocationManager
        overlayView = InfiniteSheetDotsView(this)
        loadTuningPreferences()

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            params.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }

        windowManager.addView(overlayView, params)
        overlayView.setFadeAlpha(if (manualPaused) 0f else 1f)

        val filter = IntentFilter(MainActivity.ACTION_UPDATE_STYLE)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(styleReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(styleReceiver, filter)
        }
        receiverRegistered = true

        sensorManager = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        val linearSensor = sensorManager.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION)
        if (linearSensor != null) {
            accelSensor = linearSensor
            usingFallbackAccel = false
        } else {
            accelSensor = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
            usingFallbackAccel = true
        }
        gravitySensor = sensorManager.getDefaultSensor(Sensor.TYPE_GRAVITY)
        gyroSensor = sensorManager.getDefaultSensor(Sensor.TYPE_GYROSCOPE)

        lastMotionMs = SystemClock.elapsedRealtime()
        applySensorRate(
            if (manualPaused) SensorManager.SENSOR_DELAY_NORMAL else SensorManager.SENSOR_DELAY_GAME
        )
        updateAutoStartMonitor()
        mainHandler.postDelayed(smartPauseRunnable, SMART_CHECK_MS)

        MainActivity.isRunning = true
        MotionTileService.requestSync(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val prefs = getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE)
        when (intent?.action) {
            ACTION_STOP_SERVICE -> {
                stoppedExplicitly = true
                prefs.edit()
                    .putBoolean(KEY_SERVICE_ENABLED, false)
                    .putBoolean(KEY_PAUSED, false)
                    .apply()
                stopForegroundCompat()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_TOGGLE_PAUSE -> {
                manualPaused = !manualPaused
                isPaused = manualPaused
                prefs.edit().putBoolean(KEY_PAUSED, manualPaused).apply()
                if (manualPaused) {
                    resetVelocity()
                    applySensorRate(SensorManager.SENSOR_DELAY_NORMAL)
                    animateFadeTo(0f)
                } else {
                    softPaused = false
                    lastMotionMs = SystemClock.elapsedRealtime()
                    lastTimestampMs = 0L
                    isSettled = false
                    applySensorRate(SensorManager.SENSOR_DELAY_GAME)
                    animateFadeTo(1f)
                }
                updateAutoStartMonitor()
                updateNotification()
                MotionTileService.requestSync(this)
                return START_STICKY
            }
            null -> {
                val enabled = prefs.getBoolean(KEY_SERVICE_ENABLED, false)
                if (!enabled) {
                    stopForegroundCompat()
                    stopSelf()
                    return START_NOT_STICKY
                }
                manualPaused = prefs.getBoolean(KEY_PAUSED, false)
                isPaused = manualPaused
                loadTuningPreferences()
                applySensorRate(
                    if (manualPaused || softPaused) SensorManager.SENSOR_DELAY_NORMAL else SensorManager.SENSOR_DELAY_GAME
                )
                overlayView.setFadeAlpha(if (manualPaused || softPaused) 0f else 1f)
                updateAutoStartMonitor()
                updateNotification()
                return START_STICKY
            }
            else -> {
                manualPaused = false
                softPaused = false
                isPaused = false
                lastMotionMs = SystemClock.elapsedRealtime()
                prefs.edit()
                    .putBoolean(KEY_SERVICE_ENABLED, true)
                    .putBoolean(KEY_PAUSED, false)
                    .apply()
                loadTuningPreferences()
                applySensorRate(SensorManager.SENSOR_DELAY_GAME)
                updateAutoStartMonitor()
                animateFadeTo(1f)
                updateNotification()
                MotionTileService.requestSync(this)
                return START_STICKY
            }
        }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Biarkan overlay tetap hidup meski aplikasi disapu dari Recents
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (::overlayView.isInitialized) {
            isSettled = false
            overlayView.requestApplyInsets()
            overlayView.invalidate()
        }
    }

    private fun resetVelocity() {
        velXPx = 0f
        velYPx = 0f
        latestYaw = 0f
        smoothedYaw = 0f
        motionEnergy = 0f
    }

    private fun loadTuningPreferences() {
        val prefs = getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE)
        smartPauseEnabled = prefs.getBoolean(KEY_SMART_PAUSE, true)
        autoStartEnabled = prefs.getBoolean(KEY_AUTO_START, false)
        when (prefs.getString(KEY_PRESET, PRESET_BALANCED)) {
            PRESET_SMOOTH -> {
                deadzoneX = 0.22f
                deadzoneY = 0.42f
                deadzoneYaw = 0.08f
                gainXDp = 185f
                gainYDp = 115f
                yawGainDp = 640f
                dampingX = 4.0f
                dampingY = 4.0f
                maxSpeedDp = 420f
            }
            PRESET_RESPONSIVE -> {
                deadzoneX = 0.12f
                deadzoneY = 0.26f
                deadzoneYaw = 0.05f
                gainXDp = 350f
                gainYDp = 215f
                yawGainDp = 1120f
                dampingX = 2.6f
                dampingY = 2.6f
                maxSpeedDp = 720f
            }
            else -> {
                deadzoneX = 0.16f
                deadzoneY = 0.34f
                deadzoneYaw = 0.06f
                gainXDp = 260f
                gainYDp = 160f
                yawGainDp = 880f
                dampingX = 3.2f
                dampingY = 3.2f
                maxSpeedDp = 580f
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun updateAutoStartMonitor() {
        val shouldMonitor = autoStartEnabled && (softPaused || manualPaused)
        if (!shouldMonitor) {
            stopGpsMonitor()
            return
        }
        if (isGpsMonitoring) return
        val lm = locationManager ?: return
        try {
            if (lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 15_000L, 25f, this)
                isGpsMonitoring = true
            }
        } catch (_: SecurityException) {
        } catch (_: Throwable) {
        }
    }

    private fun stopGpsMonitor() {
        if (!isGpsMonitoring) return
        try {
            locationManager?.removeUpdates(this)
        } catch (_: Throwable) {
        }
        isGpsMonitoring = false
    }

    override fun onLocationChanged(location: Location) {
        if (!autoStartEnabled || !location.hasSpeed()) return
        if (location.hasAccuracy() && location.accuracy > 35f) return
        val kmh = location.speed * 3.6f
        if (kmh >= AUTO_START_SPEED_KMH && (softPaused || manualPaused)) {
            manualPaused = false
            isPaused = false
            getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_PAUSED, false)
                .apply()
            exitSoftPause()
            MotionTileService.requestSync(this)
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
    override fun onProviderEnabled(provider: String) {}
    override fun onProviderDisabled(provider: String) {}

    private fun applySensorRate(delay: Int) {
        val sensor = accelSensor ?: return
        if (currentSensorDelay == delay) return
        sensorManager.unregisterListener(this)
        sensorManager.registerListener(this, sensor, delay)

        // Gyro + gravity hanya aktif saat mode jalan supaya baterai tetap irit saat pause/standby
        if (delay == SensorManager.SENSOR_DELAY_GAME) {
            val grav = gravitySensor
            val gyro = gyroSensor
            if (grav != null) {
                sensorManager.registerListener(this, grav, delay)
            }
            if (gyro != null && (grav != null || usingFallbackAccel)) {
                sensorManager.registerListener(this, gyro, delay)
            }
        } else {
            latestYaw = 0f
            smoothedYaw = 0f
        }
        currentSensorDelay = delay
        lastTimestampMs = 0L
    }

    private fun checkSmartPause() {
        if (!smartPauseEnabled || manualPaused) return
        val idleMs = SystemClock.elapsedRealtime() - lastMotionMs
        if (idleMs >= AUTO_STOP_MS && !autoStartEnabled) {
            stoppedExplicitly = true
            getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_SERVICE_ENABLED, false)
                .putBoolean(KEY_PAUSED, false)
                .apply()
            postAutoStopNotification()
            stopForegroundCompat()
            stopSelf()
        } else if (idleMs >= SOFT_PAUSE_MS && !softPaused) {
            enterSoftPause()
        }
    }

    private fun enterSoftPause() {
        softPaused = true
        resetVelocity()
        applySensorRate(SensorManager.SENSOR_DELAY_NORMAL)
        updateAutoStartMonitor()
        animateFadeTo(0f)
        updateNotification()
    }

    private fun exitSoftPause() {
        softPaused = false
        lastMotionMs = SystemClock.elapsedRealtime()
        isSettled = false
        applySensorRate(SensorManager.SENSOR_DELAY_GAME)
        updateAutoStartMonitor()
        animateFadeTo(1f)
        updateNotification()
    }

    private fun animateFadeTo(target: Float) {
        if (!::overlayView.isInitialized) return
        fadeAnimator?.cancel()
        val start = overlayView.getFadeAlpha()
        if (abs(start - target) < 0.01f) {
            overlayView.setFadeAlpha(target)
            return
        }
        fadeAnimator = ValueAnimator.ofFloat(start, target).apply {
            duration = if (target > start) 260L else 380L
            addUpdateListener { anim ->
                overlayView.setFadeAlpha(anim.animatedValue as Float)
            }
            start()
        }
    }

    private fun getCurrentRotation(): Int {
        return if (::overlayView.isInitialized && overlayView.display != null) {
            overlayView.display.rotation
        } else {
            val dm = getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
            dm.getDisplay(Display.DEFAULT_DISPLAY)?.rotation ?: Surface.ROTATION_0
        }
    }

    private fun ensureNotificationChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            NOTIF_CHANNEL_ID,
            "TenangdiJalan Overlay",
            NotificationManager.IMPORTANCE_LOW
        )
        manager.createNotificationChannel(channel)
    }

    private fun buildForegroundNotification(): Notification {
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val pauseIntent = Intent(this, MotionOverlayService::class.java).apply {
            action = ACTION_TOGGLE_PAUSE
        }
        val stopIntent = Intent(this, MotionOverlayService::class.java).apply {
            action = ACTION_STOP_SERVICE
        }
        val pausePi = PendingIntent.getService(this, REQ_PAUSE, pauseIntent, flags)
        val stopPi = PendingIntent.getService(this, REQ_STOP, stopIntent, flags)

        val statusText = when {
            manualPaused && autoStartEnabled -> "Dijeda — auto-start memantau kendaraan"
            manualPaused -> "Dijeda sementara — tap Lanjutkan untuk aktif"
            softPaused && autoStartEnabled -> "Standby auto-start (menunggu gerak)"
            softPaused -> "Mode hemat daya (tidak ada gerak)"
            else -> "Motion cues adaptif berjalan di layar"
        }
        val pauseLabel = if (manualPaused) "Lanjutkan" else "Jeda"
        val noIcon: Icon? = null

        return Notification.Builder(this, NOTIF_CHANNEL_ID)
            .setContentTitle(if (manualPaused) "TenangdiJalan dijeda" else "TenangdiJalan aktif")
            .setContentText(statusText)
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(noIcon, pauseLabel, pausePi).build())
            .addAction(Notification.Action.Builder(noIcon, "Matikan", stopPi).build())
            .build()
    }

    private fun updateNotification() {
        try {
            val manager = getSystemService(NotificationManager::class.java)
            manager.notify(NOTIF_ID, buildForegroundNotification())
        } catch (_: SecurityException) {
        }
    }

    private fun postAutoStopNotification() {
        try {
            val manager = getSystemService(NotificationManager::class.java)
            val notif = Notification.Builder(this, NOTIF_CHANNEL_ID)
                .setContentTitle("TenangdiJalan dijeda otomatis")
                .setContentText("Tidak ada pergerakan terdeteksi selama 15 menit.")
                .setSmallIcon(android.R.drawable.ic_menu_compass)
                .setAutoCancel(true)
                .build()
            manager.notify(AUTO_STOP_NOTIF_ID, notif)
        } catch (_: SecurityException) {
        }
    }

    private fun stopForegroundCompat() {
        stopForeground(STOP_FOREGROUND_REMOVE)
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (manualPaused) return

        // Update referensi gravitasi untuk proyeksi belokan gyroscope 3D
        if (event.sensor.type == Sensor.TYPE_GRAVITY) {
            gravX = event.values[0]
            gravY = event.values[1]
            gravZ = event.values[2]
            hasGravity = true
            return
        }

        // Update laju belok (yaw rate) terhadap sumbu gravitasi: + = belok kiri, - = belok kanan
        if (event.sensor.type == Sensor.TYPE_GYROSCOPE) {
            if (!hasGravity) return
            val gLen = sqrt(gravX * gravX + gravY * gravY + gravZ * gravZ)
            if (gLen > 4f) {
                latestYaw =
                    (event.values[0] * gravX + event.values[1] * gravY + event.values[2] * gravZ) / gLen
                lastGyroMs = SystemClock.uptimeMillis()
            }
            return
        }

        // Step fisika hanya dijalankan pada tick akselerometer utama
        if (event.sensor.type != accelSensor?.type) return

        val now = SystemClock.uptimeMillis()
        val dt = if (lastTimestampMs == 0L) {
            0.016f
        } else {
            ((now - lastTimestampMs) / 1000f).coerceIn(0.001f, 0.05f)
        }
        lastTimestampMs = now

        val rawAx: Float
        val rawAy: Float
        if (usingFallbackAccel) {
            gravX = 0.90f * gravX + 0.10f * event.values[0]
            gravY = 0.90f * gravY + 0.10f * event.values[1]
            gravZ = 0.90f * gravZ + 0.10f * event.values[2]
            hasGravity = true
            rawAx = event.values[0] - gravX
            rawAy = event.values[1] - gravY
        } else {
            rawAx = event.values[0]
            rawAy = event.values[1]
        }

        val ax: Float
        val ay: Float
        when (getCurrentRotation()) {
            Surface.ROTATION_90 -> {
                ax = -rawAy
                ay = rawAx
            }
            Surface.ROTATION_180 -> {
                ax = -rawAx
                ay = -rawAy
            }
            Surface.ROTATION_270 -> {
                ax = rawAy
                ay = -rawAx
            }
            else -> {
                ax = rawAx
                ay = rawAy
            }
        }

        // Haluskan yaw agar kedutan tangan singkat teredam tapi belokan panjang tetap solid
        val targetYaw = if (!softPaused && (now - lastGyroMs) < 300L) latestYaw else 0f
        smoothedYaw += (1f - exp(-4.5f * dt)) * (targetYaw - smoothedYaw)

        val effAx = when {
            ax > deadzoneX -> ax - deadzoneX
            ax < -deadzoneX -> ax + deadzoneX
            else -> 0f
        }
        val effAy = when {
            ay > deadzoneY -> ay - deadzoneY
            ay < -deadzoneY -> ay + deadzoneY
            else -> 0f
        }
        val effYaw = when {
            smoothedYaw > deadzoneYaw -> smoothedYaw - deadzoneYaw
            smoothedYaw < -deadzoneYaw -> smoothedYaw + deadzoneYaw
            else -> 0f
        }

        val effMag = sqrt(effAx * effAx * 1.4f + effAy * effAy + effYaw * effYaw * 16f)
        if (effMag > WAKE_EFF_THRESHOLD || abs(effYaw) > 0.03f) {
            lastMotionMs = SystemClock.elapsedRealtime()
            if (softPaused) {
                exitSoftPause()
            }
        } else if (softPaused) {
            return
        }

        val density = resources.displayMetrics.density
        val sensScale = overlayView.getSensitivityScale()
        val maxVelPx = maxSpeedDp * density * sensScale.coerceIn(0.6f, 1.8f)

        val colSpacingX = overlayView.getColSpacingX()
        val rowSpacingY = overlayView.getRowSpacingY()
        val tileW = overlayView.getTileW()
        val tileH = overlayView.getTileH()

        // --- Horizontal: gabungan gaya lateral (effAx) + belokan berkelanjutan (effYaw) ---
        var dxPx = 0f
        if (effAx != 0f || effYaw != 0f) {
            quietXTime = 0f
            velXPx += ((-effAx) * gainXDp + effYaw * yawGainDp) * density * dt * sensScale
            isSettled = false
        } else {
            quietXTime += dt
        }
        velXPx = (velXPx * exp(-dampingX * dt)).coerceIn(-maxVelPx, maxVelPx)
        dxPx += velXPx * dt

        val modX = wrapMod(worldOffsetX, colSpacingX)
        val restDiffX = if (modX <= colSpacingX * 0.5f) -modX else colSpacingX - modX
        if (effAx == 0f && effYaw == 0f && quietXTime > 1.2f) {
            if (abs(restDiffX) > 0.5f) {
                dxPx += restDiffX * (1f - exp(-2.2f * dt))
                isSettled = false
            } else {
                dxPx += restDiffX
            }
        }
        worldOffsetX = wrapMod(worldOffsetX + dxPx, tileW)

        // --- Vertikal: pengereman / akselerasi ---
        var dyPx = 0f
        if (effAy != 0f) {
            quietYTime = 0f
            velYPx += (effAy * gainYDp) * density * dt * sensScale
            isSettled = false
        } else {
            quietYTime += dt
        }
        velYPx = (velYPx * exp(-dampingY * dt)).coerceIn(-maxVelPx * 0.85f, maxVelPx * 0.85f)
        dyPx += velYPx * dt

        val modY = wrapMod(worldOffsetY, rowSpacingY)
        val restDiffY = if (modY <= rowSpacingY * 0.5f) -modY else rowSpacingY - modY
        if (effAy == 0f && quietYTime > 1.2f) {
            if (abs(restDiffY) > 0.5f) {
                dyPx += restDiffY * (1f - exp(-2.2f * dt))
                isSettled = false
            } else {
                dyPx += restDiffY
            }
        }
        worldOffsetY = wrapMod(worldOffsetY + dyPx, tileH)

        // Rotasi halus bentuk sesuai kecepatan scroll lembar titik
        val speedNormX = velXPx / (260f * density)
        val speedNormY = velYPx / (260f * density)
        val velRot = speedNormX * 85f + speedNormY * 36f
        if (abs(velRot) > 0.25f) {
            shapeAngle = (shapeAngle + velRot * dt) % 360f
            dynamicPhase += dt * (1.2f + motionEnergy * 2.2f)
        }

        val targetEnergy = (effMag / 2.6f).coerceIn(0f, 1f)
        val energySpeed = if (targetEnergy > motionEnergy) 14f else 7.5f
        motionEnergy += (dt * energySpeed).coerceAtMost(1f) * (targetEnergy - motionEnergy)

        val finalModX = wrapMod(worldOffsetX, colSpacingX)
        val finalRestX = if (finalModX <= colSpacingX * 0.5f) finalModX else colSpacingX - finalModX
        val finalModY = wrapMod(worldOffsetY, rowSpacingY)
        val finalRestY = if (finalModY <= rowSpacingY * 0.5f) finalModY else rowSpacingY - finalModY

        if (effAx == 0f && effAy == 0f && effYaw == 0f &&
            abs(velXPx) < 2f * density && abs(velYPx) < 2f * density &&
            finalRestX < 0.75f && finalRestY < 0.75f && motionEnergy < 0.006f
        ) {
            velXPx = 0f
            velYPx = 0f
            val snapX = if (finalModX <= colSpacingX * 0.5f) -finalModX else colSpacingX - finalModX
            val snapY = if (finalModY <= rowSpacingY * 0.5f) -finalModY else rowSpacingY - finalModY
            worldOffsetX = wrapMod(worldOffsetX + snapX, tileW)
            worldOffsetY = wrapMod(worldOffsetY + snapY, tileH)
            motionEnergy = 0f
            if (!isSettled) {
                isSettled = true
                overlayView.updateMotion(worldOffsetX, worldOffsetY, 0f, shapeAngle, dynamicPhase)
            }
            return
        }

        overlayView.updateMotion(worldOffsetX, worldOffsetY, motionEnergy, shapeAngle, dynamicPhase)
    }

    private fun wrapMod(value: Float, mod: Float): Float {
        if (mod <= 0f) return 0f
        val m = value % mod
        return if (m < 0f) m + mod else m
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    override fun onDestroy() {
        super.onDestroy()
        fadeAnimator?.cancel()
        mainHandler.removeCallbacks(smartPauseRunnable)
        stopGpsMonitor()
        MainActivity.isRunning = false
        isPaused = false
        if (stoppedExplicitly) {
            getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_SERVICE_ENABLED, false)
                .putBoolean(KEY_PAUSED, false)
                .apply()
        }
        MotionTileService.requestSync(this)
        sensorManager.unregisterListener(this)
        if (receiverRegistered) {
            try {
                unregisterReceiver(styleReceiver)
            } catch (_: IllegalArgumentException) {
            }
            receiverRegistered = false
        }
        if (::overlayView.isInitialized && overlayView.isAttachedToWindow) {
            windowManager.removeView(overlayView)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private class InfiniteSheetDotsView(context: Context) : View(context) {
        private val density = resources.displayMetrics.density

        private var safeLeft = dp(8f)
        private var safeTop = dp(38f)
        private var safeRight = dp(8f)
        private var safeBottom = dp(20f)

        // Batas layar luar (bezel penuh di kiri/kanan/bawah; aman di bawah status bar di atas)
        private var frameLeft = 0f
        private var frameTop = dp(38f)
        private var frameRight = 0f
        private var frameBottom = 0f

        private var isLandscape = false
        private var usableW = 0f
        private var usableH = 0f
        private var sideBandW = dp(68f)
        private var horizBandH = dp(74f)
        private var innerGrowBandPx = dp(17f)
        private var sterileCornerRadius = dp(30f)

        // Metrik satu lembaran matriks titik kontinu tanpa batas (world-space lattice)
        private var colSpacingX = dp(56f)
        private var rowSpacingY = dp(44f)
        private var originX = 0f
        private var originY = 0f
        private var useStagger = true
        private var periodCols = 2
        private var periodRows = 2
        private var tileW = dp(112f)
        private var tileH = dp(88f)

        private val sterileRect = RectF()
        private val sterilePath = Path()

        // State gerak lembaran
        private var worldOffsetX = 0f
        private var worldOffsetY = 0f
        private var energy = 0f
        private var shapeAngle = 0f
        private var dynamicPhase = 0f
        private var fadeAlpha = 1f

        // Preferensi pengguna
        private var dotColor = Color.WHITE
        private var isDarkDot = false
        private var sizeScale = 1f
        private var sensitivityScale = 1f
        private var opacityPercent = 80
        private var patternMode = PATTERN_REGULAR
        private var areaMode = AREA_FULL
        private var densityMode = DENSITY_NORMAL
        private var sideCountMode = SIDE_COUNT_AUTO
        private var shapeMode = SHAPE_CIRCLE

        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val shadowInnerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val shadowOuterPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val shapePath = Path()
        private val shapeRect = RectF()

        init {
            setOnApplyWindowInsetsListener { _, insets ->
                val padExtra = dp(6f)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    val sys = insets.getInsetsIgnoringVisibility(
                        WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
                    )
                    safeLeft = maxOf(sys.left.toFloat() + padExtra, dp(6f))
                    safeTop = maxOf(sys.top.toFloat() + padExtra, dp(16f))
                    safeRight = maxOf(sys.right.toFloat() + padExtra, dp(6f))
                    safeBottom = maxOf(sys.bottom.toFloat(), dp(8f))
                } else {
                    @Suppress("DEPRECATION")
                    val topBase = insets.systemWindowInsetTop
                    @Suppress("DEPRECATION")
                    val bottomBase = insets.systemWindowInsetBottom
                    @Suppress("DEPRECATION")
                    val leftBase = insets.systemWindowInsetLeft
                    @Suppress("DEPRECATION")
                    val rightBase = insets.systemWindowInsetRight
                    val cutout = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) insets.displayCutout else null
                    safeLeft = maxOf(maxOf(leftBase, cutout?.safeInsetLeft ?: 0).toFloat() + padExtra, dp(6f))
                    safeTop = maxOf(maxOf(topBase, cutout?.safeInsetTop ?: 0).toFloat() + padExtra, dp(16f))
                    safeRight = maxOf(maxOf(rightBase, cutout?.safeInsetRight ?: 0).toFloat() + padExtra, dp(6f))
                    safeBottom = maxOf(maxOf(bottomBase, cutout?.safeInsetBottom ?: 0).toFloat(), dp(8f))
                }
                updateGridMetrics(width, height)
                insets
            }
            reloadPreferences()
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            requestApplyInsets()
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            updateGridMetrics(w, h)
        }

        private fun updateGridMetrics(w: Int, h: Int) {
            if (w <= 0 || h <= 0) return
            isLandscape = w > h

            frameLeft = if (isLandscape) safeLeft else 0f
            frameRight = if (isLandscape) (w - safeRight) else w.toFloat()
            frameTop = safeTop
            frameBottom = h.toFloat()

            usableW = (frameRight - frameLeft).coerceAtLeast(dp(120f))
            usableH = (frameBottom - frameTop).coerceAtLeast(dp(160f))

            // Lebarkan sedikit area pinggir saat ukuran titik besar (220% - 500%)
            val extraSizeFactor = (sizeScale - 2.2f).coerceAtLeast(0f)
            val autoBandBonus = if (sideCountMode == SIDE_COUNT_AUTO) dp(4f) else 0f

            if (isLandscape) {
                val baseSide = (usableW * 0.105f).coerceIn(dp(50f), dp(76f)) + autoBandBonus
                val baseHoriz = (usableH * 0.18f).coerceIn(dp(48f), dp(72f)) + autoBandBonus
                sideBandW = (baseSide + extraSizeFactor * dp(5.5f)).coerceAtMost(usableW * 0.24f)
                horizBandH = (baseHoriz + extraSizeFactor * dp(4.0f)).coerceAtMost(usableH * 0.27f)
                sterileCornerRadius = dp(24f)
            } else {
                val baseSide = (usableW * 0.165f).coerceIn(dp(54f), dp(80f)) + autoBandBonus
                val baseHoriz = (usableH * 0.095f).coerceIn(dp(60f), dp(86f)) + autoBandBonus
                sideBandW = (baseSide + extraSizeFactor * dp(6.5f)).coerceAtMost(usableW * 0.25f)
                horizBandH = (baseHoriz + extraSizeFactor * dp(4.5f)).coerceAtMost(usableH * 0.19f)
                sterileCornerRadius = dp(30f)
            }

            // Definisikan Layar Steril sesuai pilihan Area dot:
            // - Pinggir: kiri/kanan penuh atas-bawah (tengah atas & bawah kosong)
            // - Tanpa Atas: kiri, kanan, dan bawah (tengah atas kosong)
            // - Full Sisi: bingkai penuh 4 sisi seperti skema lstr.jpg
            val offscreenPad = dp(500f)
            val sLeft = minOf(frameLeft + sideBandW, (frameLeft + frameRight) * 0.5f - dp(20f))
            val sRight = maxOf(frameRight - sideBandW, (frameLeft + frameRight) * 0.5f + dp(20f))
            val sTop = when (areaMode) {
                AREA_SIDES, AREA_NO_TOP -> frameTop - offscreenPad
                else -> minOf(frameTop + horizBandH, (frameTop + frameBottom) * 0.5f - dp(20f))
            }
            val sBottom = when (areaMode) {
                AREA_SIDES -> frameBottom + offscreenPad
                else -> maxOf(frameBottom - horizBandH, (frameTop + frameBottom) * 0.5f + dp(20f))
            }
            sterileRect.set(sLeft, sTop, sRight, sBottom)
            val maxCorner = minOf(sterileRect.width(), sterileRect.height()) * 0.4f
            sterileCornerRadius = minOf(sterileCornerRadius, maxCorner)
            sterilePath.reset()
            sterilePath.addRoundRect(
                sterileRect,
                sterileCornerRadius,
                sterileCornerRadius,
                Path.Direction.CW
            )

            innerGrowBandPx = minOf(sideBandW, horizBandH) * 0.24f

            // Konfigurasi satu lembaran matriks titik simetris kiri-kanan
            when (sideCountMode) {
                SIDE_COUNT_ONE -> {
                    useStagger = false
                    periodCols = 4
                    periodRows = 4
                    val centerSpan = (usableW - sideBandW).coerceAtLeast(dp(40f))
                    val numCols = maxOf(2, (centerSpan / sideBandW).roundToInt())
                    colSpacingX = centerSpan / numCols
                    originX = frameLeft + sideBandW * 0.5f
                }
                SIDE_COUNT_TWO -> {
                    useStagger = false
                    periodCols = 4
                    periodRows = 4
                    val outerOff = sideBandW * 0.25f
                    val outerSpan = (usableW - 2f * outerOff).coerceAtLeast(dp(40f))
                    val numCols = maxOf(4, (outerSpan / (sideBandW * 0.48f)).roundToInt())
                    colSpacingX = outerSpan / numCols
                    originX = frameLeft + outerOff
                }
                else -> {
                    // Otomatis: hexagonal / brick staggered polka-dot sheet (seperti skema lstr.jpg)
                    useStagger = true
                    periodCols = 2
                    periodRows = 2
                    val outerOff = sideBandW * 0.24f
                    val outerSpan = (usableW - 2f * outerOff).coerceAtLeast(dp(40f))
                    val numCols = maxOf(3, (outerSpan / (sideBandW * 0.88f)).roundToInt())
                    colSpacingX = outerSpan / numCols
                    originX = frameLeft + outerOff
                }
            }

            // Kerapatan vertikal antar baris (Otomatis selalu genap agar simetri sudut rapi)
            val desiredRow = when (densityMode) {
                DENSITY_LOW -> dp(68f)
                DENSITY_HIGH -> dp(32f)
                else -> dp(44f)
            }
            val topOriginOff = if (useStagger) horizBandH * 0.28f else horizBandH * 0.36f
            val vSpan = (usableH - 2f * topOriginOff).coerceAtLeast(dp(80f))
            val rawRows = maxOf(4f, vSpan / desiredRow)
            val numRows = if (useStagger) {
                maxOf(4, (rawRows / 2f).roundToInt() * 2)
            } else {
                maxOf(4, rawRows.roundToInt())
            }
            rowSpacingY = vSpan / numRows
            originY = frameTop + topOriginOff

            tileW = colSpacingX * periodCols
            tileH = rowSpacingY * periodRows
        }

        private fun dp(value: Float): Float = value * density

        private fun distanceToSterile(px: Float, py: Float): Float {
            val cx = sterileRect.centerX()
            val cy = sterileRect.centerY()
            val hx = sterileRect.width() * 0.5f
            val hy = sterileRect.height() * 0.5f
            val cr = sterileCornerRadius

            val dx = abs(px - cx) - (hx - cr)
            val dy = abs(py - cy) - (hy - cr)
            val outsideX = maxOf(dx, 0f)
            val outsideY = maxOf(dy, 0f)
            val outsideDist = sqrt(outsideX * outsideX + outsideY * outsideY)
            val insideDist = minOf(maxOf(dx, dy), 0f)
            return outsideDist + insideDist - cr
        }

        fun getSensitivityScale(): Float = sensitivityScale
        fun getColSpacingX(): Float = colSpacingX.coerceAtLeast(1f)
        fun getRowSpacingY(): Float = rowSpacingY.coerceAtLeast(1f)
        fun getTileW(): Float = tileW.coerceAtLeast(1f)
        fun getTileH(): Float = tileH.coerceAtLeast(1f)
        fun getLayoutSignature(): String = "$areaMode|$sideCountMode|$densityMode"
        fun getFadeAlpha(): Float = fadeAlpha

        fun setFadeAlpha(alpha: Float) {
            fadeAlpha = alpha.coerceIn(0f, 1f)
            invalidate()
        }

        fun reloadPreferences() {
            val prefs = context.getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE)
            val legacy = prefs.getInt(MainActivity.KEY_INTENSITY, 100)
            dotColor = prefs.getInt(MainActivity.KEY_COLOR, Color.WHITE)
            sizeScale = prefs.getInt(KEY_SIZE, legacy).coerceIn(MIN_DOT_SIZE, MAX_DOT_SIZE) / 100f
            sensitivityScale = prefs.getInt(KEY_SENSITIVITY, legacy).coerceIn(40, 180) / 100f
            opacityPercent = prefs.getInt(KEY_OPACITY, 80).coerceIn(35, 100)
            patternMode = prefs.getString(KEY_PATTERN, PATTERN_REGULAR) ?: PATTERN_REGULAR
            areaMode = prefs.getString(KEY_AREA_MODE, AREA_FULL) ?: AREA_FULL
            densityMode = prefs.getString(KEY_DENSITY, DENSITY_NORMAL) ?: DENSITY_NORMAL
            sideCountMode = prefs.getString(KEY_SIDE_COUNT, SIDE_COUNT_AUTO) ?: SIDE_COUNT_AUTO
            shapeMode = prefs.getString(KEY_SHAPE, SHAPE_CIRCLE) ?: SHAPE_CIRCLE
            isDarkDot = Color.luminance(dotColor) < 0.35f
            updateGridMetrics(width, height)
            invalidate()
        }

        fun updateMotion(
            offsetX: Float,
            offsetY: Float,
            motionEnergy: Float,
            angle: Float,
            phase: Float
        ) {
            worldOffsetX = offsetX
            worldOffsetY = offsetY
            energy = motionEnergy
            shapeAngle = angle
            dynamicPhase = phase
            invalidate()
        }

        private fun buildShapePath(radius: Float) {
            shapePath.reset()
            when (shapeMode) {
                SHAPE_SQUARE -> {
                    val c = radius * 0.28f
                    shapeRect.set(-radius, -radius, radius, radius)
                    shapePath.addRoundRect(shapeRect, c, c, Path.Direction.CW)
                }
                SHAPE_TRIANGLE -> {
                    for (i in 0 until 3) {
                        val a = Math.toRadians((i * 120 - 90).toDouble())
                        val px = (cos(a) * radius * 1.18f).toFloat()
                        val py = (sin(a) * radius * 1.18f).toFloat()
                        if (i == 0) shapePath.moveTo(px, py) else shapePath.lineTo(px, py)
                    }
                    shapePath.close()
                }
                SHAPE_DIAMOND -> {
                    shapePath.moveTo(0f, -radius * 1.18f)
                    shapePath.lineTo(radius * 0.92f, 0f)
                    shapePath.lineTo(0f, radius * 1.18f)
                    shapePath.lineTo(-radius * 0.92f, 0f)
                    shapePath.close()
                }
                SHAPE_STAR -> {
                    val outer = radius * 1.24f
                    val inner = radius * 0.54f
                    for (i in 0 until 10) {
                        val r = if (i % 2 == 0) outer else inner
                        val a = Math.toRadians((i * 36 - 90).toDouble())
                        val px = (cos(a) * r).toFloat()
                        val py = (sin(a) * r).toFloat()
                        if (i == 0) shapePath.moveTo(px, py) else shapePath.lineTo(px, py)
                    }
                    shapePath.close()
                }
            }
        }

        private fun drawCueDot(
            canvas: Canvas,
            x: Float,
            y: Float,
            baseDp: Float,
            sizeJitter: Float,
            userAlpha: Int,
            r: Int,
            g: Int,
            b: Int,
            shadowRgb: Int,
            shadowShiftY: Float,
            innerPad: Float,
            outerPad: Float,
            dotSeed: Int
        ) {
            val sdf = distanceToSterile(x, y)
            if (sdf <= 0f) return // Layar steril: mutlak tanpa dot

            val dynScale = if (patternMode == PATTERN_DYNAMIC) {
                0.86f + 0.24f * sin(dynamicPhase + dotSeed * 1.37f)
            } else {
                1f
            }

            // Ukuran normal penuh di bezel luar (tanpa mengecil)
            val boostRadius = dp(energy * 2.4f) * sizeScale.coerceAtMost(2.2f)
            val fullRadius = dp(baseDp) * sizeScale * sizeJitter * dynScale + boostRadius
            if (fullRadius < dp(0.4f)) return

            // Hanya mengecil/membesar saat mendekati batas Layar Steril
            val shapeReach = if (shapeMode == SHAPE_CIRCLE) 1.0f else 1.24f
            val growDist = maxOf(innerGrowBandPx, fullRadius * shapeReach * 1.25f)
            val tNorm = (sdf / growDist).coerceIn(0f, 1f)
            val smoothScale = tNorm * tNorm * (3f - 2f * tNorm)
            val roundFitScale = (sdf / (fullRadius * shapeReach)).coerceIn(0f, 1f)
            val sterileScale = minOf(smoothScale, roundFitScale)
            if (sterileScale <= 0.02f) return

            val radius = fullRadius * sterileScale
            if (radius < dp(0.4f)) return

            val alphaFactor = if (sterileScale < 0.35f) (sterileScale / 0.35f) else 1f
            val dotAlpha = (userAlpha * alphaFactor).roundToInt().coerceIn(0, 255)
            if (dotAlpha < 4) return

            val shadowScale = sterileScale.coerceIn(0.2f, 1f)
            shadowOuterPaint.color = Color.argb((dotAlpha * 0.24f).toInt(), shadowRgb, shadowRgb, shadowRgb)
            shadowInnerPaint.color = Color.argb((dotAlpha * 0.48f).toInt(), shadowRgb, shadowRgb, shadowRgb)
            paint.color = Color.argb(dotAlpha, r, g, b)

            val padInner = innerPad * shadowScale
            val padOuter = outerPad * shadowScale
            val shiftY = shadowShiftY * shadowScale

            if (shapeMode == SHAPE_CIRCLE) {
                canvas.drawCircle(x, y + shiftY, radius + padOuter, shadowOuterPaint)
                canvas.drawCircle(x, y + shiftY, radius + padInner, shadowInnerPaint)
                canvas.drawCircle(x, y, radius, paint)
                return
            }

            val rot = shapeAngle + if (patternMode == PATTERN_DYNAMIC) dotSeed * 18f else 0f
            canvas.save()
            canvas.translate(x, y)
            canvas.rotate(rot)

            canvas.save()
            canvas.translate(0f, shiftY)
            buildShapePath(radius + padOuter)
            canvas.drawPath(shapePath, shadowOuterPaint)
            buildShapePath(radius + padInner)
            canvas.drawPath(shapePath, shadowInnerPaint)
            canvas.restore()

            buildShapePath(radius)
            canvas.drawPath(shapePath, paint)
            canvas.restore()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            if (usableW <= 0f || usableH <= 0f || fadeAlpha <= 0.005f) return

            val baseAlpha = (opacityPercent / 100f * 255f).roundToInt().coerceIn(89, 255)
            val userAlpha = (baseAlpha * fadeAlpha).roundToInt().coerceIn(0, 255)
            if (userAlpha < 2) return

            val shadowRgb = if (isDarkDot) 255 else 0
            val rColor = Color.red(dotColor)
            val gColor = Color.green(dotColor)
            val bColor = Color.blue(dotColor)

            val padScale = sizeScale.coerceAtMost(2.5f)
            val shadowShiftY = dp(0.6f) * padScale
            val innerPad = dp(1.0f) * padScale
            val outerPad = dp(2.2f) * padScale
            val isDynamic = patternMode == PATTERN_DYNAMIC
            val bleedMargin = dp(28f) * sizeScale.coerceAtMost(3f)

            val innerLeft = sterileRect.left + sterileCornerRadius
            val innerRight = sterileRect.right - sterileCornerRadius
            val innerTop = sterileRect.top + sterileCornerRadius
            val innerBottom = sterileRect.bottom - sterileCornerRadius
            val hasInnerReject = innerLeft < innerRight && innerTop < innerBottom

            val baseOriginX = originX + worldOffsetX
            val baseOriginY = originY + worldOffsetY
            val cStart = floor((frameLeft - bleedMargin - baseOriginX) / colSpacingX).toInt() - 1
            val cEnd = ceil((frameRight + bleedMargin - baseOriginX) / colSpacingX).toInt() + 1
            val rStart = floor((frameTop - bleedMargin - baseOriginY) / rowSpacingY).toInt() - 1
            val rEnd = ceil((frameBottom + bleedMargin - baseOriginY) / rowSpacingY).toInt() + 1

            val organicAmp = minOf(horizBandH * 0.20f, rowSpacingY * 0.34f)
            val midBlendWidth = dp(32f)

            canvas.save()
            // Clip luar tepat di bezel layar (atas aman di bawah status bar / cutout)
            canvas.clipRect(frameLeft, frameTop, frameRight, frameBottom)
            // Pagar keras: nol piksel diizinkan masuk ke Layar Steril
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                canvas.clipOutPath(sterilePath)
            } else {
                @Suppress("DEPRECATION")
                canvas.clipPath(sterilePath, Region.Op.DIFFERENCE)
            }

            // Render satu lembaran matriks titik kontinu tanpa batas
            for (r in rStart..rEnd) {
                val rowClass = ((r % periodRows) + periodRows) % periodRows
                val rowShiftX = if (useStagger && (rowClass and 1) == 1) colSpacingX * 0.5f else 0f
                val baseY = baseOriginY + r * rowSpacingY

                for (c in cStart..cEnd) {
                    val colClass = ((c % periodCols) + periodCols) % periodCols
                    val seed = rowClass * 31 + colClass * 17 + 5

                    var drawX = baseOriginX + c * colSpacingX + rowShiftX
                    var drawY = baseY

                    // Jika mode 1/2 Baris dan dot tengah aktif, beri sedikit alun organik khusus di zona tengah atas/bawah
                    if (!useStagger && areaMode != AREA_SIDES) {
                        val minMidDist = minOf(
                            drawX - (frameLeft + sideBandW),
                            (frameRight - sideBandW) - drawX
                        )
                        if (minMidDist > 0f) {
                            val tMid = (minMidDist / midBlendWidth).coerceIn(0f, 1f)
                            val inMidX = tMid * tMid * (3f - 2f * tMid)
                            drawY += inMidX * organicAmp * sin(colClass * 1.9f + rowClass * 2.3f)
                        }
                    }

                    if (isDynamic) {
                        drawX += dp(3.5f) * sin(dynamicPhase * 0.9f + seed * 1.13f)
                        drawY += dp(3.5f) * cos(dynamicPhase * 0.85f + seed * 1.47f)
                    }

                    // Lewati cepat titik yang berada jauh di dalam Layar Steril
                    if (hasInnerReject &&
                        drawX > innerLeft && drawX < innerRight &&
                        drawY > innerTop && drawY < innerBottom
                    ) {
                        continue
                    }

                    val sizeJitter = if (useStagger) {
                        1f
                    } else {
                        0.92f + 0.12f * sin(seed * 1.7f)
                    }

                    drawCueDot(
                        canvas, drawX, drawY, 3.1f, sizeJitter,
                        userAlpha, rColor, gColor, bColor, shadowRgb,
                        shadowShiftY, innerPad, outerPad, seed
                    )
                }
            }

            canvas.restore()
        }
    }
}
