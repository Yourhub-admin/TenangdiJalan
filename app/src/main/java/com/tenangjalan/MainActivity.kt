package com.tenangjalan

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

internal object ShapeRenderer {
    fun buildShapePath(shapeMode: String, radius: Float, outPath: Path, outRect: RectF) {
        outPath.reset()
        when (shapeMode) {
            MotionConfig.SHAPE_SQUARE -> {
                val c = radius * 0.28f
                outRect.set(-radius, -radius, radius, radius)
                outPath.addRoundRect(outRect, c, c, Path.Direction.CW)
            }
            MotionConfig.SHAPE_TRIANGLE -> {
                for (i in 0 until 3) {
                    val a = Math.toRadians((i * 120 - 90).toDouble())
                    val px = (cos(a) * radius * 1.18f).toFloat()
                    val py = (sin(a) * radius * 1.18f).toFloat()
                    if (i == 0) outPath.moveTo(px, py) else outPath.lineTo(px, py)
                }
                outPath.close()
            }
            MotionConfig.SHAPE_DIAMOND -> {
                outPath.moveTo(0f, -radius * 1.18f)
                outPath.lineTo(radius * 0.92f, 0f)
                outPath.lineTo(0f, radius * 1.18f)
                outPath.lineTo(-radius * 0.92f, 0f)
                outPath.close()
            }
            MotionConfig.SHAPE_STAR -> {
                val outer = radius * 1.24f
                val inner = radius * 0.54f
                for (i in 0 until 10) {
                    val r = if (i % 2 == 0) outer else inner
                    val a = Math.toRadians((i * 36 - 90).toDouble())
                    val px = (cos(a) * r).toFloat()
                    val py = (sin(a) * r).toFloat()
                    if (i == 0) outPath.moveTo(px, py) else outPath.lineTo(px, py)
                }
                outPath.close()
            }
        }
    }
}

internal class SmoothExtrudeState {
    companion object {
        const val MAX_SAMPLES = 64
        const val SAMPLE_MASK = MAX_SAMPLES - 1
        const val LAYER_COUNT = 6
        const val MAX_STAMPS = 18
    }

    // Ring buffer O(1): head = sample terbaru; index logis i = (head - i) and SAMPLE_MASK
    val offX = FloatArray(MAX_SAMPLES)
    val offY = FloatArray(MAX_SAMPLES)
    val ageSec = FloatArray(MAX_SAMPLES)
    var head: Int = 0
    var sampleCount: Int = 0
    var timeSincePushSec: Float = 0f

    var lastMoveDirX: Float = 0f
    var lastMoveDirY: Float = 0f

    var smoothVx: Float = 0f
    var smoothVy: Float = 0f
    var velocityInitialized: Boolean = false
    var energy: Float = 0f

    // Mode Solid: 6 layer ribbon Path dibangun sekali per frame
    val layerPaths = Array(LAYER_COUNT) { Path() }

    // Mode Putus-Putus: koordinat mini-stamp dibangun sekali per frame (zero alloc saat onDraw)
    val stampX = FloatArray(MAX_STAMPS)
    val stampY = FloatArray(MAX_STAMPS)
    val stampFrac = FloatArray(MAX_STAMPS)
    val stampAngleDeg = FloatArray(MAX_STAMPS)
    var stampCount: Int = 0

    var hasRenderablePath: Boolean = false
    var effectiveTailLenPx: Float = 0f

    fun idx(logicalIndex: Int): Int = (head - logicalIndex) and SAMPLE_MASK

    fun reset() {
        head = 0
        sampleCount = 0
        timeSincePushSec = 0f
        lastMoveDirX = 0f
        lastMoveDirY = 0f
        smoothVx = 0f
        smoothVy = 0f
        velocityInitialized = false
        energy = 0f
        stampCount = 0
        hasRenderablePath = false
        effectiveTailLenPx = 0f
        for (i in 0 until LAYER_COUNT) layerPaths[i].reset()
    }
}

internal object SmoothExtrudeRenderer {
    private val LEN_FRACS = floatArrayOf(1.00f, 0.82f, 0.64f, 0.46f, 0.30f, 0.16f)
    private val WIDTH_FRACS = floatArrayOf(0.22f, 0.36f, 0.50f, 0.66f, 0.82f, 1.00f)
    private val TARGET_CUM_ALPHA = floatArrayOf(0.12f, 0.26f, 0.42f, 0.60f, 0.80f, 1.00f)

