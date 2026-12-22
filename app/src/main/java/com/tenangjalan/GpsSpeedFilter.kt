package com.tenangjalan

import android.location.Location
import android.os.SystemClock
import kotlin.math.abs

data class GpsSpeedSample(
    val speedKmh: Float = 0f,
    val hasFix: Boolean = false,
    val isTunnelHold: Boolean = false,
    val isValid: Boolean = false,
    val accuracyMeters: Float = 999f,
    val timestampMs: Long = 0L
)

class GpsSpeedFilter {

    companion object {
        private const val MAX_ACCURACY_METERS = 35f
        private const val FIX_STALE_MS = 10_000L
        private const val TUNNEL_HOLD_MS = 12_000L
        private const val KEEP_ALIVE_SPEED_KMH = 6f
        private const val KEEP_ALIVE_GRACE_MS = 45_000L
        private const val SPEED_EMA_ALPHA = 0.35f
        private const val MIN_VALID_DT_SEC = 0.2f
        private const val MAX_VALID_DT_SEC = 10f
        private const val ACCEL_MOTION_THRESHOLD = 0.85f
    }

    private var smoothedSpeedMs: Float = 0f
    private var lastRawSpeedMs: Float = 0f
    private var lastFixTimeMs: Long = 0L
    private var lastMotionTimeMs: Long = 0L
    private var lastKeepAliveTimeMs: Long = 0L
    private var hasValidFix: Boolean = false
    private var lastAccuracyM: Float = 999f

    @Volatile
    var gpsAccelTrendMs2: Float = 0f
        private set

    fun reset() {
        smoothedSpeedMs = 0f
        lastRawSpeedMs = 0f
        lastFixTimeMs = 0L
        lastMotionTimeMs = 0L
        lastKeepAliveTimeMs = 0L
        hasValidFix = false
        lastAccuracyM = 999f
        gpsAccelTrendMs2 = 0f
    }

    fun noteAccelMotion(linearMagMs2: Float, nowMs: Long = SystemClock.elapsedRealtime()) {
        if (abs(linearMagMs2) >= ACCEL_MOTION_THRESHOLD) {
            lastMotionTimeMs = nowMs
        }
    }

    fun onLocation(location: Location, nowMs: Long = SystemClock.elapsedRealtime()): GpsSpeedSample {
        val acc = if (location.hasAccuracy()) location.accuracy else 999f
        lastAccuracyM = acc

        if (acc > MAX_ACCURACY_METERS) {
            return evaluate(nowMs)
        }

        val rawSpeedMs = if (location.hasSpeed()) {
            location.speed.coerceAtLeast(0f)
        } else {
            0f
        }

        val dtSec = if (lastFixTimeMs > 0L) (nowMs - lastFixTimeMs) / 1000f else 0f
        if (hasValidFix && dtSec in MIN_VALID_DT_SEC..MAX_VALID_DT_SEC) {
            val instantAccel = ((rawSpeedMs - lastRawSpeedMs) / dtSec).coerceIn(-6f, 6f)
            gpsAccelTrendMs2 = gpsAccelTrendMs2 * 0.6f + instantAccel * 0.4f
        } else {
            gpsAccelTrendMs2 *= 0.5f
        }

        smoothedSpeedMs = if (!hasValidFix) {
            rawSpeedMs
        } else {
            smoothedSpeedMs * (1f - SPEED_EMA_ALPHA) + rawSpeedMs * SPEED_EMA_ALPHA
        }

        // Redam jitter kecepatan kecil saat kendaraan berhenti di lampu merah
        if (smoothedSpeedMs < 0.45f) {
            smoothedSpeedMs = 0f
        }

        lastRawSpeedMs = rawSpeedMs
        lastFixTimeMs = nowMs
        hasValidFix = true

        val speedKmh = smoothedSpeedMs * 3.6f
        if (speedKmh >= KEEP_ALIVE_SPEED_KMH) {
            lastKeepAliveTimeMs = nowMs
        }

        return GpsSpeedSample(
            speedKmh = speedKmh,
            hasFix = true,
            isTunnelHold = false,
            isValid = true,
            accuracyMeters = acc,
            timestampMs = nowMs
        )
    }

    fun evaluate(nowMs: Long = SystemClock.elapsedRealtime()): GpsSpeedSample {
        if (!hasValidFix) {
            return GpsSpeedSample(
                speedKmh = 0f,
                hasFix = false,
                isTunnelHold = false,
                isValid = false,
                accuracyMeters = lastAccuracyM,
                timestampMs = nowMs
            )
        }

        val ageMs = nowMs - lastFixTimeMs
        val currentKmh = smoothedSpeedMs * 3.6f

        if (ageMs <= FIX_STALE_MS) {
            return GpsSpeedSample(
                speedKmh = currentKmh,
                hasFix = true,
                isTunnelHold = false,
                isValid = true,
                accuracyMeters = lastAccuracyM,
                timestampMs = nowMs
            )
        }

        val movingRecently = (nowMs - lastMotionTimeMs) <= 4_000L
        if (ageMs <= TUNNEL_HOLD_MS && currentKmh >= 10f && movingRecently) {
            return GpsSpeedSample(
                speedKmh = currentKmh,
                hasFix = true,
                isTunnelHold = true,
                isValid = true,
                accuracyMeters = lastAccuracyM,
                timestampMs = nowMs
            )
        }

        // Fix sudah terlalu basi dan tidak terdeteksi gerakan -> turunkan pelan
        gpsAccelTrendMs2 = 0f
        return GpsSpeedSample(
            speedKmh = 0f,
            hasFix = false,
            isTunnelHold = false,
            isValid = false,
            accuracyMeters = lastAccuracyM,
            timestampMs = nowMs
        )
    }

    fun isKeepingVehicleAlive(nowMs: Long = SystemClock.elapsedRealtime()): Boolean {
        val sample = evaluate(nowMs)
        if (sample.hasFix && sample.speedKmh >= KEEP_ALIVE_SPEED_KMH) return true
        return lastKeepAliveTimeMs > 0L && (nowMs - lastKeepAliveTimeMs) <= KEEP_ALIVE_GRACE_MS
    }
}
