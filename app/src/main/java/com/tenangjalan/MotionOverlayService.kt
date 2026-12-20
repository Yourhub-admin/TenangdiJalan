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
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Region
import android.graphics.Shader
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
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

internal class ExtrudeState {
    var smoothVx: Float = 0f
    var smoothVy: Float = 0f
    var velocityInitialized: Boolean = false
    var energy: Float = 0f
    var lastDirX: Float = 0f
    var lastDirY: Float = 0f

    fun reset() {
        smoothVx = 0f
        smoothVy = 0f
        velocityInitialized = false
        energy = 0f
        lastDirX = 0f
        lastDirY = 0f
    }
}

internal object ExtrudeRenderer {
    fun update(
        state: ExtrudeState,
        vxPx: Float,
        vyPx: Float,
        dtSec: Float,
        density: Float,
        enabled: Boolean,
        mode: String
    ) {
        val dt = dtSec.coerceIn(0.001f, 0.05f)
        val safeDensity = density.coerceAtLeast(0.08f)
        val speed = hypot(vxPx, vyPx)

        if (!state.velocityInitialized) {
            state.smoothVx = vxPx
            state.smoothVy = vyPx
            state.velocityInitialized = true
        }

        val dvx = vxPx - state.smoothVx
        val dvy = vyPx - state.smoothVy
        val impulseMag = hypot(dvx, dvy)

        // Memori baseline ~450 ms supaya gas/rem atau belok halus pun tetap kebaca nyata
        val baselineAlpha = 1f - exp(-dt * 2.2f)
        state.smoothVx += dvx * baselineAlpha
        state.smoothVy += dvy * baselineAlpha

        // Arah tetap update mulus bahkan saat pergerakan lambat
        if (speed > 4f * safeDensity) {
            val inv = 1f / speed
            state.lastDirX = vxPx * inv
            state.lastDirY = vyPx * inv
        } else if (state.lastDirX == 0f && state.lastDirY == 0f && impulseMag > 1f) {
            val inv = 1f / impulseMag
            state.lastDirX = dvx * inv
            state.lastDirY = dvy * inv
        }

        val rawEnergy = if (mode == MotionOverlayService.EXTRUDE_MODE_SPEED) {
            val thresholdPx = 10f * safeDensity
            val maxSpeedPx = 190f * safeDensity
            ((speed - thresholdPx) / (maxSpeedPx - thresholdPx)).coerceIn(0f, 1f)
        } else {
            val impulseThresholdPx = 8f * safeDensity
            val impulseMaxPx = 115f * safeDensity
            ((impulseMag - impulseThresholdPx) / (impulseMaxPx - impulseThresholdPx)).coerceIn(0f, 1f)
        }

        // Kurva sub-linear lembut: gerak lambat–sedang sudah muncul ekor jelas tanpa harus ngebut brutal
        val targetEnergy = if (enabled) rawEnergy.pow(0.75f) else 0f

        // Attack sigap, release halus (~150-220 ms) agar meluncur mulus dan tidak putus patah
        val attackRate = if (mode == MotionOverlayService.EXTRUDE_MODE_IMPULSE) 20f else 16f
        val releaseRate = if (mode == MotionOverlayService.EXTRUDE_MODE_IMPULSE) 12f else 10f
        val rate = if (targetEnergy > state.energy) attackRate else releaseRate

        val smooth = 1f - exp(-dt * rate)
        state.energy += (targetEnergy - state.energy) * smooth
        if (state.energy < 0.01f) state.energy = 0f
    }
}

internal class ExtrudeTrailRenderer {
    private var hasShader = false
    private var cachedColor = 0
    private var unitShader: LinearGradient? = null

    // Bentuk comet meruncing di ruang satuan (pangkal di x=0, ujung di x=-1) — nol alokasi tiap frame
    private val unitTrailPath = Path().apply {
        moveTo(0f, -1f)
        quadTo(-0.38f, -0.78f, -1.0f, -0.06f)
        lineTo(-1.0f, 0.06f)
        quadTo(-0.38f, 0.78f, 0f, 1f)
        close()
    }

    private fun ensureShader(dotColorRgb: Int): LinearGradient {
        if (!hasShader || cachedColor != dotColorRgb || unitShader == null) {
            val r = Color.red(dotColorRgb)
            val g = Color.green(dotColorRgb)
            val b = Color.blue(dotColorRgb)
            unitShader = LinearGradient(
                0f, 0f, -1f, 0f,
                intArrayOf(
                    Color.argb(255, r, g, b),
                    Color.argb(158, r, g, b),
                    Color.argb(52, r, g, b),
                    Color.argb(0, r, g, b)
                ),
                floatArrayOf(0f, 0.32f, 0.68f, 1f),
                Shader.TileMode.CLAMP
            )
            cachedColor = dotColorRgb
            hasShader = true
        }
        return unitShader!!
    }