    fun update(
        state: SmoothExtrudeState,
        dxPx: Float,
        dyPx: Float,
        vxPx: Float,
        vyPx: Float,
        dtSec: Float,
        density: Float,
        enabled: Boolean,
        mode: String,
        style: String,
        intensityPercent: Int,
        lengthPercent: Int,
        thicknessPercent: Int
    ) {
        if (!enabled) {
            state.reset()
            return
        }

        val dt = dtSec.coerceIn(0.001f, 0.05f)
        val safeDensity = density.coerceAtLeast(0.08f)
        val intensity = intensityPercent.coerceIn(
            MotionConfig.MIN_EXTRUDE_INTENSITY,
            MotionConfig.MAX_EXTRUDE_INTENSITY
        ) / 100f
        val lengthFactor = lengthPercent.coerceIn(
            MotionConfig.MIN_EXTRUDE_LENGTH,
            MotionConfig.MAX_EXTRUDE_LENGTH
        ) / 100f
        val thickFactor = thicknessPercent.coerceIn(
            MotionConfig.MIN_EXTRUDE_THICKNESS,
            MotionConfig.MAX_EXTRUDE_THICKNESS
        ) / 100f

        val maxAgeSec = (0.34f + 0.22f * intensity) * (0.62f + 0.48f * lengthFactor)

        val speed = hypot(vxPx, vyPx)
        if (!state.velocityInitialized) {
            state.smoothVx = vxPx
            state.smoothVy = vyPx
            state.velocityInitialized = true
        }

        val dvx = vxPx - state.smoothVx
        val dvy = vyPx - state.smoothVy
        val impulseMag = hypot(dvx, dvy)

        val baselineAlpha = 1f - exp(-dt * 2.6f)
        state.smoothVx += dvx * baselineAlpha
        state.smoothVy += dvy * baselineAlpha

        val rawEnergy = if (mode == MotionConfig.EXTRUDE_MODE_SPEED) {
            val thresholdPx = 8f * safeDensity
            val maxSpeedPx = 170f * safeDensity
            ((speed - thresholdPx) / (maxSpeedPx - thresholdPx)).coerceIn(0f, 1f)
        } else {
            val impulseThresholdPx = 9f * safeDensity
            val impulseMaxPx = 110f * safeDensity
            ((impulseMag - impulseThresholdPx) / (impulseMaxPx - impulseThresholdPx)).coerceIn(0f, 1f)
        }

        val targetEnergy = if (rawEnergy > 0f) rawEnergy.pow(0.68f) else 0f
        val attackRate = if (mode == MotionConfig.EXTRUDE_MODE_IMPULSE) 14f else 11f
        val releaseRate = if (mode == MotionConfig.EXTRUDE_MODE_IMPULSE) 5.8f else 5.0f
        val rate = if (targetEnergy > state.energy) attackRate else releaseRate

        val smooth = 1f - exp(-dt * rate)
        state.energy += (targetEnergy - state.energy) * smooth
        if (state.energy < 0.008f) state.energy = 0f

        // 1. Geser seluruh histori ring buffer melawan gerak dot frame ini
        for (i in 0 until state.sampleCount) {
            val ri = state.idx(i)
            state.offX[ri] -= dxPx
            state.offY[ri] -= dyPx
            state.ageSec[ri] += dt
        }
        state.timeSincePushSec += dt

        // 2. Push sample O(1) tanpa geser array
        val frameDist = hypot(dxPx, dyPx)
        if (frameDist > 0.05f * safeDensity) {
            val nx = dxPx / frameDist
            val ny = dyPx / frameDist
            val turned = (state.lastMoveDirX != 0f || state.lastMoveDirY != 0f) &&
                (state.lastMoveDirX * nx + state.lastMoveDirY * ny < 0.82f)
            state.lastMoveDirX = nx
            state.lastMoveDirY = ny

            val distToPrev = if (state.sampleCount > 0) {
                hypot(-dxPx - state.offX[state.head], -dyPx - state.offY[state.head])
            } else {
                Float.MAX_VALUE
            }
            val shouldPush = state.sampleCount == 0 ||
                turned ||
                distToPrev >= 1.5f * safeDensity ||
                state.timeSincePushSec >= 0.016f

            if (shouldPush) {
                if (state.sampleCount == 0) {
                    state.head = 0
                    state.sampleCount = 1
                } else {
                    state.head = (state.head + 1) and SmoothExtrudeState.SAMPLE_MASK
                    if (state.sampleCount < SmoothExtrudeState.MAX_SAMPLES) {
                        state.sampleCount++
                    }
                }
                state.offX[state.head] = -dxPx
                state.offY[state.head] = -dyPx
                state.ageSec[state.head] = dt
                state.timeSincePushSec = 0f
            }
        }

        // 3. Pangkas sample kadaluarsa dari ekor tertua
        while (state.sampleCount > 0) {
            val oldestIdx = state.idx(state.sampleCount - 1)
            if (state.ageSec[oldestIdx] > maxAgeSec) {
                if (state.sampleCount >= 2) {
                    val prevOldestIdx = state.idx(state.sampleCount - 2)
                    if (state.ageSec[prevOldestIdx] <= maxAgeSec) break
                }
                state.sampleCount--
            } else {
                break
            }
        }

        if (state.sampleCount == 0 || state.energy <= 0.008f) {
            state.stampCount = 0
            state.hasRenderablePath = false
            state.effectiveTailLenPx = 0f
            return
        }

        // 4. Total panjang lintasan aktif
        var totalArcLen = 0f
        var px = 0f
        var py = 0f
        var pa = 0f
        for (i in 0 until state.sampleCount) {
            val ri = state.idx(i)
            val rawX = state.offX[ri]
            val rawY = state.offY[ri]
            val rawA = state.ageSec[ri]
            val cx: Float
            val cy: Float
            val stopAfter: Boolean
            if (rawA >= maxAgeSec) {
                val denom = (rawA - pa).coerceAtLeast(0.0001f)
                val f = ((maxAgeSec - pa) / denom).coerceIn(0f, 1f)
                cx = px + (rawX - px) * f
                cy = py + (rawY - py) * f
                stopAfter = true
            } else {
                cx = rawX
                cy = rawY
                stopAfter = false
            }
            totalArcLen += hypot(cx - px, cy - py)
            px = cx
            py = cy
            pa = rawA
            if (stopAfter) break
        }

        val maxTailPx = (48f * safeDensity) * (0.36f + 0.64f * intensity) * lengthFactor
        val effectiveLen = minOf(totalArcLen, maxTailPx) * state.energy.pow(0.40f)
        if (effectiveLen <= 0.5f * safeDensity) {
            state.stampCount = 0
            state.hasRenderablePath = false
            state.effectiveTailLenPx = 0f
            return
        }

        state.effectiveTailLenPx = effectiveLen
        state.hasRenderablePath = true

        if (style == MotionConfig.EXTRUDE_STYLE_DASHED) {
            buildDashedStamps(state, maxAgeSec, effectiveLen, safeDensity, thickFactor)
        } else {
            state.stampCount = 0
            for (k in 0 until SmoothExtrudeState.LAYER_COUNT) {
                buildTrimmedPath(
                    path = state.layerPaths[k],
                    state = state,
                    maxAgeSec = maxAgeSec,
                    targetLenPx = effectiveLen * LEN_FRACS[k]
                )
            }
        }
    }

