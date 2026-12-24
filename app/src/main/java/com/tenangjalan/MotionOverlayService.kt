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
import android.graphics.Typeface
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
import android.provider.Settings
import android.util.DisplayMetrics
import android.view.Choreographer
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.Surface
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

private fun Float.finiteOrZero(): Float = if (isFinite()) this else 0f

private fun wrapModulo(value: Float, mod: Float): Float {
    if (!value.isFinite() || !mod.isFinite() || mod <= 0f) return 0f
    val m = value % mod
    return if (m < 0f) m + mod else m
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
        var bandId: Int = BAND_LEFT,
        var hasSpawned: Boolean = false,
        var members: List<RintikMember> = emptyList()
    )

    private data class BandRect(
        val id: Int,
        val left: Float,
        val top: Float,
        val right: Float,
        val bottom: Float,
        val weight: Float
    )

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
    private var sterileCornerRadius = 0f
    private var areaMode = MotionConfig.AREA_FULL
    private var densityMode = MotionConfig.DENSITY_NORMAL
    private var spreadPercent = MotionConfig.DEFAULT_SPREAD
    private var pxPerDp = 1f
    private var sizeScale = 1f

    private var configured = false
    private var lastArea = ""
    private var lastDensity = ""
    private var lastSpreadPercent = -1
    private var lastW = 0f
    private var lastH = 0f

    var calmDimFactor: Float = 1.0f
        private set

    fun updateSizeScale(scale: Float) {
        sizeScale = scale.finiteOrZero().coerceIn(0.4f, 5.0f)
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
        sterileCornerRadius: Float,
        areaMode: String,
        densityMode: String,
        spreadPercent: Int,
        sizeScale: Float,
        pxPerDp: Float
    ) {
        val w = (frameRight - frameLeft).coerceAtLeast(0f)
        val h = (frameBottom - frameTop).coerceAtLeast(0f)
        if (w <= 1f || h <= 1f || !pxPerDp.isFinite() || pxPerDp <= 0.01f) return

        val normalizedArea = if (areaMode == MotionConfig.AREA_SIDES) MotionConfig.AREA_SIDES else MotionConfig.AREA_FULL
        val clampedSpread = spreadPercent.coerceIn(MotionConfig.MIN_SPREAD, MotionConfig.MAX_SPREAD)
        val needReseed = !configured ||
            lastArea != normalizedArea ||
            lastDensity != densityMode ||
            abs(clampedSpread - lastSpreadPercent) >= 4 ||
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
        this.sterileCornerRadius = sterileCornerRadius.finiteOrZero().coerceAtLeast(0f)
        this.areaMode = normalizedArea
        this.densityMode = densityMode
        this.spreadPercent = clampedSpread
        this.sizeScale = sizeScale.finiteOrZero().coerceIn(0.4f, 5.0f)
        this.pxPerDp = pxPerDp

        if (needReseed) {
            lastArea = normalizedArea
            lastDensity = densityMode
            lastSpreadPercent = clampedSpread
            lastW = w
            lastH = h
            configured = true
            reseed()
        } else {
            syncClusterCountSmooth()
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
        val eff = RaindropLayout.effectiveScale(sizeScale)
        val sizeFit = if (eff > 1.5f) (1.5f / eff).coerceIn(0.70f, 1.0f) else 1.0f
        return (base * areaFactor * spreadFactor * sizeFit).roundToInt().coerceIn(4, 36)
    }

    private fun clusterMinClearancePx(eff: Float): Float {
        return maxOf(42f * pxPerDp, (26f + 13f * eff.coerceAtMost(2.8f)) * pxPerDp)
    }

    private fun syncClusterCountSmooth() {
        val target = targetClusterCount()
        while (clusters.size > target) {
            clusters.removeAt(clusters.size - 1)
        }
        while (clusters.size < target) {
            clusters.add(
                RintikCluster(
                    resting = true,
                    ageSec = 0f,
                    restSec = 0.08f + rng.nextFloat() * 0.35f
                )
            )
        }
    }

    private fun reseed() {
        clusters.clear()
        val count = targetClusterCount()
        for (i in 0 until count) {
            val c = RintikCluster()
            spawnCluster(
                target = c,
                avoidX = Float.NaN,
                avoidY = Float.NaN,
                exclude = null,
                allowCrowded = true
            )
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

    private fun hasNearbyCluster(x: Float, y: Float, minDistPx: Float, exclude: RintikCluster): Boolean {
        val minSq = minDistPx * minDistPx
        for (other in clusters) {
            if (other === exclude || other.resting) continue
            val dx = x - other.xPx
            val dy = y - other.yPx
            if (dx * dx + dy * dy < minSq) return true
        }
        return false
    }

    fun step(
        dtSec: Float,
        dxPx: Float,
        dyPx: Float,
        vxPx: Float,
        vyPx: Float,
        timeScale: Float,
        targetCalmDim: Float,
        settings: MotionConfig.MotionSettings
    ) {
        if (!configured || clusters.isEmpty()) return
        val dt = dtSec.finiteOrZero().coerceIn(0.001f, 0.1f)
        val safeDx = dxPx.finiteOrZero()
        val safeDy = dyPx.finiteOrZero()
        val safeVx = vxPx.finiteOrZero()
        val safeVy = vyPx.finiteOrZero()
        val safeTimeScale = timeScale.finiteOrZero().coerceIn(0.25f, 3.0f)

        calmDimFactor += (1f - exp(-2.5f * dt)) * (targetCalmDim - calmDimFactor)

        SmoothExtrudeRenderer.update(
            state = extrudeState,
            dxPx = safeDx,
            dyPx = safeDy,
            vxPx = safeVx,
            vyPx = safeVy,
            dtSec = dt,
            density = pxPerDp,
            enabled = settings.extrudeEnabled,
            mode = settings.extrudeMode,
            style = settings.extrudeStyle,
            intensityPercent = settings.extrudeIntensity,
            lengthPercent = settings.extrudeLength,
            thicknessPercent = settings.extrudeThickness
        )

        val eff = RaindropLayout.effectiveScale(sizeScale)
        val wrapPad = (18f + 5.5f * eff) * pxPerDp
        val outerL = frameLeft - wrapPad
        val outerR = frameRight + wrapPad
        val outerT = frameTop - wrapPad
        val outerB = frameBottom + wrapPad
        val spanX = (outerR - outerL).coerceAtLeast(1f)
        val spanY = (outerB - outerT).coerceAtLeast(1f)

        val isFullArea = areaMode == MotionConfig.AREA_FULL
        val canWrapSterileX = (sRight - sLeft) > 2f * wrapPad + 4f * pxPerDp
        val canWrapSterileY = isFullArea && (sBottom - sTop) > 2f * wrapPad + 4f * pxPerDp
        val sterileMidX = (sLeft + sRight) * 0.5f
        val sterileMidY = (sTop + sBottom) * 0.5f
        val cornerGuardY = minOf(
            maxOf(10f * pxPerDp, sterileCornerRadius * 0.90f),
            ((sBottom - sTop) * 0.25f).coerceAtLeast(4f * pxPerDp)
        )
        val cornerGuardX = minOf(
            maxOf(10f * pxPerDp, sterileCornerRadius * 0.90f),
            ((sRight - sLeft) * 0.25f).coerceAtLeast(4f * pxPerDp)
        )
        val minWrapClearPx = clusterMinClearancePx(eff) * 0.78f

        for (i in clusters.indices) {
            val c = clusters[i]
            c.ageSec += dt * safeTimeScale

            if (c.resting) {
                if (c.ageSec >= c.restSec) {
                    val avoidX = if (c.hasSpawned) c.xPx else Float.NaN
                    val avoidY = if (c.hasSpawned) c.yPx else Float.NaN
                    if (!spawnCluster(c, avoidX = avoidX, avoidY = avoidY, exclude = c, allowCrowded = false)) {
                        c.ageSec = 0f
                        c.restSec = 0.40f + rng.nextFloat() * 0.45f
                    }
                }
                continue
            }

            if (c.ageSec >= c.totalLifeSec) {
                c.resting = true
                c.ageSec = 0f
                continue
            }

            if (safeDx != 0f || safeDy != 0f) {
                var didWrap = false
                val rawX = c.xPx + safeDx
                val rawY = c.yPx + safeDy
                if (rawX < outerL || rawX >= outerR) didWrap = true
                if (rawY < outerT || rawY >= outerB) didWrap = true

                c.xPx = outerL + wrapModulo(rawX - outerL, spanX)
                c.yPx = outerT + wrapModulo(rawY - outerT, spanY)

                val inSterileY = c.yPx > (sTop + cornerGuardY) && c.yPx < (sBottom - cornerGuardY)
                if (canWrapSterileX && inSterileY) {
                    if (safeDx > 0f && c.xPx > sLeft + wrapPad && c.xPx <= sterileMidX) {
                        c.xPx = sRight - wrapPad
                        didWrap = true
                    } else if (safeDx < 0f && c.xPx < sRight - wrapPad && c.xPx > sterileMidX) {
                        c.xPx = sLeft + wrapPad
                        didWrap = true
                    }
                }

                val inSterileX = c.xPx > (sLeft + cornerGuardX) && c.xPx < (sRight - cornerGuardX)
                if (canWrapSterileY && inSterileX) {
                    if (safeDy > 0f && c.yPx > sTop + wrapPad && c.yPx <= sterileMidY) {
                        c.yPx = sBottom - wrapPad
                        didWrap = true
                    } else if (safeDy < 0f && c.yPx < sBottom - wrapPad && c.yPx > sterileMidY) {
                        c.yPx = sTop + wrapPad
                        didWrap = true
                    }
                }

                c.bandId = if (isFullArea) {
                    when {
                        c.yPx < sTop -> BAND_TOP
                        c.yPx > sBottom -> BAND_BOTTOM
                        c.xPx < sterileMidX -> BAND_LEFT
                        else -> BAND_RIGHT
                    }
                } else {
                    if (c.xPx < sterileMidX) BAND_LEFT else BAND_RIGHT
                }

                // Retiring a wrapped cluster that would land on another cluster prevents corner pileups
                // with zero visible pop (wraps happen off-screen or deep behind the sterile zone).
                if (didWrap && hasNearbyCluster(c.xPx, c.yPx, minWrapClearPx, exclude = c)) {
                    c.resting = true
                    c.ageSec = 0f
                    c.restSec = 0.14f + rng.nextFloat() * 0.28f
                    continue
                }
            }
        }
    }

    private fun buildSpawnBands(): List<BandRect> {
        val list = ArrayList<BandRect>(4)
        val eff = RaindropLayout.effectiveScale(sizeScale)
        val padEdgeX = minOf(8f * pxPerDp, sideBandW * 0.34f)
        val padInX = minOf(7f * pxPerDp, sideBandW * 0.24f)
        val padTopY = minOf(8f * pxPerDp, horizBandH * 0.32f)
        val padBotY = minOf(10f * pxPerDp, horizBandH * 0.34f)
        val padInY = minOf(6f * pxPerDp, horizBandH * 0.25f)

        val lMinX = frameLeft + padEdgeX
        val lMaxX = (frameLeft + sideBandW - padInX).coerceAtLeast(lMinX + 1f)
        val rMaxX = frameRight - padEdgeX
        val rMinX = (frameRight - sideBandW + padInX).coerceAtMost(rMaxX - 1f)

        if (areaMode == MotionConfig.AREA_FULL) {
            // Disjoint bands: TOP & BOTTOM own the full horizontal edge;
            // LEFT & RIGHT stay strictly between them with a clean corner gap.
            val hMinX = frameLeft + padEdgeX
            val hMaxX = (frameRight - padEdgeX).coerceAtLeast(hMinX + 1f)
            val tMinY = frameTop + padTopY
            val tMaxY = (frameTop + horizBandH - padInY).coerceAtLeast(tMinY + 1f)
            val bMaxY = frameBottom - padBotY
            val bMinY = (frameBottom - horizBandH + padInY).coerceAtMost(bMaxY - 1f)

            val desiredGapY = (10f + 5f * eff.coerceAtMost(2.5f)) * pxPerDp
            var vMinY = frameTop + horizBandH + desiredGapY
            var vMaxY = frameBottom - horizBandH - desiredGapY
            if (vMaxY <= vMinY + 24f * pxPerDp) {
                vMinY = tMaxY + 4f * pxPerDp
                vMaxY = bMinY - 4f * pxPerDp
            }

            val hasSides = vMaxY > vMinY + 6f * pxPerDp
            val horizLen = (hMaxX - hMinX).coerceAtLeast(1f)
            if (hasSides) {
                val sideLen = (vMaxY - vMinY).coerceAtLeast(1f)
                val totalLen = (sideLen * 2f + horizLen * 2f).coerceAtLeast(1f)
                val sideWeight = 0.7f * (sideLen / totalLen) + 0.3f * 0.25f
                val horizWeight = 0.7f * (horizLen / totalLen) + 0.3f * 0.25f

                list.add(BandRect(BAND_LEFT, lMinX, vMinY, lMaxX, vMaxY, sideWeight))
                list.add(BandRect(BAND_RIGHT, rMinX, vMinY, rMaxX, vMaxY, sideWeight))
                list.add(BandRect(BAND_TOP, hMinX, tMinY, hMaxX, tMaxY, horizWeight))
                list.add(BandRect(BAND_BOTTOM, hMinX, bMinY, hMaxX, bMaxY, horizWeight))
            } else {
                list.add(BandRect(BAND_TOP, hMinX, tMinY, hMaxX, tMaxY, 0.5f))
                list.add(BandRect(BAND_BOTTOM, hMinX, bMinY, hMaxX, bMaxY, 0.5f))
            }
        } else {
            val vMinY = frameTop + padTopY
            val vMaxY = (frameBottom - padBotY).coerceAtLeast(vMinY + 1f)
            list.add(BandRect(BAND_LEFT, lMinX, vMinY, lMaxX, vMaxY, 0.5f))
            list.add(BandRect(BAND_RIGHT, rMinX, vMinY, rMaxX, vMaxY, 0.5f))
        }
        return list
    }

    private fun spawnCluster(
        target: RintikCluster,
        avoidX: Float,
        avoidY: Float,
        exclude: RintikCluster?,
        allowCrowded: Boolean
    ): Boolean {
        val bands = buildSpawnBands()
        val eff = RaindropLayout.effectiveScale(sizeScale)
        val minClearPx = clusterMinClearancePx(eff)
        val minPrevDistPx = 68f * pxPerDp

        // Count active clusters per band so sides stay balanced instead of piling into corners
        val bandCounts = IntArray(4)
        var totalActive = 0
        for (other in clusters) {
            if (other === exclude || other.resting) continue
            if (other.bandId in 0..3) bandCounts[other.bandId]++
            totalActive++
        }
        val targetTotal = (totalActive + 1).toFloat()
        val orderedBands = bands.sortedByDescending { b ->
            (b.weight * targetTotal) - bandCounts[b.id] + (rng.nextFloat() * 0.2f)
        }

        var globalBestX = (orderedBands[0].left + orderedBands[0].right) * 0.5f
        var globalBestY = (orderedBands[0].top + orderedBands[0].bottom) * 0.5f
        var globalBestBandId = orderedBands[0].id
        var globalBestMinDist = -1f
        var globalBestScore = -Float.MAX_VALUE

        for (band in orderedBands) {
            var bandBestX = (band.left + band.right) * 0.5f
            var bandBestY = (band.top + band.bottom) * 0.5f
            var bandBestMinDist = -1f
            var bandBestScore = -Float.MAX_VALUE

            val bandSpanX = (band.right - band.left).coerceAtLeast(1f)
            val bandSpanY = (band.bottom - band.top).coerceAtLeast(1f)

            for (attempt in 0 until 36) {
                val cx = band.left + rng.nextFloat() * bandSpanX
                val cy = band.top + rng.nextFloat() * bandSpanY

                var minNeighborDistSq = Float.MAX_VALUE
                for (other in clusters) {
                    if (other === exclude || other.resting) continue
                    val dx = cx - other.xPx
                    val dy = cy - other.yPx
                    val dSq = dx * dx + dy * dy
                    if (dSq < minNeighborDistSq) minNeighborDistSq = dSq
                }
                val minNeighborDist = if (minNeighborDistSq == Float.MAX_VALUE) 999_999f else sqrt(minNeighborDistSq)
                var score = minNeighborDist
                if (!avoidX.isNaN() && !avoidY.isNaN()) {
                    val pdx = cx - avoidX
                    val pdy = cy - avoidY
                    val prevDist = sqrt(pdx * pdx + pdy * pdy)
                    if (prevDist < minPrevDistPx) {
                        score -= (minPrevDistPx - prevDist) * 1.25f
                    }
                }
                if (score > bandBestScore) {
                    bandBestScore = score
                    bandBestMinDist = minNeighborDist
                    bandBestX = cx
                    bandBestY = cy
                }
            }

            if (bandBestScore > globalBestScore) {
                globalBestScore = bandBestScore
                globalBestMinDist = bandBestMinDist
                globalBestX = bandBestX
                globalBestY = bandBestY
                globalBestBandId = band.id
            }

            // Pick the most-deficient band right away if it satisfies clean spacing
            if (bandBestMinDist >= minClearPx) {
                globalBestX = bandBestX
                globalBestY = bandBestY
                globalBestMinDist = bandBestMinDist
                globalBestBandId = band.id
                break
            }
        }

        if (!allowCrowded && globalBestMinDist < minClearPx * 0.58f) {
            return false
        }

        val members = makeMembers()
        val life = members[0].endSec
        target.xPx = globalBestX
        target.yPx = globalBestY
        target.ageSec = 0f
        target.totalLifeSec = life
        target.restSec = 0.25f + rng.nextFloat() * 0.65f
        target.resting = false
        target.bandId = globalBestBandId
        target.hasSpawned = true
        target.members = members
        return true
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
        private const val BAND_LEFT = 0
        private const val BAND_RIGHT = 1
        private const val BAND_TOP = 2
        private const val BAND_BOTTOM = 3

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
        private const val CHANNEL_ID = "tenangjalan_overlay_channel"
        private const val NOTIFICATION_ID = 1001
        private const val AUTO_STOP_NOTIF_ID = 1002
        private const val SENSOR_SAMPLING_US = 10_000 // ~100Hz untuk overlay mulus di 90/120Hz

        private const val SMART_CHECK_MS = 2_000L
        private const val GPS_TICK_MS = 1_000L
        private const val WAKE_EFF_THRESHOLD = 0.055f
        private const val LOOP_WAKE_THRESHOLD = 0.025f
        private const val ACCEL_MOTION_TRIP_MS2 = 0.35f
        private const val ACCEL_TUNNEL_ACTIVE_WINDOW_MS = 2_500L

        // Alias kompatibilitas ke MotionConfig (dipakai MotionTileService & callers lama)
        const val PREFS_NAME = MotionConfig.PREFS_NAME
        const val KEY_SERVICE_ENABLED = MotionConfig.KEY_SERVICE_ENABLED
        const val KEY_PAUSED = MotionConfig.KEY_PAUSED
        const val KEY_SMART_PAUSE = MotionConfig.KEY_SMART_PAUSE
        const val KEY_AUTO_START = MotionConfig.KEY_AUTO_START

        // Preference key tambahan untuk fitur v2.1 (disimpan di PREFS_NAME yang sama tanpa mengubah MotionConfig.kt)
        const val KEY_EDGE_PILL_SIZE = "edge_pill_size_percent"
        const val KEY_EDGE_PILL_OPACITY = "edge_pill_opacity_percent"
        const val KEY_GPS_MODE = "gps_operating_mode"
        const val GPS_MODE_SENSOR_ONLY = "sensor_only"
        const val GPS_MODE_ADAPTIVE = "adaptive"

        const val KEY_SMART_PAUSE_DELAY_SEC = "smart_pause_delay_sec"
        const val KEY_AUTO_DISABLE_ENABLED = "auto_disable_enabled"
        const val KEY_AUTO_DISABLE_DELAY_MIN = "auto_disable_delay_min"

        const val MIN_EDGE_PILL_SIZE = 70
        const val MAX_EDGE_PILL_SIZE = 250
        const val DEFAULT_EDGE_PILL_SIZE = 125

        const val MIN_EDGE_PILL_OPACITY = 20
        const val MAX_EDGE_PILL_OPACITY = 100
        const val DEFAULT_EDGE_PILL_OPACITY = 95

        const val DEFAULT_SMART_PAUSE_SEC = 15
        const val DEFAULT_AUTO_DISABLE_MIN = 5

        const val AREA_SIDES = MotionConfig.AREA_SIDES
        const val AREA_FULL = MotionConfig.AREA_FULL

        const val DENSITY_LOW = MotionConfig.DENSITY_LOW
        const val DENSITY_NORMAL = MotionConfig.DENSITY_NORMAL
        const val DENSITY_HIGH = MotionConfig.DENSITY_HIGH

        const val PATTERN_DYNAMIC = MotionConfig.PATTERN_DYNAMIC
        const val PATTERN_RAINDROP = MotionConfig.PATTERN_RAINDROP

        const val SHAPE_CIRCLE = MotionConfig.SHAPE_CIRCLE

        const val MIN_OPACITY = MotionConfig.MIN_OPACITY
        const val MAX_OPACITY = MotionConfig.MAX_OPACITY
        const val MIN_DOT_SIZE = MotionConfig.MIN_DOT_SIZE
        const val MAX_DOT_SIZE = MotionConfig.MAX_DOT_SIZE
        const val MIN_EXTRUDE_INTENSITY = MotionConfig.MIN_EXTRUDE_INTENSITY
        const val MAX_EXTRUDE_INTENSITY = MotionConfig.MAX_EXTRUDE_INTENSITY

        const val ACTION_TOGGLE_PAUSE = MotionConfig.ACTION_TOGGLE_PAUSE
        const val ACTION_STOP_SERVICE = MotionConfig.ACTION_STOP_SERVICE

        @Volatile var isRunning = false
        @Volatile var isPaused = false
    }

    private enum class GpsMode { STANDBY, IDLE, ACTIVE }
    private enum class SensorMode { LINEAR_PRIMARY, PROBE_DUAL, ACCEL_FALLBACK }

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
    private var smartPauseEnabled = true
    private var smartPauseDelaySec = DEFAULT_SMART_PAUSE_SEC
    private var autoDisableEnabled = true
    private var autoDisableDelayMin = DEFAULT_AUTO_DISABLE_MIN
    private var gpsMode = GPS_MODE_ADAPTIVE
    private var edgePillSizePercent = DEFAULT_EDGE_PILL_SIZE
    private var edgePillOpacityPercent = DEFAULT_EDGE_PILL_OPACITY
    private var autoStartEnabled = false

    private var isScreenInteractive = true
    private var manualPaused = false
    private var softPaused = false
    private var stoppedExplicitly = false
    private var isRunningFrameLoop = false
    private var isSettled = false
    private var serviceDestroyed = false
    private var activeFgsWithLocation = false

    // Sensor state (PROBE_DUAL anti-stub + gravity-projected yaw + screen rotation)
    private var linearAccelSensor: Sensor? = null
    private var accelSensor: Sensor? = null
    private var gravitySensor: Sensor? = null
    private var gyroSensor: Sensor? = null
    private var sensorMode = SensorMode.LINEAR_PRIMARY
    private var linearEventCount = 0
    private var linearNonZeroCount = 0
    private var linearConfirmed = false
    private var probeAccelBaselineInit = false
    private var lastProbeAccelMag = 0f
    private var probeAccelMovingTicks = 0
    private var switchPending = false
    private var currentSensorDelay = -1

    private var gravityInitialized = false
    private val gravity = FloatArray(3)
    private var hasGravity = false
    private var lastAccelNs = 0L

    private var latestAx = 0f
    private var latestAy = 0f
    private var latestYaw = 0f
    private var smoothedAx = 0f
    private var smoothedAy = 0f
    private var smoothedYaw = 0f
    private var lastAccelMs = 0L
    private var lastGyroMs = 0L
    private var lastAccelMotionElapsedMs = 0L

    // Physics / Scroll state
    private var velX = 0f
    private var velY = 0f
    private var scrollX = 0f
    private var scrollY = 0f
    private var shapeAngle = 0f
    private var dynamicPhase = 0f
    private var motionEnergy = 0f
    private var lastFrameNanos = 0L
    private var lastDrawNanos = 0L
    private var lastMotionElapsedMs = 0L
    private var fadeAnimator: ValueAnimator? = null

    // GPS, Tunnel Hold & Trip Smoothness Engine (single-threaded on Main Looper)
    private val gpsFilter = GpsSpeedFilter()
    private val tripEngine = TripSmoothnessEngine()
    private var currentGpsMode: GpsMode? = null
    private var isGpsMonitoring = false
    private var smoothedSpeedKmh = 0f
    private var lastMovementElapsedMs = 0L

    // Screen metrics
    private var screenW = 1080
    private var screenH = 2400
    private var density = 2.75f
    private var isLandscape = false

    private var screenReceiverRegistered = false
    private var styleReceiverRegistered = false

    private val frameCallback = Choreographer.FrameCallback { frameTimeNanos ->
        if (!isRunningFrameLoop) return@FrameCallback
        stepFrame(frameTimeNanos)
    }

    private val probeTimeoutRunnable = Runnable {
        if (!serviceDestroyed && sensorMode == SensorMode.PROBE_DUAL && linearEventCount == 0 && accelSensor != null) {
            switchToAccelFallback()
        }
    }

    private val smartPauseRunnable = object : Runnable {
        override fun run() {
            if (serviceDestroyed) return
            checkSmartPause()
            mainHandler.postDelayed(this, SMART_CHECK_MS)
        }
    }

    private val gpsTickRunnable = object : Runnable {
        override fun run() {
            if (serviceDestroyed) return
            val s = settings
            if (s != null && isGpsTrackingActive() && hasLocationPermission() && !manualPaused) {
                val nowElapsed = SystemClock.elapsedRealtime()
                val accelMoving = (nowElapsed - lastAccelMotionElapsedMs) <= ACCEL_TUNNEL_ACTIVE_WINDOW_MS
                val sample = gpsFilter.evaluate(nowElapsed, accelMoving)
                smoothedSpeedKmh = sample.speedKmh
                if (sample.hasFix && sample.speedKmh >= 4f) {
                    lastMovementElapsedMs = nowElapsed
                    lastMotionElapsedMs = nowElapsed
                }
                val stale = !sample.hasFix || sample.isTunnelHold
                pillView?.updateSpeed(sample.speedKmh.roundToInt(), stale = stale)

                val record = tripEngine.onGpsSample(
                    sample = sample,
                    gpsAccelTrendMs2 = gpsFilter.gpsAccelTrendMs2,
                    presetId = s.preset,
                    enabled = true,
                    nowWallMs = System.currentTimeMillis(),
                    nowElapsedMs = nowElapsed
                )
                if (record != null) saveTripRecordAsync(record)

                updateGpsSubscription(force = false)
                mainHandler.postDelayed(this, GPS_TICK_MS)
            }
        }
    }

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    isScreenInteractive = false
                    stopFrameLoop()
                    unregisterSensors()
                }
                Intent.ACTION_SCREEN_ON -> {
                    isScreenInteractive = true
                    if (!manualPaused && !softPaused) {
                        lastMotionElapsedMs = SystemClock.elapsedRealtime()
                        registerSensors(fast = true)
                        syncRenderLoop()
                    }
                }
            }
        }
    }

    private val styleReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            applyUpdatedStyle()
        }
    }

    private fun isGpsTrackingActive(): Boolean {
        return settings?.gpsMasterEnabled == true && gpsMode == GPS_MODE_ADAPTIVE
    }

    override fun onCreate() {
        super.onCreate()
        serviceDestroyed = false
        isRunning = true

        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        sensorManager = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        locationManager = getSystemService(Context.LOCATION_SERVICE) as? LocationManager
        choreographer = Choreographer.getInstance()

        linearAccelSensor = sensorManager.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION)
        accelSensor = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        gravitySensor = sensorManager.getDefaultSensor(Sensor.TYPE_GRAVITY)
        gyroSensor = sensorManager.getDefaultSensor(Sensor.TYPE_GYROSCOPE)

        sensorMode = when {
            linearAccelSensor != null && accelSensor != null -> SensorMode.PROBE_DUAL
            linearAccelSensor != null -> SensorMode.LINEAR_PRIMARY
            accelSensor != null -> SensorMode.ACCEL_FALLBACK
            else -> SensorMode.LINEAR_PRIMARY
        }

        val screenFilter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(screenReceiver, screenFilter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(screenReceiver, screenFilter)
        }
        screenReceiverRegistered = true

        val styleFilter = IntentFilter(MotionConfig.ACTION_UPDATE_STYLE)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(styleReceiver, styleFilter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(styleReceiver, styleFilter)
        }
        styleReceiverRegistered = true

        createNotificationChannel()
        reloadSettings()
        startForegroundCompat(force = true)

        if (!Settings.canDrawOverlays(this)) {
            stoppedExplicitly = true
            setServiceEnabledPref(false)
            stopForegroundCompat()
            stopSelf()
            return
        }

        updateMetrics()
        setupOverlayViews()
        if (overlayView == null) {
            stoppedExplicitly = true
            setServiceEnabledPref(false)
            stopForegroundCompat()
            stopSelf()
            return
        }

        lastMotionElapsedMs = SystemClock.elapsedRealtime()
        if (!manualPaused && isScreenInteractive) {
            registerSensors(fast = true)
            overlayView?.setFadeAlpha(1f)
            syncRenderLoop()
        } else {
            registerSensors(fast = false)
            overlayView?.setFadeAlpha(0f)
        }

        updateGpsSubscription(force = true)
        restartGpsTick()
        mainHandler.postDelayed(smartPauseRunnable, SMART_CHECK_MS)
        MotionTileService.requestSync(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        when (intent?.action) {
            MotionConfig.ACTION_STOP_SERVICE -> {
                stoppedExplicitly = true
                flushActiveTripSync()
                setServiceEnabledPref(false)
                prefs.edit().putBoolean(KEY_PAUSED, false).apply()
                stopForegroundCompat()
                stopSelf()
                return START_NOT_STICKY
            }
            MotionConfig.ACTION_TOGGLE_PAUSE -> {
                manualPaused = !manualPaused
                isPaused = manualPaused
                prefs.edit().putBoolean(KEY_PAUSED, manualPaused).apply()
                if (manualPaused) {
                    resetVelocity()
                    flushActiveTripSync()
                    gpsFilter.reset()
                    registerSensors(fast = false)
                    animateFadeTo(0f)
                } else {
                    softPaused = false
                    isSettled = false
                    lastMotionElapsedMs = SystemClock.elapsedRealtime()
                    if (isScreenInteractive) {
                        registerSensors(fast = true)
                    }
                    animateFadeTo(1f)
                }
                updatePillVisibility()
                updateGpsSubscription(force = true)
                restartGpsTick()
                syncRenderLoop()
                updateNotification()
                MotionTileService.requestSync(this)
                return START_STICKY
            }
            MotionConfig.ACTION_UPDATE_STYLE -> {
                applyUpdatedStyle()
                return START_STICKY
            }
            null -> {
                val enabled = prefs.getBoolean(KEY_SERVICE_ENABLED, false)
                if (!enabled) {
                    stopForegroundCompat()
                    stopSelf()
                    return START_NOT_STICKY
                }
                applyUpdatedStyle()
                return START_STICKY
            }
            else -> {
                manualPaused = false
                softPaused = false
                isPaused = false
                isSettled = false
                lastMotionElapsedMs = SystemClock.elapsedRealtime()
                prefs.edit()
                    .putBoolean(KEY_SERVICE_ENABLED, true)
                    .putBoolean(KEY_PAUSED, false)
                    .apply()
                applyUpdatedStyle()
                if (isScreenInteractive) registerSensors(fast = true)
                animateFadeTo(1f)
                MotionTileService.requestSync(this)
                return START_STICKY
            }
        }
    }

    private fun applyUpdatedStyle() {
        val prevGpsActive = isGpsTrackingActive()
        reloadSettings()
        val nowGpsActive = isGpsTrackingActive()

        if (prevGpsActive && !nowGpsActive) {
            flushActiveTripSync()
            gpsFilter.reset()
            smoothedSpeedKmh = 0f
            pillView?.updateSpeed(0, stale = false)
        }

        val wantLoc = nowGpsActive && hasLocationPermission()
        if (wantLoc != activeFgsWithLocation) {
            startForegroundCompat(force = true)
        }

        settings?.let { s ->
            overlayView?.applySettings(s)
            scrollX = wrapModulo(scrollX, overlayView?.getTileW() ?: 1f)
            scrollY = wrapModulo(scrollY, overlayView?.getTileH() ?: 1f)
        }

        isSettled = false
        if (!manualPaused && softPaused) {
            exitSoftPause()
        } else {
            lastMotionElapsedMs = SystemClock.elapsedRealtime()
            settings?.let { s ->
                overlayView?.updateMotion(
                    offsetX = scrollX,
                    offsetY = scrollY,
                    dxPx = 0f,
                    dyPx = 0f,
                    vxPx = velX,
                    vyPx = velY,
                    dtSec = 0.016f,
                    motionEnergy = motionEnergy,
                    angle = shapeAngle,
                    phase = dynamicPhase,
                    s = s
                )
            }
        }

        updatePillAppearance()
        updateGpsSubscription(force = false)
        restartGpsTick()
        syncRenderLoop()
        updateNotification()
    }

    override fun onTaskRemoved(rootIntent: Intent?) = Unit

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        updateMetrics()
        isSettled = false
        overlayView?.onScreenSizeChanged(screenW, screenH, density, isLandscape)
        overlayView?.requestApplyInsets()
        updatePillPosition()
    }

    override fun onDestroy() {
        serviceDestroyed = true
        isRunning = false
        isPaused = false
        fadeAnimator?.cancel()
        mainHandler.removeCallbacksAndMessages(null)
        stopFrameLoop()
        unregisterSensors()
        stopGpsUpdates()
        flushActiveTripSync()
        if (stoppedExplicitly) {
            getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_SERVICE_ENABLED, false)
                .putBoolean(KEY_PAUSED, false)
                .apply()
        }
        if (screenReceiverRegistered) {
            try { unregisterReceiver(screenReceiver) } catch (_: Exception) {}
            screenReceiverRegistered = false
        }
        if (styleReceiverRegistered) {
            try { unregisterReceiver(styleReceiver) } catch (_: Exception) {}
            styleReceiverRegistered = false
        }
        removeOverlayViews()
        MotionTileService.requestSync(this)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun setServiceEnabledPref(enabled: Boolean) {
        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_SERVICE_ENABLED, enabled)
            .apply()
    }

    private fun reloadSettings() {
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val loaded = MotionConfig.loadAndMigrate(prefs)
        settings = loaded
        manualPaused = prefs.getBoolean(KEY_PAUSED, false)
        isPaused = manualPaused
        smartPauseEnabled = prefs.getBoolean(KEY_SMART_PAUSE, loaded.smartPauseEnabled)
        smartPauseDelaySec = prefs.getInt(KEY_SMART_PAUSE_DELAY_SEC, DEFAULT_SMART_PAUSE_SEC)
            .coerceIn(5, 300)
        autoDisableEnabled = prefs.getBoolean(KEY_AUTO_DISABLE_ENABLED, true)
        autoDisableDelayMin = prefs.getInt(KEY_AUTO_DISABLE_DELAY_MIN, DEFAULT_AUTO_DISABLE_MIN)
            .coerceIn(1, 60)
        gpsMode = prefs.getString(KEY_GPS_MODE, GPS_MODE_ADAPTIVE)
            ?.takeIf { it == GPS_MODE_SENSOR_ONLY || it == GPS_MODE_ADAPTIVE }
            ?: GPS_MODE_ADAPTIVE
        edgePillSizePercent = prefs.getInt(KEY_EDGE_PILL_SIZE, DEFAULT_EDGE_PILL_SIZE)
            .coerceIn(MIN_EDGE_PILL_SIZE, MAX_EDGE_PILL_SIZE)
        edgePillOpacityPercent = prefs.getInt(KEY_EDGE_PILL_OPACITY, DEFAULT_EDGE_PILL_OPACITY)
            .coerceIn(MIN_EDGE_PILL_OPACITY, MAX_EDGE_PILL_OPACITY)
        autoStartEnabled = loaded.gpsMasterEnabled && gpsMode == GPS_MODE_ADAPTIVE
    }

    private fun updateMetrics() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = windowManager.maximumWindowMetrics.bounds
            screenW = bounds.width().coerceAtLeast(1)
            screenH = bounds.height().coerceAtLeast(1)
            density = resources.displayMetrics.density.coerceAtLeast(1f)
        } else {
            val dm = DisplayMetrics()
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay.getRealMetrics(dm)
            screenW = dm.widthPixels.coerceAtLeast(1)
            screenH = dm.heightPixels.coerceAtLeast(1)
            density = dm.density.coerceAtLeast(1f)
        }
        isLandscape = screenW > screenH
    }

    private fun resolveMaxRefreshRate(): Float {
        return try {
            val dm = getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
            val disp = dm?.getDisplay(Display.DEFAULT_DISPLAY)
            val maxMode = disp?.supportedModes?.maxOfOrNull { it.refreshRate } ?: 0f
            val current = disp?.refreshRate ?: 60f
            maxOf(maxMode, current).coerceIn(60f, 120f)
        } catch (_: Throwable) {
            120f
        }
    }

    private fun getCurrentRotation(): Int {
        val viewDisp = overlayView?.display
        if (viewDisp != null) return viewDisp.rotation
        return try {
            val dm = getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
            dm.getDisplay(Display.DEFAULT_DISPLAY)?.rotation ?: Surface.ROTATION_0
        } catch (_: Throwable) {
            Surface.ROTATION_0
        }
    }

    private fun setupOverlayViews() {
        val type = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY

        val canvasParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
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

        val view = MotionCanvasView(this).apply {
            fitsSystemWindows = false
            onScreenSizeChanged(screenW, screenH, density, isLandscape)
            settings?.let { applySettings(it) }
        }
        overlayParams = canvasParams
        try {
            windowManager.addView(view, canvasParams)
            overlayView = view
        } catch (_: Throwable) {
            overlayView = null
            return
        }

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

        val pill = EdgeSpeedPillView(this, density).apply {
            setOnTouchListener(createPillTouchListener())
        }
        pillParams = pParams
        try {
            windowManager.addView(pill, pParams)
            pillView = pill
        } catch (_: Throwable) {
            pillView = null
        }
        updatePillAppearance()
    }

    private fun removeOverlayViews() {
        overlayView?.let {
            try {
                if (it.isAttachedToWindow) windowManager.removeView(it)
            } catch (_: Exception) {}
        }
        pillView?.let {
            try {
                if (it.isAttachedToWindow) windowManager.removeView(it)
            } catch (_: Exception) {}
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
                    val pillH = pillView?.height?.takeIf { it > 0 }
                        ?: (44 * density * (edgePillSizePercent / 100f)).roundToInt()
                    val maxY = (screenH * MotionConfig.MAX_EDGE_PILL_Y / 100f)
                        .roundToInt()
                        .coerceAtMost((screenH - pillH).coerceAtLeast(0))
                    val minY = (screenH * MotionConfig.MIN_EDGE_PILL_Y / 100f)
                        .roundToInt()
                        .coerceAtMost(maxY)
                    params.y = (initialY + dy.roundToInt()).coerceIn(minY, maxY)
                    pillView?.let {
                        try {
                            if (it.isAttachedToWindow) windowManager.updateViewLayout(it, params)
                        } catch (_: Exception) {}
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
                        try {
                            val launchIntent = Intent(this, MainActivity::class.java).apply {
                                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                            }
                            startActivity(launchIntent)
                        } catch (_: Throwable) {}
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
        val pillH = (44 * density * (edgePillSizePercent / 100f)).roundToInt()
        val rawY = ((screenH * s.edgePillYPercent) / 100f).roundToInt()
        params.gravity = Gravity.TOP or if (s.edgePillSide == MotionConfig.EDGE_PILL_LEFT) Gravity.START else Gravity.END
        params.x = (10 * density).roundToInt()
        params.y = rawY.coerceIn(0, (screenH - pillH).coerceAtLeast(0))
        try {
            if (view.isAttachedToWindow) windowManager.updateViewLayout(view, params)
        } catch (_: Exception) {}
    }

    private fun updatePillAppearance() {
        val s = settings ?: return
        pillView?.updateStyle(s.dotColor, edgePillSizePercent, edgePillOpacityPercent)
        updatePillPosition()
        updatePillVisibility()
    }

    private fun updatePillVisibility() {
        val s = settings ?: return
        val shouldShow = isGpsTrackingActive() && s.edgePillEnabled && !manualPaused && !softPaused
        pillView?.visibility = if (shouldShow) View.VISIBLE else View.GONE
    }

    // --- Sensor handling (100Hz + PROBE_DUAL + Gravity projection + Rotation) ---
    private fun registerFastSensor(sensor: Sensor?, delayUs: Int) {
        sensor ?: return
        val ok = try {
            sensorManager.registerListener(this, sensor, delayUs)
        } catch (_: Throwable) {
            false
        }
        if (!ok) {
            sensorManager.registerListener(this, sensor, SensorManager.SENSOR_DELAY_GAME)
        }
    }

    private fun registerSensors(fast: Boolean) {
        val targetDelay = if (fast) SENSOR_SAMPLING_US else SensorManager.SENSOR_DELAY_NORMAL
        if (currentSensorDelay == targetDelay && !switchPending) return
        unregisterSensors()
        switchPending = false
        currentSensorDelay = targetDelay

        if (!fast) {
            val wakeSensor = if (sensorMode == SensorMode.ACCEL_FALLBACK) accelSensor else (linearAccelSensor ?: accelSensor)
            wakeSensor?.let { sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL) }
            latestYaw = 0f
            smoothedYaw = 0f
            return
        }

        when (sensorMode) {
            SensorMode.LINEAR_PRIMARY -> {
                registerFastSensor(linearAccelSensor, targetDelay)
                registerFastSensor(gravitySensor, targetDelay)
                registerFastSensor(gyroSensor, targetDelay)
            }
            SensorMode.PROBE_DUAL -> {
                linearEventCount = 0
                linearNonZeroCount = 0
                probeAccelBaselineInit = false
                probeAccelMovingTicks = 0
                registerFastSensor(linearAccelSensor, targetDelay)
                registerFastSensor(gravitySensor, targetDelay)
                registerFastSensor(gyroSensor, targetDelay)
                accelSensor?.let {
                    sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL)
                }
                mainHandler.postDelayed(probeTimeoutRunnable, 3500L)
            }
            SensorMode.ACCEL_FALLBACK -> {
                gravityInitialized = false
                hasGravity = false
                lastAccelNs = 0L
                registerFastSensor(accelSensor, targetDelay)
                registerFastSensor(gyroSensor, targetDelay)
            }
        }
    }

    private fun lockPrimaryLinear() {
        if (serviceDestroyed || sensorMode != SensorMode.PROBE_DUAL) return
        mainHandler.removeCallbacks(probeTimeoutRunnable)
        sensorMode = SensorMode.LINEAR_PRIMARY
        switchPending = false
        accelSensor?.let {
            try { sensorManager.unregisterListener(this, it) } catch (_: Exception) {}
        }
    }

    private fun switchToAccelFallback() {
        if (serviceDestroyed || sensorMode == SensorMode.ACCEL_FALLBACK || accelSensor == null) return
        mainHandler.removeCallbacks(probeTimeoutRunnable)
        sensorMode = SensorMode.ACCEL_FALLBACK
        gravityInitialized = false
        hasGravity = false
        lastAccelNs = 0L
        switchPending = false
        currentSensorDelay = -1
        if (!manualPaused && isScreenInteractive) {
            registerSensors(fast = !softPaused)
        }
    }

    private fun unregisterSensors() {
        mainHandler.removeCallbacks(probeTimeoutRunnable)
        currentSensorDelay = -1
        try {
            sensorManager.unregisterListener(this)
        } catch (_: Exception) {}
    }

    private fun processLinearAccel(rawAxIn: Float, rawAyIn: Float, rawAzIn: Float) {
        if (!rawAxIn.isFinite() || !rawAyIn.isFinite() || !rawAzIn.isFinite()) return

        if (sensorMode == SensorMode.PROBE_DUAL && !linearConfirmed && !switchPending) {
            if (abs(rawAxIn) > 0.04f || abs(rawAyIn) > 0.04f || abs(rawAzIn) > 0.04f) {
                linearNonZeroCount++
                if (linearNonZeroCount >= 3) {
                    linearConfirmed = true
                    switchPending = true
                    mainHandler.post { lockPrimaryLinear() }
                }
            }
        }

        val rotAx: Float
        val rotAy: Float
        when (getCurrentRotation()) {
            Surface.ROTATION_90 -> { rotAx = -rawAyIn; rotAy = rawAxIn }
            Surface.ROTATION_180 -> { rotAx = -rawAxIn; rotAy = -rawAyIn }
            Surface.ROTATION_270 -> { rotAx = rawAyIn; rotAy = -rawAxIn }
            else -> { rotAx = rawAxIn; rotAy = rawAyIn }
        }
        latestAx = rotAx
        latestAy = rotAy

        val nowUptime = SystemClock.uptimeMillis()
        val nowElapsed = SystemClock.elapsedRealtime()
        lastAccelMs = nowUptime

        val horizMag = hypot(rotAx, rotAy)
        if (horizMag.isFinite() && horizMag >= ACCEL_MOTION_TRIP_MS2) {
            lastAccelMotionElapsedMs = nowElapsed
            gpsFilter.noteAccelMotion(nowElapsed)
        }

        val s = settings ?: return
        if (isGpsTrackingActive() && !manualPaused) {
            val activeYaw = if ((nowUptime - lastGyroMs) < 300L) latestYaw else 0f
            tripEngine.onSensorSample(
                linearAx = rotAx,
                linearAy = rotAy,
                yawRadSec = activeYaw,
                gpsAccelTrendMs2 = gpsFilter.gpsAccelTrendMs2,
                nowElapsedMs = nowElapsed
            )
        }

        val tuning = MotionConfig.physicsForPreset(s.preset)
        val effAx = when {
            rotAx > tuning.deadzoneX -> rotAx - tuning.deadzoneX
            rotAx < -tuning.deadzoneX -> rotAx + tuning.deadzoneX
            else -> 0f
        }
        val effAy = when {
            rotAy > tuning.deadzoneY -> rotAy - tuning.deadzoneY
            rotAy < -tuning.deadzoneY -> rotAy + tuning.deadzoneY
            else -> 0f
        }
        val activeYaw = if (!softPaused && (nowUptime - lastGyroMs) < 300L) latestYaw else 0f
        val effYaw = when {
            activeYaw > tuning.deadzoneYaw -> activeYaw - tuning.deadzoneYaw
            activeYaw < -tuning.deadzoneYaw -> activeYaw + tuning.deadzoneYaw
            else -> 0f
        }
        val wakeMag = sqrt(effAx * effAx * 1.4f + effAy * effAy + effYaw * effYaw * 16f)

        if (wakeMag > WAKE_EFF_THRESHOLD || abs(effYaw) > 0.03f) {
            lastMotionElapsedMs = nowElapsed
            if (softPaused) {
                exitSoftPause()
            } else if (!isRunningFrameLoop && isScreenInteractive) {
                isSettled = false
                startFrameLoop()
            }
        } else if (!softPaused && !isRunningFrameLoop && isScreenInteractive && wakeMag > LOOP_WAKE_THRESHOLD) {
            isSettled = false
            startFrameLoop()
        }
    }

    override fun onSensorChanged(event: SensorEvent?) {
        event ?: return
        if (manualPaused) return

        when (event.sensor.type) {
            Sensor.TYPE_GRAVITY -> {
                if (event.values.size >= 3 &&
                    event.values[0].isFinite() &&
                    event.values[1].isFinite() &&
                    event.values[2].isFinite()
                ) {
                    gravity[0] = event.values[0]
                    gravity[1] = event.values[1]
                    gravity[2] = event.values[2]
                    hasGravity = true
                }
            }
            Sensor.TYPE_GYROSCOPE -> {
                if (event.values.size >= 3 &&
                    event.values[0].isFinite() &&
                    event.values[1].isFinite() &&
                    event.values[2].isFinite()
                ) {
                    latestYaw = if (hasGravity) {
                        val gLen = sqrt(
                            gravity[0] * gravity[0] +
                                gravity[1] * gravity[1] +
                                gravity[2] * gravity[2]
                        )
                        if (gLen > 4f) {
                            ((event.values[0] * gravity[0] +
                                event.values[1] * gravity[1] +
                                event.values[2] * gravity[2]) / gLen).finiteOrZero()
                        } else {
                            event.values[2]
                        }
                    } else {
                        event.values[2]
                    }
                    lastGyroMs = SystemClock.uptimeMillis()

                    val dzYaw = settings?.let { MotionConfig.physicsForPreset(it.preset).deadzoneYaw } ?: 0.06f
                    if (!softPaused && !isRunningFrameLoop && isScreenInteractive && abs(latestYaw) > dzYaw * 0.8f) {
                        isSettled = false
                        startFrameLoop()
                    }
                }
            }
            Sensor.TYPE_LINEAR_ACCELERATION -> {
                linearEventCount++
                val ax = event.values.getOrNull(0) ?: return
                val ay = event.values.getOrNull(1) ?: return
                val az = event.values.getOrNull(2) ?: 0f
                processLinearAccel(ax, ay, az)
            }
            Sensor.TYPE_ACCELEROMETER -> {
                val ex = event.values.getOrNull(0) ?: return
                val ey = event.values.getOrNull(1) ?: return
                val ez = event.values.getOrNull(2) ?: 0f
                if (!ex.isFinite() || !ey.isFinite() || !ez.isFinite()) return

                when (sensorMode) {
                    SensorMode.PROBE_DUAL -> {
                        if (!linearConfirmed && !switchPending) {
                            val mag = hypot(hypot(ex, ey), ez)
                            if (!probeAccelBaselineInit) {
                                lastProbeAccelMag = mag
                                probeAccelBaselineInit = true
                            } else {
                                val delta = abs(mag - lastProbeAccelMag)
                                lastProbeAccelMag = lastProbeAccelMag * 0.7f + mag * 0.3f
                                val linearLooksDead = abs(latestAx) < 0.02f && abs(latestAy) < 0.02f
                                if (delta > 0.8f && linearLooksDead) {
                                    probeAccelMovingTicks++
                                    if (probeAccelMovingTicks >= 6) {
                                        switchPending = true
                                        mainHandler.post { switchToAccelFallback() }
                                    }
                                } else if (delta < 0.25f) {
                                    probeAccelMovingTicks = 0
                                }
                            }
                        }
                    }
                    SensorMode.ACCEL_FALLBACK -> {
                        val dt = if (lastAccelNs == 0L) {
                            0.02f
                        } else {
                            ((event.timestamp - lastAccelNs) / 1_000_000_000f).coerceIn(0.001f, 0.2f)
                        }
                        lastAccelNs = event.timestamp
                        if (!gravityInitialized) {
                            gravity[0] = ex
                            gravity[1] = ey
                            gravity[2] = ez
                            gravityInitialized = true
                            hasGravity = true
                            processLinearAccel(0f, 0f, 0f)
                        } else {
                            val alpha = exp(-dt / 1.0f)
                            gravity[0] = alpha * gravity[0] + (1f - alpha) * ex
                            gravity[1] = alpha * gravity[1] + (1f - alpha) * ey
                            gravity[2] = alpha * gravity[2] + (1f - alpha) * ez
                            hasGravity = true
                            processLinearAccel(ex - gravity[0], ey - gravity[1], ez - gravity[2])
                        }
                    }
                    SensorMode.LINEAR_PRIMARY -> Unit
                }
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    // --- GPS & Smoothness Engine ---
    private fun hasLocationPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            this, Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(
                this, Manifest.permission.ACCESS_COARSE_LOCATION
            ) == PackageManager.PERMISSION_GRANTED
    }

    private fun restartGpsTick() {
        mainHandler.removeCallbacks(gpsTickRunnable)
        if (isGpsTrackingActive() && hasLocationPermission() && !manualPaused) {
            mainHandler.postDelayed(gpsTickRunnable, GPS_TICK_MS)
        }
    }

    @SuppressLint("MissingPermission")
    private fun updateGpsSubscription(force: Boolean) {
        if (!hasLocationPermission()) {
            stopGpsUpdates()
            currentGpsMode = null
            return
        }

        val activeTracking = isGpsTrackingActive() && !manualPaused && !softPaused
        val passiveWake = autoStartEnabled && softPaused && !manualPaused
        if (!activeTracking && !passiveWake) {
            stopGpsUpdates()
            currentGpsMode = null
            return
        }

        val nowElapsed = SystemClock.elapsedRealtime()
        val desiredMode = when {
            !activeTracking -> GpsMode.STANDBY
            smoothedSpeedKmh >= 5f -> GpsMode.ACTIVE
            nowElapsed - lastMovementElapsedMs < MotionConfig.GPS_IDLE_DOWNSHIFT_MS -> GpsMode.IDLE
            else -> GpsMode.STANDBY
        }

        if (!force && isGpsMonitoring && desiredMode == currentGpsMode) return
        currentGpsMode = desiredMode
        stopGpsUpdates()

        val (minTimeMs, minDistM) = when (desiredMode) {
            GpsMode.ACTIVE -> MotionConfig.GPS_POLL_ACTIVE_MS to MotionConfig.GPS_POLL_ACTIVE_DIST_M
            GpsMode.IDLE -> MotionConfig.GPS_POLL_IDLE_MS to MotionConfig.GPS_POLL_IDLE_DIST_M
            GpsMode.STANDBY -> MotionConfig.GPS_POLL_STANDBY_MS to MotionConfig.GPS_POLL_STANDBY_DIST_M
        }

        try {
            val lm = locationManager ?: return
            if (lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                lm.requestLocationUpdates(
                    LocationManager.GPS_PROVIDER,
                    minTimeMs,
                    minDistM,
                    this,
                    Looper.getMainLooper()
                )
                isGpsMonitoring = true
            }
        } catch (_: SecurityException) {
        } catch (_: Exception) {
        }
    }

    private fun stopGpsUpdates() {
        if (!isGpsMonitoring) return
        try {
            locationManager?.removeUpdates(this)
        } catch (_: Exception) {}
        isGpsMonitoring = false
    }

    override fun onLocationChanged(location: Location) {
        val nowElapsed = SystemClock.elapsedRealtime()
        val sample = gpsFilter.onLocation(location, nowElapsed) ?: return
        smoothedSpeedKmh = sample.speedKmh

        if (sample.hasFix && sample.speedKmh >= 4f) {
            lastMovementElapsedMs = nowElapsed
            lastMotionElapsedMs = nowElapsed
        }

        if (autoStartEnabled && softPaused && !manualPaused &&
            sample.hasFix && sample.speedKmh >= MotionConfig.GPS_AUTO_START_KMH
        ) {
            exitSoftPause()
            MotionTileService.requestSync(this)
        }

        val s = settings ?: return
        if (isGpsTrackingActive() && !manualPaused) {
            val stale = !sample.hasFix || sample.isTunnelHold
            pillView?.updateSpeed(sample.speedKmh.roundToInt(), stale = stale)
            val record = tripEngine.onGpsSample(
                sample = sample,
                gpsAccelTrendMs2 = gpsFilter.gpsAccelTrendMs2,
                presetId = s.preset,
                enabled = true,
                nowWallMs = System.currentTimeMillis(),
                nowElapsedMs = nowElapsed
            )
            if (record != null) saveTripRecordAsync(record)
        }

        updateGpsSubscription(force = false)
    }

    @Deprecated("Deprecated in Java")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
    override fun onProviderEnabled(provider: String) = Unit
    override fun onProviderDisabled(provider: String) = Unit

    private fun saveTripRecordAsync(record: TripRecord) {
        val appCtx = applicationContext
        Thread {
            try {
                TripHistoryStore.saveRecord(appCtx, record)
            } catch (_: Throwable) {}
        }.start()
    }

    private fun flushActiveTripSync() {
        val preset = settings?.preset ?: MotionConfig.PRESET_CAR_MOTO
        val record = tripEngine.flushIfEligible(
            presetId = preset,
            nowWallMs = System.currentTimeMillis(),
            nowElapsedMs = SystemClock.elapsedRealtime()
        )
        if (record != null) {
            try {
                TripHistoryStore.saveRecord(applicationContext, record)
            } catch (_: Throwable) {}
        }
    }

    // --- Smart Pause, Auto Disable & Fade ---
    private fun resetVelocity() {
        latestAx = 0f
        latestAy = 0f
        smoothedAx = 0f
        smoothedAy = 0f
        latestYaw = 0f
        smoothedYaw = 0f
        velX = 0f
        velY = 0f
        motionEnergy = 0f
        overlayView?.resetExtrude()
    }

    private fun checkSmartPause() {
        if (manualPaused) return
        val idleMs = SystemClock.elapsedRealtime() - lastMotionElapsedMs
        val autoDisableMs = autoDisableDelayMin.coerceIn(1, 60) * 60L * 1000L
        val smartPauseMs = smartPauseDelaySec.coerceIn(5, 300) * 1000L

        if (autoDisableEnabled && idleMs >= autoDisableMs) {
            stoppedExplicitly = true
            flushActiveTripSync()
            getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_SERVICE_ENABLED, false)
                .putBoolean(KEY_PAUSED, false)
                .apply()
            postAutoStopNotification(autoDisableDelayMin)
            stopForegroundCompat()
            stopSelf()
        } else if (smartPauseEnabled && idleMs >= smartPauseMs && !softPaused) {
            enterSoftPause()
        }
    }

    private fun enterSoftPause() {
        softPaused = true
        resetVelocity()
        if (isScreenInteractive) registerSensors(fast = false)
        updatePillVisibility()
        updateGpsSubscription(force = false)
        syncRenderLoop()
        animateFadeTo(0f)
        updateNotification()
    }

    private fun exitSoftPause() {
        softPaused = false
        lastMotionElapsedMs = SystemClock.elapsedRealtime()
        isSettled = false
        if (isScreenInteractive) registerSensors(fast = true)
        updatePillVisibility()
        updateGpsSubscription(force = false)
        restartGpsTick()
        syncRenderLoop()
        animateFadeTo(1f)
        updateNotification()
    }

    private fun animateFadeTo(target: Float) {
        val view = overlayView ?: return
        fadeAnimator?.cancel()
        val start = view.getFadeAlpha()
        if (abs(start - target) < 0.01f) {
            view.setFadeAlpha(target)
            return
        }
        fadeAnimator = ValueAnimator.ofFloat(start, target).apply {
            duration = if (target > start) 260L else 380L
            addUpdateListener { anim ->
                overlayView?.setFadeAlpha(anim.animatedValue as Float)
            }
            start()
        }
    }

    // --- Frame loop (Choreographer synced 60/90/120Hz + sleep saat diam) ---
    private fun startFrameLoop() {
        if (isRunningFrameLoop || manualPaused || softPaused || !isScreenInteractive) return
        isRunningFrameLoop = true
        lastFrameNanos = 0L
        lastDrawNanos = 0L
        choreographer?.removeFrameCallback(frameCallback)
        choreographer?.postFrameCallback(frameCallback)
    }

    private fun stopFrameLoop() {
        if (!isRunningFrameLoop) return
        isRunningFrameLoop = false
        choreographer?.removeFrameCallback(frameCallback)
    }

    private fun syncRenderLoop() {
        if (manualPaused || softPaused || !isScreenInteractive) {
            stopFrameLoop()
            return
        }
        val isRaindrop = settings?.pattern == MotionConfig.PATTERN_RAINDROP
        if (isRaindrop || !isSettled) {
            startFrameLoop()
        } else {
            stopFrameLoop()
        }
    }

    private fun stepFrame(frameTimeNanos: Long) {
        val view = overlayView
        val s = settings
        if (!isRunningFrameLoop || manualPaused || softPaused || !isScreenInteractive || view == null || s == null) {
            stopFrameLoop()
            return
        }

        val nowMs = SystemClock.uptimeMillis()
        val dtSec = if (lastFrameNanos == 0L) {
            0.016f
        } else {
            ((frameTimeNanos - lastFrameNanos) / 1_000_000_000f).coerceIn(0.001f, 0.05f)
        }
        lastFrameNanos = frameTimeNanos

        val tuning = MotionConfig.physicsForPreset(s.preset)
        val sensScale = (s.sensitivity / 100f).coerceIn(0.4f, 1.8f)

        val rawTargetAx = if (nowMs - lastAccelMs < 150L) latestAx.finiteOrZero() else 0f
        val rawTargetAy = if (nowMs - lastAccelMs < 150L) latestAy.finiteOrZero() else 0f
        val rawTargetYaw = if (nowMs - lastGyroMs < 300L) latestYaw.finiteOrZero() else 0f

        val smoothRate = tuning.accelSmoothingRate.finiteOrZero().coerceIn(4f, 40f)
        val alpha = 1f - exp(-dtSec * smoothRate)
        smoothedAx = (smoothedAx + (rawTargetAx - smoothedAx) * alpha).finiteOrZero()
        smoothedAy = (smoothedAy + (rawTargetAy - smoothedAy) * alpha).finiteOrZero()
        smoothedYaw = (smoothedYaw + (rawTargetYaw - smoothedYaw) * (1f - exp(-dtSec * 8.5f))).finiteOrZero()

        if (rawTargetAx == 0f && abs(smoothedAx) < 0.01f) smoothedAx = 0f
        if (rawTargetAy == 0f && abs(smoothedAy) < 0.01f) smoothedAy = 0f
        if (rawTargetYaw == 0f && abs(smoothedYaw) < 0.005f) smoothedYaw = 0f

        val effAx = when {
            smoothedAx > tuning.deadzoneX -> smoothedAx - tuning.deadzoneX
            smoothedAx < -tuning.deadzoneX -> smoothedAx + tuning.deadzoneX
            else -> 0f
        }
        val effAy = when {
            smoothedAy > tuning.deadzoneY -> smoothedAy - tuning.deadzoneY
            smoothedAy < -tuning.deadzoneY -> smoothedAy + tuning.deadzoneY
            else -> 0f
        }
        val effYaw = when {
            smoothedYaw > tuning.deadzoneYaw -> smoothedYaw - tuning.deadzoneYaw
            smoothedYaw < -tuning.deadzoneYaw -> smoothedYaw + tuning.deadzoneYaw
            else -> 0f
        }

        val effMag = sqrt(effAx * effAx * 1.4f + effAy * effAy + effYaw * effYaw * 16f)
        if (effMag > WAKE_EFF_THRESHOLD || abs(effYaw) > 0.03f) {
            lastMotionElapsedMs = SystemClock.elapsedRealtime()
        }

        val maxVelPx = (tuning.maxSpeedDp * density * sensScale.coerceIn(0.6f, 1.8f)).coerceAtLeast(10f)
        if (effAx != 0f || effYaw != 0f) {
            val axTerm = (-effAx) * tuning.gainXDp * tuning.lateralGainScale
            val yawTerm = effYaw * tuning.yawGainDp
            velX += (axTerm + yawTerm) * density * dtSec * sensScale
            isSettled = false
        }
        velX = (velX.finiteOrZero() * exp(-tuning.dampingX * dtSec)).coerceIn(-maxVelPx, maxVelPx)
        val dxPx = velX * dtSec
        scrollX = wrapModulo(scrollX + dxPx, view.getTileW())

        if (effAy != 0f) {
            val ayTerm = effAy * tuning.gainYDp * tuning.longitudinalGainScale
            velY += ayTerm * density * dtSec * sensScale
            isSettled = false
        }
        velY = (velY.finiteOrZero() * exp(-tuning.dampingY * dtSec)).coerceIn(-maxVelPx * 0.85f, maxVelPx * 0.85f)
        val dyPx = velY * dtSec
        scrollY = wrapModulo(scrollY + dyPx, view.getTileH())

        val speedNormX = velX / (260f * density)
        val speedNormY = velY / (260f * density)
        val velRot = speedNormX * 55f + speedNormY * 22f
        if (abs(velRot) > 0.25f) {
            shapeAngle = (shapeAngle + velRot * dtSec) % 360f
            dynamicPhase += dtSec * (1.2f + motionEnergy * 2.2f)
        }

        val targetEnergy = (effMag / 2.6f).coerceIn(0f, 1f)
        val energySpeed = if (targetEnergy > motionEnergy) 14f else 7.5f
        motionEnergy = (motionEnergy + (dtSec * energySpeed).coerceAtMost(1f) * (targetEnergy - motionEnergy))
            .finiteOrZero()
            .coerceIn(0f, 1f)

        if (s.pattern == MotionConfig.PATTERN_RAINDROP) {
            val moving = motionEnergy > 0.02f ||
                abs(velX) > 1.2f * density ||
                abs(velY) > 1.2f * density ||
                view.hasActiveExtrude()
            val rintikRate = tuning.rintikTimeScale.finiteOrZero().coerceIn(0.4f, 2.0f)

            if (moving) {
                lastDrawNanos = frameTimeNanos
                view.stepRintik(
                    dtSec = dtSec,
                    dxPx = dxPx,
                    dyPx = dyPx,
                    vxPx = velX,
                    vyPx = velY,
                    energy = motionEnergy,
                    angle = shapeAngle,
                    timeScale = 0.88f * rintikRate,
                    targetCalmDim = 1.0f,
                    s = s
                )
            } else {
                val calmElapsedNs = frameTimeNanos - lastDrawNanos
                if (lastDrawNanos == 0L || calmElapsedNs >= 15_500_000L) {
                    val stepDt = if (lastDrawNanos == 0L) {
                        dtSec
                    } else {
                        (calmElapsedNs / 1_000_000_000f).coerceIn(0.008f, 0.05f)
                    }
                    lastDrawNanos = frameTimeNanos
                    view.stepRintik(
                        dtSec = stepDt,
                        dxPx = 0f,
                        dyPx = 0f,
                        vxPx = 0f,
                        vyPx = 0f,
                        energy = 0f,
                        angle = shapeAngle,
                        timeScale = 1.0f * rintikRate,
                        targetCalmDim = 0.86f,
                        s = s
                    )
                }
            }
            if (isRunningFrameLoop) choreographer?.postFrameCallback(frameCallback)
            return
        }

        if (effAx == 0f && effAy == 0f && effYaw == 0f &&
            abs(velX) < 1.0f * density && abs(velY) < 1.0f * density &&
            motionEnergy < 0.004f
        ) {
            velX = 0f
            velY = 0f
            motionEnergy = 0f
            if (!view.hasActiveExtrude()) {
                if (!isSettled) {
                    isSettled = true
                    view.updateMotion(scrollX, scrollY, 0f, 0f, 0f, 0f, dtSec, 0f, shapeAngle, dynamicPhase, s)
                }
                stopFrameLoop()
                return
            }
        }

        view.updateMotion(scrollX, scrollY, dxPx, dyPx, velX, velY, dtSec, motionEnergy, shapeAngle, dynamicPhase, s)
        if (isRunningFrameLoop) choreographer?.postFrameCallback(frameCallback)
    }

    // --- Notification & Foreground Compatibility (Android 14+) ---
    private fun createNotificationChannel() {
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

        val pauseLabel = if (manualPaused) "Lanjutkan" else "Jeda"
        val presetLabel = MotionConfig.profileById(settings?.preset ?: MotionConfig.PRESET_CAR_MOTO)?.label ?: "Kustom"
        val statusText = when {
            manualPaused -> "Overlay dijeda"
            softPaused && autoStartEnabled -> "Standby auto-start · menunggu gerak"
            softPaused -> "Mode hemat daya (tidak ada gerak)"
            gpsMode == GPS_MODE_SENSOR_ONLY && settings?.gpsMasterEnabled == true -> "Overlay aktif · Sensor Murni ($presetLabel)"
            else -> "Overlay aktif · $presetLabel"
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setContentTitle(if (manualPaused) "TenangdiJalan dijeda" else "TenangdiJalan")
            .setContentText(statusText)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .addAction(0, pauseLabel, pauseIntent)
            .addAction(0, "Berhenti", stopIntent)
            .build()
    }

    private fun updateNotification() {
        try {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(NOTIFICATION_ID, buildNotification())
        } catch (_: SecurityException) {}
    }

    private fun postAutoStopNotification(minutes: Int) {
        try {
            val notif = NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_menu_compass)
                .setContentTitle("TenangdiJalan dimatikan otomatis")
                .setContentText("Tidak ada pergerakan terdeteksi selama $minutes menit.")
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .build()
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(AUTO_STOP_NOTIF_ID, notif)
        } catch (_: SecurityException) {}
    }

    private fun startForegroundCompat(force: Boolean) {
        val wantLocation = isGpsTrackingActive() && hasLocationPermission()
        if (!force && wantLocation == activeFgsWithLocation) return
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val fgsTypes = if (wantLocation) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE or
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
            } else {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            }
            try {
                startForeground(NOTIFICATION_ID, notification, fgsTypes)
                activeFgsWithLocation = wantLocation
            } catch (_: SecurityException) {
                try {
                    startForeground(
                        NOTIFICATION_ID,
                        notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                    )
                } catch (_: Throwable) {}
                activeFgsWithLocation = false
            } catch (_: Throwable) {
                activeFgsWithLocation = false
            }
        } else {
            try {
                startForeground(NOTIFICATION_ID, notification)
                activeFgsWithLocation = wantLocation
            } catch (_: Throwable) {}
        }
    }

    private fun stopForegroundCompat() {
        try {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } catch (_: Throwable) {}
    }

    // --- Canvas View: Sterile Screen + WindowInsets Dim + RintikEngine + Extrude ---
    private class MotionCanvasView(context: Context) : View(context) {
        private var widthPx = 1080
        private var heightPx = 2400
        private var pxPerDp = resources.displayMetrics.density.coerceAtLeast(1f)
        private var landscape = false

        private var statusBarTopPx = dp(38f)
        private var cutoutLeftPx = 0f
        private var cutoutRightPx = 0f

        private var sideBandW = dp(60f)
        private var horizBandH = dp(74f)
        private var innerGrowBandPx = dp(16f)
        private var sterileCornerRadius = dp(28f)
        private val sterileRect = RectF()
        private val sterilePath = Path()

        private var activeSettings: MotionConfig.MotionSettings? = null
        private var cachedDensityMode: String = ""
        private var tileW = RaindropLayout.TILE_W_DP * pxPerDp
        private var tileH = RaindropLayout.TILE_H_DP * pxPerDp
        private var tilePoints: List<RaindropLayout.DropPoint> = emptyList()

        private val rintikEngine = RintikEngine(20261220L)
        private val globalExtrude = SmoothExtrudeState()
        private val evalOut = FloatArray(2)
        private val offsetOut = FloatArray(2)

        private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val trailPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val shapePath = Path()
        private val shapeRect = RectF()

        private var worldOffsetX = 0f
        private var worldOffsetY = 0f
        private var energy = 0f
        private var rotDeg = 0f
        private var dynamicPhase = 0f
        private var fadeAlpha = 1f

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
                rebuildMetrics()
                insets
            }
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            requestApplyInsets()
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            if (w > 0 && h > 0) {
                widthPx = w
                heightPx = h
                landscape = w > h
                rebuildMetrics()
            }
        }

        private fun dp(value: Float): Float = value * pxPerDp

        fun getTileW(): Float = tileW.coerceAtLeast(1f)
        fun getTileH(): Float = tileH.coerceAtLeast(1f)
        fun getFadeAlpha(): Float = fadeAlpha

        fun hasActiveExtrude(): Boolean {
            val s = activeSettings ?: return false
            if (!s.extrudeEnabled) return false
            val st = if (s.pattern == MotionConfig.PATTERN_RAINDROP) rintikEngine.extrudeState else globalExtrude
            return st.energy > 0.008f || st.hasRenderablePath
        }

        fun resetExtrude() {
            globalExtrude.reset()
            rintikEngine.resetExtrudes()
            invalidate()
        }

        fun setFadeAlpha(alpha: Float) {
            fadeAlpha = alpha.finiteOrZero().coerceIn(0f, 1f)
            invalidate()
        }

        fun onScreenSizeChanged(w: Int, h: Int, density: Float, isLand: Boolean) {
            widthPx = w.coerceAtLeast(1)
            heightPx = h.coerceAtLeast(1)
            pxPerDp = density.coerceAtLeast(1f)
            landscape = isLand
            rebuildMetrics()
        }

        fun applySettings(s: MotionConfig.MotionSettings) {
            activeSettings = s
            if (cachedDensityMode != s.density) {
                cachedDensityMode = s.density
                tilePoints = RaindropLayout.generateTile(s.density)
            }
            if (!s.extrudeEnabled) {
                globalExtrude.reset()
                rintikEngine.resetExtrudes()
            }
            rintikEngine.updateSizeScale(s.size / 100f)
            rebuildMetrics()
            invalidate()
        }

        private fun rebuildMetrics() {
            val s = activeSettings ?: return
            val w = (if (width > 0) width else widthPx).toFloat().coerceAtLeast(dp(120f))
            val h = (if (height > 0) height else heightPx).toFloat().coerceAtLeast(dp(160f))
            val isLand = w > h

            tileW = RaindropLayout.TILE_W_DP * pxPerDp
            tileH = RaindropLayout.TILE_H_DP * pxPerDp

            val sizeScale = (s.size / 100f).coerceIn(0.4f, 5.0f)
            val (sidePx, horizPx) = RaindropLayout.computeBandsPx(
                usableW = w,
                usableH = h,
                isLandscape = isLand,
                spreadPercent = s.spreadPercent,
                sizeScale = sizeScale,
                pxPerDp = pxPerDp
            )
            sideBandW = sidePx
            horizBandH = horizPx

            val offscreenPad = dp(500f)
            val sLeft = minOf(sideBandW, w * 0.5f - dp(20f))
            val sRight = maxOf(w - sideBandW, w * 0.5f + dp(20f))
            val sTop = if (s.areaMode == MotionConfig.AREA_SIDES) {
                -offscreenPad
            } else {
                minOf(horizBandH, h * 0.5f - dp(20f))
            }
            val sBottom = if (s.areaMode == MotionConfig.AREA_SIDES) {
                h + offscreenPad
            } else {
                maxOf(h - horizBandH, h * 0.5f + dp(20f))
            }
            sterileRect.set(sLeft, sTop, sRight, sBottom)
            sterileCornerRadius = minOf(
                if (isLand) dp(22f) else dp(28f),
                minOf(sterileRect.width(), sterileRect.height()) * 0.4f
            )
            sterilePath.reset()
            sterilePath.addRoundRect(sterileRect, sterileCornerRadius, sterileCornerRadius, Path.Direction.CW)

            val spreadFrac = MotionConfig.spreadFraction(s.spreadPercent)
            innerGrowBandPx = minOf(sideBandW, horizBandH) * (0.28f + 0.06f * spreadFrac)

            if (cachedDensityMode != s.density) {
                cachedDensityMode = s.density
                tilePoints = RaindropLayout.generateTile(s.density)
            }

            rintikEngine.configure(
                frameLeft = 0f,
                frameTop = 0f,
                frameRight = w,
                frameBottom = h,
                sideBandW = sideBandW,
                horizBandH = horizBandH,
                sterileLeft = sterileRect.left,
                sterileTop = sterileRect.top,
                sterileRight = sterileRect.right,
                sterileBottom = sterileRect.bottom,
                sterileCornerRadius = sterileCornerRadius,
                areaMode = s.areaMode,
                densityMode = s.density,
                spreadPercent = s.spreadPercent,
                sizeScale = sizeScale,
                pxPerDp = pxPerDp
            )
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
            phase: Float,
            s: MotionConfig.MotionSettings
        ) {
            if (activeSettings !== s) activeSettings = s
            if (cachedDensityMode != s.density) {
                cachedDensityMode = s.density
                tilePoints = RaindropLayout.generateTile(s.density)
            }
            worldOffsetX = offsetX
            worldOffsetY = offsetY
            energy = motionEnergy
            rotDeg = angle
            dynamicPhase = phase

            SmoothExtrudeRenderer.update(
                state = globalExtrude,
                dxPx = dxPx,
                dyPx = dyPx,
                vxPx = vxPx,
                vyPx = vyPx,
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

        fun stepRintik(
            dtSec: Float,
            dxPx: Float,
            dyPx: Float,
            vxPx: Float,
            vyPx: Float,
            energy: Float,
            angle: Float,
            timeScale: Float,
            targetCalmDim: Float,
            s: MotionConfig.MotionSettings
        ) {
            if (activeSettings !== s) activeSettings = s
            this.energy = energy
            this.rotDeg = angle
            rintikEngine.step(
                dtSec = dtSec,
                dxPx = dxPx,
                dyPx = dyPx,
                vxPx = vxPx,
                vyPx = vyPx,
                timeScale = timeScale,
                targetCalmDim = targetCalmDim,
                settings = s
            )
            invalidate()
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

        private fun statusBarDimFactor(drawX: Float, drawY: Float, viewW: Float): Float {
            val inBar = (statusBarTopPx > 0f && drawY < statusBarTopPx) ||
                (cutoutLeftPx > 0f && drawX < cutoutLeftPx) ||
                (cutoutRightPx > 0f && drawX > viewW - cutoutRightPx)
            return if (inBar) 0.72f else 1.0f
        }

        private fun drawDotWithHalo(
            canvas: Canvas,
            shapeMode: String,
            px: Float,
            py: Float,
            radius: Float,
            alphaInt: Int,
            r: Int,
            g: Int,
            b: Int,
            haloRgb: Int,
            shiftY: Float,
            pInner: Float,
            pOuter: Float,
            localRot: Float
        ) {
            val outerHaloA = (alphaInt * 0.16f).roundToInt().coerceIn(0, 96)
            val innerHaloA = (alphaInt * 0.28f).roundToInt().coerceIn(0, 140)
            dotPaint.color = Color.argb(alphaInt, r, g, b)
            haloPaint.color = Color.argb(outerHaloA, haloRgb, haloRgb, haloRgb)

            if (shapeMode == MotionConfig.SHAPE_CIRCLE) {
                canvas.drawCircle(px, py + shiftY, radius + pOuter, haloPaint)
                haloPaint.color = Color.argb(innerHaloA, haloRgb, haloRgb, haloRgb)
                canvas.drawCircle(px, py + shiftY, radius + pInner, haloPaint)
                canvas.drawCircle(px, py, radius, dotPaint)
            } else {
                canvas.save()
                canvas.translate(px, py)
                canvas.rotate(localRot)

                canvas.save()
                canvas.translate(0f, shiftY)
                ShapeRenderer.buildShapePath(shapeMode, radius + pOuter, shapePath, shapeRect)
                canvas.drawPath(shapePath, haloPaint)
                haloPaint.color = Color.argb(innerHaloA, haloRgb, haloRgb, haloRgb)
                ShapeRenderer.buildShapePath(shapeMode, radius + pInner, shapePath, shapeRect)
                canvas.drawPath(shapePath, haloPaint)
                canvas.restore()

                ShapeRenderer.buildShapePath(shapeMode, radius, shapePath, shapeRect)
                canvas.drawPath(shapePath, dotPaint)
                canvas.restore()
            }
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val s = activeSettings ?: return
            if (fadeAlpha <= 0.005f) return

            val viewW = (if (width > 0) width else widthPx).toFloat()
            val viewH = (if (height > 0) height else heightPx).toFloat()
            if (viewW <= 0f || viewH <= 0f) return

            val baseAlpha = (s.opacity / 100f * 255f).roundToInt().coerceIn(0, 255)
            val userAlpha = (baseAlpha * fadeAlpha).roundToInt().coerceIn(0, 255)
            if (userAlpha < 2) return

            val r = Color.red(s.dotColor)
            val g = Color.green(s.dotColor)
            val b = Color.blue(s.dotColor)
            val haloRgb = if (Color.luminance(s.dotColor) < 0.35f) 255 else 0

            val sizeScale = (s.size / 100f).coerceIn(0.4f, 5.0f)
            val effScale = RaindropLayout.effectiveScale(sizeScale)
            val basePx = RaindropLayout.BASE_DOT_DP * pxPerDp * effScale
            val padScale = effScale.coerceAtMost(1.6f)
            val shadowShiftY = dp(0.5f) * padScale
            val innerPad = dp(0.7f) * padScale
            val outerPad = dp(1.5f) * padScale
            val shapeReach = if (s.shape == MotionConfig.SHAPE_CIRCLE) 1.0f else 1.24f
            val wideBlend = ((s.spreadPercent - 65f) / 30f).coerceIn(0f, 1f)
            val useCompactLayers = s.density == MotionConfig.DENSITY_HIGH

            val innerLeft = sterileRect.left + sterileCornerRadius
            val innerRight = sterileRect.right - sterileCornerRadius
            val innerTop = sterileRect.top + sterileCornerRadius
            val innerBottom = sterileRect.bottom - sterileCornerRadius
            val hasInnerReject = innerLeft < innerRight && innerTop < innerBottom

            canvas.save()
            canvas.clipRect(0f, 0f, viewW, viewH)
            canvas.clipOutPath(sterilePath)

            if (s.pattern == MotionConfig.PATTERN_RAINDROP) {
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
                        RintikEngine.computeMemberOffset(m, mainFullR, memberFullR, pxPerDp, offsetOut)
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

                        val narrowAlpha = if (sterileScale < 0.35f) sterileScale / 0.35f else 1f
                        val edgeAlpha = narrowAlpha + (smoothScale - narrowAlpha) * wideBlend
                        val barDim = statusBarDimFactor(drawX, drawY, viewW)
                        val dotAlpha = (userAlpha * m.alphaWeight * lifeAlpha * calmDim * edgeAlpha * barDim)
                            .roundToInt()
                            .coerceIn(0, 255)
                        if (dotAlpha < 4) continue

                        val localRot = if (s.shape == MotionConfig.SHAPE_CIRCLE) 0f else rotDeg + (m.seed % 360) * 0.25f

                        SmoothExtrudeRenderer.draw(
                            canvas = canvas,
                            paint = trailPaint,
                            state = rintikEngine.extrudeState,
                            shapeMode = s.shape,
                            shapePath = shapePath,
                            shapeRect = shapeRect,
                            dotX = drawX,
                            dotY = drawY,
                            dotRadiusPx = radius,
                            dotColorRgb = s.dotColor,
                            dotAlphaInt = dotAlpha,
                            dotLifeAlpha = lifeAlpha,
                            dotRotDeg = localRot,
                            density = pxPerDp,
                            enabled = s.extrudeEnabled,
                            style = s.extrudeStyle,
                            intensityPercent = s.extrudeIntensity,
                            thicknessPercent = s.extrudeThickness,
                            compactLayers = useCompactLayers
                        )

                        val shScale = (sterileScale * lifeScale).coerceIn(0.2f, 1f)
                        drawDotWithHalo(
                            canvas, s.shape, drawX, drawY, radius, dotAlpha,
                            r, g, b, haloRgb, shadowShiftY * shScale,
                            innerPad * shScale, outerPad * shScale, localRot
                        )
                    }
                }
                canvas.restore()
                return
            }

            if (tilePoints.isEmpty()) {
                canvas.restore()
                return
            }

            val isDynamic = s.pattern == PATTERN_DYNAMIC
            val bleedMargin = dp(20f) * effScale.coerceAtMost(2.5f)
            val baseOriginX = -bleedMargin + wrapModulo(worldOffsetX, tileW) - tileW
            val baseOriginY = -bleedMargin + wrapModulo(worldOffsetY, tileH) - tileH
            val txCount = ceil((viewW + bleedMargin * 2f) / tileW).toInt() + 2
            val tyCount = ceil((viewH + bleedMargin * 2f) / tileH).toInt() + 2

            for (ty in 0 until tyCount) {
                val tileY = baseOriginY + ty * tileH
                for (tx in 0 until txCount) {
                    val tileX = baseOriginX + tx * tileW
                    for (i in tilePoints.indices) {
                        val p = tilePoints[i]
                        var drawX = tileX + p.u * tileW
                        var drawY = tileY + p.v * tileH
                        if (isDynamic) {
                            drawX += dp(2.4f) * sin(dynamicPhase * 0.85f + p.seed * 1.13f)
                            drawY += dp(2.4f) * cos(dynamicPhase * 0.8f + p.seed * 1.47f)
                        }

                        if (drawX < -bleedMargin || drawX > viewW + bleedMargin ||
                            drawY < -bleedMargin || drawY > viewH + bleedMargin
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

                        val narrowAlpha = if (sterileScale < 0.35f) sterileScale / 0.35f else 1f
                        val edgeAlpha = narrowAlpha + (smoothScale - narrowAlpha) * wideBlend
                        val barDim = statusBarDimFactor(drawX, drawY, viewW)
                        val dotAlpha = (userAlpha * p.alphaFactor * edgeAlpha * barDim)
                            .roundToInt()
                            .coerceIn(0, 255)
                        if (dotAlpha < 4) continue

                        val localRot = if (s.shape == MotionConfig.SHAPE_CIRCLE) {
                            0f
                        } else {
                            rotDeg + (p.seed % 360) * 0.25f + if (isDynamic) p.seed * 6f else 0f
                        }

                        SmoothExtrudeRenderer.draw(
                            canvas = canvas,
                            paint = trailPaint,
                            state = globalExtrude,
                            shapeMode = s.shape,
                            shapePath = shapePath,
                            shapeRect = shapeRect,
                            dotX = drawX,
                            dotY = drawY,
                            dotRadiusPx = radius,
                            dotColorRgb = s.dotColor,
                            dotAlphaInt = dotAlpha,
                            dotLifeAlpha = 1f,
                            dotRotDeg = localRot,
                            density = pxPerDp,
                            enabled = s.extrudeEnabled,
                            style = s.extrudeStyle,
                            intensityPercent = s.extrudeIntensity,
                            thicknessPercent = s.extrudeThickness,
                            compactLayers = useCompactLayers
                        )

                        val shScale = sterileScale.coerceIn(0.2f, 1f)
                        drawDotWithHalo(
                            canvas, s.shape, drawX, drawY, radius, dotAlpha,
                            r, g, b, haloRgb, shadowShiftY * shScale,
                            innerPad * shScale, outerPad * shScale, localRot
                        )
                    }
                }
            }
            canvas.restore()
        }
    }

    // --- Stealth Edge Speed Pill (Scaled Size + Adjustable Opacity) ---
    private class EdgeSpeedPillView(context: Context, private val density: Float) : View(context) {
        private var pillScale = DEFAULT_EDGE_PILL_SIZE / 100f
        private var pillOpacity = DEFAULT_EDGE_PILL_OPACITY / 100f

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
            textSize = 13f * density
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        private val unitPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xB3FFFFFF.toInt()
            textSize = 8.2f * density
            textAlign = Paint.Align.CENTER
        }

        private var speedText = "0"
        private var isStale = false
        private val rect = RectF()
        private var accentColor = Color.WHITE
        private var pillTextColor = Color.WHITE

        init {
            textPaint.textSize = 13f * density * pillScale
            unitPaint.textSize = 8.2f * density * pillScale
            borderPaint.strokeWidth = (1f * density * pillScale).coerceAtLeast(1f)
            alpha = pillOpacity
        }

        fun updateStyle(color: Int, sizePercent: Int, opacityPercent: Int) {
            val nextScale = sizePercent.coerceIn(MIN_EDGE_PILL_SIZE, MAX_EDGE_PILL_SIZE) / 100f
            val nextOpacity = opacityPercent.coerceIn(MIN_EDGE_PILL_OPACITY, MAX_EDGE_PILL_OPACITY) / 100f

            var needsLayout = false
            var needsDraw = false

            if (accentColor != color) {
                accentColor = color
                pillTextColor = if (Color.luminance(color) < 0.35f) Color.WHITE else color
                borderPaint.color = Color.argb(
                    110,
                    Color.red(pillTextColor),
                    Color.green(pillTextColor),
                    Color.blue(pillTextColor)
                )
                textPaint.color = if (isStale) 0x99FFFFFF.toInt() else pillTextColor
                needsDraw = true
            }

            if (abs(pillScale - nextScale) > 0.005f) {
                pillScale = nextScale
                textPaint.textSize = 13f * density * pillScale
                unitPaint.textSize = 8.2f * density * pillScale
                borderPaint.strokeWidth = (1f * density * pillScale).coerceAtLeast(1f)
                needsLayout = true
                needsDraw = true
            }

            if (abs(pillOpacity - nextOpacity) > 0.005f) {
                pillOpacity = nextOpacity
                alpha = pillOpacity
            }

            if (needsLayout) requestLayout()
            if (needsDraw) invalidate()
        }

        fun updateSpeed(kmh: Int, stale: Boolean) {
            val nextText = kmh.coerceAtLeast(0).toString()
            if (speedText == nextText && isStale == stale) return
            speedText = nextText
            isStale = stale
            textPaint.color = if (stale) 0x99FFFFFF.toInt() else pillTextColor
            invalidate()
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val w = (48 * density * pillScale).roundToInt()
            val h = (44 * density * pillScale).roundToInt()
            setMeasuredDimension(w, h)
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val pad = (1.5f * density * pillScale).coerceAtLeast(1f)
            rect.set(pad, pad, width - pad, height - pad)
            val r = 14f * density * pillScale
            canvas.drawRoundRect(rect, r, r, bgPaint)
            canvas.drawRoundRect(rect, r, r, borderPaint)

            val cx = width / 2f
            canvas.drawText(speedText, cx, height * 0.50f, textPaint)
            canvas.drawText(if (isStale) "GPS..." else "km/j", cx, height * 0.78f, unitPaint)
        }
    }
}
