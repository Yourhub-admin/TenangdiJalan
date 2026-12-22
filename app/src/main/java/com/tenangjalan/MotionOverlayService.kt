package com.tenangjalan

import android.Manifest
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
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Region
import android.graphics.Typeface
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
import android.view.Choreographer
import android.view.Display
import android.view.Gravity
import android.view.Surface
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

internal class RintikEngine(seed: Long) {
    class RintikMember(
        val dirX: Float,
        val dirY: Float,
        val extraGapDp: Float,
        val sizeFactor: Float,
        val alphaWeight: Float,
        val delaySec: Float,
        val endSec: Float,
        val bloomSec: Float,
        val meltSec: Float,
        val seed: Int
    )

    class RintikCluster(
        var xPx: Float = 0f,
        var yPx: Float = 0f,
        var ageSec: Float = 0f,
        var totalLifeSec: Float = 4.2f,
        var restSec: Float = 0.45f,
        var resting: Boolean = false,
        var members: List<RintikMember> = emptyList()
    )

    private data class BandRect(
        val left: Float,
        val top: Float,
        val right: Float,
        val bottom: Float
    ) {
        val area: Float get() = (right - left).coerceAtLeast(0f) * (bottom - top).coerceAtLeast(0f)
    }

    private val rng = Random(seed)
    val clusters = ArrayList<RintikCluster>()
    val extrudeState = SmoothExtrudeState()

    private var frameLeft = 0f
    private var frameTop = 0f
    private var frameRight = 0f
    private var frameBottom = 0f
    private var sideBandW = 0f
    private var horizBandH = 0f
    private var sLeft = 0f
    private var sTop = 0f
    private var sRight = 0f
    private var sBottom = 0f
    private var areaMode = MotionConfig.AREA_FULL
    private var densityMode = MotionConfig.DENSITY_NORMAL
    private var spreadPercent = MotionConfig.DEFAULT_SPREAD_PERCENT
    private var pxPerDp = 1f
    private var sizeScale = 1f

    private var configured = false
    private var lastArea = ""
    private var lastDensity = ""
    private var lastSpreadBucket = -1
    private var lastW = 0f
    private var lastH = 0f

    var calmDimFactor: Float = 1.0f
        private set

    fun updateSizeScale(scale: Float) {
        sizeScale = scale
    }

    fun resetExtrudes() {
        extrudeState.reset()
    }

    fun configure(
        frameLeft: Float,
        frameTop: Float,
        frameRight: Float,
        frameBottom: Float,
        sideBandW: Float,
        horizBandH: Float,
        sterileLeft: Float,
        sterileTop: Float,
        sterileRight: Float,
        sterileBottom: Float,
        areaMode: String,
        densityMode: String,
        spreadPercent: Int,
        sizeScale: Float,
        pxPerDp: Float
    ) {
        val w = (frameRight - frameLeft).coerceAtLeast(0f)
        val h = (frameBottom - frameTop).coerceAtLeast(0f)
        if (w <= 1f || h <= 1f || pxPerDp <= 0.01f) return

        // Bucket per 15% agar geser slider Sebaran Tepi mulus tanpa reseed tiap frame
        val spreadBucket = spreadPercent.coerceIn(
            MotionConfig.MIN_SPREAD_PERCENT,
            MotionConfig.MAX_SPREAD_PERCENT
        ) / 15

        val needReseed = !configured ||
            lastArea != areaMode ||
            lastDensity != densityMode ||
            lastSpreadBucket != spreadBucket ||
            abs(w - lastW) > 18f * pxPerDp ||
            abs(h - lastH) > 18f * pxPerDp

        this.frameLeft = frameLeft
        this.frameTop = frameTop
        this.frameRight = frameRight
        this.frameBottom = frameBottom
        this.sideBandW = sideBandW
        this.horizBandH = horizBandH
        this.sLeft = sterileLeft
        this.sTop = sterileTop
        this.sBottom = sterileBottom
        this.sRight = sterileRight
        this.areaMode = areaMode
        this.densityMode = densityMode
        this.spreadPercent = spreadPercent
        this.sizeScale = sizeScale
        this.pxPerDp = pxPerDp

        if (needReseed) {
            lastArea = areaMode
            lastDensity = densityMode
            lastSpreadBucket = spreadBucket
            lastW = w
            lastH = h
            configured = true
            reseed()
        }
    }

    private fun targetClusterCount(): Int {
        val base = when (densityMode) {
            MotionConfig.DENSITY_LOW -> 9
            MotionConfig.DENSITY_HIGH -> 20
            else -> 14
        }
        val areaFactor = if (areaMode == MotionConfig.AREA_SIDES) 0.65f else 1.0f
        val spreadFactor = RaindropLayout.spreadDensityMultiplier(spreadPercent)
        return (base * areaFactor * spreadFactor).roundToInt().coerceIn(4, 42)
    }

    private fun reseed() {
        clusters.clear()
        val count = targetClusterCount()
        for (i in 0 until count) {
            val c = RintikCluster()
            spawnCluster(c, avoidX = Float.NaN, avoidY = Float.NaN, exclude = null)
            val cycleSpan = c.totalLifeSec + c.restSec
            val phaseFrac = ((i + rng.nextFloat() * 0.85f) / count.toFloat()) % 1.0f
            val initialTime = phaseFrac * cycleSpan
            if (initialTime < c.totalLifeSec) {
                c.resting = false
                c.ageSec = initialTime
            } else {
                c.resting = true
                c.ageSec = initialTime - c.totalLifeSec
            }
            clusters.add(c)
        }
    }

    fun step(
        dtSec: Float,
        dxPx: Float,
        dyPx: Float,
        vxPx: Float,
        vyPx: Float,
        timeScale: Float,
        targetCalmDim: Float,
        extrudeEnabled: Boolean,
        extrudeMode: String,
        extrudeStyle: String = MotionConfig.EXTRUDE_STYLE_SOLID,
        extrudeIntensity: Int = 60,
        extrudeLength: Int = 100,
        extrudeThickness: Int = 90
    ) {
        if (!configured || clusters.isEmpty()) return
        val dt = dtSec.coerceIn(0.001f, 0.1f)
        calmDimFactor += (1f - exp(-2.5f * dt)) * (targetCalmDim - calmDimFactor)

        SmoothExtrudeRenderer.update(
            state = extrudeState,
            dxPx = dxPx,
            dyPx = dyPx,
            vxPx = vxPx,
            vyPx = vyPx,
            dtSec = dt,
            density = pxPerDp,
            enabled = extrudeEnabled,
            mode = extrudeMode,
            style = extrudeStyle,
            intensityPercent = extrudeIntensity,
            lengthPercent = extrudeLength,
            thicknessPercent = extrudeThickness
        )

        val eff = RaindropLayout.effectiveScale(sizeScale)
        val wrapPad = (18f + 5.5f * eff) * pxPerDp
        val outerL = frameLeft - wrapPad
        val outerR = frameRight + wrapPad
        val outerT = frameTop - wrapPad
        val outerB = frameBottom + wrapPad
        val spanX = (outerR - outerL).coerceAtLeast(1f)
        val spanY = (outerB - outerT).coerceAtLeast(1f)

        val hasFullVert = areaMode == MotionConfig.AREA_FULL
        val canWrapSterileX = (sRight - sLeft) > 2f * wrapPad + 4f * pxPerDp
        val canWrapSterileY = hasFullVert && (sBottom - sTop) > 2f * wrapPad + 4f * pxPerDp
        val sterileMidX = (sLeft + sRight) * 0.5f
        val sterileMidY = (sTop + sBottom) * 0.5f
        val sterileYGuard = 4f * pxPerDp

        for (i in clusters.indices) {
            val c = clusters[i]
            c.ageSec += dt * timeScale

            if (c.resting) {
                if (c.ageSec >= c.restSec) {
                    spawnCluster(c, avoidX = c.xPx, avoidY = c.yPx, exclude = c)
                }
                continue
            }

            if (c.ageSec >= c.totalLifeSec) {
                c.resting = true
                c.ageSec = 0f
                continue
            }

            if (dxPx != 0f || dyPx != 0f) {
                c.xPx += dxPx
                c.yPx += dyPx

                while (c.xPx < outerL) c.xPx += spanX
                while (c.xPx > outerR) c.xPx -= spanX
                while (c.yPx < outerT) c.yPx += spanY
                while (c.yPx > outerB) c.yPx -= spanY

                val inSterileY = c.yPx > (sTop + sterileYGuard) && c.yPx < (sBottom - sterileYGuard)
                if (canWrapSterileX && inSterileY) {
                    if (dxPx > 0f && c.xPx > sLeft + wrapPad && c.xPx <= sterileMidX) {
                        c.xPx = sRight - wrapPad
                    } else if (dxPx < 0f && c.xPx < sRight - wrapPad && c.xPx > sterileMidX) {
                        c.xPx = sLeft + wrapPad
                    }
                }

                val inSterileX = c.xPx > (sLeft + sterileYGuard) && c.xPx < (sRight - sterileYGuard)
                if (inSterileX && canWrapSterileY) {
                    if (dyPx > 0f && c.yPx > sTop + wrapPad && c.yPx <= sterileMidY) {
                        c.yPx = sBottom - wrapPad
                    } else if (dyPx < 0f && c.yPx < sBottom - wrapPad && c.yPx > sterileMidY) {
                        c.yPx = sTop + wrapPad
                    }
                }
            }
        }
    }

    private fun buildSpawnBands(): List<BandRect> {
        val list = ArrayList<BandRect>(4)
        val padEdgeX = minOf(8f * pxPerDp, sideBandW * 0.34f)
        val padInX = minOf(7f * pxPerDp, sideBandW * 0.24f)
        val padTopY = minOf(8f * pxPerDp, horizBandH * 0.32f)
        val padBotY = minOf(10f * pxPerDp, horizBandH * 0.34f)

        val lMinX = frameLeft + padEdgeX
        val lMaxX = (frameLeft + sideBandW - padInX).coerceAtLeast(lMinX + 1f)
        val rMaxX = frameRight - padEdgeX
        val rMinX = (frameRight - sideBandW + padInX).coerceAtMost(rMaxX - 1f)
        val vMinY = frameTop + padTopY
        val vMaxY = (frameBottom - padBotY).coerceAtLeast(vMinY + 1f)

        list.add(BandRect(lMinX, vMinY, lMaxX, vMaxY))
        list.add(BandRect(rMinX, vMinY, rMaxX, vMaxY))

        if (areaMode == MotionConfig.AREA_FULL) {
            val midMinX = frameLeft + sideBandW + 4f * pxPerDp
            val midMaxX = frameRight - sideBandW - 4f * pxPerDp
            if (midMaxX > midMinX + 8f * pxPerDp) {
                val tMinY = frameTop + padTopY
                val tMaxY = (frameTop + horizBandH - minOf(6f * pxPerDp, horizBandH * 0.25f))
                    .coerceAtLeast(tMinY + 1f)
                list.add(BandRect(midMinX, tMinY, midMaxX, tMaxY))

                val bMaxY = frameBottom - padBotY
                val bMinY = (frameBottom - horizBandH + minOf(6f * pxPerDp, horizBandH * 0.25f))
                    .coerceAtMost(bMaxY - 1f)
                list.add(BandRect(midMinX, bMinY, midMaxX, bMaxY))
            }
        }
        return list
    }

