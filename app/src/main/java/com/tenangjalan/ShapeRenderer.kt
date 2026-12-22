package com.tenangjalan

import android.graphics.Path
import android.graphics.RectF
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

object ShapeRenderer {

    /**
     * Membangun Path bentuk titik berpusat di (0, 0) dengan radius r.
     * Dipakai bersama oleh LivePreviewView dan MotionOverlayService (zero-alloc).
     */
    fun buildShapePath(shapeMode: String, radius: Float, outPath: Path, outRect: RectF) {
        outPath.reset()
        when (shapeMode) {
            MotionConfig.SHAPE_SQUARE -> {
                val half = radius * 0.88f
                val corner = radius * 0.24f
                outRect.set(-half, -half, half, half)
                outPath.addRoundRect(outRect, corner, corner, Path.Direction.CW)
            }
            MotionConfig.SHAPE_TRIANGLE -> {
                val r = radius * 1.18f
                for (i in 0 until 3) {
                    val angle = -PI / 2.0 + i * (2.0 * PI / 3.0)
                    val x = (cos(angle) * r).toFloat()
                    val y = (sin(angle) * r).toFloat()
                    if (i == 0) outPath.moveTo(x, y) else outPath.lineTo(x, y)
                }
                outPath.close()
            }
            MotionConfig.SHAPE_DIAMOND -> {
                val r = radius * 1.18f
                outPath.moveTo(0f, -r)
                outPath.lineTo(r * 0.82f, 0f)
                outPath.lineTo(0f, r)
                outPath.lineTo(-r * 0.82f, 0f)
                outPath.close()
            }
            MotionConfig.SHAPE_STAR -> {
                val outerR = radius * 1.24f
                val innerR = radius * 0.54f
                for (i in 0 until 10) {
                    val angle = -PI / 2.0 + i * (PI / 5.0)
                    val r = if (i % 2 == 0) outerR else innerR
                    val x = (cos(angle) * r).toFloat()
                    val y = (sin(angle) * r).toFloat()
                    if (i == 0) outPath.moveTo(x, y) else outPath.lineTo(x, y)
                }
                outPath.close()
            }
            else -> {
                outPath.addCircle(0f, 0f, radius, Path.Direction.CW)
            }
        }
    }
}