    fun draw(
        canvas: Canvas,
        paint: Paint,
        state: ExtrudeState,
        dotX: Float,
        dotY: Float,
        dotRadiusPx: Float,
        dotColorRgb: Int,
        dotAlphaInt: Int,
        dotLifeAlpha: Float,
        density: Float,
        enabled: Boolean,
        intensityPercent: Int
    ) {
        if (!enabled || state.energy <= 0.01f || dotAlphaInt < 4) return
        if (state.lastDirX == 0f && state.lastDirY == 0f) return

        val safeDensity = density.coerceAtLeast(0.08f)
        val intensity = intensityPercent.coerceIn(
            MotionOverlayService.MIN_EXTRUDE_INTENSITY,
            MotionOverlayService.MAX_EXTRUDE_INTENSITY
        ) / 100f

        // Panjang maks 62 dp pada 100% (dan ikut proporsional kalau ukuran dot diperbesar)
        val baseMaxTailPx = maxOf(
            (16f + 46f * intensity) * safeDensity,
            dotRadiusPx * (3.2f + 7.5f * intensity)
        )
        val lenEnergy = state.energy.pow(0.80f)
        val tailLenPx = lenEnergy * baseMaxTailPx
        if (tailLenPx <= 1.0f * safeDensity) return

        val life = dotLifeAlpha.coerceIn(0f, 1f)
        val lifeFade = life * life

        val dotAlphaNorm = (dotAlphaInt / 255f).coerceIn(0f, 1f)
        // Pangkal ekor 25%–72% dari alpha dot, lalu meluruh mulus lewat gradient ke 0%
        val maxBaseRatio = 0.20f + 0.52f * intensity
        val alphaEnergy = state.energy.pow(0.55f)
        val nearAlphaF = (dotAlphaNorm * maxBaseRatio * alphaEnergy * lifeFade)
            .coerceIn(0f, dotAlphaNorm * 0.74f)
        val nearAlphaInt = (nearAlphaF * 255f).roundToInt().coerceIn(0, 255)
        if (nearAlphaInt <= 2) return

        // Mulai di 0.56r agar nempel pas di sisi belakang dot tanpa celah & minim double-alpha
        val startOffset = dotRadiusPx * 0.56f
        val startX = dotX - state.lastDirX * startOffset
        val startY = dotY - state.lastDirY * startOffset
        val headHalfW = (dotRadiusPx * (0.68f + 0.16f * intensity)).coerceAtLeast(0.75f * safeDensity)
        val angleDeg = Math.toDegrees(atan2(state.lastDirY.toDouble(), state.lastDirX.toDouble())).toFloat()

        paint.style = Paint.Style.FILL
        paint.shader = ensureShader(dotColorRgb)
        paint.alpha = nearAlphaInt

        canvas.save()
        canvas.translate(startX, startY)
        canvas.rotate(angleDeg)
        canvas.scale(tailLenPx, headHalfW)
        canvas.drawPath(unitTrailPath, paint)
        canvas.restore()
    }
}

internal object RaindropLayout {
    const val TILE_W_DP = 420f
    const val TILE_H_DP = 480f
    const val BASE_DOT_DP = 2.45f

    data class DropPoint(
        val u: Float,
        val v: Float,
        val sizeFactor: Float,
        val alphaFactor: Float,
        val seed: Int
    )

    fun effectiveScale(sizeScale: Float): Float {
        val clamped = sizeScale.coerceIn(0.4f, 5.0f)
        return if (clamped <= 1.5f) clamped else 1.5f + (clamped - 1.5f) * 0.42f
    }

    fun spreadDensityMultiplier(spreadMode: String): Float = when (spreadMode) {
        MotionOverlayService.SIDE_COUNT_ONE -> 1.0f
        MotionOverlayService.SIDE_COUNT_AUTO -> 2.2f
        else -> 1.55f
    }