    private fun buildTrimmedPath(
        path: Path,
        state: SmoothExtrudeState,
        maxAgeSec: Float,
        targetLenPx: Float
    ) {
        path.reset()
        if (targetLenPx <= 0.05f || state.sampleCount == 0) return

        path.moveTo(0f, 0f)
        var px = 0f
        var py = 0f
        var pa = 0f
        var accLen = 0f

        for (i in 0 until state.sampleCount) {
            val ri = state.idx(i)
            val rawX = state.offX[ri]
            val rawY = state.offY[ri]
            val rawA = state.ageSec[ri]
            val cx: Float
            val cy: Float
            val stopAfter: Boolean
            if (rawA >= maxAgeSec) {
                val denom = (rawA - pa).coerceAtLeast(0.0001f)
                val f = ((maxAgeSec - pa) / denom).coerceIn(0f, 1f)
                cx = px + (rawX - px) * f
                cy = py + (rawY - py) * f
                stopAfter = true
            } else {
                cx = rawX
                cy = rawY
                stopAfter = false
            }

            val segLen = hypot(cx - px, cy - py)
            if (segLen > 0.0001f) {
                if (accLen + segLen >= targetLenPx) {
                    val f = ((targetLenPx - accLen) / segLen).coerceIn(0f, 1f)
                    path.lineTo(px + (cx - px) * f, py + (cy - py) * f)
                    break
                }
                path.lineTo(cx, cy)
                accLen += segLen
            }
            px = cx
            py = cy
            pa = rawA
            if (stopAfter) break
        }
    }

