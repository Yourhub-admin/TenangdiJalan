package com.tenangjalan

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

class MotionOverlayService : Service(), SensorEventListener {

    private lateinit var windowManager: WindowManager
    private lateinit var overlayView: SnowDotsView
    private lateinit var sensorManager: SensorManager
    private var accelSensor: Sensor? = null
    private var usingFallbackAccel = false

    private var gravX = 0f
    private var gravY = 0f
    private var smoothX = 0f
    private var smoothY = 0f
    private var motionEnergy = 0f

    private var lastTimestampMs = 0L
    private var idleSeconds = 0f
    private var idleFade = 1f
    private var wasVisible = true

    private val deadzone = 0.45f

    private var receiverRegistered = false
    private val styleReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (::overlayView.isInitialized) {
                overlayView.reloadPreferences()
                wakeForPreview()
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        startAsForeground()

        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        overlayView = SnowDotsView(this)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )

        windowManager.addView(overlayView, params)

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

        accelSensor?.let {
            sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME)
        }

        MainActivity.isRunning = true
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        return START_NOT_STICKY
    }

    private fun wakeForPreview() {
        idleSeconds = 0f
        idleFade = 1f
        wasVisible = true
        overlayView.updateMotion(0.016f, smoothX, smoothY, motionEnergy.coerceAtLeast(0.35f), idleFade)
    }

    private fun startAsForeground() {
        val channelId = "tenangjalan_channel"
        val channel = NotificationChannel(
            channelId,
            "TenangJalan Overlay",
            NotificationManager.IMPORTANCE_LOW
        )
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(channel)

        val notification = Notification.Builder(this, channelId)
            .setContentTitle("TenangJalan aktif")
            .setContentText("Snow motion cues berjalan di layar")
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(1, notification)
        }
    }

    override fun onSensorChanged(event: SensorEvent) {
        val now = SystemClock.uptimeMillis()
        val dt = if (lastTimestampMs == 0L) {
            0.016f
        } else {
            ((now - lastTimestampMs) / 1000f).coerceIn(0.001f, 0.05f)
        }
        lastTimestampMs = now

        val ax: Float
        val ay: Float

        if (usingFallbackAccel) {
            gravX = 0.8f * gravX + 0.2f * event.values[0]
            gravY = 0.8f * gravY + 0.2f * event.values[1]
            ax = event.values[0] - gravX
            ay = event.values[1] - gravY
        } else {
            ax = event.values[0]
            ay = event.values[1]
        }

        val rawMagnitude = sqrt(ax * ax + ay * ay)
        val effectiveMag = if (rawMagnitude > deadzone) rawMagnitude - deadzone else 0f

        if (effectiveMag > 0f) {
            idleSeconds = 0f
            idleFade = (idleFade + dt * 4.5f).coerceAtMost(1f)
        } else {
            idleSeconds += dt
            if (idleSeconds > 1.6f) {
                idleFade = (idleFade - dt * 0.65f).coerceAtLeast(0f)
            }
        }

        val targetX = if (effectiveMag > 0f) -ax * 20f else 0f
        val targetY = if (effectiveMag > 0f) ay * 20f else 0f
        val posLerp = (dt * 7.5f).coerceAtMost(1f)
        smoothX += posLerp * (targetX - smoothX)
        smoothY += posLerp * (targetY - smoothY)

        val targetEnergy = (effectiveMag / 3.2f).coerceIn(0f, 1f)
        val energySpeed = if (targetEnergy > motionEnergy) 10f else 3.2f
        val energyLerp = (dt * energySpeed).coerceAtMost(1f)
        motionEnergy += energyLerp * (targetEnergy - motionEnergy)

        if (idleFade <= 0.001f) {
            if (wasVisible) {
                wasVisible = false
                overlayView.updateMotion(dt, 0f, 0f, 0f, 0f)
            }
            return
        }

        wasVisible = true
        overlayView.updateMotion(
            dt,
            smoothX.coerceIn(-64f, 64f),
            smoothY.coerceIn(-80f, 80f),
            motionEnergy,
            idleFade
        )
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    override fun onDestroy() {
        super.onDestroy()
        MainActivity.isRunning = false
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

    private data class SnowDot(
        var xRatio: Float = 0f,
        var yRatio: Float = 0f,
        var baseSizeDp: Float = 2.5f,
        var depth: Float = 1f,
        var life: Float = 0f,
        var lifeSpeed: Float = 0.25f,
        var driftVx: Float = 0f,
        var driftVy: Float = 0.01f,
        var phase: Float = 0f
    )

    private class SnowDotsView(context: Context) : View(context) {
        private val rng = Random(SystemClock.uptimeMillis())
        private val density = resources.displayMetrics.density

        private var safeLeft = dp(10f)
        private var safeTop = dp(38f)
        private var safeRight = dp(10f)
        private var safeBottom = dp(28f)

        private var offsetX = 0f
        private var offsetY = 0f
        private var energy = 0f
        private var idleFade = 1f

        private var dotColor = Color.WHITE
        private var isDarkDot = false
        private var intensityScale = 1f

        private val dots = mutableListOf<SnowDot>()
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val shadowInnerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val shadowOuterPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

        init {
            setOnApplyWindowInsetsListener { _, insets ->
                val padExtra = dp(8f)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    val sys = insets.getInsetsIgnoringVisibility(
                        WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
                    )
                    safeLeft = maxOf(sys.left.toFloat() + padExtra, dp(10f))
                    safeTop = maxOf(sys.top.toFloat() + padExtra, dp(38f))
                    safeRight = maxOf(sys.right.toFloat() + padExtra, dp(10f))
                    safeBottom = maxOf(sys.bottom.toFloat() + padExtra, dp(28f))
                } else {
                    @Suppress("DEPRECATION")
                    val topBase = insets.systemWindowInsetTop
                    @Suppress("DEPRECATION")
                    val bottomBase = insets.systemWindowInsetBottom
                    @Suppress("DEPRECATION")
                    val leftBase = insets.systemWindowInsetLeft
                    @Suppress("DEPRECATION")
                    val rightBase = insets.systemWindowInsetRight
                    val cutoutTop = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        insets.displayCutout?.safeInsetTop ?: 0
                    } else 0
                    safeLeft = maxOf(leftBase.toFloat() + padExtra, dp(10f))
                    safeTop = maxOf(maxOf(topBase, cutoutTop).toFloat() + padExtra, dp(38f))
                    safeRight = maxOf(rightBase.toFloat() + padExtra, dp(10f))
                    safeBottom = maxOf(bottomBase.toFloat() + padExtra, dp(28f))
                }
                insets
            }

            repeat(22) {
                val dot = SnowDot()
                respawnDot(dot, randomLife = true)
                dots.add(dot)
            }
            reloadPreferences()
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            requestApplyInsets()
        }

        private fun dp(value: Float): Float = value * density

        private fun respawnDot(dot: SnowDot, randomLife: Boolean) {
            val zone = rng.nextInt(4)
            when (zone) {
                0 -> { // Kiri
                    dot.xRatio = rng.nextFloat() * 0.13f + 0.01f
                    dot.yRatio = rng.nextFloat() * 0.86f + 0.07f
                }
                1 -> { // Kanan
                    dot.xRatio = rng.nextFloat() * 0.13f + 0.86f
                    dot.yRatio = rng.nextFloat() * 0.86f + 0.07f
                }
                2 -> { // Atas aman
                    dot.xRatio = rng.nextFloat() * 0.70f + 0.15f
                    dot.yRatio = rng.nextFloat() * 0.08f + 0.01f
                }
                else -> { // Bawah aman
                    dot.xRatio = rng.nextFloat() * 0.70f + 0.15f
                    dot.yRatio = rng.nextFloat() * 0.08f + 0.90f
                }
            }
            dot.baseSizeDp = rng.nextFloat() * 1.6f + 1.8f
            dot.depth = rng.nextFloat() * 0.85f + 0.50f
            dot.life = if (randomLife) rng.nextFloat() else 0f
            dot.lifeSpeed = rng.nextFloat() * 0.16f + 0.18f // Siklus muncul-hilang ~3-5 detik
            dot.driftVx = (rng.nextFloat() - 0.5f) * 0.014f
            dot.driftVy = rng.nextFloat() * 0.011f + 0.005f
            dot.phase = rng.nextFloat() * (PI.toFloat() * 2f)
        }

        fun reloadPreferences() {
            val prefs = context.getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE)
            dotColor = prefs.getInt(MainActivity.KEY_COLOR, Color.WHITE)
            val intensity = prefs.getInt(MainActivity.KEY_INTENSITY, 100)
            intensityScale = intensity / 100f
            isDarkDot = Color.luminance(dotColor) < 0.35f
            invalidate()
        }

        fun updateMotion(
            dt: Float,
            dx: Float,
            dy: Float,
            motionEnergy: Float,
            fade: Float
        ) {
            offsetX = dx
            offsetY = dy
            energy = motionEnergy
            idleFade = fade

            if (idleFade > 0.001f) {
                for (dot in dots) {
                    dot.life += dt * dot.lifeSpeed * (0.45f + energy * 1.15f)
                    if (dot.life >= 1f) {
                        respawnDot(dot, randomLife = false)
                    } else {
                        val driftScale = dt * (0.35f + energy * 1.35f)
                        dot.xRatio += dot.driftVx * driftScale
                        dot.yRatio += dot.driftVy * driftScale
                    }
                }
            }
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            if (idleFade <= 0.001f) return

            val usableW = (width - safeLeft - safeRight).coerceAtLeast(100f)
            val usableH = (height - safeTop - safeBottom).coerceAtLeast(100f)

            val baseAlpha = (110 + energy * 120).coerceIn(70f, 230f) * idleFade
            val shadowRgb = if (isDarkDot) 255 else 0
            val r = Color.red(dotColor)
            val g = Color.green(dotColor)
            val b = Color.blue(dotColor)

            val shadowShiftY = dp(0.6f) * intensityScale
            val innerPad = dp(0.9f) * intensityScale
            val outerPad = dp(2.1f) * intensityScale
            val swayPx = dp(3.5f)
            val offsetXScaled = dp(offsetX * 0.36f)
            val offsetYScaled = dp(offsetY * 0.36f)

            for (dot in dots) {
                val lifeAlpha = sin(dot.life * PI.toFloat()).coerceIn(0f, 1f)
                val dotAlpha = (baseAlpha * lifeAlpha).toInt().coerceIn(0, 235)
                if (dotAlpha < 3) continue

                val sway = sin(dot.life * PI.toFloat() * 2f + dot.phase) * swayPx
                val x = safeLeft + dot.xRatio * usableW + sway + offsetXScaled * dot.depth * intensityScale
                val y = safeTop + dot.yRatio * usableH + offsetYScaled * dot.depth * intensityScale
                val radius = dp(dot.baseSizeDp + energy * 4.2f * dot.depth) * intensityScale

                shadowOuterPaint.color = Color.argb((dotAlpha * 0.20f).toInt(), shadowRgb, shadowRgb, shadowRgb)
                shadowInnerPaint.color = Color.argb((dotAlpha * 0.36f).toInt(), shadowRgb, shadowRgb, shadowRgb)
                paint.color = Color.argb(dotAlpha, r, g, b)

                canvas.drawCircle(x, y + shadowShiftY, radius + outerPad, shadowOuterPaint)
                canvas.drawCircle(x, y + shadowShiftY, radius + innerPad, shadowInnerPaint)
                canvas.drawCircle(x, y, radius, paint)
            }
        }
    }
}
