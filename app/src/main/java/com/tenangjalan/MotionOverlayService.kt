package com.tenangjalan

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Typeface
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.util.DisplayMetrics
import android.view.Choreographer
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

class MotionOverlayService : Service(), SensorEventListener, LocationListener, Choreographer.FrameCallback {

    companion object {
    private const val CHANNEL_ID = "tenangjalan_overlay_channel"
    private const val NOTIFICATION_ID = 1001

    const val PREFS_NAME = MotionConfig.PREFS_NAME
    const val KEY_SERVICE_ENABLED = MotionConfig.KEY_SERVICE_ENABLED
    const val KEY_PAUSED = MotionConfig.KEY_PAUSED
    const val ACTION_TOGGLE_PAUSE = MotionConfig.ACTION_TOGGLE_PAUSE
    const val ACTION_STOP_SERVICE = MotionConfig.ACTION_STOP_SERVICE

    @Volatile var isRunning = false
    @Volatile var isPaused = false
}


    private lateinit var windowManager: WindowManager
    private lateinit var sensorManager: SensorManager
    private var locationManager: LocationManager? = null
    private var choreographer: Choreographer? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    private var overlayView: MotionCanvasView? = null
    private var pillView: EdgeSpeedPillView? = null
    private var overlayParams: WindowManager.LayoutParams? = null
    private var pillParams: WindowManager.LayoutParams? = null

    private var settings: MotionConfig.MotionSettings? = null
    private var isScreenInteractive = true
    private var isRunningFrameLoop = false

    // Sensor state
    private var accelSensor: Sensor? = null
    private var usingRawAccelFallback = false
    private val gravity = FloatArray(3)
    private var linearAccelActive = false
    private var sensorCheckStartMs = 0L
    private var linearAccelSensor: Sensor? = null
    private var gyroSensor: Sensor? = null
    private var rawAx = 0f
    private var rawAy = 0f
    private var rawYaw = 0f
    private var filteredAx = 0f
    private var filteredAy = 0f
    private var filteredYaw = 0f

    // Physics / Scroll state
    private var velX = 0f
    private var velY = 0f
    private var scrollX = 0f
    private var scrollY = 0f
    private var lastFrameNanos = 0L

    // GPS & Speed state
    private var smoothedSpeedKmh = 0f
    private var lastValidGpsTimeMs = 0L
    private var lastMovementTimeMs = 0L
    private var currentGpsMode = GpsMode.STANDBY
    private var lastLocation: Location? = null

    // Screen metrics
    private var screenW = 1080
    private var screenH = 2400
    private var density = 2.75f
    private var isLandscape = false

