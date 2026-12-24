package com.tenangjalan

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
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
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import androidx.core.app.NotificationCompat
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

class MotionOverlayService : Service(), SensorEventListener, LocationListener {

    companion object {
        private const val CHANNEL_ID = "tenangjalan_overlay_channel"
        private const val NOTIFICATION_ID = 1042
        private const val FRAME_INTERVAL_MS = 16L
    }

    private lateinit var windowManager: WindowManager
    private lateinit var sensorManager: SensorManager
    private var locationManager: LocationManager? = null

    private var overlayView: OverlayCanvasView? = null
    private var edgePillView: TextView? = null
    private var overlayParams: WindowManager.LayoutParams? = null
    private var pillParams: WindowManager.LayoutParams? = null

    private val mainHandler = Handler(Looper.getMainLooper())
    private var settings: MotionConfig.MotionSettings = MotionConfig.MotionSettings(
        dotColor = Color.WHITE,
        dotHue = 0f,
        dotSat = 0f,
        dotVal = 1f,
        opacity = MotionConfig.DEFAULT_OPACITY,
        size = MotionConfig.DEFAULT_DOT_SIZE,
        sensitivity = MotionConfig.DEFAULT_SENSITIVITY,
        preset = MotionConfig.PRESET_CAR_MOTO,
        pattern = MotionConfig.PATTERN_RAINDROP,
        areaMode = MotionConfig.AREA_FULL,
        density = MotionConfig.DENSITY_NORMAL,
        spreadPercent = MotionConfig.DEFAULT_SPREAD,
        shape = MotionConfig.SHAPE_CIRCLE,
        extrudeEnabled = false,
        extrudeMode = MotionConfig.EXTRUDE_MODE_IMPULSE,
        extrudeStyle = MotionConfig.EXTRUDE_STYLE_SOLID,
        extrudeLength = MotionConfig.DEFAULT_EXTRUDE_LENGTH,
        extrudeThickness = MotionConfig.DEFAULT_EXTRUDE_THICKNESS,
        extrudeIntensity = MotionConfig.DEFAULT_EXTRUDE_INTENSITY,
        smartPauseEnabled = true,
        autoStartEnabled = false
    )

    private var isPaused = false
    private var lastSensorTimestampNs = 0L
    private var lastMotionMs = SystemClock.elapsedRealtime()
    private var lastGpsFixMs = 0L
    private var currentSpeedKmh = 0f
    private var smoothedSpeedKmh = 0f
    private var gpsListening = false