    fun computeBandsPx(
        usableW: Float,
        usableH: Float,
        isLandscape: Boolean,
        spreadMode: String,
        sizeScale: Float,
        pxPerDp: Float
    ): Pair<Float, Float> {
        val eff = effectiveScale(sizeScale)
        val extraDp = (eff - 1.5f).coerceAtLeast(0f) * 3.5f

        val sideFrac: Float
        val horizFrac: Float
        val minSideDp: Float
        val minHorizDp: Float
        val maxSideFrac: Float
        val maxHorizFrac: Float

        if (isLandscape) {
            when (spreadMode) {
                MotionOverlayService.SIDE_COUNT_ONE -> {
                    sideFrac = 0.075f; horizFrac = 0.10f
                    minSideDp = 34f; minHorizDp = 30f
                }
                MotionOverlayService.SIDE_COUNT_AUTO -> {
                    sideFrac = 0.265f; horizFrac = 0.275f
                    minSideDp = 110f; minHorizDp = 76f
                }
                else -> {
                    sideFrac = 0.155f; horizFrac = 0.185f
                    minSideDp = 68f; minHorizDp = 50f
                }
            }
            maxSideFrac = 0.31f
            maxHorizFrac = 0.33f
        } else {
            when (spreadMode) {
                MotionOverlayService.SIDE_COUNT_ONE -> {
                    sideFrac = 0.085f; horizFrac = 0.072f
                    minSideDp = 30f; minHorizDp = 42f
                }
                MotionOverlayService.SIDE_COUNT_AUTO -> {
                    sideFrac = 0.305f; horizFrac = 0.185f
                    minSideDp = 96f; minHorizDp = 108f
                }
                else -> {
                    sideFrac = 0.185f; horizFrac = 0.120f
                    minSideDp = 60f; minHorizDp = 74f
                }
            }
            maxSideFrac = 0.35f
            maxHorizFrac = 0.23f
        }

        val sidePx = (usableW * sideFrac + extraDp * pxPerDp)
            .coerceAtLeast(minSideDp * pxPerDp)
            .coerceAtMost(usableW * maxSideFrac)
        val horizPx = (usableH * horizFrac + extraDp * 0.7f * pxPerDp)
            .coerceAtLeast(minHorizDp * pxPerDp)
            .coerceAtMost(usableH * maxHorizFrac)
        return sidePx to horizPx
    }

    fun generateTile(densityMode: String): List<DropPoint> {
        val (targetCount, minBaseDp, gapPerSizeDp, maxAttempts, seedKey) = when (densityMode) {
            MotionOverlayService.DENSITY_LOW -> Params(28, 42f, 10f, 1800, 11L)
            MotionOverlayService.DENSITY_HIGH -> Params(64, 27f, 8f, 3400, 37L)
            else -> Params(44, 33f, 9f, 2600, 23L)
        }

        val rng = Random(20261220L + seedKey * 997L)
        val placed = ArrayList<Placed>(targetCount)
        var attempts = 0

        while (placed.size < targetCount && attempts < maxAttempts) {
            attempts++
            val x = rng.nextFloat() * TILE_W_DP
            val y = rng.nextFloat() * TILE_H_DP
            val roll = rng.nextFloat()
            val sFactor = when {
                roll < 0.44f -> 0.42f + rng.nextFloat() * 0.24f
                roll < 0.85f -> 0.68f + rng.nextFloat() * 0.34f
                else -> 1.04f + rng.nextFloat() * 0.34f
            }

            var ok = true
            for (i in placed.indices) {
                val other = placed[i]
                var dx = abs(x - other.x)
                if (dx > TILE_W_DP * 0.5f) dx = TILE_W_DP - dx
                var dy = abs(y - other.y)
                if (dy > TILE_H_DP * 0.5f) dy = TILE_H_DP - dy
                val req = minBaseDp * 0.72f + (sFactor + other.sFactor) * gapPerSizeDp
                if (dx * dx + dy * dy < req * req) {
                    ok = false
                    break
                }
            }
            if (!ok) continue

            val aFactor = (0.48f + (sFactor - 0.42f) / 0.96f * 0.52f).coerceIn(0.46f, 1.0f)
            placed.add(Placed(x, y, sFactor, aFactor, rng.nextInt(1, 10_000)))
        }

        return placed.map { p ->
            DropPoint(
                u = p.x / TILE_W_DP,
                v = p.y / TILE_H_DP,
                sizeFactor = p.sFactor,
                alphaFactor = p.aFactor,
                seed = p.seed
            )
        }
    }

    private data class Params(
        val targetCount: Int,
        val minBaseDp: Float,
        val gapPerSizeDp: Float,
        val maxAttempts: Int,
        val seedKey: Long
    )