    private fun spawnCluster(
        target: RintikCluster,
        avoidX: Float,
        avoidY: Float,
        exclude: RintikCluster?
    ) {
        val bands = buildSpawnBands()
        val totalArea = bands.sumOf { it.area.toDouble() }.toFloat().coerceAtLeast(1f)
        val eff = RaindropLayout.effectiveScale(sizeScale)
        val minPrevDistPx = 68f * pxPerDp

        var bestX = (bands[0].left + bands[0].right) * 0.5f
        var bestY = (bands[0].top + bands[0].bottom) * 0.5f
        var bestScore = -Float.MAX_VALUE

        for (attempt in 0 until 24) {
            var pick = rng.nextFloat() * totalArea
            var band = bands.last()
            for (b in bands) {
                if (pick <= b.area) {
                    band = b
                    break
                }
                pick -= b.area
            }
            val cx = band.left + rng.nextFloat() * (band.right - band.left)
            val cy = band.top + rng.nextFloat() * (band.bottom - band.top)

            var minNeighborDistSq = Float.MAX_VALUE
            for (other in clusters) {
                if (other === exclude || other.resting) continue
                val dx = cx - other.xPx
                val dy = cy - other.yPx
                val dSq = dx * dx + dy * dy
                if (dSq < minNeighborDistSq) minNeighborDistSq = dSq
            }
            var score = if (minNeighborDistSq == Float.MAX_VALUE) 999_999f else sqrt(minNeighborDistSq)
            if (!avoidX.isNaN() && !avoidY.isNaN()) {
                val pdx = cx - avoidX
                val pdy = cy - avoidY
                val prevDist = sqrt(pdx * pdx + pdy * pdy)
                if (prevDist < minPrevDistPx) {
                    score -= (minPrevDistPx - prevDist) * 1.4f
                }
            }
            score -= (eff - 1f).coerceAtLeast(0f) * 2f * pxPerDp
            if (score > bestScore) {
                bestScore = score
                bestX = cx
                bestY = cy
            }
        }

        val members = makeMembers()
        val life = members[0].endSec
        target.xPx = bestX
        target.yPx = bestY
        target.ageSec = 0f
        target.totalLifeSec = life
        target.restSec = 0.25f + rng.nextFloat() * 0.65f
        target.resting = false
        target.members = members
    }

    private fun makeMembers(): List<RintikMember> {
        val roll = rng.nextFloat()
        val count = when {
            roll < 0.40f -> 1
            roll < 0.78f -> 2
            else -> 3
        }
        val clusterLife = when (count) {
            1 -> 3.2f + rng.nextFloat() * 1.8f
            2 -> 3.8f + rng.nextFloat() * 1.7f
            else -> 4.4f + rng.nextFloat() * 1.6f
        }

        val list = ArrayList<RintikMember>(count)
        list.add(
            RintikMember(
                dirX = 0f,
                dirY = 0f,
                extraGapDp = 0f,
                sizeFactor = 1.00f + rng.nextFloat() * 0.28f,
                alphaWeight = 1.0f,
                delaySec = 0f,
                endSec = clusterLife,
                bloomSec = 0.56f + rng.nextFloat() * 0.16f,
                meltSec = 1.20f + rng.nextFloat() * 0.36f,
                seed = rng.nextInt(1, 10_000)
            )
        )
        if (count == 1) return list

        val angle1 = rng.nextFloat() * (Math.PI * 2.0)
        val delay1 = 0.28f + rng.nextFloat() * 0.18f
        val end1 = (clusterLife - (0.08f + rng.nextFloat() * 0.16f)).coerceAtLeast(delay1 + 2.6f)
        list.add(
            RintikMember(
                dirX = cos(angle1).toFloat(),
                dirY = sin(angle1).toFloat(),
                extraGapDp = 5.5f + rng.nextFloat() * 5.0f,
                sizeFactor = 0.62f + rng.nextFloat() * 0.18f,
                alphaWeight = 0.84f,
                delaySec = delay1,
                endSec = end1,
                bloomSec = 0.54f + rng.nextFloat() * 0.16f,
                meltSec = 1.15f + rng.nextFloat() * 0.32f,
                seed = rng.nextInt(1, 10_000)
            )
        )

        if (count == 3) {
            val sign = if (rng.nextBoolean()) 1.0 else -1.0
            val angle2 = angle1 + Math.toRadians(95.0 + rng.nextFloat() * 60.0) * sign
            val delay2 = delay1 + 0.28f + rng.nextFloat() * 0.18f
            val end2 = (clusterLife - (0.18f + rng.nextFloat() * 0.22f)).coerceAtLeast(delay2 + 2.5f)
            list.add(
                RintikMember(
                    dirX = cos(angle2).toFloat(),
                    dirY = sin(angle2).toFloat(),
                    extraGapDp = 6.0f + rng.nextFloat() * 5.5f,
                    sizeFactor = 0.44f + rng.nextFloat() * 0.14f,
                    alphaWeight = 0.70f,
                    delaySec = delay2,
                    endSec = end2,
                    bloomSec = 0.52f + rng.nextFloat() * 0.16f,
                    meltSec = 1.10f + rng.nextFloat() * 0.30f,
                    seed = rng.nextInt(1, 10_000)
                )
            )
        }
        return list
    }

    companion object {
        fun evaluateMember(ageSec: Float, member: RintikMember, out: FloatArray): Boolean {
            val local = ageSec - member.delaySec
            val life = member.endSec - member.delaySec
            if (local <= 0f || local >= life || life <= 0.05f) return false

            var bloom = member.bloomSec
            var melt = member.meltSec
            val cap = life * 0.85f
            if (bloom + melt > cap) {
                val k = cap / (bloom + melt)
                bloom *= k
                melt *= k
            }

            val alpha: Float
            val scale: Float
            when {
                local < bloom -> {
                    val u = (local / bloom).coerceIn(0f, 1f)
                    val s = u * u * (3f - 2f * u)
                    alpha = s
                    scale = 0.62f + 0.38f * s
                }
                local > life - melt -> {
                    val u = ((local - (life - melt)) / melt).coerceIn(0f, 1f)
                    val s = u * u * (3f - 2f * u)
                    alpha = 1f - s
                    scale = 1f - 0.24f * s
                }
                else -> {
                    alpha = 1f
                    scale = 1f
                }
            }
            out[0] = alpha
            out[1] = scale
            return alpha > 0.004f
        }

        fun computeMemberOffset(
            member: RintikMember,
            mainRadiusPx: Float,
            memberRadiusPx: Float,
            pxPerDp: Float,
            out: FloatArray
        ) {
            if (member.dirX == 0f && member.dirY == 0f) {
                out[0] = 0f
                out[1] = 0f
                return
            }
            val dist = mainRadiusPx + memberRadiusPx + member.extraGapDp * pxPerDp
            out[0] = member.dirX * dist
            out[1] = member.dirY * dist
        }
    }
}

class MotionOverlayService : Service(), SensorEventListener, LocationListener {

    private enum class GpsPollMode {
        OFF,
        ACTIVE,
        IDLE,
        STANDBY
    }

    companion object {
        // Aliases untuk menjaga kompatibilitas penuh dengan MotionTileService.kt
        const val KEY_SERVICE_ENABLED = MotionConfig.KEY_SERVICE_ENABLED
        const val KEY_PAUSED = MotionConfig.KEY_PAUSED

        const val ACTION_TOGGLE_PAUSE = MotionConfig.ACTION_TOGGLE_PAUSE
        const val ACTION_STOP_SERVICE = MotionConfig.ACTION_STOP_SERVICE

        private const val NOTIF_CHANNEL_ID = "tenangjalan_channel"
        private const val NOTIF_ID = 1
        private const val AUTO_STOP_NOTIF_ID = 2
        private const val REQ_OPEN = 100
        private const val REQ_PAUSE = 101
        private const val REQ_STOP = 102

        private const val SOFT_PAUSE_MS = 3L * 60L * 1000L
        private const val AUTO_STOP_MS = 15L * 60L * 1000L
        private const val SMART_CHECK_MS = 10_000L
        private const val GPS_TICK_MS = 1_000L
        private const val WAKE_EFF_THRESHOLD = 0.055f
        private const val LOOP_WAKE_THRESHOLD = 0.025f
        private const val ACCEL_TUNNEL_MOTION_SQ = 0.0625f // ~0.25 m/s^2 linear vibration
        private const val ACCEL_TUNNEL_RECENT_MS = 4_500L

        private const val ACTIVE_SENSOR_DELAY_US = 10_000

        @Volatile
        var isPaused: Boolean = false

        // Telemetry ringan untuk dibaca MainActivity tanpa binding ribet
        @Volatile
        var isGpsActuallyRunning: Boolean = false

        @Volatile
        var latestSpeedKmh: Float = 0f

        @Volatile
        var latestHasFix: Boolean = false

        @Volatile
        var latestTunnelHold: Boolean = false

        @Volatile
        var latestTripStatus: LiveTripStatus? = null

        @Volatile
        var latestGpsStatusNote: String = ""
    }

    private lateinit var windowManager: WindowManager
    private lateinit var overlayView: RaindropOverlayView
    private lateinit var sensorManager: SensorManager
    private var locationManager: LocationManager? = null

    private val gpsFilter = GpsSpeedFilter()
    private val tripEngine = TripSmoothnessEngine()
    private var currentPollMode: GpsPollMode = GpsPollMode.OFF
    private var currentFgsType: Int = -1
    private var lastNotificationText: String = ""
    private var lastAdaptiveMotionMs: Long = 0L
    private var lastAccelMotionElapsedMs: Long = 0L
    private var lastSample = GpsSpeedSample(0f, 0f, false, false, -1f, 0L, 0f)

    private var accelSensor: Sensor? = null
    private var gravitySensor: Sensor? = null
    private var gyroSensor: Sensor? = null
    private var usingFallbackAccel = false
    private var currentSensorDelay = -1

    private var gravX = 0f
    private var gravY = 0f
    private var gravZ = 0f
    private var hasGravity = false

    private var latestAx = 0f
    private var latestAy = 0f
    private var smoothedAx = 0f
    private var smoothedAy = 0f
    private var lastAccelMs = 0L

    private var latestYaw = 0f
    private var smoothedYaw = 0f
    private var lastGyroMs = 0L

    private var velXPx = 0f
    private var velYPx = 0f
    private var worldOffsetX = 0f
    private var worldOffsetY = 0f
    private var shapeAngle = 0f
    private var dynamicPhase = 0f
    private var motionEnergy = 0f