    private enum class GpsMode { STANDBY, IDLE, ACTIVE }

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    isScreenInteractive = false
                    stopFrameLoop()
                }
                Intent.ACTION_SCREEN_ON -> {
                    isScreenInteractive = true
                    if (!isPaused) startFrameLoop()
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        sensorManager = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        locationManager = getSystemService(Context.LOCATION_SERVICE) as? LocationManager
        choreographer = Choreographer.getInstance()

        linearAccelSensor = sensorManager.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION)
        accelSensor = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        gyroSensor = sensorManager.getDefaultSensor(Sensor.TYPE_GYROSCOPE)

        // Prioritas 1: LINEAR_ACCELERATION. Kalau null, langsung fallback ke ACCELEROMETER.
        usingRawAccelFallback = (linearAccelSensor == null && accelSensor != null)
        sensorCheckStartMs = SystemClock.elapsedRealtime()


        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
        }
        registerReceiver(screenReceiver, filter)

        createNotificationChannel()
        reloadSettings()
        startForeground(NOTIFICATION_ID, buildNotification())

        updateMetrics()
        setupOverlayViews()
        registerSensors()
        updateGpsSubscription(force = true)

        if (!isPaused && isScreenInteractive) {
            startFrameLoop()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            MotionConfig.ACTION_STOP_SERVICE -> {
                setServiceEnabledPref(false)
                stopSelf()
                return START_NOT_STICKY
            }
            MotionConfig.ACTION_TOGGLE_PAUSE -> {
                isPaused = !isPaused
                getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putBoolean(MotionConfig.KEY_PAUSED, isPaused)
                    .apply()
                updateNotification()
                if (isPaused) {
                    stopFrameLoop()
                    overlayView?.invalidate()
                } else if (isScreenInteractive) {
                    startFrameLoop()
                }
                updatePillVisibility()
            }
            MotionConfig.ACTION_UPDATE_STYLE -> {
                reloadSettings()
                startForegroundCompat()
                overlayView?.applySettings(settings!!)
                updatePillAppearance()
                updateGpsSubscription(force = false)
            }
            else -> {
                reloadSettings()
                overlayView?.applySettings(settings!!)
                updatePillAppearance()
                updateGpsSubscription(force = false)
            }
        }
        return START_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        updateMetrics()
        overlayView?.onScreenSizeChanged(screenW, screenH, density, isLandscape)
        updatePillPosition()
    }

    override fun onDestroy() {
        isRunning = false
        super.onDestroy()
        stopFrameLoop()
        unregisterSensors()
        stopGpsUpdates()
        try {
            unregisterReceiver(screenReceiver)
        } catch (_: Exception) {
        }
        removeOverlayViews()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun setServiceEnabledPref(enabled: Boolean) {
        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(MotionConfig.KEY_SERVICE_ENABLED, enabled)
            .apply()
    }

    private fun reloadSettings() {
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        settings = MotionConfig.loadAndMigrate(prefs)
        isPaused = prefs.getBoolean(MotionConfig.KEY_PAUSED, false)
    }

    private fun updateMetrics() {
        val dm = DisplayMetrics()
        @Suppress("DEPRECATION")
        windowManager.defaultDisplay.getRealMetrics(dm)
        screenW = dm.widthPixels
        screenH = dm.heightPixels
        density = dm.density.coerceAtLeast(1f)
        isLandscape = screenW > screenH
    }

    private fun setupOverlayViews() {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        // Main motion dot canvas (non-touchable)
        val canvasParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT
        ).apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
            gravity = Gravity.TOP or Gravity.START
        }

        overlayView = MotionCanvasView(this).apply {
            onScreenSizeChanged(screenW, screenH, density, isLandscape)
            settings?.let { applySettings(it) }
        }
        overlayParams = canvasParams
        windowManager.addView(overlayView, canvasParams)

        // Edge Speed Pill (draggable touchable)
        val s = settings ?: return
        val pParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or if (s.edgePillSide == MotionConfig.EDGE_PILL_LEFT) Gravity.START else Gravity.END
            x = (10 * density).roundToInt()
            y = ((screenH * s.edgePillYPercent) / 100f).roundToInt()
        }

        pillView = EdgeSpeedPillView(this, density).apply {
            setOnTouchListener(createPillTouchListener())
        }
        pillParams = pParams
        windowManager.addView(pillView, pParams)
        updatePillAppearance()
    }

    private fun removeOverlayViews() {
        overlayView?.let {
            try {
                windowManager.removeView(it)
            } catch (_: Exception) {
            }
        }
        pillView?.let {
            try {
                windowManager.removeView(it)
            } catch (_: Exception) {
            }
        }
        overlayView = null
        pillView = null
    }

    private fun createPillTouchListener(): View.OnTouchListener {
        var initialY = 0
        var initialTouchY = 0f
        var moved = false
        return View.OnTouchListener { _, event ->
            val params = pillParams ?: return@OnTouchListener false
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialY = params.y
                    initialTouchY = event.rawY
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dy = event.rawY - initialTouchY
                    if (abs(dy) > 6 * density) moved = true
                    val minY = (screenH * MotionConfig.MIN_EDGE_PILL_Y / 100f).roundToInt()
                    val maxY = (screenH * MotionConfig.MAX_EDGE_PILL_Y / 100f).roundToInt()
                    params.y = (initialY + dy.roundToInt()).coerceIn(minY, maxY)
                    pillView?.let {
                        try {
                            windowManager.updateViewLayout(it, params)
                        } catch (_: Exception) {
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (moved) {
                        val newPercent = ((params.y.toFloat() / screenH.coerceAtLeast(1)) * 100f)
                            .roundToInt()
                            .coerceIn(MotionConfig.MIN_EDGE_PILL_Y, MotionConfig.MAX_EDGE_PILL_Y)
                        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                            .edit()
                            .putInt(MotionConfig.KEY_EDGE_PILL_Y_PERCENT, newPercent)
                            .apply()
                        reloadSettings()
                    } else {
                        // Tap pill -> buka MainActivity
                        val launchIntent = Intent(this, MainActivity::class.java).apply {
                            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                        }
                        startActivity(launchIntent)
                    }
                    true
                }
                else -> false
            }
        }
    }

    private fun updatePillPosition() {
        val s = settings ?: return
        val params = pillParams ?: return
        val view = pillView ?: return
        params.gravity = Gravity.TOP or if (s.edgePillSide == MotionConfig.EDGE_PILL_LEFT) Gravity.START else Gravity.END
        params.y = ((screenH * s.edgePillYPercent) / 100f).roundToInt()
        try {
            windowManager.updateViewLayout(view, params)
        } catch (_: Exception) {
        }
    }

    private fun updatePillAppearance() {
        val s = settings ?: return
        pillView?.updateStyle(s.dotColor, s.edgePillSide == MotionConfig.EDGE_PILL_LEFT)
        updatePillPosition()
        updatePillVisibility()
    }

    private fun updatePillVisibility() {
        val s = settings ?: return
        val shouldShow = s.gpsMasterEnabled && s.edgePillEnabled && !isPaused
        pillView?.visibility = if (shouldShow) View.VISIBLE else View.GONE
    }

    // --- Sensor handling ---
        private fun registerSensors() {
        val motionSensor = if (usingRawAccelFallback) accelSensor else linearAccelSensor
        motionSensor?.let {
            sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME)
        }
        // Fallback darurat kalau ternyata kedua-duanya null (sangat jarang)
        if (motionSensor == null && accelSensor != null) {
            usingRawAccelFallback = true
            sensorManager.registerListener(this, accelSensor, SensorManager.SENSOR_DELAY_GAME)
        }
        gyroSensor?.let {
            sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME)
        }
    }

    private fun switchToAccelFallback() {
        if (usingRawAccelFallback || accelSensor == null) return
        usingRawAccelFallback = true
        unregisterSensors()
        registerSensors()
    }

    override fun onSensorChanged(event: SensorEvent?) {
        event ?: return
        when (event.sensor.type) {
            Sensor.TYPE_LINEAR_ACCELERATION -> {
                val ax = event.values[0]
                val ay = event.values[1]
                rawAx = ax
                rawAy = ay
                if (abs(ax) > 0.01f || abs(ay) > 0.01f) {
                    linearAccelActive = true
                } else if (!linearAccelActive && accelSensor != null) {
                    val elapsed = SystemClock.elapsedRealtime() - sensorCheckStartMs
                    if (elapsed > 2500L) {
                        // Lebih dari 2.5 detik nilainya 0 terus -> pindah ke ACCELEROMETER
                        switchToAccelFallback()
                    }
                }
            }
            Sensor.TYPE_ACCELEROMETER -> {
                if (usingRawAccelFallback) {
                    // High-pass filter manual untuk membuang gaya gravitasi
                    val alpha = 0.8f
                    gravity[0] = alpha * gravity[0] + (1f - alpha) * event.values[0]
                    gravity[1] = alpha * gravity[1] + (1f - alpha) * event.values[1]
                    gravity[2] = alpha * gravity[2] + (1f - alpha) * event.values[2]

                    rawAx = event.values[0] - gravity[0]
                    rawAy = event.values[1] - gravity[1]
                }
            }
            Sensor.TYPE_GYROSCOPE -> {
                rawYaw = event.values[2]
            }
        }
    }

    private fun unregisterSensors() {
        sensorManager.unregisterListener(this)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    // --- GPS handling ---
    private fun hasLocationPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun updateGpsSubscription(force: Boolean) {
        val s = settings ?: return
        if (!s.gpsMasterEnabled || !hasLocationPermission()) {
            stopGpsUpdates()
            smoothedSpeedKmh = 0f
            pillView?.updateSpeed(0, stale = false)
            return
        }

        val now = SystemClock.elapsedRealtime()
        val desiredMode = when {
            smoothedSpeedKmh >= 5f -> GpsMode.ACTIVE
            now - lastMovementTimeMs < MotionConfig.GPS_IDLE_DOWNSHIFT_MS -> GpsMode.IDLE
            else -> GpsMode.STANDBY
        }

        if (!force && desiredMode == currentGpsMode) return
        currentGpsMode = desiredMode
        stopGpsUpdates()

        val (minTimeMs, minDistM) = when (desiredMode) {
            GpsMode.ACTIVE -> MotionConfig.GPS_POLL_ACTIVE_MS to MotionConfig.GPS_POLL_ACTIVE_DIST_M
            GpsMode.IDLE -> MotionConfig.GPS_POLL_IDLE_MS to MotionConfig.GPS_POLL_IDLE_DIST_M
            GpsMode.STANDBY -> MotionConfig.GPS_POLL_STANDBY_MS to MotionConfig.GPS_POLL_STANDBY_DIST_M
        }

        try {
            locationManager?.requestLocationUpdates(
                LocationManager.GPS_PROVIDER,
                minTimeMs,
                minDistM,
                this,
                Looper.getMainLooper()
            )
        } catch (_: SecurityException) {
        } catch (_: Exception) {
        }
    }

    private fun stopGpsUpdates() {
        try {
            locationManager?.removeUpdates(this)
        } catch (_: Exception) {
        }
    }

    override fun onLocationChanged(location: Location) {
        if (location.hasAccuracy() && location.accuracy > MotionConfig.GPS_MAX_ACCURACY_M) return
        val now = SystemClock.elapsedRealtime()
        val rawSpeedKmh = if (location.hasSpeed()) {
            location.speed * 3.6f
        } else {
            val prev = lastLocation
            if (prev != null) {
                val dt = ((location.time - prev.time) / 1000f).coerceAtLeast(0.5f)
                (prev.distanceTo(location) / dt) * 3.6f
            } else 0f
        }
        lastLocation = location

        smoothedSpeedKmh = if (lastValidGpsTimeMs == 0L) {
            rawSpeedKmh
        } else {
            smoothedSpeedKmh + MotionConfig.GPS_EMA_ALPHA * (rawSpeedKmh - smoothedSpeedKmh)
        }
        lastValidGpsTimeMs = now
        if (smoothedSpeedKmh >= 4f) {
            lastMovementTimeMs = now
        }

        pillView?.updateSpeed(smoothedSpeedKmh.roundToInt(), stale = false)
        updateGpsSubscription(force = false)
    }

    @Deprecated("Deprecated in Java")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
    override fun onProviderEnabled(provider: String) = Unit
    override fun onProviderDisabled(provider: String) = Unit

    // --- Frame loop ---
    private fun startFrameLoop() {
        if (isRunningFrameLoop) return
        isRunningFrameLoop = true
        lastFrameNanos = 0L
        choreographer?.postFrameCallback(this)
    }

    private fun stopFrameLoop() {
        if (!isRunningFrameLoop) return
        isRunningFrameLoop = false
        choreographer?.removeFrameCallback(this)
    }

    override fun doFrame(frameTimeNanos: Long) {
        if (!isRunningFrameLoop || isPaused || !isScreenInteractive) return

        val dtSec = if (lastFrameNanos == 0L) {
            0.016f
        } else {
            ((frameTimeNanos - lastFrameNanos) / 1_000_000_000f).coerceIn(0.001f, 0.05f)
        }
        lastFrameNanos = frameTimeNanos

        val s = settings
        if (s != null) {
            stepPhysics(dtSec, s)
            overlayView?.updateAndRender(dtSec, scrollX, scrollY, velX, velY, s)

            // Cek sinyal GPS stale / tunnel hold
            if (s.gpsMasterEnabled && lastValidGpsTimeMs > 0L) {
                val ageMs = SystemClock.elapsedRealtime() - lastValidGpsTimeMs
                if (ageMs > MotionConfig.GPS_TUNNEL_HOLD_MS) {
                    pillView?.updateSpeed(0, stale = true)
                } else if (ageMs > MotionConfig.GPS_SIGNAL_STALE_MS) {
                    pillView?.updateSpeed(smoothedSpeedKmh.roundToInt(), stale = true)
                }
            }
        }

        choreographer?.postFrameCallback(this)
    }

    private fun stepPhysics(dtSec: Float, s: MotionConfig.MotionSettings) {
        val tuning = MotionConfig.physicsForPreset(s.preset)
        val sensScale = (s.sensitivity / 100f).coerceIn(0.4f, 1.8f)

        val alpha = 1f - exp(-dtSec * tuning.accelSmoothingRate)
        filteredAx += (rawAx - filteredAx) * alpha
        filteredAy += (rawAy - filteredAy) * alpha
        filteredYaw += (rawYaw - filteredYaw) * alpha

        val ax = if (abs(filteredAx) > tuning.deadzoneX) filteredAx else 0f
        val ay = if (abs(filteredAy) > tuning.deadzoneY) filteredAy else 0f
        val yaw = if (abs(filteredYaw) > tuning.deadzoneYaw) filteredYaw else 0f

        val targetVx = (ax * tuning.gainXDp * tuning.lateralGainScale + yaw * tuning.yawGainDp) * sensScale * density
        val targetVy = (-ay * tuning.gainYDp * tuning.longitudinalGainScale) * sensScale * density

        val dampX = 1f - exp(-dtSec * tuning.dampingX)
        val dampY = 1f - exp(-dtSec * tuning.dampingY)
        velX += (targetVx - velX) * dampX
        velY += (targetVy - velY) * dampY

        val maxSpeedPx = tuning.maxSpeedDp * density
        val speedMag = hypot(velX, velY)
        if (speedMag > maxSpeedPx) {
            val scale = maxSpeedPx / speedMag
            velX *= scale
            velY *= scale
        }

        scrollX += velX * dtSec
        scrollY += velY * dtSec
    }

    // --- Notification ---
    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "TenangdiJalan Overlay",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Menampilkan indikator gerak anti-mual di layar"
                setShowBadge(false)
            }
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val pauseIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, MotionOverlayService::class.java).apply {
                action = MotionConfig.ACTION_TOGGLE_PAUSE
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = PendingIntent.getService(
            this,
            2,
            Intent(this, MotionOverlayService::class.java).apply {
                action = MotionConfig.ACTION_STOP_SERVICE
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val pauseLabel = if (isPaused) "Lanjutkan" else "Jeda"
        val statusText = if (isPaused) "Overlay dijeda" else "Overlay aktif · Mode ${settings?.preset ?: "car_moto"}"

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setContentTitle("TenangdiJalan")
            .setContentText(statusText)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .addAction(0, pauseLabel, pauseIntent)
            .addAction(0, "Berhenti", stopIntent)
            .build()
    }

    private fun updateNotification() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIFICATION_ID, buildNotification())
    }
    private fun startForegroundCompat() {
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            var fgsTypes = ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            val hasLocation = ContextCompat.checkSelfPermission(
                this, Manifest.permission.ACCESS_FINE_LOCATION
            ) == PackageManager.PERMISSION_GRANTED ||
                ContextCompat.checkSelfPermission(
                    this, Manifest.permission.ACCESS_COARSE_LOCATION
                ) == PackageManager.PERMISSION_GRANTED
            if (settings?.gpsMasterEnabled == true && hasLocation) {
                fgsTypes = fgsTypes or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
            }
            startForeground(NOTIFICATION_ID, notification, fgsTypes)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }
    // --- Canvas View for Dots + Running Extrude ---
    private class MotionCanvasView(context: Context) : View(context) {
        private var widthPx = 1080
        private var heightPx = 2400
        private var pxPerDp = 2.75f
        private var landscape = false

        private var activeSettings: MotionConfig.MotionSettings? = null
        private var cachedDensityMode: String = ""
        private var tilePoints: List<RaindropLayout.DropPoint> = emptyList()
        private val extrudeState = SmoothExtrudeState()

        private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val trailPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val shapePath = Path()
        private val shapeRect = RectF()

        private var prevScrollX = 0f
        private var prevScrollY = 0f
        private var timeSec = 0f

        fun onScreenSizeChanged(w: Int, h: Int, density: Float, isLand: Boolean) {
            widthPx = w
            heightPx = h
            pxPerDp = density
            landscape = isLand
        }

        fun applySettings(s: MotionConfig.MotionSettings) {
            activeSettings = s
            if (cachedDensityMode != s.density) {
                cachedDensityMode = s.density
                tilePoints = RaindropLayout.generateTile(s.density)
            }
            if (!s.extrudeEnabled) {
                extrudeState.reset()
            }
            invalidate()
        }

        fun updateAndRender(
            dtSec: Float,
            scrollX: Float,
            scrollY: Float,
            velX: Float,
            velY: Float,
            s: MotionConfig.MotionSettings
        ) {
            activeSettings = s
            if (cachedDensityMode != s.density) {
                cachedDensityMode = s.density
                tilePoints = RaindropLayout.generateTile(s.density)
            }

            val dx = scrollX - prevScrollX
            val dy = scrollY - prevScrollY
            prevScrollX = scrollX
            prevScrollY = scrollY
            timeSec += dtSec

            SmoothExtrudeRenderer.update(
                state = extrudeState,
                dxPx = dx,
                dyPx = dy,
                vxPx = velX,
                vyPx = velY,
                dtSec = dtSec,
                density = pxPerDp,
                enabled = s.extrudeEnabled,
                mode = s.extrudeMode,
                style = s.extrudeStyle,
                intensityPercent = s.extrudeIntensity,
                lengthPercent = s.extrudeLength,
                thicknessPercent = s.extrudeThickness
            )

            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val s = activeSettings ?: return
            if (tilePoints.isEmpty()) return

            val tileWPx = RaindropLayout.TILE_W_DP * pxPerDp
            val tileHPx = RaindropLayout.TILE_H_DP * pxPerDp
            val sizeScale = s.size / 100f
            val effScale = RaindropLayout.effectiveScale(sizeScale)
            val baseRadius = RaindropLayout.BASE_DOT_DP * pxPerDp * effScale

            val (sideBand, horizBand) = RaindropLayout.computeBandsPx(
                usableW = widthPx.toFloat(),
                usableH = heightPx.toFloat(),
                isLandscape = landscape,
                spreadPercent = s.spreadPercent,
                sizeScale = sizeScale,
                pxPerDp = pxPerDp
            )

            val r = Color.red(s.dotColor)
            val g = Color.green(s.dotColor)
            val b = Color.blue(s.dotColor)
            val baseAlpha = (s.opacity / 100f) * 255f

            val wrapX = ((prevScrollX % tileWPx) + tileWPx) % tileWPx
            val wrapY = ((prevScrollY % tileHPx) + tileHPx) % tileHPx

            val cols = (widthPx / tileWPx).toInt() + 2
            val rows = (heightPx / tileHPx).toInt() + 2

            for (row in -1..rows) {
                for (col in -1..cols) {
                    val ox = col * tileWPx + wrapX
                    val oy = row * tileHPx + wrapY

                    for (pt in tilePoints) {
                        val px = ox + pt.u * tileWPx
                        val py = oy + pt.v * tileHPx
                        if (px < -baseRadius * 2 || px > widthPx + baseRadius * 2) continue
                        if (py < -baseRadius * 2 || py > heightPx + baseRadius * 2) continue

                        val inSide = px <= sideBand || px >= widthPx - sideBand
                        val inHoriz = s.areaMode == MotionConfig.AREA_FULL &&
                            (py <= horizBand || py >= heightPx - horizBand)
                        if (!inSide && !inHoriz) continue

                        val life = if (s.pattern == MotionConfig.PATTERN_RAINDROP) {
                            val phase = (timeSec * 0.9f + (pt.seed % 97) * 0.17f)
                            (0.45f + 0.55f * sin(phase)).coerceIn(0.12f, 1f)
                        } else {
                            1f
                        }

                        val radius = baseRadius * pt.sizeFactor * (0.75f + 0.25f * life)
                        val alphaInt = (baseAlpha * pt.alphaFactor * life).roundToInt().coerceIn(0, 255)
                        if (alphaInt < 3) continue

                        // Gambar extrude trail dulu (di belakang dot)
                        SmoothExtrudeRenderer.draw(
                            canvas = canvas,
                            paint = trailPaint,
                            state = extrudeState,
                            shapeMode = s.shape,
                            shapePath = shapePath,
                            shapeRect = shapeRect,
                            dotX = px,
                            dotY = py,
                            dotRadiusPx = radius,
                            dotColorRgb = s.dotColor,
                            dotAlphaInt = alphaInt,
                            dotLifeAlpha = life,
                            dotRotDeg = 0f,
                            density = pxPerDp,
                            enabled = s.extrudeEnabled,
                            style = s.extrudeStyle,
                            intensityPercent = s.extrudeIntensity,
                            thicknessPercent = s.extrudeThickness
                        )

                        dotPaint.color = Color.argb(alphaInt, r, g, b)
                        if (s.shape == MotionConfig.SHAPE_CIRCLE) {
                            canvas.drawCircle(px, py, radius, dotPaint)
                        } else {
                            canvas.save()
                            canvas.translate(px, py)
                            ShapeRenderer.buildShapePath(s.shape, radius, shapePath, shapeRect)
                            canvas.drawPath(shapePath, dotPaint)
                            canvas.restore()
                        }
                    }
                }
            }
        }
    }

    // --- Stealth Edge Speed Pill ---
    private class EdgeSpeedPillView(context: Context, private val density: Float) : View(context) {
        private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xCC0F172A.toInt()
            style = Paint.Style.FILL
        }
        private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x55FFFFFF
            style = Paint.Style.STROKE
            strokeWidth = 1f * density
        }
        private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 12f * density
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        private val unitPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xB3FFFFFF.toInt()
            textSize = 8f * density
            textAlign = Paint.Align.CENTER
        }

        private var speedText = "0"
        private var isStale = false
        private val rect = RectF()
        private var accentColor = Color.WHITE

        fun updateStyle(color: Int, isLeft: Boolean) {
            accentColor = color
            borderPaint.color = Color.argb(110, Color.red(color), Color.green(color), Color.blue(color))
            invalidate()
        }

        fun updateSpeed(kmh: Int, stale: Boolean) {
            speedText = kmh.toString()
            isStale = stale
            textPaint.color = if (stale) 0x99FFFFFF.toInt() else accentColor
            invalidate()
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val w = (44 * density).roundToInt()
            val h = (42 * density).roundToInt()
            setMeasuredDimension(w, h)
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val pad = 1.5f * density
            rect.set(pad, pad, width - pad, height - pad)
            val r = 14f * density
            canvas.drawRoundRect(rect, r, r, bgPaint)
            canvas.drawRoundRect(rect, r, r, borderPaint)

            val cx = width / 2f
            canvas.drawText(speedText, cx, height * 0.50f, textPaint)
            canvas.drawText(if (isStale) "GPS..." else "km/j", cx, height * 0.78f, unitPaint)
        }
    }
}
