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
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.view.Display
import android.view.Surface
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sqrt

class MotionOverlayService : Service(), SensorEventListener {

    companion object {
        const val KEY_OPACITY = "dot_opacity"
        const val KEY_SIZE = "dot_size"
        const val KEY_SENSITIVITY = "dot_sensitivity"
    }

    private lateinit var windowManager: WindowManager
    private lateinit var overlayView: PatternDotsView
    private lateinit var sensorManager: SensorManager
    private var accelSensor: Sensor? = null
    private var usingFallbackAccel = false

    private var gravX = 0f
    private var gravY = 0f

    private var velX = 0f
    private var velY = 0f
    private var offsetX = 0f
    private var quietXTime = 0f
    private var flowY = 0f
    private var motionEnergy = 0f

    private var lastTimestampMs = 0L
    private var isSettled = false
    private val deadzoneX = 0.20f
    private val deadzoneY = 0.42f

    private var receiverRegistered = false
    private val styleReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (::overlayView.isInitialized) {
                overlayView.reloadPreferences()
                isSettled = false
                overlayView.updateMotion(offsetX, flowY, motionEnergy)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        startAsForeground()

        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        overlayView = PatternDotsView(this)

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
        MotionTileService.requestSync(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        return START_NOT_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (::overlayView.isInitialized) {
            isSettled = false
            overlayView.requestApplyInsets()
            overlayView.invalidate()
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
            .setContentTitle("TenangdiJalan aktif")
            .setContentText("Motion cues adaptif berjalan di layar")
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
        val sensScale = overlayView.getSensitivityScale()

        // Horizontal: lebih peka + kembali pelan ke posisi awal saat diam
        if (effAx != 0f) {
            quietXTime = 0f
            val sameDir = (effAx < 0f && offsetX > 0f) || (effAx > 0f && offsetX < 0f)
            val roomFactor = if (sameDir) (1f - (abs(offsetX) / 1.15f)).coerceIn(0.15f, 1f) else 1f
            velX += (-effAx) * 5.0f * roomFactor * dt * sensScale
            isSettled = false
        } else {
            quietXTime += dt
        }
        velX = (velX * exp(-4.0f * dt)).coerceIn(-2.6f, 2.6f)
        offsetX = (offsetX + velX * dt).coerceIn(-1.0f, 1.0f)

        if (effAx == 0f && quietXTime > 0.16f && abs(offsetX) > 0f) {
            offsetX *= exp(-1.25f * dt)
            if (abs(offsetX) < 0.004f) offsetX = 0f
        }

        // Vertikal: aliran kontinu sedikit ditenangkan biar seimbang sama horizontal
        if (effAy != 0f) {
            velY += effAy * 0.95f * dt * sensScale
            isSettled = false
        }
        velY = (velY * exp(-3.4f * dt)).coerceIn(-1.5f, 1.5f)
        flowY = wrap01(flowY + velY * dt)

        val effMag = sqrt(effAx * effAx * 1.4f + effAy * effAy)
        val targetEnergy = (effMag / 2.6f).coerceIn(0f, 1f)
        val energySpeed = if (targetEnergy > motionEnergy) 10f else 3.0f
        motionEnergy += (dt * energySpeed).coerceAtMost(1f) * (targetEnergy - motionEnergy)

        if (abs(velX) < 0.003f && abs(velY) < 0.002f && abs(offsetX) < 0.004f && motionEnergy < 0.005f) {
            velX = 0f
            velY = 0f
            offsetX = 0f
            motionEnergy = 0f
            if (!isSettled) {
                isSettled = true
                overlayView.updateMotion(0f, flowY, 0f)
            }
            return
        }

        overlayView.updateMotion(offsetX, flowY, motionEnergy)
    }

    private fun wrap01(value: Float): Float {
        val m = value % 1f
        return if (m < 0f) m + 1f else m
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    override fun onDestroy() {
        super.onDestroy()
        MainActivity.isRunning = false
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
        private var sideCols = 2
        private var sideRowsPerCol = 3
        private var topBottomPairs = 1
        private var usableW = 0f
        private var usableH = 0f
        private var sideBandW = 0f
        private var topBandH = 0f
        private var sidePadY = 0f
        private var sideSpanY = 0f
        private var wingLeftStart = 0.22f
        private var wingLeftEnd = 0.42f
        private var wingRightStart = 0.58f
        private var wingRightEnd = 0.78f

        private var shiftX = 0f
        private var flowY = 0f
        private var energy = 0f

        private var dotColor = Color.WHITE
        private var isDarkDot = false
        private var sizeScale = 1f
        private var sensitivityScale = 1f
        private var opacityPercent = 90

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

            val usableWDp = usableW / density
            val usableHDp = usableH / density
            isLandscape = w > h

            if (isLandscape) {
                if (usableHDp < 325f) {
                    sideCols = 1
                    sideRowsPerCol = 2
                } else {
                    sideCols = 2
                    sideRowsPerCol = (usableHDp / 200f).roundToInt().coerceIn(2, 4)
                }
                topBottomPairs = (usableWDp / 520f).roundToInt().coerceIn(1, 2)
                sideBandW = minOf(usableW * 0.17f, dp(122f))
                topBandH = minOf(usableH * 0.15f, dp(58f))
                sidePadY = usableH * 0.16f
                sideSpanY = usableH * 0.68f
                wingLeftStart = 0.16f
                wingLeftEnd = 0.30f
                wingRightStart = 0.70f
                wingRightEnd = 0.84f
            } else {
                sideCols = 2
                sideRowsPerCol = (usableHDp / 245f).roundToInt().coerceIn(2, 5)
                topBottomPairs = (usableWDp / 380f).roundToInt().coerceIn(1, 2)
                sideBandW = minOf(usableW * 0.24f, dp(136f))
                topBandH = minOf(usableH * 0.11f, dp(88f))
                sidePadY = usableH * 0.12f
                sideSpanY = usableH * 0.76f
                wingLeftStart = 0.22f
                wingLeftEnd = 0.42f
                wingRightStart = 0.58f
                wingRightEnd = 0.78f
            }
        }

        private fun dp(value: Float): Float = value * density

        private fun wrap01(value: Float): Float {
            val m = value % 1f
            return if (m < 0f) m + 1f else m
        }

        private fun smoothBand(t: Float, enterEnd: Float, exitStart: Float): Float {
            return when {
                t <= 0f || t >= 1f -> 0f
                t < enterEnd -> {
                    val x = t / enterEnd
                    x * x * (3f - 2f * x)
                }
                t > exitStart -> {
                    val x = (1f - t) / (1f - exitStart)
                    x * x * (3f - 2f * x)
                }
                else -> 1f
            }
        }

        fun getSensitivityScale(): Float = sensitivityScale

        fun reloadPreferences() {
            val prefs = context.getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE)
            val legacy = prefs.getInt(MainActivity.KEY_INTENSITY, 100)
            dotColor = prefs.getInt(MainActivity.KEY_COLOR, Color.WHITE)
            sizeScale = prefs.getInt(KEY_SIZE, legacy).coerceIn(40, 180) / 100f
            sensitivityScale = prefs.getInt(KEY_SENSITIVITY, legacy).coerceIn(40, 180) / 100f
            opacityPercent = prefs.getInt(KEY_OPACITY, 90).coerceIn(50, 100)
            isDarkDot = Color.luminance(dotColor) < 0.35f
            invalidate()
        }

        fun updateMotion(sx: Float, fy: Float, motionEnergy: Float) {
            shiftX = sx
            flowY = fy
            energy = motionEnergy
            invalidate()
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
            outerPad: Float
        ) {
            if (edgeScale <= 0.02f) return
            val radius = dp((baseDp + energy * 2.8f) * sizeScale * edgeScale)
            if (radius < dp(0.4f)) return

            val dotAlpha = (userAlpha * edgeScale).roundToInt().coerceIn(0, 255)
            if (dotAlpha < 4) return

            shadowOuterPaint.color = Color.argb((dotAlpha * 0.24f).toInt(), shadowRgb, shadowRgb, shadowRgb)
            shadowInnerPaint.color = Color.argb((dotAlpha * 0.48f).toInt(), shadowRgb, shadowRgb, shadowRgb)
            paint.color = Color.argb(dotAlpha, r, g, b)

            canvas.drawCircle(x, y + shadowShiftY, radius + outerPad, shadowOuterPaint)
            canvas.drawCircle(x, y + shadowShiftY, radius + innerPad, shadowInnerPaint)
            canvas.drawCircle(x, y, radius, paint)
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            if (usableW <= 0f || usableH <= 0f) return

            val userAlpha = (opacityPercent / 100f * 255f).roundToInt().coerceIn(128, 255)
            val shadowRgb = if (isDarkDot) 255 else 0
            val r = Color.red(dotColor)
            val g = Color.green(dotColor)
            val b = Color.blue(dotColor)

            val shadowShiftY = dp(0.6f) * sizeScale
            val innerPad = dp(1.0f) * sizeScale
            val outerPad = dp(2.3f) * sizeScale
            val sideShift = shiftX * 0.56f

            // Zona Kiri & Kanan
            for (i in 0 until sideRowsPerCol) {
                if (sideCols == 1) {
                    val v = wrap01((i + 0.5f) / sideRowsPerCol + flowY * 0.55f)
                    val vFade = smoothBand(v, 0.08f, 0.92f)
                    val y = safeTop + sidePadY + v * sideSpanY

                    val uL = 0.46f + sideShift
                    val xL = safeLeft + uL * sideBandW
                    drawCueDot(canvas, xL, y, 3.3f, smoothBand(uL, 0.08f, 0.94f) * vFade,
                        userAlpha, r, g, b, shadowRgb, shadowShiftY, innerPad, outerPad)

                    val uR = 0.46f - sideShift
                    val xR = (width - safeRight) - uR * sideBandW
                    drawCueDot(canvas, xR, y, 3.3f, smoothBand(uR, 0.08f, 0.94f) * vFade,
                        userAlpha, r, g, b, shadowRgb, shadowShiftY, innerPad, outerPad)
                } else {
                    val vOuter = wrap01((i + 0.25f) / sideRowsPerCol + flowY * 0.55f)
                    val vOuterFade = smoothBand(vOuter, 0.08f, 0.92f)
                    val yOuter = safeTop + sidePadY + vOuter * sideSpanY

                    val uLO = 0.28f + sideShift
                    val xLO = safeLeft + uLO * sideBandW
                    drawCueDot(canvas, xLO, yOuter, 3.4f, smoothBand(uLO, 0.08f, 0.94f) * vOuterFade,
                        userAlpha, r, g, b, shadowRgb, shadowShiftY, innerPad, outerPad)

                    val uRO = 0.28f - sideShift
                    val xRO = (width - safeRight) - uRO * sideBandW
                    drawCueDot(canvas, xRO, yOuter, 3.4f, smoothBand(uRO, 0.08f, 0.94f) * vOuterFade,
                        userAlpha, r, g, b, shadowRgb, shadowShiftY, innerPad, outerPad)

                    val vInner = wrap01((i + 0.75f) / sideRowsPerCol + flowY * 0.55f)
                    val vInnerFade = smoothBand(vInner, 0.08f, 0.92f)
                    val yInner = safeTop + sidePadY + vInner * sideSpanY

                    val uLI = 0.64f + sideShift
                    val xLI = safeLeft + uLI * sideBandW
                    drawCueDot(canvas, xLI, yInner, 2.6f, smoothBand(uLI, 0.08f, 0.94f) * vInnerFade,
                        userAlpha, r, g, b, shadowRgb, shadowShiftY, innerPad, outerPad)

                    val uRI = 0.64f - sideShift
                    val xRI = (width - safeRight) - uRI * sideBandW
                    drawCueDot(canvas, xRI, yInner, 2.6f, smoothBand(uRI, 0.08f, 0.94f) * vInnerFade,
                        userAlpha, r, g, b, shadowRgb, shadowShiftY, innerPad, outerPad)
                }
            }

            // Zona Atas & Bawah (sayap kiri & kanan)
            val leftWingSpan = (wingLeftEnd - wingLeftStart) * usableW
            val rightWingSpan = (wingRightEnd - wingRightStart) * usableW

            for (p in 0 until topBottomPairs) {
                val baseLocal = (p + 0.5f) / topBottomPairs
                val localU = baseLocal + shiftX * 0.52f
                val uFade = smoothBand(localU, 0.06f, 0.94f)

                val xLeft = safeLeft + wingLeftStart * usableW + localU * leftWingSpan
                val xRight = safeLeft + wingRightStart * usableW + localU * rightWingSpan

                val vT = wrap01(0.34f + flowY)
                val vTFade = smoothBand(vT, 0.16f, 0.68f)
                val yT = safeTop + vT * topBandH

                val vB = wrap01(0.34f - flowY)
                val vBFade = smoothBand(vB, 0.16f, 0.68f)
                val yB = (height - safeBottom) - vB * topBandH

                drawCueDot(canvas, xLeft, yT, 2.8f, vTFade * uFade,
                    userAlpha, r, g, b, shadowRgb, shadowShiftY, innerPad, outerPad)
                drawCueDot(canvas, xRight, yT, 2.8f, vTFade * uFade,
                    userAlpha, r, g, b, shadowRgb, shadowShiftY, innerPad, outerPad)

                drawCueDot(canvas, xLeft, yB, 2.8f, vBFade * uFade,
                    userAlpha, r, g, b, shadowRgb, shadowShiftY, innerPad, outerPad)
                drawCueDot(canvas, xRight, yB, 2.8f, vBFade * uFade,
                    userAlpha, r, g, b, shadowRgb, shadowShiftY, innerPad, outerPad)
            }
        }
    }
}