    private var physics = MotionConfig.physicsForPreset(MotionConfig.PRESET_CAR_MOTO)
    private var activePresetId = MotionConfig.PRESET_CAR_MOTO
    private var smartPauseEnabled = true
    private var gpsMasterEnabled = false
    private var smoothnessEnabled = true
    private var edgePillEnabled = true
    private var edgePillSide = MotionConfig.EDGE_PILL_RIGHT
    private var edgePillYPercent = MotionConfig.DEFAULT_EDGE_PILL_Y
    private var patternMode = MotionConfig.PATTERN_RAINDROP

    private var lastMotionMs = 0L
    private var isSettled = false
    private var manualPaused = false
    private var softPaused = false
    private var stoppedExplicitly = false

    private val mainHandler = Handler(Looper.getMainLooper())
    private val choreographer: Choreographer by lazy { Choreographer.getInstance() }
    private var fadeAnimator: ValueAnimator? = null

    private var renderLoopActive = false
    private var gpsTickActive = false
    private var lastFrameNanos = 0L
    private var lastDrawNanos = 0L

    private val smartPauseRunnable = object : Runnable {
        override fun run() {
            checkSmartPause()
            mainHandler.postDelayed(this, SMART_CHECK_MS)
        }
    }

    private val gpsTickRunnable = object : Runnable {
        override fun run() {
            if (!gpsTickActive || !isGpsActuallyRunning) return
            onGpsTick()
            mainHandler.postDelayed(this, GPS_TICK_MS)
        }
    }

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!renderLoopActive) return
            stepFrame(frameTimeNanos)
        }
    }

    private var receiverRegistered = false
    private val styleReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val prevGps = gpsMasterEnabled
            val prevSmoothness = smoothnessEnabled
            loadTuningPreferences()

            if ((prevGps && !gpsMasterEnabled) || (prevSmoothness && !smoothnessEnabled)) {
                flushTripIfNeeded()
            }

            syncGpsPipeline()

            if (::overlayView.isInitialized) {
                overlayView.reloadPreferences()
                pushEdgePillState()
                worldOffsetX = wrapMod(worldOffsetX, overlayView.getTileW())
                worldOffsetY = wrapMod(worldOffsetY, overlayView.getTileH())
                isSettled = false
                if (!manualPaused && softPaused) {
                    exitSoftPause()
                } else {
                    lastMotionMs = SystemClock.elapsedRealtime()
                    overlayView.updateMotion(
                        offsetX = worldOffsetX,
                        offsetY = worldOffsetY,
                        dxPx = 0f,
                        dyPx = 0f,
                        vxPx = velXPx,
                        vyPx = velYPx,
                        dtSec = 0.016f,
                        motionEnergy = motionEnergy,
                        angle = shapeAngle,
                        phase = dynamicPhase
                    )
                }
            }
            syncRenderLoop()
            updateNotificationIfChanged()
        }
    }

    override fun onCreate() {
        super.onCreate()
        val prefs = getSharedPreferences(MotionConfig.PREFS_NAME, Context.MODE_PRIVATE)
        manualPaused = prefs.getBoolean(KEY_PAUSED, false)
        isPaused = manualPaused

        loadTuningPreferences()
        locationManager = getSystemService(Context.LOCATION_SERVICE) as? LocationManager

        ensureNotificationChannel()
        val initialLocOk = canStartLocationService()
        startOrUpdateForeground(initialLocOk)

        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        overlayView = RaindropOverlayView(this).apply {
            fitsSystemWindows = false
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 0
            y = 0
            preferredRefreshRate = resolveMaxRefreshRate()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        windowManager.addView(overlayView, params)
        overlayView.setFadeAlpha(if (manualPaused) 0f else 1f)

        val filter = IntentFilter(MotionConfig.ACTION_UPDATE_STYLE)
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

        val nowElapsed = SystemClock.elapsedRealtime()
        lastMotionMs = nowElapsed
        lastAdaptiveMotionMs = nowElapsed
        applySensorRate(
            if (manualPaused) SensorManager.SENSOR_DELAY_NORMAL else ACTIVE_SENSOR_DELAY_US
        )
        syncGpsPipeline()
        pushEdgePillState()
        syncRenderLoop()
        mainHandler.postDelayed(smartPauseRunnable, SMART_CHECK_MS)

        MainActivity.isRunning = true
        MotionTileService.requestSync(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val prefs = getSharedPreferences(MotionConfig.PREFS_NAME, Context.MODE_PRIVATE)
        when (intent?.action) {
            ACTION_STOP_SERVICE -> {
                stoppedExplicitly = true
                flushTripIfNeeded()
                stopGpsPipeline(downgradeFgs = false)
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
                    flushTripIfNeeded()
                    resetVelocity()
                    applySensorRate(SensorManager.SENSOR_DELAY_NORMAL)
                    animateFadeTo(0f)
                } else {
                    softPaused = false
                    val nowElapsed = SystemClock.elapsedRealtime()
                    lastMotionMs = nowElapsed
                    lastAdaptiveMotionMs = nowElapsed
                    isSettled = false
                    applySensorRate(ACTIVE_SENSOR_DELAY_US)
                    animateFadeTo(1f)
                }
                syncGpsPipeline()
                pushEdgePillState()
                syncRenderLoop()
                updateNotificationIfChanged(force = true)
                MotionTileService.requestSync(this)
                return START_STICKY
            }
            null -> {
                val enabled = prefs.getBoolean(KEY_SERVICE_ENABLED, false)
                if (!enabled) {
                    flushTripIfNeeded()
                    stopGpsPipeline(downgradeFgs = false)
                    stopForegroundCompat()
                    stopSelf()
                    return START_NOT_STICKY
                }
                manualPaused = prefs.getBoolean(KEY_PAUSED, false)
                isPaused = manualPaused
                loadTuningPreferences()
                applySensorRate(
                    if (manualPaused || softPaused) SensorManager.SENSOR_DELAY_NORMAL else ACTIVE_SENSOR_DELAY_US
                )
                overlayView.setFadeAlpha(if (manualPaused || softPaused) 0f else 1f)
                syncGpsPipeline()
                pushEdgePillState()
                syncRenderLoop()
                updateNotificationIfChanged(force = true)
                return START_STICKY
            }
            else -> {
                manualPaused = false
                softPaused = false
                isPaused = false
                val nowElapsed = SystemClock.elapsedRealtime()
                lastMotionMs = nowElapsed
                lastAdaptiveMotionMs = nowElapsed
                prefs.edit()
                    .putBoolean(KEY_SERVICE_ENABLED, true)
                    .putBoolean(KEY_PAUSED, false)
                    .apply()
                loadTuningPreferences()
                applySensorRate(ACTIVE_SENSOR_DELAY_US)
                syncGpsPipeline()
                pushEdgePillState()
                syncRenderLoop()
                animateFadeTo(1f)
                updateNotificationIfChanged(force = true)
                MotionTileService.requestSync(this)
                return START_STICKY
            }
        }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {}

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (::overlayView.isInitialized) {
            isSettled = false
            overlayView.requestApplyInsets()
            overlayView.invalidate()
        }
    }

    private fun resolveMaxRefreshRate(): Float {
        return try {
            val dm = getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
            val display = dm.getDisplay(Display.DEFAULT_DISPLAY)
            if (display != null) {
                var maxHz = display.refreshRate
                for (mode in display.supportedModes) {
                    if (mode.refreshRate > maxHz) maxHz = mode.refreshRate
                }
                maxHz
            } else {
                120f
            }
        } catch (_: Throwable) {
            120f
        }
    }

    private fun hasFineLocationPermission(): Boolean =
        checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun hasAnyLocationPermission(): Boolean =
        hasFineLocationPermission() ||
            checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun isLocationServicesEnabled(): Boolean {
        val lm = locationManager ?: return false
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                lm.isLocationEnabled
            } else {
                lm.isProviderEnabled(LocationManager.GPS_PROVIDER) ||
                    lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
            }
        } catch (_: Throwable) {
            false
        }
    }

    private fun isGpsProviderEnabled(): Boolean {
        val lm = locationManager ?: return false
        return try {
            lm.isProviderEnabled(LocationManager.GPS_PROVIDER)
        } catch (_: Throwable) {
            false
        }
    }

    private fun canStartLocationService(): Boolean =
        gpsMasterEnabled &&
            hasFineLocationPermission() &&
            isLocationServicesEnabled() &&
            isGpsProviderEnabled()

    private fun startOrUpdateForeground(includeLocation: Boolean): Boolean {
        val notif = buildForegroundNotification()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIF_ID, notif)
            currentFgsType = 0
            return includeLocation
        }

        val targetType = if (includeLocation) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
        } else {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        }

        if (currentFgsType == targetType) {
            return includeLocation
        }

        return try {
            startForeground(NOTIF_ID, notif, targetType)
            currentFgsType = targetType
            includeLocation
        } catch (_: SecurityException) {
            if (includeLocation) {
                fallbackToSpecialUse(notif)
            }
            false
        } catch (_: Throwable) {
            if (includeLocation) {
                fallbackToSpecialUse(notif)
            }
            false
        }
    }

    private fun fallbackToSpecialUse(notif: Notification) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return
        try {
            val safeType = ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            startForeground(NOTIF_ID, notif, safeType)
            currentFgsType = safeType
        } catch (_: Throwable) {
        }
    }

    private fun resetVelocity() {
        latestAx = 0f
        latestAy = 0f
        smoothedAx = 0f
        smoothedAy = 0f
        latestYaw = 0f
        smoothedYaw = 0f
        velXPx = 0f
        velYPx = 0f
        motionEnergy = 0f
        if (::overlayView.isInitialized) {
            overlayView.resetExtrude()
        }
    }

    private fun startRenderLoop() {
        if (renderLoopActive || manualPaused || softPaused) return
        renderLoopActive = true
        lastFrameNanos = 0L
        lastDrawNanos = 0L
        choreographer.removeFrameCallback(frameCallback)
        choreographer.postFrameCallback(frameCallback)
    }

    private fun stopRenderLoop() {
        if (!renderLoopActive) return
        renderLoopActive = false
        choreographer.removeFrameCallback(frameCallback)
    }

    private fun syncRenderLoop() {
        if (manualPaused || softPaused) {
            stopRenderLoop()
            return
        }
        if (patternMode == MotionConfig.PATTERN_RAINDROP || !isSettled) {
            startRenderLoop()
        } else {
            stopRenderLoop()
        }
    }

    private fun stepFrame(frameTimeNanos: Long) {
        if (manualPaused || softPaused || !::overlayView.isInitialized) {
            stopRenderLoop()
            return
        }

        val nowMs = SystemClock.uptimeMillis()
        val dt = if (lastFrameNanos == 0L) {
            0.016f
        } else {
            ((frameTimeNanos - lastFrameNanos) / 1_000_000_000f).coerceIn(0.001f, 0.05f)
        }
        lastFrameNanos = frameTimeNanos

        val rawTargetAx = if (nowMs - lastAccelMs < 150L) latestAx else 0f
        val rawTargetAy = if (nowMs - lastAccelMs < 150L) latestAy else 0f
        val rawTargetYaw = if (nowMs - lastGyroMs < 300L) latestYaw else 0f

        // Low-pass adaptif per profil (Rail lebih ketat untuk meredam getaran lantai kereta)
        val inputSmooth = 1f - exp(-dt * physics.accelSmoothRate)
        smoothedAx += (rawTargetAx - smoothedAx) * inputSmooth
        smoothedAy += (rawTargetAy - smoothedAy) * inputSmooth
        smoothedYaw += (1f - exp(-dt * 8.5f)) * (rawTargetYaw - smoothedYaw)
        if (rawTargetAx == 0f && abs(smoothedAx) < 0.01f) smoothedAx = 0f
        if (rawTargetAy == 0f && abs(smoothedAy) < 0.01f) smoothedAy = 0f
        if (rawTargetYaw == 0f && abs(smoothedYaw) < 0.005f) smoothedYaw = 0f

        val effAx = when {
            smoothedAx > physics.deadzoneX -> smoothedAx - physics.deadzoneX
            smoothedAx < -physics.deadzoneX -> smoothedAx + physics.deadzoneX
            else -> 0f
        }
        val effAy = when {
            smoothedAy > physics.deadzoneY -> smoothedAy - physics.deadzoneY
            smoothedAy < -physics.deadzoneY -> smoothedAy + physics.deadzoneY
            else -> 0f
        }
        val effYaw = when {
            smoothedYaw > physics.deadzoneYaw -> smoothedYaw - physics.deadzoneYaw
            smoothedYaw < -physics.deadzoneYaw -> smoothedYaw + physics.deadzoneYaw
            else -> 0f
        }

        val effMag = sqrt(effAx * effAx * 1.4f + effAy * effAy + effYaw * effYaw * 16f)
        if (effMag > WAKE_EFF_THRESHOLD || abs(effYaw) > 0.03f) {
            val nowElapsed = SystemClock.elapsedRealtime()
            lastMotionMs = nowElapsed
            lastAdaptiveMotionMs = nowElapsed
        }

        val density = resources.displayMetrics.density
        val sensScale = overlayView.getSensitivityScale()
        val maxVelPx = physics.maxSpeedDp * density * sensScale.coerceIn(0.6f, 1.8f)

        if (effAx != 0f || effYaw != 0f) {
            velXPx += ((-effAx) * physics.gainXDp + effYaw * physics.yawGainDp) *
                physics.lateralGainScale * density * dt * sensScale
            isSettled = false
        }
        velXPx = (velXPx * exp(-physics.dampingX * dt)).coerceIn(-maxVelPx, maxVelPx)
        val dxPx = velXPx * dt
        worldOffsetX = wrapMod(worldOffsetX + dxPx, overlayView.getTileW())

        if (effAy != 0f) {
            velYPx += (effAy * physics.gainYDp) *
                physics.longitudinalGainScale * density * dt * sensScale
            isSettled = false
        }
        velYPx = (velYPx * exp(-physics.dampingY * dt)).coerceIn(-maxVelPx * 0.85f, maxVelPx * 0.85f)
        val dyPx = velYPx * dt
        worldOffsetY = wrapMod(worldOffsetY + dyPx, overlayView.getTileH())

        val speedNormX = velXPx / (260f * density)
        val speedNormY = velYPx / (260f * density)
        val velRot = speedNormX * 55f + speedNormY * 22f
        if (abs(velRot) > 0.25f) {
            shapeAngle = (shapeAngle + velRot * dt) % 360f
            dynamicPhase += dt * (1.2f + motionEnergy * 2.2f)
        }

        val targetEnergy = (effMag / 2.6f).coerceIn(0f, 1f)
        val energySpeed = if (targetEnergy > motionEnergy) 14f else 7.5f
        motionEnergy += (dt * energySpeed).coerceAtMost(1f) * (targetEnergy - motionEnergy)

        if (patternMode == MotionConfig.PATTERN_RAINDROP) {
            val moving = motionEnergy > 0.02f ||
                abs(velXPx) > 1.2f * density ||
                abs(velYPx) > 1.2f * density ||
                overlayView.hasActiveExtrude()
            if (moving) {
                lastDrawNanos = frameTimeNanos
                overlayView.stepRintik(
                    dtSec = dt,
                    dxPx = dxPx,
                    dyPx = dyPx,
                    vxPx = velXPx,
                    vyPx = velYPx,
                    energy = motionEnergy,
                    angle = shapeAngle,
                    timeScale = physics.raindropTimeScale * 0.92f,
                    targetCalmDim = 1.0f
                )
            } else {
                val calmElapsedNs = frameTimeNanos - lastDrawNanos
                if (lastDrawNanos == 0L || calmElapsedNs >= 15_500_000L) {
                    val stepDt = if (lastDrawNanos == 0L) {
                        dt
                    } else {
                        (calmElapsedNs / 1_000_000_000f).coerceIn(0.008f, 0.05f)
                    }
                    lastDrawNanos = frameTimeNanos
                    overlayView.stepRintik(
                        dtSec = stepDt,
                        dxPx = 0f,
                        dyPx = 0f,
                        vxPx = 0f,
                        vyPx = 0f,
                        energy = 0f,
                        angle = shapeAngle,
                        timeScale = physics.raindropTimeScale,
                        targetCalmDim = 0.86f
                    )
                }
            }
            if (renderLoopActive) {
                choreographer.postFrameCallback(frameCallback)
            }
            return
        }

        if (effAx == 0f && effAy == 0f && effYaw == 0f &&
            abs(velXPx) < 1.0f * density && abs(velYPx) < 1.0f * density &&
            motionEnergy < 0.004f
        ) {
            velXPx = 0f
            velYPx = 0f
            motionEnergy = 0f
            if (!overlayView.hasActiveExtrude()) {
                if (!isSettled) {
                    isSettled = true
                    overlayView.updateMotion(worldOffsetX, worldOffsetY, 0f, 0f, 0f, 0f, dt, 0f, shapeAngle, dynamicPhase)
                }
                stopRenderLoop()
                return
            }
        }

        overlayView.updateMotion(worldOffsetX, worldOffsetY, dxPx, dyPx, velXPx, velYPx, dt, motionEnergy, shapeAngle, dynamicPhase)
        if (renderLoopActive) {
            choreographer.postFrameCallback(frameCallback)
        }
    }

    private fun loadTuningPreferences() {
        val prefs = getSharedPreferences(MotionConfig.PREFS_NAME, Context.MODE_PRIVATE)
        val settings = MotionConfig.loadAndMigrate(prefs)
        smartPauseEnabled = settings.smartPauseEnabled
        gpsMasterEnabled = settings.gpsMasterEnabled
        smoothnessEnabled = settings.smoothnessEnabled
        edgePillEnabled = settings.edgePillEnabled
        edgePillSide = settings.edgePillSide
        edgePillYPercent = settings.edgePillYPercent
        activePresetId = settings.preset
        patternMode = settings.patternMode
        physics = MotionConfig.physicsForPreset(settings.basePhysics)
    }

    private fun syncGpsPipeline() {
        if (!gpsMasterEnabled) {
            latestGpsStatusNote = ""
            stopGpsPipeline(downgradeFgs = true)
            return
        }

        if (!hasAnyLocationPermission()) {
            latestGpsStatusNote = "Izin lokasi belum diberikan"
            stopGpsPipeline(downgradeFgs = true)
            return
        }
        if (!hasFineLocationPermission()) {
            latestGpsStatusNote = "Butuh izin lokasi presisi (Fine) untuk GPS"
            stopGpsPipeline(downgradeFgs = true)
            return
        }
        if (!isLocationServicesEnabled() || !isGpsProviderEnabled()) {
            latestGpsStatusNote = "GPS perangkat sedang mati"
            stopGpsPipeline(downgradeFgs = true)
            return
        }

        val fgsLocationReady = startOrUpdateForeground(includeLocation = true)
        if (!fgsLocationReady) {
            latestGpsStatusNote = "Buka aplikasi untuk mengaktifkan GPS"
            stopGpsPipeline(downgradeFgs = false)
            return
        }

        latestGpsStatusNote = ""
        isGpsActuallyRunning = true
        if (!gpsTickActive) {
            gpsTickActive = true
            mainHandler.removeCallbacks(gpsTickRunnable)
            mainHandler.postDelayed(gpsTickRunnable, GPS_TICK_MS)
        }
        applyAdaptivePollMode(SystemClock.elapsedRealtime())
    }

    private fun stopGpsPipeline(downgradeFgs: Boolean) {
        gpsTickActive = false
        mainHandler.removeCallbacks(gpsTickRunnable)
        stopLocationUpdates()
        isGpsActuallyRunning = false
        gpsFilter.reset()
        lastSample = GpsSpeedSample(0f, 0f, false, false, -1f, 0L, 0f)
        latestSpeedKmh = 0f
        latestHasFix = false
        latestTunnelHold = false
        latestTripStatus = tripEngine.liveStatus(SystemClock.elapsedRealtime())
        if (downgradeFgs) {
            startOrUpdateForeground(includeLocation = false)
        }
        pushEdgePillState()
    }

    private fun stopLocationUpdates() {
        if (currentPollMode == GpsPollMode.OFF) return
        try {
            locationManager?.removeUpdates(this)
        } catch (_: Throwable) {
        }
        currentPollMode = GpsPollMode.OFF
    }

    private fun desiredPollMode(nowElapsedMs: Long): GpsPollMode {
        if (!isGpsActuallyRunning) return GpsPollMode.OFF
        if (manualPaused) return GpsPollMode.STANDBY
        if (softPaused) return GpsPollMode.IDLE

        val status = tripEngine.liveStatus(nowElapsedMs)
        val recentlyMoved = (nowElapsedMs - lastAdaptiveMotionMs) < MotionConfig.GPS_IDLE_DOWNSHIFT_MS
        val gpsMoving = lastSample.hasFix && (lastSample.speedKmh >= 4.5f || lastSample.isTunnelHold)
        return if (recentlyMoved || gpsMoving || status.isRecording) {
            GpsPollMode.ACTIVE
        } else {
            GpsPollMode.IDLE
        }
    }

    @SuppressLint("MissingPermission")
    private fun applyAdaptivePollMode(nowElapsedMs: Long) {
        val target = desiredPollMode(nowElapsedMs)
        if (target == currentPollMode) return

        val lm = locationManager ?: run {
            currentPollMode = GpsPollMode.OFF
            return
        }
        try {
            lm.removeUpdates(this)
        } catch (_: Throwable) {
        }

        if (target == GpsPollMode.OFF) {
            currentPollMode = GpsPollMode.OFF
            return
        }

        val (intervalMs, minDistM) = when (target) {
            GpsPollMode.ACTIVE -> MotionConfig.GPS_POLL_ACTIVE_MS to MotionConfig.GPS_POLL_ACTIVE_DIST_M
            GpsPollMode.IDLE -> MotionConfig.GPS_POLL_IDLE_MS to MotionConfig.GPS_POLL_IDLE_DIST_M
            GpsPollMode.STANDBY -> MotionConfig.GPS_POLL_STANDBY_MS to MotionConfig.GPS_POLL_STANDBY_DIST_M
            GpsPollMode.OFF -> return
        }

        try {
            lm.requestLocationUpdates(
                LocationManager.GPS_PROVIDER,
                intervalMs,
                minDistM,
                this,
                Looper.getMainLooper()
            )
            currentPollMode = target
        } catch (_: SecurityException) {
            latestGpsStatusNote = "Akses lokasi ditolak sistem"
            currentPollMode = GpsPollMode.OFF
            stopGpsPipeline(downgradeFgs = true)
        } catch (_: Throwable) {
            currentPollMode = GpsPollMode.OFF
        }
    }

    private fun onGpsTick() {
        val nowElapsed = SystemClock.elapsedRealtime()
        val nowWall = System.currentTimeMillis()
        val accelRecent = (nowElapsed - lastAccelMotionElapsedMs) <= ACCEL_TUNNEL_RECENT_MS
        val sample = gpsFilter.evaluate(nowElapsed, accelRecent)
        lastSample = sample

        if (gpsFilter.isKeepingVehicleAlive(sample)) {
            lastMotionMs = nowElapsed
            lastAdaptiveMotionMs = nowElapsed
        }

        if (!manualPaused) {
            val completed = tripEngine.onGpsSample(
                sample = sample,
                gpsAccelTrendMs2 = gpsFilter.gpsAccelTrendMs2,
                presetId = activePresetId,
                enabled = smoothnessEnabled,
                nowWallMs = nowWall,
                nowElapsedMs = nowElapsed
            )
            if (completed != null) {
                TripHistoryStore.saveRecord(this, completed)
                sendTripHistoryUpdated()
            }
        }

        publishTelemetry(sample, nowElapsed)
        applyAdaptivePollMode(nowElapsed)
        pushEdgePillState()
        updateNotificationIfChanged()
    }

    override fun onLocationChanged(location: Location) {
        if (!gpsMasterEnabled || !isGpsActuallyRunning) return
        val nowElapsed = SystemClock.elapsedRealtime()
        val nowWall = System.currentTimeMillis()
        val sample = gpsFilter.onLocation(location, nowElapsed) ?: return
        lastSample = sample

        if (gpsFilter.isKeepingVehicleAlive(sample)) {
            lastMotionMs = nowElapsed
            lastAdaptiveMotionMs = nowElapsed
        }

        // Auto-start hanya saat kecepatan tersaring >= 10 km/jam
        if (sample.speedKmh >= MotionConfig.GPS_AUTO_START_KMH && (softPaused || manualPaused)) {
            manualPaused = false
            isPaused = false
            getSharedPreferences(MotionConfig.PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_PAUSED, false)
                .apply()
            exitSoftPause()
            MotionTileService.requestSync(this)
        }

        if (!manualPaused) {
            val completed = tripEngine.onGpsSample(
                sample = sample,
                gpsAccelTrendMs2 = gpsFilter.gpsAccelTrendMs2,
                presetId = activePresetId,
                enabled = smoothnessEnabled,
                nowWallMs = nowWall,
                nowElapsedMs = nowElapsed
            )
            if (completed != null) {
                TripHistoryStore.saveRecord(this, completed)
                sendTripHistoryUpdated()
            }
        }

        publishTelemetry(sample, nowElapsed)
        applyAdaptivePollMode(nowElapsed)
        pushEdgePillState()
        updateNotificationIfChanged()
    }

    @Deprecated("Deprecated in Java")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}

    override fun onProviderEnabled(provider: String) {
        if (provider == LocationManager.GPS_PROVIDER && gpsMasterEnabled) {
            syncGpsPipeline()
            updateNotificationIfChanged()
        }
    }

    override fun onProviderDisabled(provider: String) {
        if (provider == LocationManager.GPS_PROVIDER) {
            flushTripIfNeeded()
            syncGpsPipeline()
            updateNotificationIfChanged()
        }
    }

    private fun publishTelemetry(sample: GpsSpeedSample, nowElapsed: Long) {
        latestSpeedKmh = if (sample.hasFix) sample.speedKmh else 0f
        latestHasFix = sample.hasFix
        latestTunnelHold = sample.isTunnelHold
        latestTripStatus = tripEngine.liveStatus(nowElapsed)
    }

    private fun pushEdgePillState() {
        if (!::overlayView.isInitialized) return
        val status = latestTripStatus
        val showPill = gpsMasterEnabled && isGpsActuallyRunning && edgePillEnabled && !manualPaused && !softPaused
        overlayView.updateEdgePill(
            visible = showPill,
            side = edgePillSide,
            yPercent = edgePillYPercent,
            hasFix = latestHasFix,
            speedKmh = latestSpeedKmh,
            tunnelHold = latestTunnelHold,
            recording = status?.isRecording == true
        )
    }

    private fun flushTripIfNeeded() {
        val completed = tripEngine.flushIfEligible(
            presetId = activePresetId,
            nowWallMs = System.currentTimeMillis(),
            nowElapsedMs = SystemClock.elapsedRealtime()
        )
        if (completed != null) {
            TripHistoryStore.saveRecord(this, completed)
            sendTripHistoryUpdated()
        }
        latestTripStatus = tripEngine.liveStatus(SystemClock.elapsedRealtime())
    }

    private fun sendTripHistoryUpdated() {
        try {
            sendBroadcast(Intent(MotionConfig.ACTION_TRIP_HISTORY_UPDATED).setPackage(packageName))
        } catch (_: Throwable) {
        }
    }

    private fun applySensorRate(delay: Int) {
        val sensor = accelSensor ?: return
        if (currentSensorDelay == delay) return
        sensorManager.unregisterListener(this)
        sensorManager.registerListener(this, sensor, delay)

        if (delay != SensorManager.SENSOR_DELAY_NORMAL) {
            val grav = gravitySensor
            val gyro = gyroSensor
            if (grav != null) sensorManager.registerListener(this, grav, delay)
            if (gyro != null && (grav != null || usingFallbackAccel)) {
                sensorManager.registerListener(this, gyro, delay)
            }
        } else {
            latestYaw = 0f
            smoothedYaw = 0f
        }
        currentSensorDelay = delay
    }

    private fun checkSmartPause() {
        if (!smartPauseEnabled || manualPaused) return
        val nowElapsed = SystemClock.elapsedRealtime()
        if (isGpsActuallyRunning && gpsFilter.isKeepingVehicleAlive(lastSample)) {
            lastMotionMs = nowElapsed
            return
        }
        val idleMs = nowElapsed - lastMotionMs
        if (idleMs >= AUTO_STOP_MS && !isGpsActuallyRunning) {
            stoppedExplicitly = true
            flushTripIfNeeded()
            getSharedPreferences(MotionConfig.PREFS_NAME, Context.MODE_PRIVATE)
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
        applyAdaptivePollMode(SystemClock.elapsedRealtime())
        pushEdgePillState()
        syncRenderLoop()
        animateFadeTo(0f)
        updateNotificationIfChanged(force = true)
    }

    private fun exitSoftPause() {
        softPaused = false
        val nowElapsed = SystemClock.elapsedRealtime()
        lastMotionMs = nowElapsed
        lastAdaptiveMotionMs = nowElapsed
        isSettled = false
        applySensorRate(ACTIVE_SENSOR_DELAY_US)
        applyAdaptivePollMode(nowElapsed)
        pushEdgePillState()
        syncRenderLoop()
        animateFadeTo(1f)
        updateNotificationIfChanged(force = true)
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
        manager.createNotificationChannel(
            NotificationChannel(
                NOTIF_CHANNEL_ID,
                "TenangdiJalan Overlay",
                NotificationManager.IMPORTANCE_LOW
            )
        )
    }

    private fun resolveNotificationStatusText(): String {
        val recording = latestTripStatus?.isRecording == true
        return when {
            manualPaused && isGpsActuallyRunning -> "Dijeda — GPS standby auto-start"
            manualPaused -> "Dijeda sementara — tap Lanjutkan untuk aktif"
            softPaused && isGpsActuallyRunning -> "Standby auto-start (menunggu gerak)"
            softPaused -> "Mode hemat daya (tidak ada gerak)"
            isGpsActuallyRunning && recording -> "GPS aktif · merekam Smoothness Score"
            isGpsActuallyRunning && latestTunnelHold -> "GPS aktif · estimasi sensor (terowongan)"
            isGpsActuallyRunning -> "Overlay & GPS adaptive berjalan"
            patternMode == MotionConfig.PATTERN_RAINDROP -> "Rintik berirama berjalan (offline sensor)"
            else -> "Dynamic motion cues berjalan (offline sensor)"
        }
    }

    private fun buildForegroundNotification(): Notification {
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val openPi = PendingIntent.getActivity(
            this, REQ_OPEN,
            Intent(this, MainActivity::class.java).apply {
                this.flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            flags
        )
        val pausePi = PendingIntent.getService(
            this, REQ_PAUSE,
            Intent(this, MotionOverlayService::class.java).apply { action = ACTION_TOGGLE_PAUSE },
            flags
        )
        val stopPi = PendingIntent.getService(
            this, REQ_STOP,
            Intent(this, MotionOverlayService::class.java).apply { action = ACTION_STOP_SERVICE },
            flags
        )

        val statusText = resolveNotificationStatusText()
        lastNotificationText = statusText
        val noIcon: Icon? = null

        return Notification.Builder(this, NOTIF_CHANNEL_ID)
            .setContentTitle(if (manualPaused) "TenangdiJalan dijeda" else "TenangdiJalan aktif")
            .setContentText(statusText)
            .setContentIntent(openPi)
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(noIcon, if (manualPaused) "Lanjutkan" else "Jeda", pausePi).build())
            .addAction(Notification.Action.Builder(noIcon, "Matikan", stopPi).build())
            .build()
    }

    private fun updateNotificationIfChanged(force: Boolean = false) {
        val nextText = resolveNotificationStatusText()
        if (!force && nextText == lastNotificationText) return
        try {
            getSystemService(NotificationManager::class.java).notify(NOTIF_ID, buildForegroundNotification())
        } catch (_: SecurityException) {
        }
    }

    private fun postAutoStopNotification() {
        try {
            val notif = Notification.Builder(this, NOTIF_CHANNEL_ID)
                .setContentTitle("TenangdiJalan dijeda otomatis")
                .setContentText("Tidak ada pergerakan terdeteksi selama 15 menit.")
                .setSmallIcon(android.R.drawable.ic_menu_compass)
                .setAutoCancel(true)
                .build()
            getSystemService(NotificationManager::class.java).notify(AUTO_STOP_NOTIF_ID, notif)
        } catch (_: SecurityException) {
        }
    }

    private fun stopForegroundCompat() {
        stopForeground(STOP_FOREGROUND_REMOVE)
        currentFgsType = -1
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (manualPaused) return

        if (event.sensor.type == Sensor.TYPE_GRAVITY) {
            gravX = event.values[0]
            gravY = event.values[1]
            gravZ = event.values[2]
            hasGravity = true
            return
        }

        if (event.sensor.type == Sensor.TYPE_GYROSCOPE) {
            if (!hasGravity) return
            val gLen = sqrt(gravX * gravX + gravY * gravY + gravZ * gravZ)
            if (gLen > 4f) {
                latestYaw =
                    (event.values[0] * gravX + event.values[1] * gravY + event.values[2] * gravZ) / gLen
                lastGyroMs = SystemClock.uptimeMillis()
                if (!softPaused && !renderLoopActive && abs(latestYaw) > physics.deadzoneYaw * 0.8f) {
                    isSettled = false
                    startRenderLoop()
                }
            }
            return
        }

        if (event.sensor.type != accelSensor?.type) return

        val nowMs = SystemClock.uptimeMillis()
        val nowElapsed = SystemClock.elapsedRealtime()
        val rawAx: Float
        val rawAy: Float
        val rawAz: Float
        if (usingFallbackAccel) {
            gravX = 0.90f * gravX + 0.10f * event.values[0]
            gravY = 0.90f * gravY + 0.10f * event.values[1]
            gravZ = 0.90f * gravZ + 0.10f * event.values[2]
            hasGravity = true
            rawAx = event.values[0] - gravX
            rawAy = event.values[1] - gravY
            rawAz = event.values[2] - gravZ
        } else {
            rawAx = event.values[0]
            rawAy = event.values[1]
            rawAz = event.values[2]
        }

        when (getCurrentRotation()) {
            Surface.ROTATION_90 -> { latestAx = -rawAy; latestAy = rawAx }
            Surface.ROTATION_180 -> { latestAx = -rawAx; latestAy = -rawAy }
            Surface.ROTATION_270 -> { latestAx = rawAy; latestAy = -rawAx }
            else -> { latestAx = rawAx; latestAy = rawAy }
        }
        lastAccelMs = nowMs

        // Deteksi getaran kendaraan 3D untuk tunnel hold (tanpa tergantung orientasi holder)
        if (isGpsActuallyRunning) {
            val mag3DSq = rawAx * rawAx + rawAy * rawAy + rawAz * rawAz
            if (mag3DSq >= ACCEL_TUNNEL_MOTION_SQ) {
                lastAccelMotionElapsedMs = nowElapsed
                gpsFilter.noteAccelMotion(nowElapsed)
            }
        }

        val activeYaw = if (!softPaused && (nowMs - lastGyroMs) < 300L) latestYaw else 0f

        if (isGpsActuallyRunning && smoothnessEnabled && !softPaused) {
            tripEngine.onSensorSample(
                linearAx = latestAx,
                linearAy = latestAy,
                yawRadSec = activeYaw,
                gpsAccelTrendMs2 = gpsFilter.gpsAccelTrendMs2,
                nowElapsedMs = nowElapsed
            )
        }

        val effRawAx = when {
            latestAx > physics.deadzoneX -> latestAx - physics.deadzoneX
            latestAx < -physics.deadzoneX -> latestAx + physics.deadzoneX
            else -> 0f
        }
        val effRawAy = when {
            latestAy > physics.deadzoneY -> latestAy - physics.deadzoneY
            latestAy < -physics.deadzoneY -> latestAy + physics.deadzoneY
            else -> 0f
        }
        val effRawYaw = when {
            activeYaw > physics.deadzoneYaw -> activeYaw - physics.deadzoneYaw
            activeYaw < -physics.deadzoneYaw -> activeYaw + physics.deadzoneYaw
            else -> 0f
        }
        val wakeMag = sqrt(effRawAx * effRawAx * 1.4f + effRawAy * effRawAy + effRawYaw * effRawYaw * 16f)

        if (wakeMag > WAKE_EFF_THRESHOLD || abs(effRawYaw) > 0.03f) {
            lastMotionMs = nowElapsed
            lastAdaptiveMotionMs = nowElapsed
            if (softPaused) {
                exitSoftPause()
            } else {
                if (isGpsActuallyRunning && currentPollMode != GpsPollMode.ACTIVE) {
                    applyAdaptivePollMode(nowElapsed)
                }
                if (!renderLoopActive) {
                    isSettled = false
                    startRenderLoop()
                }
            }
        } else if (!softPaused && !renderLoopActive && wakeMag > LOOP_WAKE_THRESHOLD) {
            isSettled = false
            startRenderLoop()
        }
    }

    private fun wrapMod(value: Float, mod: Float): Float {
        if (mod <= 0f) return 0f
        val m = value % mod
        return if (m < 0f) m + mod else m
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    override fun onDestroy() {
        super.onDestroy()
        stopRenderLoop()
        fadeAnimator?.cancel()
        mainHandler.removeCallbacks(smartPauseRunnable)
        flushTripIfNeeded()
        stopGpsPipeline(downgradeFgs = false)
        MainActivity.isRunning = false
        isPaused = false
        latestGpsStatusNote = ""
        if (stoppedExplicitly) {
            getSharedPreferences(MotionConfig.PREFS_NAME, Context.MODE_PRIVATE)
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

    private class RaindropOverlayView(context: Context) : View(context) {
        private val density = resources.displayMetrics.density

        private var statusBarTopPx = dp(38f)
        private var navBarBottomPx = dp(18f)
        private var cutoutLeftPx = 0f
        private var cutoutRightPx = 0f

        private var frameLeft = 0f
        private var frameTop = 0f
        private var frameRight = 0f
        private var frameBottom = 0f
        private var usableW = 0f
        private var usableH = 0f
        private var sideBandW = dp(60f)
        private var horizBandH = dp(74f)
        private var innerGrowBandPx = dp(16f)
        private var sterileCornerRadius = dp(28f)

        private var tileW = RaindropLayout.TILE_W_DP * density
        private var tileH = RaindropLayout.TILE_H_DP * density
        private var lastDensityBuilt = ""
        private var drops: List<RaindropLayout.DropPoint> = emptyList()
        private val rintikEngine = RintikEngine(20261220L)
        private val globalExtrude = SmoothExtrudeState()
        private val evalOut = FloatArray(2)
        private val offsetOut = FloatArray(2)

        private val sterileRect = RectF()
        private val sterilePath = Path()

        private var worldOffsetX = 0f
        private var worldOffsetY = 0f
        private var energy = 0f
        private var shapeAngle = 0f
        private var dynamicPhase = 0f
        private var fadeAlpha = 1f

        private var dotColor = Color.WHITE
        private var isDarkDot = false
        private var sizeScale = 1f
        private var sensitivityScale = 1f
        private var opacityPercent = 68
        private var patternMode = MotionConfig.PATTERN_RAINDROP
        private var areaMode = MotionConfig.AREA_FULL
        private var densityMode = MotionConfig.DENSITY_NORMAL
        private var spreadPercent = MotionConfig.DEFAULT_SPREAD_PERCENT
        private var shapeMode = MotionConfig.SHAPE_CIRCLE
        private var extrudeEnabled = false
        private var extrudeMode = MotionConfig.EXTRUDE_MODE_IMPULSE
        private var extrudeStyle = MotionConfig.EXTRUDE_STYLE_SOLID
        private var extrudeIntensity = 60
        private var extrudeLength = 100
        private var extrudeThickness = 90

        // State Edge Pill ("Stealth Speed")
        private var pillVisible = false
        private var pillSide = MotionConfig.EDGE_PILL_RIGHT
        private var pillYPercent = MotionConfig.DEFAULT_EDGE_PILL_Y
        private var pillHasFix = false
        private var pillSpeedInt = 0
        private var pillTunnelHold = false
        private var pillRecording = false

        private val pillRect = RectF()
        private val pillBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val pillBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = (0.9f * density).coerceAtLeast(1f)
        }
        private val pillDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val pillSpeedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            fontFeatureSettings = "tnum"
        }
        private val pillUnitPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
            textSize = dp(7.2f)
        }

        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = (0.75f * density).coerceAtLeast(1f)
        }
        private val shadowInnerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val shadowOuterPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val extrudePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val shapePath = Path()
        private val shapeRect = RectF()

        init {
            setOnApplyWindowInsetsListener { _, insets ->
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    val statusBars = insets.getInsetsIgnoringVisibility(WindowInsets.Type.statusBars())
                    val navBars = insets.getInsetsIgnoringVisibility(WindowInsets.Type.navigationBars())
                    val cutout = insets.getInsetsIgnoringVisibility(WindowInsets.Type.displayCutout())
                    statusBarTopPx = maxOf(statusBars.top, cutout.top).toFloat()
                    navBarBottomPx = maxOf(navBars.bottom, cutout.bottom).toFloat()
                    cutoutLeftPx = cutout.left.toFloat()
                    cutoutRightPx = cutout.right.toFloat()
                } else {
                    @Suppress("DEPRECATION")
                    val topBase = insets.systemWindowInsetTop
                    @Suppress("DEPRECATION")
                    val botBase = insets.systemWindowInsetBottom
                    val cutout = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) insets.displayCutout else null
                    statusBarTopPx = maxOf(topBase, cutout?.safeInsetTop ?: 0).toFloat()
                    navBarBottomPx = maxOf(botBase, cutout?.safeInsetBottom ?: 0).toFloat()
                    cutoutLeftPx = (cutout?.safeInsetLeft ?: 0).toFloat()
                    cutoutRightPx = (cutout?.safeInsetRight ?: 0).toFloat()
                }
                updateMetrics(width, height)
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
            updateMetrics(w, h)
        }

        private fun updateMetrics(w: Int, h: Int) {
            if (w <= 0 || h <= 0) return
            val isLandscape = w > h

            frameLeft = 0f
            frameRight = w.toFloat()
            frameTop = 0f
            frameBottom = h.toFloat()

            usableW = w.toFloat().coerceAtLeast(dp(120f))
            usableH = h.toFloat().coerceAtLeast(dp(160f))

            tileW = RaindropLayout.TILE_W_DP * density
            tileH = RaindropLayout.TILE_H_DP * density

            val (sidePx, horizPx) = RaindropLayout.computeBandsPx(
                usableW, usableH, isLandscape, spreadPercent, sizeScale, density
            )
            sideBandW = sidePx
            horizBandH = horizPx

            val offscreenPad = dp(500f)
            val sLeft = minOf(frameLeft + sideBandW, (frameLeft + frameRight) * 0.5f - dp(20f))
            val sRight = maxOf(frameRight - sideBandW, (frameLeft + frameRight) * 0.5f + dp(20f))
            val sTop = if (areaMode == MotionConfig.AREA_SIDES) {
                frameTop - offscreenPad
            } else {
                minOf(frameTop + horizBandH, (frameTop + frameBottom) * 0.5f - dp(20f))
            }
            val sBottom = if (areaMode == MotionConfig.AREA_SIDES) {
                frameBottom + offscreenPad
            } else {
                maxOf(frameBottom - horizBandH, (frameTop + frameBottom) * 0.5f + dp(20f))
            }
            sterileRect.set(sLeft, sTop, sRight, sBottom)
            sterileCornerRadius = minOf(
                if (isLandscape) dp(22f) else dp(28f),
                minOf(sterileRect.width(), sterileRect.height()) * 0.4f
            )
            sterilePath.reset()
            sterilePath.addRoundRect(sterileRect, sterileCornerRadius, sterileCornerRadius, Path.Direction.CW)
            innerGrowBandPx = minOf(sideBandW, horizBandH) *
                (0.26f + 0.10f * MotionConfig.spreadFraction(spreadPercent))

            if (lastDensityBuilt != densityMode) {
                drops = RaindropLayout.generateTile(densityMode)
                lastDensityBuilt = densityMode
            }
            rintikEngine.configure(
                frameLeft = frameLeft,
                frameTop = frameTop,
                frameRight = frameRight,
                frameBottom = frameBottom,
                sideBandW = sideBandW,
                horizBandH = horizBandH,
                sterileLeft = sterileRect.left,
                sterileTop = sterileRect.top,
                sterileRight = sterileRect.right,
                sterileBottom = sterileRect.bottom,
                areaMode = areaMode,
                densityMode = densityMode,
                spreadPercent = spreadPercent,
                sizeScale = sizeScale,
                pxPerDp = density
            )
        }

        private fun dp(value: Float): Float = value * density

        private fun wrapMod(value: Float, mod: Float): Float {
            if (mod <= 0f) return 0f
            val m = value % mod
            return if (m < 0f) m + mod else m
        }

        private fun distanceToSterile(px: Float, py: Float): Float {
            val cx = sterileRect.centerX()
            val cy = sterileRect.centerY()
            val hx = sterileRect.width() * 0.5f
            val hy = sterileRect.height() * 0.5f
            val cr = sterileCornerRadius
            val dx = abs(px - cx) - (hx - cr)
            val dy = abs(py - cy) - (hy - cr)
            val outX = maxOf(dx, 0f)
            val outY = maxOf(dy, 0f)
            return sqrt(outX * outX + outY * outY) + minOf(maxOf(dx, dy), 0f) - cr
        }

        private fun statusBarDimFactor(drawX: Float, drawY: Float): Float {
            val inBar = (statusBarTopPx > 0f && drawY < statusBarTopPx) ||
                (cutoutLeftPx > 0f && drawX < cutoutLeftPx) ||
                (cutoutRightPx > 0f && drawX > width - cutoutRightPx)
            return if (inBar) 0.72f else 1.0f
        }

        fun getSensitivityScale(): Float = sensitivityScale
        fun getTileW(): Float = tileW.coerceAtLeast(1f)
        fun getTileH(): Float = tileH.coerceAtLeast(1f)
        fun getFadeAlpha(): Float = fadeAlpha
        fun hasActiveExtrude(): Boolean {
            if (!extrudeEnabled) return false
            val st = if (patternMode == MotionConfig.PATTERN_RAINDROP) rintikEngine.extrudeState else globalExtrude
            return st.energy > 0.008f || st.hasRenderablePath
        }

        fun resetExtrude() {
            globalExtrude.reset()
            rintikEngine.resetExtrudes()
            invalidate()
        }

        fun setFadeAlpha(alpha: Float) {
            fadeAlpha = alpha.coerceIn(0f, 1f)
            invalidate()
        }

        fun updateEdgePill(
            visible: Boolean,
            side: String,
            yPercent: Int,
            hasFix: Boolean,
            speedKmh: Float,
            tunnelHold: Boolean,
            recording: Boolean
        ) {
            val clampedY = yPercent.coerceIn(MotionConfig.MIN_EDGE_PILL_Y, MotionConfig.MAX_EDGE_PILL_Y)
            val roundedSpeed = if (hasFix) speedKmh.roundToInt().coerceIn(0, 199) else 0
            val changed = pillVisible != visible ||
                pillSide != side ||
                pillYPercent != clampedY ||
                pillHasFix != hasFix ||
                pillSpeedInt != roundedSpeed ||
                pillTunnelHold != tunnelHold ||
                pillRecording != recording
            if (!changed) return

            pillVisible = visible
            pillSide = side
            pillYPercent = clampedY
            pillHasFix = hasFix
            pillSpeedInt = roundedSpeed
            pillTunnelHold = tunnelHold
            pillRecording = recording
            invalidate()
        }

        fun reloadPreferences() {
            val prefs = context.getSharedPreferences(MotionConfig.PREFS_NAME, Context.MODE_PRIVATE)
            val s = MotionConfig.loadAndMigrate(prefs)
            dotColor = s.color
            sizeScale = s.size / 100f
            sensitivityScale = s.sensitivity / 100f
            opacityPercent = s.opacity
            patternMode = s.patternMode
            areaMode = s.areaMode
            densityMode = s.densityMode
            spreadPercent = s.spreadPercent
            shapeMode = s.shapeMode
            extrudeEnabled = s.extrudeEnabled
            extrudeMode = s.extrudeMode
            extrudeStyle = s.extrudeStyle
            extrudeIntensity = s.extrudeIntensity
            extrudeLength = s.extrudeLength
            extrudeThickness = s.extrudeThickness
            pillSide = s.edgePillSide
            pillYPercent = s.edgePillYPercent
            if (!extrudeEnabled) {
                globalExtrude.reset()
                rintikEngine.resetExtrudes()
            }
            isDarkDot = Color.luminance(dotColor) < 0.35f
            rintikEngine.updateSizeScale(sizeScale)
            updateMetrics(width, height)
            invalidate()
        }

        fun updateMotion(
            offsetX: Float,
            offsetY: Float,
            dxPx: Float,
            dyPx: Float,
            vxPx: Float,
            vyPx: Float,
            dtSec: Float,
            motionEnergy: Float,
            angle: Float,
            phase: Float
        ) {
            worldOffsetX = offsetX
            worldOffsetY = offsetY
            energy = motionEnergy
            shapeAngle = angle
            dynamicPhase = phase
            SmoothExtrudeRenderer.update(
                state = globalExtrude,
                dxPx = dxPx,
                dyPx = dyPx,
                vxPx = vxPx,
                vyPx = vyPx,
                dtSec = dtSec,
                density = density,
                enabled = extrudeEnabled,
                mode = extrudeMode,
                style = extrudeStyle,
                intensityPercent = extrudeIntensity,
                lengthPercent = extrudeLength,
                thicknessPercent = extrudeThickness
            )
            invalidate()
        }

        fun stepRintik(
            dtSec: Float,
            dxPx: Float,
            dyPx: Float,
            vxPx: Float,
            vyPx: Float,
            energy: Float,
            angle: Float,
            timeScale: Float,
            targetCalmDim: Float
        ) {
            this.energy = energy
            this.shapeAngle = angle
            rintikEngine.step(
                dtSec = dtSec,
                dxPx = dxPx,
                dyPx = dyPx,
                vxPx = vxPx,
                vyPx = vyPx,
                timeScale = timeScale,
                targetCalmDim = targetCalmDim,
                extrudeEnabled = extrudeEnabled,
                extrudeMode = extrudeMode,
                extrudeStyle = extrudeStyle,
                extrudeIntensity = extrudeIntensity,
                extrudeLength = extrudeLength,
                extrudeThickness = extrudeThickness
            )
            invalidate()
        }

        private fun drawEdgePill(canvas: Canvas) {
            if (!pillVisible || fadeAlpha <= 0.01f || width <= 0 || height <= 0) return

            val showDot = pillRecording || pillTunnelHold
            val speedText = if (pillHasFix) pillSpeedInt.toString() else "--"
            val unitText = when {
                !pillHasFix -> "GPS"
                pillTunnelHold -> "est"
                else -> "km/h"
            }

            val pillW = if (pillHasFix && pillSpeedInt >= 100) dp(40f) else dp(35f)
            val pillH = dp(42f)
            val cornerR = dp(12f)

            val pillLeft = if (pillSide == MotionConfig.EDGE_PILL_LEFT) {
                cutoutLeftPx + dp(4f)
            } else {
                width - cutoutRightPx - dp(4f) - pillW
            }

            val safeTop = maxOf(statusBarTopPx + dp(8f), dp(14f))
            val safeBottom = (height - navBarBottomPx - dp(10f) - pillH).coerceAtLeast(safeTop)
            val yFrac = ((pillYPercent - MotionConfig.MIN_EDGE_PILL_Y).toFloat() /
                (MotionConfig.MAX_EDGE_PILL_Y - MotionConfig.MIN_EDGE_PILL_Y).toFloat()).coerceIn(0f, 1f)
            val pillTop = safeTop + (safeBottom - safeTop) * yFrac
            pillRect.set(pillLeft, pillTop, pillLeft + pillW, pillTop + pillH)

            val aFill = (200f * fadeAlpha).roundToInt().coerceIn(0, 255)
            pillBgPaint.color = Color.argb(aFill, 11, 17, 28)
            canvas.drawRoundRect(pillRect, cornerR, cornerR, pillBgPaint)

            if (pillTunnelHold) {
                pillBorderPaint.color = Color.argb((190f * fadeAlpha).roundToInt().coerceIn(0, 255), 245, 176, 65)
            } else {
                pillBorderPaint.color = Color.argb((74f * fadeAlpha).roundToInt().coerceIn(0, 255), 255, 255, 255)
            }
            canvas.drawRoundRect(pillRect, cornerR, cornerR, pillBorderPaint)

            val cx = pillRect.centerX()
            if (showDot) {
                pillDotPaint.color = if (pillTunnelHold) {
                    Color.argb((235f * fadeAlpha).roundToInt().coerceIn(0, 255), 245, 176, 65)
                } else {
                    Color.argb((235f * fadeAlpha).roundToInt().coerceIn(0, 255), 52, 211, 153)
                }
                canvas.drawCircle(cx, pillTop + dp(7f), dp(2.2f), pillDotPaint)
            }

            pillSpeedPaint.textSize = if (pillHasFix && pillSpeedInt >= 100) dp(12f) else dp(13.5f)
            val speedAlphaScale = if (pillHasFix && !pillTunnelHold) 0.96f else 0.74f
            pillSpeedPaint.color = Color.argb((255f * fadeAlpha * speedAlphaScale).roundToInt().coerceIn(0, 255), 241, 245, 249)

            val unitColor = if (pillTunnelHold) {
                Color.argb((220f * fadeAlpha).roundToInt().coerceIn(0, 255), 245, 194, 107)
            } else {
                Color.argb((178f * fadeAlpha).roundToInt().coerceIn(0, 255), 186, 199, 214)
            }
            pillUnitPaint.color = unitColor

            val speedY = if (showDot) pillTop + dp(24.5f) else pillTop + dp(22f)
            val unitY = if (showDot) pillTop + dp(34.5f) else pillTop + dp(32.5f)
            canvas.drawText(speedText, cx, speedY, pillSpeedPaint)
            canvas.drawText(unitText, cx, unitY, pillUnitPaint)
        }

        private fun drawDotShape(
            canvas: Canvas,
            drawX: Float,
            drawY: Float,
            radius: Float,
            dotAlpha: Int,
            shadowRgb: Int,
            rColor: Int,
            gColor: Int,
            bColor: Int,
            shiftY: Float,
            pInner: Float,
            pOuter: Float,
            rot: Float
        ) {
            shadowOuterPaint.color = Color.argb((dotAlpha * 0.16f).toInt(), shadowRgb, shadowRgb, shadowRgb)
            shadowInnerPaint.color = Color.argb((dotAlpha * 0.30f).toInt(), shadowRgb, shadowRgb, shadowRgb)
            haloPaint.color = Color.argb((dotAlpha * 0.24f).toInt(), shadowRgb, shadowRgb, shadowRgb)
            paint.color = Color.argb(dotAlpha, rColor, gColor, bColor)

            if (shapeMode == MotionConfig.SHAPE_CIRCLE) {
                canvas.drawCircle(drawX, drawY + shiftY, radius + pOuter, shadowOuterPaint)
                canvas.drawCircle(drawX, drawY + shiftY, radius + pInner, shadowInnerPaint)
                canvas.drawCircle(drawX, drawY, radius, paint)
                canvas.drawCircle(drawX, drawY, radius, haloPaint)
            } else {
                canvas.save()
                canvas.translate(drawX, drawY)
                canvas.rotate(rot)

                canvas.save()
                canvas.translate(0f, shiftY)
                ShapeRenderer.buildShapePath(shapeMode, radius + pOuter, shapePath, shapeRect)
                canvas.drawPath(shapePath, shadowOuterPaint)
                ShapeRenderer.buildShapePath(shapeMode, radius + pInner, shapePath, shapeRect)
                canvas.drawPath(shapePath, shadowInnerPaint)
                canvas.restore()

                ShapeRenderer.buildShapePath(shapeMode, radius, shapePath, shapeRect)
                canvas.drawPath(shapePath, paint)
                canvas.drawPath(shapePath, haloPaint)
                canvas.restore()
            }
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            if (usableW <= 0f || usableH <= 0f || fadeAlpha <= 0.005f) return

            val baseAlpha = (opacityPercent / 100f * 255f).roundToInt().coerceIn(64, 255)
            val userAlpha = (baseAlpha * fadeAlpha).roundToInt().coerceIn(0, 255)

            if (userAlpha >= 2) {
                val shadowRgb = if (isDarkDot) 255 else 0
                val rColor = Color.red(dotColor)
                val gColor = Color.green(dotColor)
                val bColor = Color.blue(dotColor)

                val effScale = RaindropLayout.effectiveScale(sizeScale)
                val basePx = RaindropLayout.BASE_DOT_DP * density * effScale
                val padScale = effScale.coerceAtMost(1.6f)
                val shadowShiftY = dp(0.5f) * padScale
                val innerPad = dp(0.7f) * padScale
                val outerPad = dp(1.5f) * padScale
                val shapeReach = if (shapeMode == MotionConfig.SHAPE_CIRCLE) 1.0f else 1.24f

                val innerLeft = sterileRect.left + sterileCornerRadius
                val innerRight = sterileRect.right - sterileCornerRadius
                val innerTop = sterileRect.top + sterileCornerRadius
                val innerBottom = sterileRect.bottom - sterileCornerRadius
                val hasInnerReject = innerLeft < innerRight && innerTop < innerBottom
                val wideSpreadFade = spreadPercent >= 75

                canvas.save()
                canvas.clipRect(frameLeft, frameTop, frameRight, frameBottom)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    canvas.clipOutPath(sterilePath)
                } else {
                    @Suppress("DEPRECATION")
                    canvas.clipPath(sterilePath, Region.Op.DIFFERENCE)
                }

                if (patternMode == MotionConfig.PATTERN_RAINDROP) {
                    val boost = dp(energy * 1.1f) * effScale.coerceAtMost(1.6f)
                    val calmDim = rintikEngine.calmDimFactor
                    val clusters = rintikEngine.clusters

                    for (ci in clusters.indices) {
                        val c = clusters[ci]
                        if (c.resting || c.members.isEmpty()) continue
                        val mainFullR = basePx * c.members[0].sizeFactor + boost

                        for (mi in c.members.indices) {
                            val m = c.members[mi]
                            if (!RintikEngine.evaluateMember(c.ageSec, m, evalOut)) continue
                            val lifeAlpha = evalOut[0]
                            val lifeScale = evalOut[1]

                            val memberFullR = basePx * m.sizeFactor + boost
                            RintikEngine.computeMemberOffset(m, mainFullR, memberFullR, density, offsetOut)
                            val drawX = c.xPx + offsetOut[0]
                            val drawY = c.yPx + offsetOut[1]

                            if (hasInnerReject &&
                                drawX > innerLeft && drawX < innerRight &&
                                drawY > innerTop && drawY < innerBottom
                            ) {
                                continue
                            }

                            val sdf = distanceToSterile(drawX, drawY)
                            if (sdf <= 0f) continue

                            val radiusBeforeEdge = memberFullR * lifeScale
                            val growDist = maxOf(innerGrowBandPx, radiusBeforeEdge * shapeReach * 1.15f)
                            val tNorm = (sdf / growDist).coerceIn(0f, 1f)
                            val smoothScale = tNorm * tNorm * (3f - 2f * tNorm)
                            val roundFitScale = (sdf / (radiusBeforeEdge * shapeReach)).coerceIn(0f, 1f)
                            val sterileScale = minOf(smoothScale, roundFitScale)
                            if (sterileScale <= 0.04f) continue

                            val radius = radiusBeforeEdge * sterileScale
                            if (radius < dp(0.4f)) continue

                            val edgeAlpha = if (wideSpreadFade) {
                                smoothScale
                            } else if (sterileScale < 0.35f) {
                                sterileScale / 0.35f
                            } else {
                                1f
                            }
                            val barDim = statusBarDimFactor(drawX, drawY)
                            val dotAlpha = (userAlpha * m.alphaWeight * lifeAlpha * calmDim * edgeAlpha * barDim)
                                .roundToInt()
                                .coerceIn(0, 255)
                            if (dotAlpha < 4) continue

                            val rot = shapeAngle + (m.seed % 360) * 0.25f
                            SmoothExtrudeRenderer.draw(
                                canvas = canvas,
                                paint = extrudePaint,
                                state = rintikEngine.extrudeState,
                                shapeMode = shapeMode,
                                shapePath = shapePath,
                                shapeRect = shapeRect,
                                dotX = drawX,
                                dotY = drawY,
                                dotRadiusPx = radius,
                                dotColorRgb = dotColor,
                                dotAlphaInt = dotAlpha,
                                dotLifeAlpha = lifeAlpha,
                                dotRotDeg = rot,
                                density = density,
                                enabled = extrudeEnabled,
                                style = extrudeStyle,
                                intensityPercent = extrudeIntensity,
                                thicknessPercent = extrudeThickness
                            )

                            val shScale = (sterileScale * lifeScale).coerceIn(0.2f, 1f)
                            drawDotShape(
                                canvas, drawX, drawY, radius, dotAlpha,
                                shadowRgb, rColor, gColor, bColor,
                                shadowShiftY * shScale, innerPad * shScale, outerPad * shScale, rot
                            )
                        }
                    }
                    canvas.restore()
                } else if (drops.isNotEmpty()) {
                    val bleedMargin = dp(20f) * effScale.coerceAtMost(2.5f)
                    val baseOriginX = frameLeft - bleedMargin + wrapMod(worldOffsetX, tileW) - tileW
                    val baseOriginY = frameTop - bleedMargin + wrapMod(worldOffsetY, tileH) - tileH
                    val txCount = ceil((usableW + bleedMargin * 2f) / tileW).toInt() + 2
                    val tyCount = ceil((usableH + bleedMargin * 2f) / tileH).toInt() + 2

                    for (ty in 0 until tyCount) {
                        val tileY = baseOriginY + ty * tileH
                        for (tx in 0 until txCount) {
                            val tileX = baseOriginX + tx * tileW
                            for (i in drops.indices) {
                                val p = drops[i]
                                val drawX = tileX + p.u * tileW + dp(2.4f) * sin(dynamicPhase * 0.85f + p.seed * 1.13f)
                                val drawY = tileY + p.v * tileH + dp(2.4f) * cos(dynamicPhase * 0.8f + p.seed * 1.47f)

                                if (drawX < frameLeft - bleedMargin || drawX > frameRight + bleedMargin ||
                                    drawY < frameTop - bleedMargin || drawY > frameBottom + bleedMargin
                                ) {
                                    continue
                                }
                                if (hasInnerReject &&
                                    drawX > innerLeft && drawX < innerRight &&
                                    drawY > innerTop && drawY < innerBottom
                                ) {
                                    continue
                                }

                                val sdf = distanceToSterile(drawX, drawY)
                                if (sdf <= 0f) continue

                                val dynScale = 0.90f + 0.20f * sin(dynamicPhase + p.seed * 1.37f)
                                val boost = dp(energy * 1.4f) * effScale.coerceAtMost(1.8f)
                                val fullRadius = basePx * p.sizeFactor * dynScale + boost
                                if (fullRadius < dp(0.45f)) continue

                                val growDist = maxOf(innerGrowBandPx, fullRadius * shapeReach * 1.15f)
                                val tNorm = (sdf / growDist).coerceIn(0f, 1f)
                                val smoothScale = tNorm * tNorm * (3f - 2f * tNorm)
                                val roundFitScale = (sdf / (fullRadius * shapeReach)).coerceIn(0f, 1f)
                                val sterileScale = minOf(smoothScale, roundFitScale)
                                if (sterileScale <= 0.04f) continue

                                val radius = fullRadius * sterileScale
                                if (radius < dp(0.4f)) continue

                                val edgeAlpha = if (wideSpreadFade) {
                                    smoothScale
                                } else if (sterileScale < 0.35f) {
                                    sterileScale / 0.35f
                                } else {
                                    1f
                                }
                                val barDim = statusBarDimFactor(drawX, drawY)
                                val dotAlpha = (userAlpha * p.alphaFactor * edgeAlpha * barDim)
                                    .roundToInt()
                                    .coerceIn(0, 255)
                                if (dotAlpha < 4) continue

                                val rot = shapeAngle + (p.seed % 360) * 0.25f + p.seed * 6f
                                SmoothExtrudeRenderer.draw(
                                    canvas = canvas,
                                    paint = extrudePaint,
                                    state = globalExtrude,
                                    shapeMode = shapeMode,
                                    shapePath = shapePath,
                                    shapeRect = shapeRect,
                                    dotX = drawX,
                                    dotY = drawY,
                                    dotRadiusPx = radius,
                                    dotColorRgb = dotColor,
                                    dotAlphaInt = dotAlpha,
                                    dotLifeAlpha = 1f,
                                    dotRotDeg = rot,
                                    density = density,
                                    enabled = extrudeEnabled,
                                    style = extrudeStyle,
                                    intensityPercent = extrudeIntensity,
                                    thicknessPercent = extrudeThickness
                                )

                                val shScale = sterileScale.coerceIn(0.2f, 1f)
                                drawDotShape(
                                    canvas, drawX, drawY, radius, dotAlpha,
                                    shadowRgb, rColor, gColor, bColor,
                                    shadowShiftY * shScale, innerPad * shScale, outerPad * shScale, rot
                                )
                            }
                        }
                    }
                    canvas.restore()
                } else {
                    canvas.restore()
                }
            }

            // Edge Pill digambar di atas dots agar tetap terbaca bersih di semua warna RGB
            drawEdgePill(canvas)
        }
    }
}