    private val actionReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                MotionConfig.ACTION_UPDATE_STYLE -> reloadSettingsAndSync()
                MotionConfig.ACTION_TOGGLE_PAUSE -> {
                    isPaused = !isPaused
                    getSharedPreferences(MotionConfig.PREFS_NAME, Context.MODE_PRIVATE)
                        .edit().putBoolean(MotionConfig.KEY_PAUSED, isPaused).apply()
                    updateNotification()
                }
                MotionConfig.ACTION_STOP_SERVICE -> stopOverlayService()
            }
        }
    }

    private val frameLoop = object : Runnable {
        override fun run() {
            val nowMs = SystemClock.elapsedRealtime()
            val prefs = getSharedPreferences(MotionConfig.PREFS_NAME, Context.MODE_PRIVATE)
            isPaused = prefs.getBoolean(MotionConfig.KEY_PAUSED, false)

            val gpsActive = settings.gpsMasterEnabled &&
                (nowMs - lastGpsFixMs) <= MotionConfig.GPS_SIGNAL_STALE_MS

            if (settings.smartPauseEnabled && !gpsActive && (nowMs - lastMotionMs) > MotionConfig.GPS_IDLE_DOWNSHIFT_MS) {
                overlayView?.decayToRest(0.016f)
            } else {
                overlayView?.stepFrame(nowMs, isPaused)
            }

            updateEdgePill(nowMs)
            mainHandler.postDelayed(this, FRAME_INTERVAL_MS)
        }
    }

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        sensorManager = getSystemService(SENSOR_SERVICE) as SensorManager
        locationManager = getSystemService(LOCATION_SERVICE) as? LocationManager

        createNotificationChannel()
        startForeground(NOTIFICATION_ID, buildNotification())

        settings = MotionConfig.loadSettings(this)
        isPaused = getSharedPreferences(MotionConfig.PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(MotionConfig.KEY_PAUSED, false)

        registerSensors()
        attachOverlayViews()
        syncLocationUpdates()

        val filter = IntentFilter().apply {
            addAction(MotionConfig.ACTION_UPDATE_STYLE)
            addAction(MotionConfig.ACTION_TOGGLE_PAUSE)
            addAction(MotionConfig.ACTION_STOP_SERVICE)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(actionReceiver, filter, RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(actionReceiver, filter)
        }

        mainHandler.post(frameLoop)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            MotionConfig.ACTION_STOP_SERVICE -> {
                stopOverlayService()
                return START_NOT_STICKY
            }
            MotionConfig.ACTION_TOGGLE_PAUSE -> {
                isPaused = !isPaused
                getSharedPreferences(MotionConfig.PREFS_NAME, Context.MODE_PRIVATE)
                    .edit().putBoolean(MotionConfig.KEY_PAUSED, isPaused).apply()
                updateNotification()
            }
            MotionConfig.ACTION_UPDATE_STYLE -> reloadSettingsAndSync()
            else -> reloadSettingsAndSync()
        }
        return START_STICKY
    }

    private fun reloadSettingsAndSync() {
        settings = MotionConfig.loadSettings(this)
        overlayView?.updateSettings(settings)
        syncLocationUpdates()
        updateEdgePill(SystemClock.elapsedRealtime())
        updateNotification()
    }

    private fun stopOverlayService() {
        mainHandler.removeCallbacks(frameLoop)
        stopLocationUpdates()
        try {
            sensorManager.unregisterListener(this)
        } catch (_: Exception) {
        }
        try {
            unregisterReceiver(actionReceiver)
        } catch (_: Exception) {
        }
        detachOverlayViews()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(frameLoop)
        stopLocationUpdates()
        try {
            sensorManager.unregisterListener(this)
        } catch (_: Exception) {
        }
        try {
            unregisterReceiver(actionReceiver)
        } catch (_: Exception) {
        }
        detachOverlayViews()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun registerSensors() {
        val accel = sensorManager.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION)
            ?: sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        accel?.let { sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }

        val gyro = sensorManager.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
        gyro?.let { sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
    }

    private fun syncLocationUpdates() {
        val lm = locationManager ?: return
        if (!settings.gpsMasterEnabled) {
            stopLocationUpdates()
            currentSpeedKmh = 0f
            smoothedSpeedKmh = 0f
            return
        }
        val fineGranted = checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
        val coarseGranted = checkSelfPermission(android.Manifest.permission.ACCESS_COARSE_LOCATION) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
        if (!fineGranted && !coarseGranted) return

        if (!gpsListening) {
            try {
                val provider = when {
                    fineGranted && lm.isProviderEnabled(LocationManager.GPS_PROVIDER) -> LocationManager.GPS_PROVIDER
                    lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER) -> LocationManager.NETWORK_PROVIDER
                    else -> null
                }
                if (provider != null) {
                    lm.requestLocationUpdates(
                        provider,
                        MotionConfig.GPS_POLL_ACTIVE_MS,
                        MotionConfig.GPS_POLL_ACTIVE_DIST_M,
                        this,
                        Looper.getMainLooper()
                    )
                    gpsListening = true
                }
            } catch (_: SecurityException) {
                gpsListening = false
            }
        }
    }

    private fun stopLocationUpdates() {
        if (!gpsListening) return
        try {
            locationManager?.removeUpdates(this)
        } catch (_: Exception) {
        }
        gpsListening = false
    }

    override fun onLocationChanged(location: Location) {
        if (location.hasAccuracy() && location.accuracy > MotionConfig.GPS_MAX_ACCURACY_M * 2.5f) return
        lastGpsFixMs = SystemClock.elapsedRealtime()
        val rawKmh = if (location.hasSpeed()) (location.speed * 3.6f).coerceAtLeast(0f) else 0f
        smoothedSpeedKmh += (rawKmh - smoothedSpeedKmh) * MotionConfig.GPS_EMA_ALPHA
        currentSpeedKmh = if (smoothedSpeedKmh < 1.5f) 0f else smoothedSpeedKmh
        lastMotionMs = lastGpsFixMs
    }

    override fun onSensorChanged(event: SensorEvent) {
        val dtSec = if (lastSensorTimestampNs == 0L) {
            0.016f
        } else {
            ((event.timestamp - lastSensorTimestampNs) / 1_000_000_000f).coerceIn(0.001f, 0.05f)
        }
        lastSensorTimestampNs = event.timestamp

        when (event.sensor.type) {
            Sensor.TYPE_LINEAR_ACCELERATION, Sensor.TYPE_ACCELEROMETER -> {
                val ax = event.values.getOrElse(0) { 0f }
                val ay = event.values.getOrElse(1) { 0f }
                if (hypot(ax, ay) > 0.35f) {
                    lastMotionMs = SystemClock.elapsedRealtime()
                }
                overlayView?.onAccel(ax, ay, dtSec)
            }
            Sensor.TYPE_GYROSCOPE -> {
                val gz = event.values.getOrElse(2) { 0f }
                if (abs(gz) > 0.12f) {
                    lastMotionMs = SystemClock.elapsedRealtime()
                }
                overlayView?.onGyroYaw(gz, dtSec)
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    private fun overlayType(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

    private fun attachOverlayViews() {
        if (!Settings.canDrawOverlays(this)) return

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        overlayParams = params

        val view = OverlayCanvasView(this).apply {
            updateSettings(settings)
        }
        overlayView = view
        try {
            windowManager.addView(view, params)
        } catch (_: Exception) {
        }

        val density = resources.displayMetrics.density
        val pill = TextView(this).apply {
            textSize = 11f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            setTextColor(Color.WHITE)
            setPadding((10 * density).roundToInt(), (5 * density).roundToInt(), (10 * density).roundToInt(), (5 * density).roundToInt())
            background = GradientDrawable().apply {
                setColor(0xB80A0F1C.toInt())
                cornerRadius = 999f
                setStroke((1 * density).roundToInt(), 0x33FFFFFF)
            }
            visibility = View.GONE
        }
        edgePillView = pill

        val pParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
        }
        pillParams = pParams
        try {
            windowManager.addView(pill, pParams)
        } catch (_: Exception) {
        }
    }

    private fun detachOverlayViews() {
        overlayView?.let {
            try {
                windowManager.removeView(it)
            } catch (_: Exception) {
            }
        }
        edgePillView?.let {
            try {
                windowManager.removeView(it)
            } catch (_: Exception) {
            }
        }
        overlayView = null
        edgePillView = null
    }

    private fun updateEdgePill(nowMs: Long) {
        val pill = edgePillView ?: return
        val pParams = pillParams ?: return
        val gpsSignalFresh = settings.gpsMasterEnabled &&
            (nowMs - lastGpsFixMs) <= MotionConfig.GPS_SIGNAL_STALE_MS

        if (!settings.edgePillEnabled || !gpsSignalFresh || isPaused) {
            if (pill.visibility != View.GONE) pill.visibility = View.GONE
            return
        }

        val kmh = currentSpeedKmh.roundToInt()
        pill.text = "$kmh km/h"
        if (pill.visibility != View.VISIBLE) pill.visibility = View.VISIBLE

        val desiredGravity = if (settings.edgePillSide == MotionConfig.EDGE_PILL_LEFT) {
            Gravity.START or Gravity.CENTER_VERTICAL
        } else {
            Gravity.END or Gravity.CENTER_VERTICAL
        }
        val screenH = resources.displayMetrics.heightPixels
        val yPct = settings.edgePillYPercent.coerceIn(MotionConfig.MIN_EDGE_PILL_Y, MotionConfig.MAX_EDGE_PILL_Y)
        val yOffset = (((yPct - 50) / 50f) * (screenH * 0.4f)).roundToInt()

        if (pParams.gravity != desiredGravity || pParams.y != yOffset) {
            pParams.gravity = desiredGravity
            pParams.y = yOffset
            try {
                windowManager.updateViewLayout(pill, pParams)
            } catch (_: Exception) {
            }
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            val channel = NotificationChannel(
                CHANNEL_ID,
                "TenangdiJalan Overlay",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Status motion cue overlay saat berkendara"
            }
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val openIntent = Intent(this, MainActivity::class.java)
        val openPending = PendingIntent.getActivity(
            this, 0, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val toggleIntent = Intent(this, MotionOverlayService::class.java).apply {
            action = MotionConfig.ACTION_TOGGLE_PAUSE
        }
        val togglePending = PendingIntent.getService(
            this, 1, toggleIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val text = if (isPaused) "Dijeda · Ketuk untuk buka kontrol" else "Aktif · Menjaga kenyamanan mata"
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("TenangdiJalan")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setContentIntent(openPending)
            .addAction(0, if (isPaused) "Lanjutkan" else "Jeda", togglePending)
            .setOngoing(true)
            .build()
    }

    private fun updateNotification() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.notify(NOTIFICATION_ID, buildNotification())
    }

    // =========================================================================
    // StandardMotionEngine (pola "standar": 12/8 jangkar, satelit <0.5x,
    // critically damped spring + parallax tipis, Running Extrude jujur)
    // =========================================================================
    private class StandardMotionEngine {
        private data class AnchorSpec(
            val u: Float,
            val v: Float,
            val sideGroup: Int, // -1 kiri, 0 atas/bawah, 1 kanan
            val satelliteAngleRad: Float,
            val satelliteDistFactor: Float,
            val phase: Float
        )

        private val fullAnchors = listOf(
            // Kiri (4)
            AnchorSpec(0.06f, 0.18f, -1, -0.55f, 2.3f, 0.1f),
            AnchorSpec(0.05f, 0.39f, -1, 0.35f, 2.5f, 1.3f),
            AnchorSpec(0.06f, 0.61f, -1, -0.25f, 2.2f, 2.4f),
            AnchorSpec(0.05f, 0.82f, -1, 0.60f, 2.4f, 3.6f),
            // Kanan (4)
            AnchorSpec(0.94f, 0.18f, 1, 2.60f, 2.3f, 0.7f),
            AnchorSpec(0.95f, 0.39f, 1, -2.75f, 2.5f, 1.9f),
            AnchorSpec(0.94f, 0.61f, 1, 2.85f, 2.2f, 3.0f),
            AnchorSpec(0.95f, 0.82f, 1, -2.50f, 2.4f, 4.2f),
            // Atas & Bawah (4)
            AnchorSpec(0.32f, 0.08f, 0, -1.40f, 2.2f, 1.1f),
            AnchorSpec(0.68f, 0.08f, 0, -1.75f, 2.2f, 2.7f),
            AnchorSpec(0.32f, 0.92f, 0, 1.35f, 2.2f, 3.8f),
            AnchorSpec(0.68f, 0.92f, 0, 1.80f, 2.2f, 5.1f)
        )

        private val sideAnchors = fullAnchors.filter { it.sideGroup != 0 }

        private var springX = 0f
        private var springY = 0f
        private var velX = 0f
        private var velY = 0f
        private var prevDx = 0f
        private var prevDy = 0f
        private var clockSec = 0f

        private val extrudeStates = Array(12) { SmoothExtrudeState() }

        fun reset() {
            springX = 0f
            springY = 0f
            velX = 0f
            velY = 0f
            prevDx = 0f
            prevDy = 0f
            extrudeStates.forEach { it.reset() }
        }

        fun step(
            ax: Float,
            ay: Float,
            yaw: Float,
            dtSec: Float,
            settings: MotionConfig.MotionSettings,
            pxPerDp: Float
        ): Pair<Float, Float> {
            val dt = dtSec.coerceIn(0.001f, 0.05f)
            clockSec += dt

            val profile = MotionConfig.physicsForPreset(settings.preset)
            val sensScale = (settings.sensitivity / 100f).coerceIn(0.4f, 2.2f)

            val deadX = if (abs(ax) < profile.deadzoneX) 0f else ax
            val deadY = if (abs(ay) < profile.deadzoneY) 0f else ay
            val deadYaw = if (abs(yaw) < profile.deadzoneYaw) 0f else yaw

            val targetX = (-deadX * profile.gainXDp * profile.lateralGainScale - deadYaw * profile.yawGainDp * 0.25f) *
                sensScale * pxPerDp
            val targetY = (deadY * profile.gainYDp * profile.longitudinalGainScale) *
                sensScale * pxPerDp

            // Critically damped spring (zeta ~ 1.0, anti-overshoot)
            val omega = 8.5f
            val k = omega * omega
            val c = 2f * omega
            val accX = (targetX - springX) * k - velX * c
            val accY = (targetY - springY) * k - velY * c
            velX += accX * dt
            velY += accY * dt
            springX += velX * dt
            springY += velY * dt

            val maxDisp = 56f * pxPerDp * sensScale
            springX = springX.coerceIn(-maxDisp, maxDisp)
            springY = springY.coerceIn(-maxDisp, maxDisp)

            val dx = springX - prevDx
            val dy = springY - prevDy
            prevDx = springX
            prevDy = springY

            val anchors = if (settings.areaMode == MotionConfig.AREA_SIDES) sideAnchors else fullAnchors
            anchors.forEachIndexed { idx, _ ->
                SmoothExtrudeRenderer.update(
                    state = extrudeStates[idx],
                    dxPx = dx,
                    dyPx = dy,
                    vxPx = velX,
                    vyPx = velY,
                    dtSec = dt,
                    density = pxPerDp,
                    enabled = settings.extrudeEnabled,
                    mode = settings.extrudeMode,
                    style = settings.extrudeStyle,
                    intensityPercent = settings.extrudeIntensity,
                    lengthPercent = settings.extrudeLength,
                    thicknessPercent = settings.extrudeThickness
                )
            }
            return dx to dy
        }

        fun draw(
            canvas: Canvas,
            w: Float,
            h: Float,
            settings: MotionConfig.MotionSettings,
            pxPerDp: Float,
            paint: Paint,
            shapePath: Path,
            shapeRect: RectF
        ) {
            val anchors = if (settings.areaMode == MotionConfig.AREA_SIDES) sideAnchors else fullAnchors
            val spreadT = MotionConfig.spreadFraction(settings.spreadPercent)
            val sizeScale = MotionConfig.effectiveScale(settings.size / 100f)
            val baseRadius = maxOf(1.8f * pxPerDp, 3.3f * pxPerDp * sizeScale)
            val satRadius = maxOf(1.1f * pxPerDp, baseRadius * 0.42f) // tegas < 0.5x

            val r = Color.red(settings.dotColor)
            val g = Color.green(settings.dotColor)
            val b = Color.blue(settings.dotColor)
            val alphaBase = ((settings.opacity / 100f) * 255f).roundToInt().coerceIn(8, 255)

            val spreadPushPx = spreadT * 42f * pxPerDp
            val parallaxFactor = 0.72f

            anchors.forEachIndexed { idx, spec ->
                val depth = if (idx % 2 == 0) 1.0f else parallaxFactor
                var ax = spec.u * w + springX * depth
                var ay = spec.v * h + springY * depth

                // Sebaran Pinggir: geser jangkar samping ke arah dalam secara halus
                if (spec.sideGroup == -1) ax += spreadPushPx
                if (spec.sideGroup == 1) ax -= spreadPushPx

                val breath = 0.90f + 0.10f * sin(clockSec * 1.4f + spec.phase)
                val lifeAlpha = (alphaBase * breath).roundToInt().coerceIn(0, 255)

                // Running Extrude jujur di anchor utama
                if (settings.extrudeEnabled) {
                    SmoothExtrudeRenderer.draw(
                        canvas = canvas,
                        paint = paint,
                        state = extrudeStates[idx],
                        shapeMode = settings.shape,
                        shapePath = shapePath,
                        shapeRect = shapeRect,
                        dotX = ax,
                        dotY = ay,
                        dotRadiusPx = baseRadius,
                        dotColorRgb = settings.dotColor,
                        dotAlphaInt = lifeAlpha,
                        dotLifeAlpha = breath,
                        dotRotDeg = 0f,
                        density = pxPerDp,
                        enabled = true,
                        style = settings.extrudeStyle,
                        intensityPercent = settings.extrudeIntensity,
                        thicknessPercent = settings.extrudeThickness,
                        compactLayers = true
                    )
                }

                // Jangkar utama
                paint.shader = null
                paint.style = Paint.Style.FILL
                paint.color = Color.argb(lifeAlpha, r, g, b)
                drawShape(canvas, paint, settings.shape, ax, ay, baseRadius, shapePath, shapeRect)

                // Satelit mikro (< 0.5x)
                val satDist = baseRadius * spec.satelliteDistFactor
                val sx = ax + cos(spec.satelliteAngleRad) * satDist
                val sy = ay + sin(spec.satelliteAngleRad) * satDist
                val satAlpha = (lifeAlpha * 0.65f).roundToInt().coerceIn(0, 255)
                paint.color = Color.argb(satAlpha, r, g, b)
                drawShape(canvas, paint, settings.shape, sx, sy, satRadius, shapePath, shapeRect)
            }
        }

        private fun drawShape(
            canvas: Canvas,
            paint: Paint,
            shape: String,
            x: Float,
            y: Float,
            radius: Float,
            shapePath: Path,
            shapeRect: RectF
        ) {
            if (shape == MotionConfig.SHAPE_CIRCLE) {
                canvas.drawCircle(x, y, radius, paint)
            } else {
                canvas.save()
                canvas.translate(x, y)
                ShapeRenderer.buildShapePath(shape, radius, shapePath, shapeRect)
                canvas.drawPath(shapePath, paint)
                canvas.restore()
            }
        }
    }

    // =========================================================================
    // OverlayCanvasView
    // =========================================================================
    private class OverlayCanvasView(context: Context) : View(context) {
        private var currentSettings: MotionConfig.MotionSettings = MotionConfig.loadSettings(context)
        private val pxPerDp = resources.displayMetrics.density

        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val shapePath = Path()
        private val shapeRect = RectF()

        private var raindropPoints: List<RaindropLayout.DropPoint> = RaindropLayout.generateTile(currentSettings.density)
        private var cachedDensity = currentSettings.density

        private var accelX = 0f
        private var accelY = 0f
        private var gyroYaw = 0f

        private var offsetX = 0f
        private var offsetY = 0f
        private var velX = 0f
        private var velY = 0f
        private var timeSec = 0f

        private val standardEngine = StandardMotionEngine()
        private val raindropExtrude = SmoothExtrudeState()

        fun updateSettings(s: MotionConfig.MotionSettings) {
            currentSettings = s
            if (cachedDensity != s.density) {
                cachedDensity = s.density
                raindropPoints = RaindropLayout.generateTile(s.density)
            }
            if (s.pattern != MotionConfig.PATTERN_STANDARD) {
                standardEngine.reset()
            }
            invalidate()
        }

        fun onAccel(ax: Float, ay: Float, dtSec: Float) {
            val alpha = 1f - exp(-dtSec * 22f)
            accelX += (ax - accelX) * alpha
            accelY += (ay - accelY) * alpha
        }

        fun onGyroYaw(yaw: Float, dtSec: Float) {
            val alpha = 1f - exp(-dtSec * 20f)
            gyroYaw += (yaw - gyroYaw) * alpha
        }

        fun decayToRest(dtSec: Float) {
            val damp = exp(-dtSec * 6f)
            accelX *= damp
            accelY *= damp
            gyroYaw *= damp
            offsetX *= damp
            offsetY *= damp
            velX *= damp
            velY *= damp
            invalidate()
        }

        fun stepFrame(nowMs: Long, paused: Boolean) {
            val dt = 0.016f
            if (paused) {
                decayToRest(dt * 0.5f)
                return
            }
            timeSec += dt

            if (currentSettings.pattern == MotionConfig.PATTERN_STANDARD) {
                standardEngine.step(accelX, accelY, gyroYaw, dt, currentSettings, pxPerDp)
                invalidate()
                return
            }

            val profile = MotionConfig.physicsForPreset(currentSettings.preset)
            val sens = (currentSettings.sensitivity / 100f).coerceIn(0.4f, 2.2f)
            val targetVx = (-accelX * profile.gainXDp * 0.35f - gyroYaw * profile.yawGainDp * 0.12f) * sens * pxPerDp
            val targetVy = (accelY * profile.gainYDp * 0.35f) * sens * pxPerDp

            val blend = 1f - exp(-dt * profile.accelSmoothingRate)
            velX += (targetVx - velX) * blend
            velY += (targetVy - velY) * blend

            val prevX = offsetX
            val prevY = offsetY
            offsetX += velX * dt
            offsetY += velY * dt

            val dampX = exp(-dt * profile.dampingX)
            val dampY = exp(-dt * profile.dampingY)
            offsetX *= dampX
            offsetY *= dampY

            SmoothExtrudeRenderer.update(
                state = raindropExtrude,
                dxPx = offsetX - prevX,
                dyPx = offsetY - prevY,
                vxPx = velX,
                vyPx = velY,
                dtSec = dt,
                density = pxPerDp,
                enabled = currentSettings.extrudeEnabled,
                mode = currentSettings.extrudeMode,
                style = currentSettings.extrudeStyle,
                intensityPercent = currentSettings.extrudeIntensity,
                lengthPercent = currentSettings.extrudeLength,
                thicknessPercent = currentSettings.extrudeThickness
            )
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return

            if (currentSettings.pattern == MotionConfig.PATTERN_STANDARD) {
                standardEngine.draw(canvas, w, h, currentSettings, pxPerDp, paint, shapePath, shapeRect)
                return
            }

            val isLandscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
            val (sideBand, horizBand) = RaindropLayout.computeBandsPx(
                usableW = w,
                usableH = h,
                isLandscape = isLandscape,
                spreadPercent = currentSettings.spreadPercent,
                sizeScale = currentSettings.size / 100f,
                pxPerDp = pxPerDp
            )

            val r = Color.red(currentSettings.dotColor)
            val g = Color.green(currentSettings.dotColor)
            val b = Color.blue(currentSettings.dotColor)
            val alphaBase = (currentSettings.opacity / 100f) * 255f
            val baseRadius = RaindropLayout.BASE_DOT_DP * pxPerDp *
                RaindropLayout.effectiveScale(currentSettings.size / 100f)

            val profile = MotionConfig.physicsForPreset(currentSettings.preset)
            val tScale = profile.rintikTimeScale

            for (pt in raindropPoints) {
                val rawX = pt.u * w + offsetX
                val rawY = pt.v * h + offsetY
                val px = ((rawX % w) + w) % w
                val py = ((rawY % h) + h) % h

                val inSide = px <= sideBand || px >= w - sideBand
                val inHoriz = currentSettings.areaMode == MotionConfig.AREA_FULL &&
                    (py <= horizBand || py >= h - horizBand)
                if (!inSide && !inHoriz) continue

                val life = if (currentSettings.pattern == MotionConfig.PATTERN_RAINDROP) {
                    val phase = (timeSec * tScale * 0.9f + (pt.seed % 97) * 0.14f)
                    (0.35f + 0.65f * (0.5f + 0.5f * sin(phase))).coerceIn(0.12f, 1f)
                } else {
                    1f
                }

                val alphaInt = (alphaBase * pt.alphaFactor * life).roundToInt().coerceIn(0, 255)
                if (alphaInt <= 2) continue

                val radius = maxOf(1.2f * pxPerDp, baseRadius * pt.sizeFactor)
                paint.shader = null
                paint.style = Paint.Style.FILL
                paint.color = Color.argb(alphaInt, r, g, b)

                if (currentSettings.shape == MotionConfig.SHAPE_CIRCLE) {
                    canvas.drawCircle(px, py, radius, paint)
                } else {
                    canvas.save()
                    canvas.translate(px, py)
                    ShapeRenderer.buildShapePath(currentSettings.shape, radius, shapePath, shapeRect)
                    canvas.drawPath(shapePath, paint)
                    canvas.restore()
                }
            }
        }
    }
}