    private class Placed(
        val x: Float,
        val y: Float,
        val sFactor: Float,
        val aFactor: Float,
        val seed: Int
    )
}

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
    val extrudeState = ExtrudeState()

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
    private var areaMode = MotionOverlayService.AREA_NO_TOP
    private var densityMode = MotionOverlayService.DENSITY_NORMAL
    private var spreadMode = MotionOverlayService.SIDE_COUNT_TWO
    private var pxPerDp = 1f
    private var sizeScale = 1f

    private var configured = false
    private var lastArea = ""
    private var lastDensity = ""
    private var lastSpread = ""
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
        spreadMode: String,
        sizeScale: Float,
        pxPerDp: Float
    ) {
        val w = (frameRight - frameLeft).coerceAtLeast(0f)
        val h = (frameBottom - frameTop).coerceAtLeast(0f)
        if (w <= 1f || h <= 1f || pxPerDp <= 0.01f) return

        val needReseed = !configured ||
            lastArea != areaMode ||
            lastDensity != densityMode ||
            lastSpread != spreadMode ||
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
        this.spreadMode = spreadMode
        this.sizeScale = sizeScale
        this.pxPerDp = pxPerDp

        if (needReseed) {
            lastArea = areaMode
            lastDensity = densityMode
            lastSpread = spreadMode
            lastW = w
            lastH = h
            configured = true
            reseed()
        }
    }

    private fun targetClusterCount(): Int {
        val base = when (densityMode) {
            MotionOverlayService.DENSITY_LOW -> 9
            MotionOverlayService.DENSITY_HIGH -> 20
            else -> 14
        }
        val areaFactor = when (areaMode) {
            MotionOverlayService.AREA_SIDES -> 0.65f
            MotionOverlayService.AREA_NO_TOP -> 0.82f
            else -> 1.0f
        }
        val spreadFactor = RaindropLayout.spreadDensityMultiplier(spreadMode)
        return (base * areaFactor * spreadFactor).roundToInt().coerceIn(4, 40)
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
        extrudeMode: String
    ) {
        if (!configured || clusters.isEmpty()) return
        val dt = dtSec.coerceIn(0.001f, 0.1f)
        calmDimFactor += (1f - exp(-2.5f * dt)) * (targetCalmDim - calmDimFactor)

        // Update extrude sekali per frame (bukan per cluster) biar hemat CPU & seragam
        ExtrudeRenderer.update(
            state = extrudeState,
            vxPx = vxPx,
            vyPx = vyPx,
            dtSec = dt,
            density = pxPerDp,
            enabled = extrudeEnabled,
            mode = extrudeMode
        )

        val eff = RaindropLayout.effectiveScale(sizeScale)
        val wrapPad = (18f + 5.5f * eff) * pxPerDp
        val outerL = frameLeft - wrapPad
        val outerR = frameRight + wrapPad
        val outerT = frameTop - wrapPad
        val outerB = frameBottom + wrapPad
        val spanX = (outerR - outerL).coerceAtLeast(1f)
        val spanY = (outerB - outerT).coerceAtLeast(1f)

        val hasTopBand = areaMode == MotionOverlayService.AREA_FULL
        val hasBottomBand = areaMode != MotionOverlayService.AREA_SIDES
        val canWrapSterileX = (sRight - sLeft) > 2f * wrapPad + 4f * pxPerDp
        val canWrapSterileY = hasTopBand && hasBottomBand && (sBottom - sTop) > 2f * wrapPad + 4f * pxPerDp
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
                if (inSterileX) {
                    if (canWrapSterileY) {
                        if (dyPx > 0f && c.yPx > sTop + wrapPad && c.yPx <= sterileMidY) {
                            c.yPx = sBottom - wrapPad
                        } else if (dyPx < 0f && c.yPx < sBottom - wrapPad && c.yPx > sterileMidY) {
                            c.yPx = sTop + wrapPad
                        }
                    } else if (areaMode == MotionOverlayService.AREA_NO_TOP && hasBottomBand) {
                        if (dyPx < 0f && c.yPx < sBottom - wrapPad) {
                            c.yPx = outerB - 2f * pxPerDp
                        } else if (dyPx > 0f && c.yPx > outerB) {
                            c.yPx = sBottom + 2f * pxPerDp
                        }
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

        val midMinX = frameLeft + sideBandW + 4f * pxPerDp
        val midMaxX = frameRight - sideBandW - 4f * pxPerDp
        if (midMaxX > midMinX + 8f * pxPerDp) {
            if (areaMode == MotionOverlayService.AREA_FULL) {
                val tMinY = frameTop + padTopY
                val tMaxY = (frameTop + horizBandH - minOf(6f * pxPerDp, horizBandH * 0.25f))
                    .coerceAtLeast(tMinY + 1f)
                list.add(BandRect(midMinX, tMinY, midMaxX, tMaxY))
            }
            if (areaMode != MotionOverlayService.AREA_SIDES) {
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
        const val KEY_EXTRUDE_ENABLED = "extrude_enabled"
        const val KEY_EXTRUDE_MODE = "extrude_mode"
        const val KEY_EXTRUDE_INTENSITY = "extrude_intensity"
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
        const val PATTERN_RAINDROP = "rintik"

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

        const val EXTRUDE_MODE_IMPULSE = "impulse"
        const val EXTRUDE_MODE_SPEED = "speed"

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
        private const val WAKE_EFF_THRESHOLD = 0.055f
        private const val LOOP_WAKE_THRESHOLD = 0.025f
        private const val AUTO_START_SPEED_KMH = 10f

        const val MIN_OPACITY = 25
        const val MAX_OPACITY = 100
        const val MIN_DOT_SIZE = 40
        const val MAX_DOT_SIZE = 500
        const val MIN_EXTRUDE_INTENSITY = 10
        const val MAX_EXTRUDE_INTENSITY = 100

        @Volatile
        var isPaused: Boolean = false
    }

    private lateinit var windowManager: WindowManager
    private lateinit var overlayView: RaindropOverlayView
    private lateinit var sensorManager: SensorManager
    private var locationManager: LocationManager? = null
    private var isGpsMonitoring = false

    private var accelSensor: Sensor? = null
    private var gravitySensor: Sensor? = null
    private var gyroSensor: Sensor? = null
    private var usingFallbackAccel = false
    private var currentSensorDelay = -1

    private var gravX = 0f
    private var gravY = 0f
    private var gravZ = 0f
    private var hasGravity = false

    // Sample sensor terbaru — diintegrasikan di loop Choreographer agar sinkron native 60/90/120 Hz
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
    private var patternMode = PATTERN_REGULAR

    private var lastMotionMs = 0L
    private var isSettled = false
    private var manualPaused = false
    private var softPaused = false
    private var stoppedExplicitly = false

    private val mainHandler = Handler(Looper.getMainLooper())
    private val choreographer: Choreographer by lazy { Choreographer.getInstance() }
    private var fadeAnimator: ValueAnimator? = null

    private var renderLoopActive = false
    private var lastFrameNanos = 0L
    private var lastDrawNanos = 0L

    private val smartPauseRunnable = object : Runnable {
        override fun run() {
            checkSmartPause()
            mainHandler.postDelayed(this, SMART_CHECK_MS)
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
            loadTuningPreferences()
            updateAutoStartMonitor()
            if (::overlayView.isInitialized) {
                overlayView.reloadPreferences()
                worldOffsetX = wrapMod(worldOffsetX, overlayView.getTileW())
                worldOffsetY = wrapMod(worldOffsetY, overlayView.getTileH())
                isSettled = false
                if (!manualPaused && softPaused) {
                    exitSoftPause()
                } else {
                    lastMotionMs = SystemClock.elapsedRealtime()
                    overlayView.updateMotion(
                        worldOffsetX,
                        worldOffsetY,
                        velXPx,
                        velYPx,
                        0.016f,
                        motionEnergy,
                        shapeAngle,
                        dynamicPhase
                    )
                }
            }
            syncRenderLoop()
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
        overlayView = RaindropOverlayView(this).apply {
            fitsSystemWindows = false
        }
        loadTuningPreferences()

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
        syncRenderLoop()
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
                    isSettled = false
                    applySensorRate(SensorManager.SENSOR_DELAY_GAME)
                    animateFadeTo(1f)
                }
                updateAutoStartMonitor()
                syncRenderLoop()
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
                syncRenderLoop()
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
                syncRenderLoop()
                animateFadeTo(1f)
                updateNotification()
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
        if (patternMode == PATTERN_RAINDROP || !isSettled) {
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

        // Interpolasi sampel sensor (~50Hz) ke setiap frame vsync (60/90/120Hz) agar gerak licin
        val inputSmooth = 1f - exp(-dt * 24f)
        smoothedAx += (rawTargetAx - smoothedAx) * inputSmooth
        smoothedAy += (rawTargetAy - smoothedAy) * inputSmooth
        smoothedYaw += (1f - exp(-dt * 8.0f)) * (rawTargetYaw - smoothedYaw)
        if (rawTargetAx == 0f && abs(smoothedAx) < 0.01f) smoothedAx = 0f
        if (rawTargetAy == 0f && abs(smoothedAy) < 0.01f) smoothedAy = 0f
        if (rawTargetYaw == 0f && abs(smoothedYaw) < 0.005f) smoothedYaw = 0f

        val effAx = when {
            smoothedAx > deadzoneX -> smoothedAx - deadzoneX
            smoothedAx < -deadzoneX -> smoothedAx + deadzoneX
            else -> 0f
        }
        val effAy = when {
            smoothedAy > deadzoneY -> smoothedAy - deadzoneY
            smoothedAy < -deadzoneY -> smoothedAy + deadzoneY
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
        }

        val density = resources.displayMetrics.density
        val sensScale = overlayView.getSensitivityScale()
        val maxVelPx = maxSpeedDp * density * sensScale.coerceIn(0.6f, 1.8f)

        if (effAx != 0f || effYaw != 0f) {
            velXPx += ((-effAx) * gainXDp + effYaw * yawGainDp) * density * dt * sensScale
            isSettled = false
        }
        velXPx = (velXPx * exp(-dampingX * dt)).coerceIn(-maxVelPx, maxVelPx)
        val dxPx = velXPx * dt
        worldOffsetX = wrapMod(worldOffsetX + dxPx, overlayView.getTileW())

        if (effAy != 0f) {
            velYPx += (effAy * gainYDp) * density * dt * sensScale
            isSettled = false
        }
        velYPx = (velYPx * exp(-dampingY * dt)).coerceIn(-maxVelPx * 0.85f, maxVelPx * 0.85f)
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

        if (patternMode == PATTERN_RAINDROP) {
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
                    timeScale = 0.88f,
                    targetCalmDim = 1.0f
                )
            } else {
                // Saat diam penuh tetap ~60Hz mulus (bukan 30fps!), hemat baterai di layar 120Hz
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
                        timeScale = 1.0f,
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
            motionEnergy < 0.004f &&
            !overlayView.hasActiveExtrude()
        ) {
            velXPx = 0f
            velYPx = 0f
            motionEnergy = 0f
            if (!isSettled) {
                isSettled = true
                overlayView.updateMotion(worldOffsetX, worldOffsetY, 0f, 0f, dt, 0f, shapeAngle, dynamicPhase)
            }
            stopRenderLoop()
            return
        }

        overlayView.updateMotion(worldOffsetX, worldOffsetY, velXPx, velYPx, dt, motionEnergy, shapeAngle, dynamicPhase)
        if (renderLoopActive) {
            choreographer.postFrameCallback(frameCallback)
        }
    }

    private fun loadTuningPreferences() {
        val prefs = getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE)
        smartPauseEnabled = prefs.getBoolean(KEY_SMART_PAUSE, true)
        autoStartEnabled = prefs.getBoolean(KEY_AUTO_START, false)
        patternMode = prefs.getString(KEY_PATTERN, PATTERN_REGULAR) ?: PATTERN_REGULAR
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
        if (location.speed * 3.6f >= AUTO_START_SPEED_KMH && (softPaused || manualPaused)) {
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

        if (delay == SensorManager.SENSOR_DELAY_GAME) {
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
        syncRenderLoop()
        animateFadeTo(0f)
        updateNotification()
    }

    private fun exitSoftPause() {
        softPaused = false
        lastMotionMs = SystemClock.elapsedRealtime()
        isSettled = false
        applySensorRate(SensorManager.SENSOR_DELAY_GAME)
        updateAutoStartMonitor()
        syncRenderLoop()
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
        manager.createNotificationChannel(
            NotificationChannel(
                NOTIF_CHANNEL_ID,
                "TenangdiJalan Overlay",
                NotificationManager.IMPORTANCE_LOW
            )
        )
    }

    private fun buildForegroundNotification(): Notification {
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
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

        val statusText = when {
            manualPaused && autoStartEnabled -> "Dijeda — auto-start memantau kendaraan"
            manualPaused -> "Dijeda sementara — tap Lanjutkan untuk aktif"
            softPaused && autoStartEnabled -> "Standby auto-start (menunggu gerak)"
            softPaused -> "Mode hemat daya (tidak ada gerak)"
            patternMode == PATTERN_RAINDROP -> "Rintik berirama berjalan di tepi layar"
            else -> "Rintik motion cues berjalan di tepi layar"
        }
        val noIcon: Icon? = null

        return Notification.Builder(this, NOTIF_CHANNEL_ID)
            .setContentTitle(if (manualPaused) "TenangdiJalan dijeda" else "TenangdiJalan aktif")
            .setContentText(statusText)
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(noIcon, if (manualPaused) "Lanjutkan" else "Jeda", pausePi).build())
            .addAction(Notification.Action.Builder(noIcon, "Matikan", stopPi).build())
            .build()
    }

    private fun updateNotification() {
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
                if (!softPaused && !renderLoopActive && abs(latestYaw) > deadzoneYaw * 0.8f) {
                    isSettled = false
                    startRenderLoop()
                }
            }
            return
        }

        if (event.sensor.type != accelSensor?.type) return

        val nowMs = SystemClock.uptimeMillis()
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

        when (getCurrentRotation()) {
            Surface.ROTATION_90 -> { latestAx = -rawAy; latestAy = rawAx }
            Surface.ROTATION_180 -> { latestAx = -rawAx; latestAy = -rawAy }
            Surface.ROTATION_270 -> { latestAx = rawAy; latestAy = -rawAx }
            else -> { latestAx = rawAx; latestAy = rawAy }
        }
        lastAccelMs = nowMs

        val effRawAx = when {
            latestAx > deadzoneX -> latestAx - deadzoneX
            latestAx < -deadzoneX -> latestAx + deadzoneX
            else -> 0f
        }
        val effRawAy = when {
            latestAy > deadzoneY -> latestAy - deadzoneY
            latestAy < -deadzoneY -> latestAy + deadzoneY
            else -> 0f
        }
        val activeYaw = if (!softPaused && (nowMs - lastGyroMs) < 300L) latestYaw else 0f
        val effRawYaw = when {
            activeYaw > deadzoneYaw -> activeYaw - deadzoneYaw
            activeYaw < -deadzoneYaw -> activeYaw + deadzoneYaw
            else -> 0f
        }
        val wakeMag = sqrt(effRawAx * effRawAx * 1.4f + effRawAy * effRawAy + effRawYaw * effRawYaw * 16f)

        if (wakeMag > WAKE_EFF_THRESHOLD || abs(effRawYaw) > 0.03f) {
            lastMotionMs = SystemClock.elapsedRealtime()
            if (softPaused) {
                exitSoftPause()
            } else if (!renderLoopActive) {
                isSettled = false
                startRenderLoop()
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

    private class RaindropOverlayView(context: Context) : View(context) {
        private val density = resources.displayMetrics.density

        private var statusBarTopPx = dp(38f)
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
        private val globalExtrude = ExtrudeState()
        private val extrudeTrailRenderer = ExtrudeTrailRenderer()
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
        private var patternMode = PATTERN_REGULAR
        private var areaMode = AREA_FULL
        private var densityMode = DENSITY_NORMAL
        private var spreadMode = SIDE_COUNT_TWO
        private var shapeMode = SHAPE_CIRCLE
        private var extrudeEnabled = false
        private var extrudeMode = EXTRUDE_MODE_IMPULSE
        private var extrudeIntensity = 60

        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val shadowInnerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val shadowOuterPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val extrudePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val shapePath = Path()
        private val shapeRect = RectF()

        init {
            setOnApplyWindowInsetsListener { _, insets ->
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    val statusBars = insets.getInsetsIgnoringVisibility(WindowInsets.Type.statusBars())
                    val cutout = insets.getInsetsIgnoringVisibility(WindowInsets.Type.displayCutout())
                    statusBarTopPx = maxOf(statusBars.top, cutout.top).toFloat()
                    cutoutLeftPx = cutout.left.toFloat()
                    cutoutRightPx = cutout.right.toFloat()
                } else {
                    @Suppress("DEPRECATION")
                    val topBase = insets.systemWindowInsetTop
                    val cutout = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) insets.displayCutout else null
                    statusBarTopPx = maxOf(topBase, cutout?.safeInsetTop ?: 0).toFloat()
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
                usableW, usableH, isLandscape, spreadMode, sizeScale, density
            )
            sideBandW = sidePx
            horizBandH = horizPx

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
            sterileCornerRadius = minOf(
                if (isLandscape) dp(22f) else dp(28f),
                minOf(sterileRect.width(), sterileRect.height()) * 0.4f
            )
            sterilePath.reset()
            sterilePath.addRoundRect(sterileRect, sterileCornerRadius, sterileCornerRadius, Path.Direction.CW)
            innerGrowBandPx = minOf(sideBandW, horizBandH) *
                if (spreadMode == SIDE_COUNT_AUTO) 0.34f else 0.28f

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
                spreadMode = spreadMode,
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
        fun hasActiveExtrude(): Boolean = extrudeEnabled && (
            if (patternMode == PATTERN_RAINDROP) rintikEngine.extrudeState.energy > 0.01f
            else globalExtrude.energy > 0.01f
        )

        fun resetExtrude() {
            globalExtrude.reset()
            rintikEngine.resetExtrudes()
            invalidate()
        }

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
            opacityPercent = prefs.getInt(KEY_OPACITY, 68).coerceIn(MIN_OPACITY, MAX_OPACITY)
            patternMode = prefs.getString(KEY_PATTERN, PATTERN_REGULAR) ?: PATTERN_REGULAR
            areaMode = prefs.getString(KEY_AREA_MODE, AREA_FULL) ?: AREA_FULL
            densityMode = prefs.getString(KEY_DENSITY, DENSITY_NORMAL) ?: DENSITY_NORMAL
            spreadMode = prefs.getString(KEY_SIDE_COUNT, SIDE_COUNT_TWO) ?: SIDE_COUNT_TWO
            shapeMode = prefs.getString(KEY_SHAPE, SHAPE_CIRCLE) ?: SHAPE_CIRCLE
            extrudeEnabled = prefs.getBoolean(KEY_EXTRUDE_ENABLED, false)
            extrudeMode = prefs.getString(KEY_EXTRUDE_MODE, EXTRUDE_MODE_IMPULSE) ?: EXTRUDE_MODE_IMPULSE
            extrudeIntensity = prefs.getInt(KEY_EXTRUDE_INTENSITY, 60)
                .coerceIn(MIN_EXTRUDE_INTENSITY, MAX_EXTRUDE_INTENSITY)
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
            ExtrudeRenderer.update(
                state = globalExtrude,
                vxPx = vxPx,
                vyPx = vyPx,
                dtSec = dtSec,
                density = density,
                enabled = extrudeEnabled,
                mode = extrudeMode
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
                extrudeMode = extrudeMode
            )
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
            paint.color = Color.argb(dotAlpha, rColor, gColor, bColor)

            if (shapeMode == SHAPE_CIRCLE) {
                canvas.drawCircle(drawX, drawY + shiftY, radius + pOuter, shadowOuterPaint)
                canvas.drawCircle(drawX, drawY + shiftY, radius + pInner, shadowInnerPaint)
                canvas.drawCircle(drawX, drawY, radius, paint)
            } else {
                canvas.save()
                canvas.translate(drawX, drawY)
                canvas.rotate(rot)

                canvas.save()
                canvas.translate(0f, shiftY)
                buildShapePath(radius + pOuter)
                canvas.drawPath(shapePath, shadowOuterPaint)
                buildShapePath(radius + pInner)
                canvas.drawPath(shapePath, shadowInnerPaint)
                canvas.restore()

                buildShapePath(radius)
                canvas.drawPath(shapePath, paint)
                canvas.restore()
            }
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            if (usableW <= 0f || usableH <= 0f || fadeAlpha <= 0.005f) return

            val baseAlpha = (opacityPercent / 100f * 255f).roundToInt().coerceIn(64, 255)
            val userAlpha = (baseAlpha * fadeAlpha).roundToInt().coerceIn(0, 255)
            if (userAlpha < 2) return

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
            val shapeReach = if (shapeMode == SHAPE_CIRCLE) 1.0f else 1.24f

            val innerLeft = sterileRect.left + sterileCornerRadius
            val innerRight = sterileRect.right - sterileCornerRadius
            val innerTop = sterileRect.top + sterileCornerRadius
            val innerBottom = sterileRect.bottom - sterileCornerRadius
            val hasInnerReject = innerLeft < innerRight && innerTop < innerBottom

            canvas.save()
            canvas.clipRect(frameLeft, frameTop, frameRight, frameBottom)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                canvas.clipOutPath(sterilePath)
            } else {
                @Suppress("DEPRECATION")
                canvas.clipPath(sterilePath, Region.Op.DIFFERENCE)
            }

            if (patternMode == PATTERN_RAINDROP) {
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

                        val edgeAlpha = if (spreadMode == SIDE_COUNT_AUTO) {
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

                        extrudeTrailRenderer.draw(
                            canvas = canvas,
                            paint = extrudePaint,
                            state = rintikEngine.extrudeState,
                            dotX = drawX,
                            dotY = drawY,
                            dotRadiusPx = radius,
                            dotColorRgb = dotColor,
                            dotAlphaInt = dotAlpha,
                            dotLifeAlpha = lifeAlpha,
                            density = density,
                            enabled = extrudeEnabled,
                            intensityPercent = extrudeIntensity
                        )

                        val shScale = (sterileScale * lifeScale).coerceIn(0.2f, 1f)
                        val rot = shapeAngle + (m.seed % 360) * 0.25f
                        drawDotShape(
                            canvas, drawX, drawY, radius, dotAlpha,
                            shadowRgb, rColor, gColor, bColor,
                            shadowShiftY * shScale, innerPad * shScale, outerPad * shScale, rot
                        )
                    }
                }
                canvas.restore()
                return
            }

            if (drops.isEmpty()) {
                canvas.restore()
                return
            }

            val isDynamic = patternMode == PATTERN_DYNAMIC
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
                        var drawX = tileX + p.u * tileW
                        var drawY = tileY + p.v * tileH
                        if (isDynamic) {
                            drawX += dp(2.4f) * sin(dynamicPhase * 0.85f + p.seed * 1.13f)
                            drawY += dp(2.4f) * cos(dynamicPhase * 0.8f + p.seed * 1.47f)
                        }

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

                        val dynScale = if (isDynamic) (0.90f + 0.20f * sin(dynamicPhase + p.seed * 1.37f)) else 1f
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

                        val edgeAlpha = if (spreadMode == SIDE_COUNT_AUTO) {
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

                        extrudeTrailRenderer.draw(
                            canvas = canvas,
                            paint = extrudePaint,
                            state = globalExtrude,
                            dotX = drawX,
                            dotY = drawY,
                            dotRadiusPx = radius,
                            dotColorRgb = dotColor,
                            dotAlphaInt = dotAlpha,
                            dotLifeAlpha = 1f,
                            density = density,
                            enabled = extrudeEnabled,
                            intensityPercent = extrudeIntensity
                        )

                        val shScale = sterileScale.coerceIn(0.2f, 1f)
                        val rot = shapeAngle + (p.seed % 360) * 0.25f + if (isDynamic) p.seed * 6f else 0f
                        drawDotShape(
                            canvas, drawX, drawY, radius, dotAlpha,
                            shadowRgb, rColor, gColor, bColor,
                            shadowShiftY * shScale, innerPad * shScale, outerPad * shScale, rot
                        )
                    }
                }
            }
            canvas.restore()
        }
    }
}
