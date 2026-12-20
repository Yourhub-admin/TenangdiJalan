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
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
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

        private const val SOFT_PAUSE_MS = 3L * 60L * 1000L   // 3 menit diam -> hemat daya
        private const val AUTO_STOP_MS = 15L * 60L * 1000L   // 15 menit diam -> berhenti otomatis (jika auto-start OFF)
        private const val SMART_CHECK_MS = 10_000L
        private const val WAKE_EFF_THRESHOLD = 0.06f
        private const val AUTO_START_SPEED_KMH = 10f

        @Volatile
        var isPaused: Boolean = false
    }

    private lateinit var windowManager: WindowManager
    private lateinit var overlayView: PatternDotsView
    private lateinit var sensorManager: SensorManager
    private var locationManager: LocationManager? = null
    private var isGpsMonitoring = false

    private var accelSensor: Sensor? = null
    private var usingFallbackAccel = false
    private var currentSensorDelay = -1

    private var gravX = 0f
    private var gravY = 0f

    private var velX = 0f
    private var velY = 0f
    private var sideScrollX = 0f
    private var sideIndexShift = 0
    private var topScrollX = 0f
    private var flowY = 0f
    private var shapeAngle = 0f
    private var dynamicPhase = 0f
    private var quietXTime = 0f
    private var quietYTime = 0f
    private var motionEnergy = 0f

    // Parameter fisika dinamis sesuai preset
    private var deadzoneX = 0.18f
    private var deadzoneY = 0.36f
    private var gainX = 2.6f
    private var gainY = 1.05f
    private var dampingX = 4.0f
    private var dampingY = 3.2f
    private var maxVelX = 2.2f
    private var maxVelY = 1.6f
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
                    sideScrollX = 0f
                    sideIndexShift = 0
                    topScrollX = 0f
                    flowY = 0f
                    quietXTime = 0f
                    quietYTime = 0f
                }
                isSettled = false
                if (!manualPaused && softPaused) {
                    exitSoftPause()
                } else {
                    lastMotionMs = SystemClock.elapsedRealtime()
                    overlayView.updateMotion(
                        sideScrollX,
                        sideIndexShift,
                        topScrollX,
                        flowY,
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
        overlayView = PatternDotsView(this)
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

        lastMotionMs = SystemClock.elapsedRealtime()
        applySensorRate(if (manualPaused) SensorManager.SENSOR_DELAY_NORMAL else SensorManager.SENSOR_DELAY_GAME)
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
                    velX = 0f
                    velY = 0f
                    motionEnergy = 0f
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
                applySensorRate(if (manualPaused || softPaused) SensorManager.SENSOR_DELAY_NORMAL else SensorManager.SENSOR_DELAY_GAME)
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

    private fun loadTuningPreferences() {
        val prefs = getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE)
        smartPauseEnabled = prefs.getBoolean(KEY_SMART_PAUSE, true)
        autoStartEnabled = prefs.getBoolean(KEY_AUTO_START, false)
        when (prefs.getString(KEY_PRESET, PRESET_BALANCED)) {
            PRESET_SMOOTH -> {
                deadzoneX = 0.24f
                deadzoneY = 0.44f
                gainX = 1.9f
                gainY = 0.78f
                dampingX = 5.0f
                dampingY = 4.2f
                maxVelX = 1.7f
                maxVelY = 1.25f
            }
            PRESET_RESPONSIVE -> {
                deadzoneX = 0.13f
                deadzoneY = 0.28f
                gainX = 3.3f
                gainY = 1.32f
                dampingX = 3.2f
                dampingY = 2.6f
                maxVelX = 2.7f
                maxVelY = 2.0f
            }
            else -> {
                deadzoneX = 0.18f
                deadzoneY = 0.36f
                gainX = 2.6f
                gainY = 1.05f
                dampingX = 4.0f
                dampingY = 3.2f
                maxVelX = 2.2f
                maxVelY = 1.6f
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
        velX = 0f
        velY = 0f
        motionEnergy = 0f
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
            gravX = 0.8f * gravX + 0.2f * event.values[0]
            gravY = 0.8f * gravY + 0.2f * event.values[1]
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

        val effMag = sqrt(effAx * effAx * 1.4f + effAy * effAy)
        if (effMag > WAKE_EFF_THRESHOLD) {
            lastMotionMs = SystemClock.elapsedRealtime()
            if (softPaused) {
                exitSoftPause()
            }
        } else if (softPaused) {
            return
        }

        val sensScale = overlayView.getSensitivityScale()
        val sideStep = overlayView.getSideStep()
        val horizScale = overlayView.getHorizontalScale()

        // Horizontal: aliran kontinu tak terbatas (infinite conveyor belt)
        var dxSide = 0f
        if (effAx != 0f) {
            quietXTime = 0f
            velX += (-effAx) * gainX * dt * sensScale
            isSettled = false
        } else {
            quietXTime += dt
        }
        velX = (velX * exp(-(dampingX * 0.62f) * dt)).coerceIn(-maxVelX * 1.35f, maxVelX * 1.35f)
        dxSide += velX * dt

        if (effAx == 0f && quietXTime > 1.2f) {
            val restDiff = if (sideScrollX < sideStep * 0.5f) -sideScrollX else sideStep - sideScrollX
            if (abs(restDiff) > 0.002f) {
                dxSide += restDiff * (1f - exp(-1.8f * dt))
                isSettled = false
            } else {
                dxSide += restDiff
            }
        }

        if (dxSide != 0f) {
            var nextSide = sideScrollX + dxSide
            while (nextSide >= sideStep) {
                nextSide -= sideStep
                sideIndexShift -= 1
            }
            while (nextSide < 0f) {
                nextSide += sideStep
                sideIndexShift += 1
            }
            sideScrollX = nextSide
            topScrollX = wrap01(topScrollX + dxSide * horizScale)
        }

        // Vertikal: aliran kontinu + balik halus ke posisi seimbang saat diam
        if (effAy != 0f) {
            quietYTime = 0f
            velY += effAy * gainY * dt * sensScale
            isSettled = false
        } else {
            quietYTime += dt
        }
        velY = (velY * exp(-dampingY * dt)).coerceIn(-maxVelY, maxVelY)
        var nextFlowY = wrap01(flowY + velY * dt)

        if (effAy == 0f && quietYTime > 1.2f) {
            val diffY = if (nextFlowY <= 0.5f) -nextFlowY else 1f - nextFlowY
            if (abs(diffY) > 0.002f) {
                nextFlowY = wrap01(nextFlowY + diffY * (1f - exp(-1.8f * dt)))
                isSettled = false
            } else {
                nextFlowY = 0f
            }
        }
        flowY = nextFlowY

        // Rotasi halus bentuk saat bergerak
        val velRot = velX * 65f + velY * 28f
        if (abs(velRot) > 0.25f) {
            shapeAngle = (shapeAngle + velRot * dt) % 360f
            dynamicPhase += dt * (1.2f + motionEnergy * 2.2f)
        }

        // Energy lebih responsif
        val targetEnergy = (effMag / 2.2f).coerceIn(0f, 1f)
        val energySpeed = if (targetEnergy > motionEnergy) 14f else 7.5f
        motionEnergy += (dt * energySpeed).coerceAtMost(1f) * (targetEnergy - motionEnergy)

        val restDistX = if (sideScrollX < sideStep * 0.5f) sideScrollX else sideStep - sideScrollX
        val restDistY = if (flowY <= 0.5f) flowY else 1f - flowY
        if (effAx == 0f && effAy == 0f &&
            abs(velX) < 0.004f && abs(velY) < 0.003f &&
            restDistX < 0.004f && restDistY < 0.004f && motionEnergy < 0.006f
        ) {
            velX = 0f
            velY = 0f
            val snapDelta = if (sideScrollX < sideStep * 0.5f) -sideScrollX else sideStep - sideScrollX
            topScrollX = wrap01(topScrollX + snapDelta * horizScale)
            if (sideScrollX >= sideStep * 0.5f) {
                sideIndexShift -= 1
            }
            sideScrollX = 0f
            flowY = 0f
            motionEnergy = 0f
            if (!isSettled) {
                isSettled = true
                overlayView.updateMotion(
                    sideScrollX,
                    sideIndexShift,
                    topScrollX,
                    flowY,
                    0f,
                    shapeAngle,
                    dynamicPhase
                )
            }
            return
        }

        overlayView.updateMotion(
            sideScrollX,
            sideIndexShift,
            topScrollX,
            flowY,
            motionEnergy,
            shapeAngle,
            dynamicPhase
        )
    }

    private fun wrap01(value: Float): Float {
        val m = value % 1f
        return if (m < 0f) m + 1f else m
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

    private class PatternDotsView(context: Context) : View(context) {
        private val density = resources.displayMetrics.density

        private var safeLeft = dp(10f)
        private var safeTop = dp(38f)
        private var safeRight = dp(10f)
        private var safeBottom = dp(28f)

        private var isLandscape = false
        private var sideRowsPerCol = 5
        private var fullEdgeDots = 6
        private var sideStep = 0.82f
        private var sideFadeEdge = 0.18f
        private var usableW = 0f
        private var usableH = 0f
        private var sideBandW = 0f
        private var topBandH = 0f
        private var sidePadY = 0f
        private var sideSpanY = 0f

        private var sideScrollX = 0f
        private var sideIndexShift = 0
        private var topScrollX = 0f
        private var flowY = 0f
        private var energy = 0f
        private var shapeAngle = 0f
        private var dynamicPhase = 0f
        private var fadeAlpha = 1f

        private var dotColor = Color.WHITE
        private var isDarkDot = false
        private var sizeScale = 1f
        private var sensitivityScale = 1f
        private var opacityPercent = 80
        private var patternMode = PATTERN_REGULAR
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
                val padExtra = dp(8f)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    val sys = insets.getInsetsIgnoringVisibility(
                        WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
                    )
                    safeLeft = maxOf(sys.left.toFloat() + padExtra, dp(10f))
                    safeTop = maxOf(sys.top.toFloat() + padExtra, dp(16f))
                    safeRight = maxOf(sys.right.toFloat() + padExtra, dp(10f))
                    safeBottom = maxOf(sys.bottom.toFloat() + padExtra, dp(16f))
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
                    safeLeft = maxOf(maxOf(leftBase, cutout?.safeInsetLeft ?: 0).toFloat() + padExtra, dp(10f))
                    safeTop = maxOf(maxOf(topBase, cutout?.safeInsetTop ?: 0).toFloat() + padExtra, dp(16f))
                    safeRight = maxOf(maxOf(rightBase, cutout?.safeInsetRight ?: 0).toFloat() + padExtra, dp(10f))
                    safeBottom = maxOf(maxOf(bottomBase, cutout?.safeInsetBottom ?: 0).toFloat() + padExtra, dp(16f))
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
            usableW = (w - safeLeft - safeRight).coerceAtLeast(100f)
            usableH = (h - safeTop - safeBottom).coerceAtLeast(100f)

            isLandscape = w > h

            fullEdgeDots = when (densityMode) {
                DENSITY_LOW -> 4
                DENSITY_HIGH -> 8
                else -> 6
            }

            // Kerapatan mengatur banyaknya titik memanjang dari atas ke bawah
            sideRowsPerCol = if (isLandscape) {
                when (sideCountMode) {
                    SIDE_COUNT_AUTO -> when (densityMode) {
                        DENSITY_LOW -> 2
                        DENSITY_HIGH -> 6
                        else -> 4
                    }
                    else -> when (densityMode) {
                        DENSITY_LOW -> 2
                        DENSITY_HIGH -> 4
                        else -> 3
                    }
                }
            } else {
                when (sideCountMode) {
                    SIDE_COUNT_AUTO -> when (densityMode) {
                        // Selalu genap agar pola zigzag luar-dalam tidak bentrok saat wrap
                        DENSITY_LOW -> 4
                        DENSITY_HIGH -> 8
                        else -> 6
                    }
                    else -> when (densityMode) {
                        DENSITY_LOW -> 3
                        DENSITY_HIGH -> 7
                        else -> 5
                    }
                }
            }

            if (isLandscape) {
                sideBandW = minOf(usableW * 0.20f, dp(136f))
                topBandH = minOf(usableH * 0.15f, dp(58f))
                sidePadY = usableH * 0.15f
                sideSpanY = usableH * 0.70f
            } else {
                sideBandW = minOf(usableW * 0.28f, dp(136f))
                topBandH = minOf(usableH * 0.11f, dp(88f))
                sidePadY = usableH * 0.12f
                sideSpanY = usableH * 0.76f
            }

            // Jumlah titik sisi mengatur banyaknya lajur/kolom vertikal (1 lurus, 2 sejajar, Otomatis zigzag)
            when (sideCountMode) {
                SIDE_COUNT_ONE -> {
                    sideStep = 0.82f
                    sideFadeEdge = 0.18f
                }
                SIDE_COUNT_TWO -> {
                    sideStep = 0.42f
                    sideFadeEdge = 0.16f
                }
                else -> {
                    sideStep = 0.82f
                    sideFadeEdge = 0.18f
                }
            }
        }

        private fun dp(value: Float): Float = value * density

        private fun wrap01(value: Float): Float {
            val m = value % 1f
            return if (m < 0f) m + 1f else m
        }

        private fun fastBand(t: Float, enterEnd: Float, exitStart: Float, power: Float = 2.2f): Float {
            return when {
                t <= 0f || t >= 1f -> 0f
                t < enterEnd -> (t / enterEnd).coerceIn(0f, 1f).pow(power)
                t > exitStart -> ((1f - t) / (1f - exitStart)).coerceIn(0f, 1f).pow(power)
                else -> 1f
            }
        }

        fun getSensitivityScale(): Float = sensitivityScale
        fun getSideStep(): Float = sideStep
        fun getLayoutSignature(): String = "$sideCountMode|$densityMode"
        fun getHorizontalScale(): Float =
            if (usableW > 0f && sideBandW > 0f) (sideBandW / usableW).coerceIn(0.15f, 0.60f) else 0.35f
        fun getFadeAlpha(): Float = fadeAlpha

        fun setFadeAlpha(alpha: Float) {
            fadeAlpha = alpha.coerceIn(0f, 1f)
            invalidate()
        }

        fun reloadPreferences() {
            val prefs = context.getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE)
            val legacy = prefs.getInt(MainActivity.KEY_INTENSITY, 100)
            dotColor = prefs.getInt(MainActivity.KEY_COLOR, Color.WHITE)
            sizeScale = prefs.getInt(KEY_SIZE, legacy).coerceIn(40, 230) / 100f
            sensitivityScale = prefs.getInt(KEY_SENSITIVITY, legacy).coerceIn(40, 180) / 100f
            opacityPercent = prefs.getInt(KEY_OPACITY, 80).coerceIn(35, 100)
            patternMode = prefs.getString(KEY_PATTERN, PATTERN_REGULAR) ?: PATTERN_REGULAR
            densityMode = prefs.getString(KEY_DENSITY, DENSITY_NORMAL) ?: DENSITY_NORMAL
            sideCountMode = prefs.getString(KEY_SIDE_COUNT, SIDE_COUNT_AUTO) ?: SIDE_COUNT_AUTO
            shapeMode = prefs.getString(KEY_SHAPE, SHAPE_CIRCLE) ?: SHAPE_CIRCLE
            isDarkDot = Color.luminance(dotColor) < 0.35f
            updateGridMetrics(width, height)
            invalidate()
        }

        fun updateMotion(
            sideFx: Float,
            indexShift: Int,
            topFx: Float,
            fy: Float,
            motionEnergy: Float,
            angle: Float,
            phase: Float
        ) {
            sideScrollX = sideFx
            sideIndexShift = indexShift
            topScrollX = topFx
            flowY = fy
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
            edgeScale: Float,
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
            if (edgeScale <= 0.02f) return
            val dynScale = if (patternMode == PATTERN_DYNAMIC) {
                0.86f + 0.24f * sin(dynamicPhase + dotSeed * 1.37f)
            } else {
                1f
            }
            val radius = dp((baseDp + energy * 3.0f) * sizeScale * edgeScale * dynScale)
            if (radius < dp(0.4f)) return

            val dotAlpha = (userAlpha * edgeScale).roundToInt().coerceIn(0, 255)
            if (dotAlpha < 4) return

            shadowOuterPaint.color = Color.argb((dotAlpha * 0.24f).toInt(), shadowRgb, shadowRgb, shadowRgb)
            shadowInnerPaint.color = Color.argb((dotAlpha * 0.48f).toInt(), shadowRgb, shadowRgb, shadowRgb)
            paint.color = Color.argb(dotAlpha, r, g, b)

            if (shapeMode == SHAPE_CIRCLE) {
                canvas.drawCircle(x, y + shadowShiftY, radius + outerPad, shadowOuterPaint)
                canvas.drawCircle(x, y + shadowShiftY, radius + innerPad, shadowInnerPaint)
                canvas.drawCircle(x, y, radius, paint)
                return
            }

            val rot = shapeAngle + if (patternMode == PATTERN_DYNAMIC) dotSeed * 18f else 0f
            canvas.save()
            canvas.translate(x, y)
            canvas.rotate(rot)

            canvas.save()
            canvas.translate(0f, shadowShiftY)
            buildShapePath(radius + outerPad)
            canvas.drawPath(shapePath, shadowOuterPaint)
            buildShapePath(radius + innerPad)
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
            val r = Color.red(dotColor)
            val g = Color.green(dotColor)
            val b = Color.blue(dotColor)

            val shadowShiftY = dp(0.6f) * sizeScale
            val innerPad = dp(1.0f) * sizeScale
            val outerPad = dp(2.3f) * sizeScale
            val isDynamic = patternMode == PATTERN_DYNAMIC

            // Zona Kiri & Kanan (1 lajur lurus / 2 lajur sejajar / Otomatis zigzag)
            for (i in 0 until sideRowsPerCol) {
                val dynDriftX = if (isDynamic) 0.04f * sin(dynamicPhase * 0.9f + i * 1.4f) else 0f
                val dynDriftY = if (isDynamic) 0.025f * cos(dynamicPhase * 0.8f + i * 1.7f) else 0f

                val baseV = (i + 0.5f) / sideRowsPerCol
                val v = wrap01(baseV + flowY * 0.55f + dynDriftY)
                val vFade = fastBand(v, 0.08f, 0.92f, 1.8f)
                val y = safeTop + sidePadY + v * sideSpanY

                val uBase = when (sideCountMode) {
                    SIDE_COUNT_ONE -> 0.24f
                    SIDE_COUNT_TWO -> 0.20f
                    else -> if (i % 2 == 0) 0.22f else 0.58f
                }

                for (k in -2..2) {
                    // Kiri
                    val uL = uBase + sideScrollX + k * sideStep + dynDriftX
                    if (uL > 0f && uL < 1f) {
                        val xL = safeLeft + uL * sideBandW
                        val fadeL = fastBand(uL, sideFadeEdge, 1f - sideFadeEdge, 1.5f) * vFade
                        val seedL = i * 31 + (k + sideIndexShift) * 7 + 1
                        drawCueDot(
                            canvas, xL, y, 3.25f - 0.45f * uL, fadeL,
                            userAlpha, r, g, b, shadowRgb, shadowShiftY, innerPad, outerPad, seedL
                        )
                    }

                    // Kanan
                    val uR = uBase - sideScrollX + k * sideStep - dynDriftX
                    if (uR > 0f && uR < 1f) {
                        val xR = (width - safeRight) - uR * sideBandW
                        val fadeR = fastBand(uR, sideFadeEdge, 1f - sideFadeEdge, 1.5f) * vFade
                        val seedR = i * 31 + (k - sideIndexShift) * 7 + 2
                        drawCueDot(
                            canvas, xR, y, 3.25f - 0.45f * uR, fadeR,
                            userAlpha, r, g, b, shadowRgb, shadowShiftY, innerPad, outerPad, seedR
                        )
                    }
                }
            }

            // Zona Atas & Bawah (baris penuh kontinu kiri-ke-kanan, sinkron kecepatan piksel)
            val vT = wrap01(0.34f + flowY)
            val vTFade = fastBand(vT, 0.14f, 0.72f, 1.8f)
            val yT = safeTop + vT * topBandH

            val vB = wrap01(0.34f - flowY)
            val vBFade = fastBand(vB, 0.14f, 0.72f, 1.8f)
            val yB = (height - safeBottom) - vB * topBandH

            for (p in 0 until fullEdgeDots) {
                val baseU = (p + 0.5f) / fullEdgeDots
                val dynWing = if (isDynamic) 0.03f * sin(dynamicPhase + p * 1.9f) else 0f
                val u = wrap01(baseU + topScrollX + dynWing)
                val uFade = fastBand(u, 0.08f, 0.92f, 1.5f)
                val x = safeLeft + u * usableW

                drawCueDot(
                    canvas, x, yT, 2.8f, vTFade * uFade,
                    userAlpha, r, g, b, shadowRgb, shadowShiftY, innerPad, outerPad, 40 + p
                )
                drawCueDot(
                    canvas, x, yB, 2.8f, vBFade * uFade,
                    userAlpha, r, g, b, shadowRgb, shadowShiftY, innerPad, outerPad, 70 + p
                )
            }
        }
    }
}
