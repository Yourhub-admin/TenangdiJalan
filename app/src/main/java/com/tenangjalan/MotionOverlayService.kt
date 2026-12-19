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
import android.view.View
import android.view.WindowManager
import kotlin.math.abs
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
    private var lastX = 0f
    private var lastY = 0f
    private var lastEnergy = 0f
    private val alpha = 0.14f

    private var receiverRegistered = false
    private val styleReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (::overlayView.isInitialized) {
                overlayView.reloadPreferences()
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
        val ax: Float
        val ay: Float

        if (usingFallbackAccel) {
            // High-pass filter buat buang gravitasi jika HP pakai accelerometer biasa
            gravX = 0.8f * gravX + 0.2f * event.values[0]
            gravY = 0.8f * gravY + 0.2f * event.values[1]
            ax = event.values[0] - gravX
            ay = event.values[1] - gravY
        } else {
            ax = event.values[0]
            ay = event.values[1]
        }

        val rawX = -ax * 22f
        val rawY = ay * 22f

        smoothX += alpha * (rawX - smoothX)
        smoothY += alpha * (rawY - smoothY)

        val magnitude = sqrt(ax * ax + ay * ay)
        val targetEnergy = ((magnitude - 0.15f) / 3.5f).coerceIn(0f, 1f)
        // Naik cepat pas ada gerak, turun pelan pas diam
        val energyRate = if (targetEnergy > motionEnergy) 0.22f else 0.06f
        motionEnergy += energyRate * (targetEnergy - motionEnergy)

        val clampedX = smoothX.coerceIn(-70f, 70f)
        val clampedY = smoothY.coerceIn(-90f, 90f)

        // Lewati redraw kalau perubahan sangat kecil biar hemat baterai
        if (abs(clampedX - lastX) > 0.2f ||
            abs(clampedY - lastY) > 0.2f ||
            abs(motionEnergy - lastEnergy) > 0.005f
        ) {
            lastX = clampedX
            lastY = clampedY
            lastEnergy = motionEnergy
            overlayView.updateMotion(clampedX, clampedY, motionEnergy)
        }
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
        val xRatio: Float,
        val yRatio: Float,
        val baseSize: Float,
        val depth: Float
    )

    private class SnowDotsView(context: Context) : View(context) {
        private var offsetX = 0f
        private var offsetY = 0f
        private var energy = 0f

        private var dotColor = Color.WHITE
        private var isDarkDot = false
        private var intensityScale = 1f

        private val dots = mutableListOf<SnowDot>()
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val shadowInnerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val shadowOuterPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

        init {
            generateSnowDots()
            reloadPreferences()
        }

        private fun generateSnowDots() {
            val rng = Random(42)
            // Sebar 22 titik hanya di pinggir (kiri, kanan, atas, bawah) biar tengah bersih
            repeat(22) { idx ->
                val zone = idx % 4
                val (x, y) = when (zone) {
                    0 -> Pair(rng.nextFloat() * 0.14f + 0.02f, rng.nextFloat() * 0.85f + 0.08f)
                    1 -> Pair(rng.nextFloat() * 0.14f + 0.84f, rng.nextFloat() * 0.85f + 0.08f)
                    2 -> Pair(rng.nextFloat() * 0.72f + 0.14f, rng.nextFloat() * 0.10f + 0.03f)
                    else -> Pair(rng.nextFloat() * 0.72f + 0.14f, rng.nextFloat() * 0.10f + 0.87f)
                }
                val baseSize = rng.nextFloat() * 4f + 4f
                val depth = rng.nextFloat() * 0.9f + 0.45f
                dots.add(SnowDot(x, y, baseSize, depth))
            }
        }

        fun reloadPreferences() {
            val prefs = context.getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE)
            dotColor = prefs.getInt(MainActivity.KEY_COLOR, Color.WHITE)
            val intensity = prefs.getInt(MainActivity.KEY_INTENSITY, 100)
            intensityScale = intensity / 100f
            isDarkDot = Color.luminance(dotColor) < 0.35f
            invalidate()
        }

        fun updateMotion(dx: Float, dy: Float, motionEnergy: Float) {
            offsetX = dx
            offsetY = dy
            energy = motionEnergy
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()

            // Redup saat diam, lebih jelas saat bergerak
            val dynamicAlpha = (95 + energy * 130).toInt().coerceIn(70, 235)
            val shadowRgb = if (isDarkDot) 255 else 0

            shadowOuterPaint.color = Color.argb(
                (dynamicAlpha * 0.20f).toInt(),
                shadowRgb, shadowRgb, shadowRgb
            )
            shadowInnerPaint.color = Color.argb(
                (dynamicAlpha * 0.36f).toInt(),
                shadowRgb, shadowRgb, shadowRgb
            )
            paint.color = Color.argb(
                dynamicAlpha,
                Color.red(dotColor),
                Color.green(dotColor),
                Color.blue(dotColor)
            )

            val shadowShiftY = 1.5f * intensityScale
            val innerPad = 2.5f * intensityScale
            val outerPad = 6f * intensityScale

            for (dot in dots) {
                val x = dot.xRatio * w + offsetX * dot.depth * intensityScale
                val y = dot.yRatio * h + offsetY * dot.depth * intensityScale
                val radius = (dot.baseSize + energy * 10f * dot.depth) * intensityScale

                // Bayangan lembut adaptif (digambar di GPU, tanpa software layer berat)
                canvas.drawCircle(x, y + shadowShiftY, radius + outerPad, shadowOuterPaint)
                canvas.drawCircle(x, y + shadowShiftY, radius + innerPad, shadowInnerPaint)
                // Titik utama
                canvas.drawCircle(x, y, radius, paint)
            }
        }
    }
}