    private fun buildDashedStamps(
        state: SmoothExtrudeState,
        maxAgeSec: Float,
        effectiveLen: Float,
        safeDensity: Float,
        thickFactor: Float
    ) {
        val minStep = (1.6f + 0.6f * thickFactor) * safeDensity
        val step = maxOf(effectiveLen / SmoothExtrudeState.MAX_STAMPS.toFloat(), minStep)
        var nextTarget = step * 0.7f
        var count = 0

        var px = 0f
        var py = 0f
        var pa = 0f
        var accLen = 0f

        for (i in 0 until state.sampleCount) {
            if (count >= SmoothExtrudeState.MAX_STAMPS) break
            val ri = state.idx(i)
            val rawX = state.offX[ri]
            val rawY = state.offY[ri]
            val rawA = state.ageSec[ri]
            val cx: Float
            val cy: Float
            val stopAfter: Boolean
            if (rawA >= maxAgeSec) {
                val denom = (rawA - pa).coerceAtLeast(0.0001f)
                val f = ((maxAgeSec - pa) / denom).coerceIn(0f, 1f)
                cx = px + (rawX - px) * f
                cy = py + (rawY - py) * f
                stopAfter = true
            } else {
                cx = rawX
                cy = rawY
                stopAfter = false
            }

            val segLen = hypot(cx - px, cy - py)
            if (segLen > 0.0001f) {
                while (accLen + segLen >= nextTarget && nextTarget <= effectiveLen && count < SmoothExtrudeState.MAX_STAMPS) {
                    val f = ((nextTarget - accLen) / segLen).coerceIn(0f, 1f)
                    state.stampX[count] = px + (cx - px) * f
                    state.stampY[count] = py + (cy - py) * f
                    state.stampFrac[count] = (nextTarget / effectiveLen).coerceIn(0f, 1f)
                    // Sudut mengarah maju ke titik utama (segitiga/wajik searah laju)
                    state.stampAngleDeg[count] =
                        Math.toDegrees(atan2((py - cy).toDouble(), (px - cx).toDouble())).toFloat() + 90f
                    count++
                    nextTarget += step
                }
                accLen += segLen
            }
            px = cx
            py = cy
            pa = rawA
            if (stopAfter || nextTarget > effectiveLen) break
        }
        state.stampCount = count
    }

    fun draw(
        canvas: Canvas,
        paint: Paint,
        state: SmoothExtrudeState,
        shapeMode: String,
        shapePath: Path,
        shapeRect: RectF,
        dotX: Float,
        dotY: Float,
        dotRadiusPx: Float,
        dotColorRgb: Int,
        dotAlphaInt: Int,
        dotLifeAlpha: Float,
        dotRotDeg: Float,
        density: Float,
        enabled: Boolean,
        style: String,
        intensityPercent: Int,
        thicknessPercent: Int
    ) {
        if (!enabled || !state.hasRenderablePath || state.energy <= 0.008f || dotAlphaInt < 3) return

        val safeDensity = density.coerceAtLeast(0.08f)
        val intensity = intensityPercent.coerceIn(
            MotionConfig.MIN_EXTRUDE_INTENSITY,
            MotionConfig.MAX_EXTRUDE_INTENSITY
        ) / 100f
        val thickFactor = thicknessPercent.coerceIn(
            MotionConfig.MIN_EXTRUDE_THICKNESS,
            MotionConfig.MAX_EXTRUDE_THICKNESS
        ) / 100f

        val life = dotLifeAlpha.coerceIn(0f, 1f)
        val fasterFade = life * life

        val dotAlphaNorm = (dotAlphaInt / 255f).coerceIn(0f, 1f)
        val maxBaseRatio = 0.24f + 0.56f * intensity
        val targetHeadAlpha = (dotAlphaNorm * maxBaseRatio * state.energy.pow(0.85f) * fasterFade)
            .coerceIn(0f, dotAlphaNorm * 0.85f)
        if (targetHeadAlpha < 0.01f) return

        val r = Color.red(dotColorRgb)
        val g = Color.green(dotColorRgb)
        val b = Color.blue(dotColorRgb)

        if (style == MotionConfig.EXTRUDE_STYLE_DASHED) {
            if (state.stampCount <= 0) return
            paint.shader = null
            paint.style = Paint.Style.FILL

            // Jarak minimal antar mini-stamp adaptif agar dot besar maupun kecil tetap rapi
            val stampGap = maxOf(dotRadiusPx * (1.28f + 0.30f * thickFactor), 2.4f * safeDensity)
            var lastX = 0f
            var lastY = 0f

            canvas.save()
            canvas.translate(dotX, dotY)

            for (s in 0 until state.stampCount) {
                val sx = state.stampX[s]
                val sy = state.stampY[s]
                val distPrev = hypot(sx - lastX, sy - lastY)
                if (distPrev < stampGap) continue

                val frac = state.stampFrac[s]
                val miniScale = (0.34f + 0.32f * thickFactor) * (1f - frac * 0.58f)
                val miniR = (dotRadiusPx * miniScale).coerceAtLeast(0.42f * safeDensity)
                val alphaF = targetHeadAlpha * (1f - frac).pow(1.22f)
                val alphaInt = (alphaF * 255f).roundToInt().coerceIn(0, 255)
                if (alphaInt < 4) continue

                paint.color = Color.argb(alphaInt, r, g, b)
                if (shapeMode == MotionConfig.SHAPE_CIRCLE) {
                    canvas.drawCircle(sx, sy, miniR, paint)
                } else {
                    canvas.save()
                    canvas.translate(sx, sy)
                    val rot = if (shapeMode == MotionConfig.SHAPE_SQUARE || shapeMode == MotionConfig.SHAPE_STAR) {
                        dotRotDeg * 0.6f + s * 10f
                    } else {
                        state.stampAngleDeg[s]
                    }
                    canvas.rotate(rot)
                    ShapeRenderer.buildShapePath(shapeMode, miniR, shapePath, shapeRect)
                    canvas.drawPath(shapePath, paint)
                    canvas.restore()
                }
                lastX = sx
                lastY = sy
            }
            canvas.restore()
            return
        }

        // Mode Solid: ribbon 6-layer dengan kontrol ketebalan proporsional terhadap radius dot
        val headWidthPx = minOf(
            dotRadiusPx * 1.48f,
            maxOf(dotRadiusPx * (0.46f + 0.24f * intensity) * thickFactor, 0.45f * safeDensity)
        )

        paint.shader = null
        paint.style = Paint.Style.STROKE
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeJoin = Paint.Join.ROUND

        canvas.save()
        canvas.translate(dotX, dotY)

        var cumAlpha = 0f
        for (k in 0 until SmoothExtrudeState.LAYER_COUNT) {
            val desiredCum = TARGET_CUM_ALPHA[k] * targetHeadAlpha
            val denom = (1f - cumAlpha).coerceAtLeast(0.001f)
            val layerAlphaF = ((desiredCum - cumAlpha) / denom).coerceIn(0f, 1f)
            cumAlpha = 1f - (1f - cumAlpha) * (1f - layerAlphaF)

            val layerAlphaInt = (layerAlphaF * 255f).roundToInt().coerceIn(0, 255)
            if (layerAlphaInt <= 0) continue

            paint.strokeWidth = (headWidthPx * WIDTH_FRACS[k]).coerceAtLeast(0.4f)
            paint.color = Color.argb(layerAlphaInt, r, g, b)
            canvas.drawPath(state.layerPaths[k], paint)
        }

        canvas.restore()
    }
}
