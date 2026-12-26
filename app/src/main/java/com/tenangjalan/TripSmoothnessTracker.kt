package com.tenangjalan

import android.content.Context
import android.location.Location
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.roundToInt

private fun Float.finiteOrZero(): Float = if (isFinite()) this else 0f
private fun Double.finiteNonNegativeOrZero(): Double = if (isFinite() && this >= 0.0) this else 0.0

data class GpsSpeedSample(
    val speedKmh: Float,
    val rawSpeedKmh: Float,
    val hasFix: Boolean,
    val isTunnelHold: Boolean,
    val accuracyM: Float,
    val lastFixElapsedMs: Long,
    val addedDistanceM: Float
)

data class TripRecord(
    val id: Long,
    val startTimeMs: Long,
    val endTimeMs: Long,
    val durationMs: Long,
    val distanceM: Float,
    val avgSpeedKmh: Float,
    val maxSpeedKmh: Float,
    val score: Int,
    val harshBrakeCount: Int,
    val harshAccelCount: Int,
    val sharpTurnCount: Int,
    val presetUsed: String,
    val patternUsed: String = MotionConfig.PATTERN_STANDARD,
    val hadAutoPause: Boolean = false,
    val hadTunnelHold: Boolean = false,
    val gpsOff: Boolean = false
) {
    val totalEvents: Int
        get() = harshBrakeCount + harshAccelCount + sharpTurnCount

    /**
     * Daftar chip konteks ringkas untuk Card Riwayat & Profil.
     */
    fun contextChips(): List<String> = buildList {
        add(MotionConfig.patternLabel(patternUsed))
        if (hadAutoPause) add("Auto-Pause")
        if (hadTunnelHold) add("Tunnel Hold")
        if (gpsOff) add("GPS Off")
    }

    val comfortLabel: String
        get() = when {
            score >= MotionConfig.SMOOTH_SCORE_EXCELLENT -> "Sangat Halus"
            score >= MotionConfig.SMOOTH_SCORE_GOOD -> "Halus"
            score >= MotionConfig.SMOOTH_SCORE_FAIR -> "Cukup"
            else -> "Perlu Lebih Halus"
        }
}

data class LiveTripStatus(
    val isRecording: Boolean,
    val currentSpeedKmh: Float,
    val isTunnelHold: Boolean,
    val liveScore: Int,
    val distanceM: Float,
    val durationMs: Long,
    val totalEvents: Int,
    val candidateHoldSec: Float
)

/**
 * Filter kecepatan GPS anti-lonjakan dengan EMA adaptif, konfirmasi pemulihan
 * sinyal 2-hit, dan tahanan terowongan berbasis gerak akselerometer.
 */
internal class GpsSpeedFilter {
    private val distBuf = FloatArray(1)

    private var hasAcceptedFix = false
    private var lastFixElapsedMs = 0L
    private var lastAccuracyM = -1f
    private var lastRawSpeedKmh = 0f
    private var emaSpeedKmh = 0f
    private var lastLat = Double.NaN
    private var lastLon = Double.NaN
    private var lastMovementAccelMs = 0L

    // Kandidat lonjakan 2-hit agar keluar terowongan/basement tidak tertahan >5 detik
    private var pendingJumpKmh = 0f
    private var pendingJumpElapsedMs = 0L

    // Tren percepatan GPS (m/s^2) untuk membantu membedakan rem vs akselerasi
    var gpsAccelTrendMs2: Float = 0f
        private set

    fun reset() {
        hasAcceptedFix = false
        lastFixElapsedMs = 0L
        lastAccuracyM = -1f
        lastRawSpeedKmh = 0f
        emaSpeedKmh = 0f
        lastLat = Double.NaN
        lastLon = Double.NaN
        lastMovementAccelMs = 0L
        pendingJumpKmh = 0f
        pendingJumpElapsedMs = 0L
        gpsAccelTrendMs2 = 0f
    }

    fun noteAccelMotion(nowElapsedMs: Long) {
        lastMovementAccelMs = nowElapsedMs
    }

    /**
     * Memproses fix GPS baru. Mengembalikan null jika titik dibuang karena akurasi buruk,
     * duplikat terlalu rapat, atau lonjakan teleport tidak masuk akal.
     */
    fun onLocation(location: Location, nowElapsedMs: Long): GpsSpeedSample? {
        if (!location.hasAccuracy()) return null
        val acc = location.accuracy
        if (!acc.isFinite() || acc <= 0f || acc > MotionConfig.GPS_MAX_ACCURACY_M) {
            return null
        }

        val lat = location.latitude
        val lon = location.longitude
        if (!lat.isFinite() || !lon.isFinite() || abs(lat) > 90.0 || abs(lon) > 180.0) {
            return null
        }

        if (hasAcceptedFix && nowElapsedMs < lastFixElapsedMs) {
            return null
        }

        val dtSec = if (hasAcceptedFix && lastFixElapsedMs > 0L) {
            (nowElapsedMs - lastFixElapsedMs) / 1000f
        } else {
            -1f
        }

        // Buang fix duplikat/terlalu rapat agar tidak double-blend EMA
        if (hasAcceptedFix && dtSec >= 0f && dtSec < MIN_FIX_INTERVAL_SEC) {
            return null
        }

        var distM = 0f
        if (hasAcceptedFix && lastLat.isFinite() && lastLon.isFinite()) {
            distBuf[0] = 0f
            Location.distanceBetween(lastLat, lastLon, lat, lon, distBuf)
            distM = if (distBuf[0].isFinite()) distBuf[0].coerceAtLeast(0f) else 0f
            if (dtSec in 0.25f..30f) {
                val impliedKmh = (distM / dtSec) * 3.6f
                if (!impliedKmh.isFinite() || impliedKmh > MAX_REASONABLE_KMH) {
                    return null
                }
            }
        }

        var rawKmh: Float
        if (location.hasSpeed() && location.speed.isFinite() && location.speed >= 0f) {
            rawKmh = location.speed * 3.6f
            if (location.hasSpeedAccuracy()) {
                val speedAccMs = location.speedAccuracyMetersPerSecond
                if (!speedAccMs.isNaN() &&
                    (!speedAccMs.isFinite() || speedAccMs > MAX_SPEED_ACCURACY_MS) &&
                    rawKmh > 15f
                ) {
                    return null
                }
            }
        } else if (hasAcceptedFix && dtSec >= MIN_FIX_INTERVAL_SEC && dtSec < 0.5f) {
            // Terlalu rapat untuk estimasi jarak tanpa noise -> jangan dipaksa 0 km/j
            return null
        } else if (dtSec in 0.5f..15f) {
            rawKmh = (distM / dtSec) * 3.6f
        } else {
            rawKmh = 0f
        }

        if (!rawKmh.isFinite() || rawKmh < 0f || rawKmh > MAX_REASONABLE_KMH) return null

        // Tolak spike tunggal >45 km/j; terima bila bacaan ke-2 konsisten dalam 0.15-3.0 dtk
        var jumpRecovered = false
        if (hasAcceptedFix && dtSec in MIN_FIX_INTERVAL_SEC..5f && abs(rawKmh - emaSpeedKmh) > MAX_JUMP_KMH) {
            val matchesPending = pendingJumpElapsedMs > 0L &&
                (nowElapsedMs - pendingJumpElapsedMs) in JUMP_CONFIRM_MIN_MS..JUMP_CONFIRM_MAX_MS &&
                abs(rawKmh - pendingJumpKmh) <= JUMP_CONSISTENCY_KMH
            if (matchesPending) {
                jumpRecovered = true
                pendingJumpElapsedMs = 0L
                pendingJumpKmh = 0f
            } else {
                pendingJumpElapsedMs = nowElapsedMs
                pendingJumpKmh = rawKmh
                return null
            }
        } else {
            pendingJumpElapsedMs = 0L
            pendingJumpKmh = 0f
        }

        // Redam GPS drift kecil ketika kendaraan praktis berhenti
        if (rawKmh < 1.5f || (rawKmh < 1.9f && distM < 3.5f && hasAcceptedFix)) {
            rawKmh = 0f
        }

        val addedDistM = if (
            !jumpRecovered &&
            hasAcceptedFix &&
            dtSec in 0.2f..30f &&
            rawKmh >= 2.0f &&
            distM >= 2.0f
        ) {
            val expectedMaxM = maxOf(
                acc * 2.5f,
                (maxOf(rawKmh, emaSpeedKmh) / 3.6f) * dtSec * 1.6f + 15f
            )
            if (distM <= expectedMaxM) distM else 0f
        } else {
            0f
        }

        val prevEma = emaSpeedKmh.finiteOrZero()
        if (jumpRecovered || !hasAcceptedFix || dtSec > 20f || dtSec < 0f) {
            emaSpeedKmh = rawKmh
            gpsAccelTrendMs2 = 0f
        } else {
            // Sedikit lebih responsif saat deselerasi agar pengereman terasa cepat di Edge Pill
            val alpha = if (rawKmh < prevEma) {
                maxOf(MotionConfig.GPS_EMA_ALPHA, 0.45f)
            } else {
                MotionConfig.GPS_EMA_ALPHA
            }
            val nextEma = prevEma + (rawKmh - prevEma) * alpha
            emaSpeedKmh = if (nextEma.isFinite()) nextEma.coerceAtLeast(0f) else rawKmh
            if (rawKmh == 0f && emaSpeedKmh < 2.2f) {
                emaSpeedKmh = 0f
            }

            if (dtSec >= 0.4f) {
                val dvMs = (rawKmh - prevEma) / 3.6f
                val instAccel = (dvMs / dtSec).finiteOrZero().coerceIn(-10f, 10f)
                gpsAccelTrendMs2 = (gpsAccelTrendMs2.finiteOrZero() * 0.4f + instAccel * 0.6f).finiteOrZero()
            }
        }

        hasAcceptedFix = true
        lastFixElapsedMs = nowElapsedMs
        lastAccuracyM = acc
        lastRawSpeedKmh = rawKmh
        lastLat = lat
        lastLon = lon

        return GpsSpeedSample(
            speedKmh = emaSpeedKmh.finiteOrZero().coerceAtLeast(0f),
            rawSpeedKmh = rawKmh,
            hasFix = true,
            isTunnelHold = false,
            accuracyM = acc,
            lastFixElapsedMs = nowElapsedMs,
            addedDistanceM = addedDistM.finiteOrZero().coerceAtLeast(0f)
        )
    }

    /**
     * Evaluasi kondisi sinyal terkini (fresh fix, tunnel hold, atau sinyal hilang).
     * Dipanggil berkala (~1 detik) agar UI & Smart Pause selalu akurat.
     */
    fun evaluate(nowElapsedMs: Long, accelShowsMotion: Boolean): GpsSpeedSample {
        if (accelShowsMotion) {
            lastMovementAccelMs = nowElapsedMs
        }
        if (!hasAcceptedFix || lastFixElapsedMs <= 0L) {
            gpsAccelTrendMs2 = 0f
            return GpsSpeedSample(0f, 0f, false, false, -1f, 0L, 0f)
        }

        if (!emaSpeedKmh.isFinite() || emaSpeedKmh < 0f) emaSpeedKmh = 0f
        if (!lastRawSpeedKmh.isFinite() || lastRawSpeedKmh < 0f) lastRawSpeedKmh = 0f
        if (!gpsAccelTrendMs2.isFinite()) gpsAccelTrendMs2 = 0f

        val sinceFixMs = (nowElapsedMs - lastFixElapsedMs).coerceAtLeast(0L)
        if (sinceFixMs > 5_000L) {
            gpsAccelTrendMs2 *= 0.85f
            if (abs(gpsAccelTrendMs2) < 0.05f) gpsAccelTrendMs2 = 0f
        }

        if (sinceFixMs <= MotionConfig.GPS_SIGNAL_STALE_MS) {
            return GpsSpeedSample(
                speedKmh = emaSpeedKmh.coerceAtLeast(0f),
                rawSpeedKmh = lastRawSpeedKmh,
                hasFix = true,
                isTunnelHold = false,
                accuracyM = lastAccuracyM,
                lastFixElapsedMs = lastFixElapsedMs,
                addedDistanceM = 0f
            )
        }

        val maxHoldTotalMs = MotionConfig.GPS_SIGNAL_STALE_MS + MotionConfig.GPS_TUNNEL_HOLD_MS
        val accelRecent = (nowElapsedMs - lastMovementAccelMs) <= ACCEL_TUNNEL_GRACE_MS
        if (sinceFixMs <= maxHoldTotalMs && emaSpeedKmh >= 8f && accelRecent) {
            val overSec = (sinceFixMs - MotionConfig.GPS_SIGNAL_STALE_MS) / 1000f
            val heldKmh = (emaSpeedKmh * (1f - 0.015f * overSec))
                .finiteOrZero()
                .coerceAtLeast(emaSpeedKmh * 0.78f)
            return GpsSpeedSample(
                speedKmh = heldKmh,
                rawSpeedKmh = lastRawSpeedKmh,
                hasFix = true,
                isTunnelHold = true,
                accuracyM = lastAccuracyM,
                lastFixElapsedMs = lastFixElapsedMs,
                addedDistanceM = 0f
            )
        }

        if (sinceFixMs > maxHoldTotalMs) {
            emaSpeedKmh = 0f
            lastRawSpeedKmh = 0f
            gpsAccelTrendMs2 = 0f
            pendingJumpKmh = 0f
            pendingJumpElapsedMs = 0L
        }
        return GpsSpeedSample(
            speedKmh = 0f,
            rawSpeedKmh = 0f,
            hasFix = false,
            isTunnelHold = false,
            accuracyM = lastAccuracyM,
            lastFixElapsedMs = lastFixElapsedMs,
            addedDistanceM = 0f
        )
    }

    /**
     * Digunakan MotionOverlayService untuk menahan Smart Pause / Auto-Stop
     * ketika kendaraan masih merayap atau sedang dalam tahanan terowongan.
     */
    fun isKeepingVehicleAlive(sample: GpsSpeedSample): Boolean =
        sample.hasFix && (sample.speedKmh.finiteOrZero() >= KEEP_ALIVE_SPEED_KMH || sample.isTunnelHold)

    companion object {
        private const val MAX_REASONABLE_KMH = 220f
        private const val MAX_SPEED_ACCURACY_MS = 6.5f
        private const val MAX_JUMP_KMH = 45f
        private const val JUMP_CONSISTENCY_KMH = 15f
        private const val JUMP_CONFIRM_MIN_MS = 150L
        private const val JUMP_CONFIRM_MAX_MS = 3_000L
        private const val MIN_FIX_INTERVAL_SEC = 0.15f
        private const val ACCEL_TUNNEL_GRACE_MS = 4_500L
        private const val KEEP_ALIVE_SPEED_KMH = 4.5f
    }
}

/**
 * Mesin perekam Smoothness Score lokal berbasis hysteresis kecepatan & filter jerk.
 * Zero-allocation pada jalur sensor 100Hz.
 */
internal class TripSmoothnessEngine {
    private var isRecording = false
    private var startElapsedMs = 0L
    private var startWallMs = 0L
    private var lastMovingElapsedMs = 0L
    private var lastMovingWallMs = 0L

    private var candidateStartElapsedMs = 0L
    private var stopStartElapsedMs = 0L

    private var distanceM = 0f
    private var maxSpeedKmh = 0f
    private var currentSpeedKmh = 0f
    private var currentTunnelHold = false
    private var speedSumKmh = 0.0
    private var speedSampleCount = 0

    private var harshBrakeCount = 0
    private var harshAccelCount = 0
    private var sharpTurnCount = 0
    private var jerkLoad = 0f
    private var activePreset = MotionConfig.PRESET_CAR_MOTO
    private var activePattern = MotionConfig.PATTERN_STANDARD
    private var tripHadAutoPause = false
    private var tripHadTunnelHold = false
    private var tripGpsOff = false

    // State filter sensor (~4 Hz low-pass agar lubang jalan tidak memicu penalti)
    private var sAx = 0f
    private var sAy = 0f
    private var sYaw = 0f
    private var prevSAx = 0f
    private var prevSAy = 0f
    private var sensorInitialized = false
    private var lastSensorElapsedMs = 0L
    private var lastSensorTimestampNs = 0L
    private var lastBrakeEventMs = 0L
    private var lastAccelEventMs = 0L
    private var lastTurnEventMs = 0L

    // State GPS decel/accel cepat untuk event backup
    private var lastGpsBrakeMs = 0L
    private var lastGpsAccelMs = 0L

    private fun cooldownElapsed(lastMs: Long, nowMs: Long, cooldownMs: Long): Boolean =
        lastMs == 0L || (nowMs - lastMs) >= cooldownMs

    fun noteAutoPause() {
        if (isRecording) tripHadAutoPause = true
    }

    fun noteGpsOff() {
        if (isRecording) tripGpsOff = true
    }

    fun onGpsSample(
        sample: GpsSpeedSample,
        gpsAccelTrendMs2: Float,
        presetId: String,
        enabled: Boolean,
        nowWallMs: Long,
        nowElapsedMs: Long,
        patternId: String = activePattern,
        hadAutoPause: Boolean = false,
        gpsOff: Boolean = false
    ): TripRecord? {
        val safeSpeed = sample.speedKmh.finiteOrZero().coerceAtLeast(0f)
        val safeAccelTrend = gpsAccelTrendMs2.finiteOrZero()

        currentSpeedKmh = if (sample.hasFix) safeSpeed else 0f
        currentTunnelHold = sample.isTunnelHold
        activePattern = patternId
        if (isRecording) {
            if (sample.isTunnelHold) tripHadTunnelHold = true
            if (hadAutoPause) tripHadAutoPause = true
            if (gpsOff) tripGpsOff = true
        }

        if (!enabled) {
            return if (isRecording) finalizeIfEligible(nowWallMs, nowElapsedMs) else {
                candidateStartElapsedMs = 0L
                null
            }
        }

        if (!isRecording) {
            if (sample.hasFix && safeSpeed >= MotionConfig.SMOOTH_START_SPEED_KMH) {
                if (candidateStartElapsedMs == 0L) {
                    candidateStartElapsedMs = nowElapsedMs
                } else if (nowElapsedMs - candidateStartElapsedMs >= MotionConfig.SMOOTH_START_HOLD_MS) {
                    beginTrip(safeSpeed, presetId, nowWallMs, nowElapsedMs)
                }
            } else if (!sample.isTunnelHold) {
                candidateStartElapsedMs = 0L
            }
            return null
        }

        // Sedang merekam perjalanan aktif
        activePreset = presetId
        if (sample.addedDistanceM.isFinite() && sample.addedDistanceM > 0f) {
            distanceM += sample.addedDistanceM
        }
        if (sample.hasFix) {
            if (safeSpeed > maxSpeedKmh) maxSpeedKmh = safeSpeed
            if (!sample.isTunnelHold && safeSpeed >= 1f) {
                speedSumKmh += safeSpeed.toDouble()
                speedSampleCount++
            }
            if (!sample.isTunnelHold) {
                if (safeAccelTrend <= -3.2f &&
                    cooldownElapsed(lastGpsBrakeMs, nowElapsedMs, EVENT_COOLDOWN_MS) &&
                    cooldownElapsed(lastBrakeEventMs, nowElapsedMs, EVENT_COOLDOWN_MS)
                ) {
                    harshBrakeCount++
                    lastGpsBrakeMs = nowElapsedMs
                    lastBrakeEventMs = nowElapsedMs
                } else if (safeAccelTrend >= 2.9f &&
                    cooldownElapsed(lastGpsAccelMs, nowElapsedMs, EVENT_COOLDOWN_MS) &&
                    cooldownElapsed(lastAccelEventMs, nowElapsedMs, EVENT_COOLDOWN_MS)
                ) {
                    harshAccelCount++
                    lastGpsAccelMs = nowElapsedMs
                    lastAccelEventMs = nowElapsedMs
                }
            }
        }

        val moving = sample.hasFix && (safeSpeed >= MotionConfig.SMOOTH_STOP_SPEED_KMH || sample.isTunnelHold)
        if (moving) {
            lastMovingElapsedMs = nowElapsedMs
            lastMovingWallMs = nowWallMs
            stopStartElapsedMs = 0L
        } else {
            if (stopStartElapsedMs == 0L) {
                stopStartElapsedMs = nowElapsedMs
            } else if (nowElapsedMs - stopStartElapsedMs >= MotionConfig.SMOOTH_STOP_HOLD_MS) {
                return finalizeIfEligible(nowWallMs, nowElapsedMs)
            }
        }
        return null
    }

    /**
     * Dipanggil dari jalur sensor gerak (linear accel m/s^2 & gyro yaw rad/s).
     * Oper `event.timestamp` ke `sensorTimestampNs` untuk presisi sub-milidetik di 100Hz;
     * bila dibiarkan 0L, otomatis fallback ke `nowElapsedMs` tanpa mereset filter saat dt <= 0.
     */
    fun onSensorSample(
        linearAx: Float,
        linearAy: Float,
        yawRadSec: Float,
        gpsAccelTrendMs2: Float,
        nowElapsedMs: Long,
        sensorTimestampNs: Long = 0L
    ) {
        if (!isRecording || currentSpeedKmh < MIN_SCORE_SPEED_KMH) {
            sensorInitialized = false
            lastSensorTimestampNs = 0L
            lastSensorElapsedMs = 0L
            return
        }
        if (!linearAx.isFinite() || !linearAy.isFinite() || !yawRadSec.isFinite()) {
            return
        }

        val safeAccelTrend = gpsAccelTrendMs2.finiteOrZero()
        val rawDt: Float
        if (sensorTimestampNs > 0L) {
            if (!sensorInitialized || lastSensorTimestampNs <= 0L) {
                seedSensorFilter(linearAx, linearAy, yawRadSec, nowElapsedMs, sensorTimestampNs)
                return
            }
            rawDt = (sensorTimestampNs - lastSensorTimestampNs) / 1_000_000_000f
            if (!rawDt.isFinite() || rawDt <= 0f) return
            if (rawDt > MAX_SENSOR_GAP_SEC) {
                seedSensorFilter(linearAx, linearAy, yawRadSec, nowElapsedMs, sensorTimestampNs)
                return
            }
            if (rawDt < MIN_SENSOR_DT_SEC) return
            lastSensorTimestampNs = sensorTimestampNs
            lastSensorElapsedMs = nowElapsedMs
        } else {
            if (!sensorInitialized) {
                seedSensorFilter(linearAx, linearAy, yawRadSec, nowElapsedMs, 0L)
                return
            }
            rawDt = (nowElapsedMs - lastSensorElapsedMs) / 1000f
            if (!rawDt.isFinite() || rawDt <= 0f) return
            if (rawDt > MAX_SENSOR_GAP_SEC) {
                seedSensorFilter(linearAx, linearAy, yawRadSec, nowElapsedMs, 0L)
                return
            }
            if (rawDt < MIN_SENSOR_DT_SEC) return
            lastSensorElapsedMs = nowElapsedMs
        }

        val dt = rawDt.coerceIn(MIN_SENSOR_DT_SEC, MAX_SENSOR_DT_SEC)
        val alpha = 1f - exp(-dt * LOWPASS_HZ)
        prevSAx = sAx
        prevSAy = sAy
        sAx += (linearAx - sAx) * alpha
        sAy += (linearAy - sAy) * alpha
        sYaw += (yawRadSec - sYaw) * alpha

        if (!sAx.isFinite() || !sAy.isFinite() || !sYaw.isFinite()) {
            sensorInitialized = false
            lastSensorTimestampNs = 0L
            return
        }

        val jerkMag = hypot((sAx - prevSAx) / dt, (sAy - prevSAy) / dt)
        val horizMag = hypot(sAx, sAy)
        if (!jerkMag.isFinite() || !horizMag.isFinite()) return

        // Beban kekasaran kontinu ringan di atas ambang nyaman
        if (horizMag >= 1.2f && jerkMag > 3.2f) {
            val excess = ((jerkMag - 3.2f) / 8.0f).coerceIn(0f, 1.0f)
            if (excess.isFinite()) jerkLoad = (jerkLoad.finiteOrZero() + excess * dt).finiteOrZero()
        }

        // Klasifikasikan manuver terlebih dahulu agar cooldown satu kategori tidak bocor ke kategori lain
        if (horizMag >= 3.6f && jerkMag >= 5.2f) {
            when {
                safeAccelTrend <= -0.5f -> {
                    if (cooldownElapsed(lastBrakeEventMs, nowElapsedMs, EVENT_COOLDOWN_MS)) {
                        harshBrakeCount++
                        lastBrakeEventMs = nowElapsedMs
                    }
                }
                safeAccelTrend >= 0.5f -> {
                    if (cooldownElapsed(lastAccelEventMs, nowElapsedMs, EVENT_COOLDOWN_MS)) {
                        harshAccelCount++
                        lastAccelEventMs = nowElapsedMs
                    }
                }
                abs(sYaw) >= 0.48f && currentSpeedKmh >= 15f -> {
                    if (cooldownElapsed(lastTurnEventMs, nowElapsedMs, TURN_COOLDOWN_MS)) {
                        sharpTurnCount++
                        lastTurnEventMs = nowElapsedMs
                    }
                }
                // Tanpa konfirmasi tren GPS maupun yaw (mis. lubang jalan / HP diangkat), abaikan
            }
        } else if (
            currentSpeedKmh >= 15f &&
            abs(sYaw) >= 0.58f &&
            horizMag >= 2.2f &&
            cooldownElapsed(lastTurnEventMs, nowElapsedMs, TURN_COOLDOWN_MS)
        ) {
            sharpTurnCount++
            lastTurnEventMs = nowElapsedMs
        }
    }

    private fun seedSensorFilter(
        linearAx: Float,
        linearAy: Float,
        yawRadSec: Float,
        nowElapsedMs: Long,
        sensorTimestampNs: Long
    ) {
        sAx = linearAx
        sAy = linearAy
        sYaw = yawRadSec
        prevSAx = linearAx
        prevSAy = linearAy
        lastSensorElapsedMs = nowElapsedMs
        lastSensorTimestampNs = sensorTimestampNs
        sensorInitialized = true
    }

    /**
     * Tutup sesi aktif jika user mematikan GPS Master, Skor Kehalusan, atau service dimatikan.
     */
    fun flushIfEligible(presetId: String, nowWallMs: Long, nowElapsedMs: Long): TripRecord? {
        if (!isRecording) {
            candidateStartElapsedMs = 0L
            return null
        }
        activePreset = presetId
        return finalizeIfEligible(nowWallMs, nowElapsedMs)
    }

    fun liveStatus(nowElapsedMs: Long): LiveTripStatus {
        val dur = if (isRecording) {
            (nowElapsedMs - startElapsedMs).coerceAtLeast(0L)
        } else {
            0L
        }
        val holdSec = if (!isRecording && candidateStartElapsedMs > 0L) {
            ((nowElapsedMs - candidateStartElapsedMs) / 1000f).coerceAtLeast(0f)
        } else {
            0f
        }
        return LiveTripStatus(
            isRecording = isRecording,
            currentSpeedKmh = currentSpeedKmh.finiteOrZero().coerceAtLeast(0f),
            isTunnelHold = currentTunnelHold,
            liveScore = if (isRecording) computeScore(dur) else 100,
            distanceM = distanceM.finiteOrZero().coerceAtLeast(0f),
            durationMs = dur,
            totalEvents = harshBrakeCount + harshAccelCount + sharpTurnCount,
            candidateHoldSec = holdSec
        )
    }

    private fun beginTrip(
        initialSpeedKmh: Float,
        presetId: String,
        nowWallMs: Long,
        nowElapsedMs: Long
    ) {
        val backdateMs = (nowElapsedMs - candidateStartElapsedMs).coerceIn(0L, MotionConfig.SMOOTH_START_HOLD_MS)
        isRecording = true
        startElapsedMs = nowElapsedMs - backdateMs
        startWallMs = nowWallMs - backdateMs
        lastMovingElapsedMs = nowElapsedMs
        lastMovingWallMs = nowWallMs
        candidateStartElapsedMs = 0L
        stopStartElapsedMs = 0L

        distanceM = 0f
        maxSpeedKmh = initialSpeedKmh
        speedSumKmh = initialSpeedKmh.toDouble()
        speedSampleCount = 1

        harshBrakeCount = 0
        harshAccelCount = 0
        sharpTurnCount = 0
        jerkLoad = 0f
        activePreset = presetId
        tripHadAutoPause = false
        tripHadTunnelHold = false
        tripGpsOff = false

        sensorInitialized = false
        lastSensorElapsedMs = 0L
        lastSensorTimestampNs = 0L
        lastBrakeEventMs = 0L
        lastAccelEventMs = 0L
        lastTurnEventMs = 0L
        lastGpsBrakeMs = 0L
        lastGpsAccelMs = 0L
    }

    private fun finalizeIfEligible(nowWallMs: Long, nowElapsedMs: Long): TripRecord? {
        val endElapsed = if (lastMovingElapsedMs >= startElapsedMs) lastMovingElapsedMs else nowElapsedMs
        val endWall = if (lastMovingWallMs >= startWallMs) lastMovingWallMs else nowWallMs
        val durationMs = (endElapsed - startElapsedMs).coerceAtLeast(0L)
        val safeDistM = distanceM.finiteOrZero().coerceAtLeast(0f)
        val safeMaxKmh = maxSpeedKmh.finiteOrZero().coerceAtLeast(0f)

        val eligible = durationMs >= MotionConfig.SMOOTH_MIN_DURATION_MS ||
            safeDistM >= MotionConfig.SMOOTH_MIN_DISTANCE_M

        val record = if (eligible) {
            val avgFromDist = if (durationMs >= 10_000L && safeDistM >= 50f) {
                ((safeDistM / (durationMs / 1000f)) * 3.6f).finiteOrZero()
            } else {
                0f
            }
            val avgFromSamples = if (speedSampleCount > 0 && speedSumKmh.isFinite()) {
                (speedSumKmh / speedSampleCount.toDouble()).toFloat().finiteOrZero()
            } else {
                0f
            }
            val avgKmh = (if (avgFromDist > 0f) avgFromDist else avgFromSamples)
                .finiteOrZero()
                .coerceIn(0f, maxOf(safeMaxKmh, 1f))

            TripRecord(
                id = startWallMs,
                startTimeMs = startWallMs,
                endTimeMs = endWall,
                durationMs = durationMs,
                distanceM = safeDistM,
                avgSpeedKmh = avgKmh,
                maxSpeedKmh = safeMaxKmh,
                score = computeScore(durationMs),
                harshBrakeCount = harshBrakeCount,
                harshAccelCount = harshAccelCount,
                sharpTurnCount = sharpTurnCount,
                presetUsed = activePreset,
                patternUsed = activePattern,
                hadAutoPause = tripHadAutoPause,
                hadTunnelHold = tripHadTunnelHold,
                gpsOff = tripGpsOff
            )
        } else {
            null
        }

        resetSession()
        return record
    }

    private fun computeScore(durationMs: Long): Int {
        val activeMin = (durationMs / 60_000f).coerceAtLeast(1.0f)
        val weightedEvents = harshBrakeCount * 1.15f + harshAccelCount * 0.90f + sharpTurnCount * 1.0f
        val eventsPerMin = (weightedEvents / activeMin).finiteOrZero().coerceAtLeast(0f)
        val jerkRate = (jerkLoad.finiteOrZero() / activeMin).finiteOrZero().coerceIn(0f, 12f)
        val penalty = (eventsPerMin * 16f + jerkRate * 2.2f).finiteOrZero()
        val rawScore = (100f - penalty).finiteOrZero()
        return rawScore.roundToInt().coerceIn(0, 100)
    }

    private fun resetSession() {
        isRecording = false
        startElapsedMs = 0L
        startWallMs = 0L
        lastMovingElapsedMs = 0L
        lastMovingWallMs = 0L
        candidateStartElapsedMs = 0L
        stopStartElapsedMs = 0L
        distanceM = 0f
        maxSpeedKmh = 0f
        speedSumKmh = 0.0
        speedSampleCount = 0
        harshBrakeCount = 0
        harshAccelCount = 0
        sharpTurnCount = 0
        jerkLoad = 0f
        sensorInitialized = false
        lastSensorElapsedMs = 0L
        lastSensorTimestampNs = 0L
        lastBrakeEventMs = 0L
        lastAccelEventMs = 0L
        lastTurnEventMs = 0L
        lastGpsBrakeMs = 0L
        lastGpsAccelMs = 0L
    }

    companion object {
        private const val MIN_SCORE_SPEED_KMH = 10f
        private const val LOWPASS_HZ = 4.0f
        private const val MIN_SENSOR_DT_SEC = 0.004f
        private const val MAX_SENSOR_DT_SEC = 0.08f
        private const val MAX_SENSOR_GAP_SEC = 0.25f
        private const val EVENT_COOLDOWN_MS = 2_000L
        private const val TURN_COOLDOWN_MS = 2_200L
    }
}

/**
 * Penyimpanan riwayat lokal berbasis JSON atomik (100% offline, tanpa Room/DataStore).
 */
internal object TripHistoryStore {
    private const val FILE_NAME = "trip_smoothness_history.json"
    private const val TMP_NAME = "trip_smoothness_history.json.tmp"

    @Synchronized
    fun loadAll(context: Context): List<TripRecord> {
        val file = File(context.filesDir, FILE_NAME)
        if (!file.exists()) return emptyList()
        return try {
            val raw = file.readText(Charsets.UTF_8)
            if (raw.isBlank()) return emptyList()
            val arr = JSONArray(raw)
            val result = ArrayList<TripRecord>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                parseRecord(obj)?.let { result.add(it) }
            }
            result.sortByDescending { it.startTimeMs }
            if (result.size > MotionConfig.SMOOTH_MAX_HISTORY) {
                result.take(MotionConfig.SMOOTH_MAX_HISTORY)
            } else {
                result
            }
        } catch (_: Throwable) {
            emptyList()
        }
    }

    @Synchronized
    fun saveRecord(context: Context, record: TripRecord): List<TripRecord> {
        val list = ArrayList<TripRecord>(loadAll(context))
        list.removeAll { it.id == record.id }
        list.add(0, record)
        list.sortByDescending { it.startTimeMs }
        val trimmed = if (list.size > MotionConfig.SMOOTH_MAX_HISTORY) {
            list.take(MotionConfig.SMOOTH_MAX_HISTORY)
        } else {
            list
        }
        writeList(context, trimmed)
        return trimmed
    }

    @Synchronized
    fun deleteRecord(context: Context, id: Long): List<TripRecord> {
        val filtered = loadAll(context).filterNot { it.id == id }
        writeList(context, filtered)
        return filtered
    }

    @Synchronized
    fun clearAll(context: Context) {
        try {
            val file = File(context.filesDir, FILE_NAME)
            val tmp = File(context.filesDir, TMP_NAME)
            if (tmp.exists()) tmp.delete()
            if (file.exists()) file.delete()
        } catch (_: Throwable) {
        }
    }

    fun formatDistance(distanceM: Float): String {
        val safeDist = distanceM.finiteOrZero().coerceAtLeast(0f)
        return if (safeDist < 1000f) {
            "${safeDist.roundToInt()} m"
        } else {
            String.format(Locale.US, "%.1f km", safeDist / 1000f)
        }
    }

    fun formatDuration(durationMs: Long): String {
        val totalMin = (durationMs / 60_000L).coerceAtLeast(1L)
        return if (totalMin < 60L) {
            "$totalMin mnt"
        } else {
            val hours = totalMin / 60L
            val mins = totalMin % 60L
            if (mins == 0L) "$hours j" else String.format(Locale.US, "%d j %02d mnt", hours, mins)
        }
    }

    private fun writeList(context: Context, records: List<TripRecord>) {
        val target = File(context.filesDir, FILE_NAME)
        val tmp = File(context.filesDir, TMP_NAME)
        try {
            val arr = JSONArray()
            for (r in records) {
                arr.put(toJson(r))
            }
            val payload = arr.toString()
            tmp.writeText(payload, Charsets.UTF_8)
            if (!tmp.renameTo(target)) {
                target.writeText(payload, Charsets.UTF_8)
                tmp.delete()
            }
        } catch (_: Throwable) {
            try {
                if (tmp.exists()) tmp.delete()
            } catch (_: Throwable) {
            }
        }
    }

    private fun toJson(r: TripRecord): JSONObject = JSONObject().apply {
        put("id", r.id)
        put("startTimeMs", r.startTimeMs)
        put("endTimeMs", r.endTimeMs.coerceAtLeast(r.startTimeMs))
        put("durationMs", r.durationMs.coerceAtLeast(0L))
        put("distanceM", r.distanceM.toDouble().finiteNonNegativeOrZero())
        put("avgSpeedKmh", r.avgSpeedKmh.toDouble().finiteNonNegativeOrZero())
        put("maxSpeedKmh", r.maxSpeedKmh.toDouble().finiteNonNegativeOrZero())
        put("score", r.score.coerceIn(0, 100))
        put("harshBrakeCount", r.harshBrakeCount.coerceAtLeast(0))
        put("harshAccelCount", r.harshAccelCount.coerceAtLeast(0))
        put("sharpTurnCount", r.sharpTurnCount.coerceAtLeast(0))
        put("presetUsed", r.presetUsed)
        put("patternUsed", r.patternUsed)
        put("hadAutoPause", r.hadAutoPause)
        put("hadTunnelHold", r.hadTunnelHold)
        put("gpsOff", r.gpsOff)
    }

    private fun parseRecord(obj: JSONObject): TripRecord? = try {
        val start = obj.getLong("startTimeMs")
        TripRecord(
            id = obj.optLong("id", start),
            startTimeMs = start,
            endTimeMs = obj.optLong("endTimeMs", start).coerceAtLeast(start),
            durationMs = obj.optLong("durationMs", 0L).coerceAtLeast(0L),
            distanceM = obj.optDouble("distanceM", 0.0).finiteNonNegativeOrZero().toFloat(),
            avgSpeedKmh = obj.optDouble("avgSpeedKmh", 0.0).finiteNonNegativeOrZero().toFloat(),
            maxSpeedKmh = obj.optDouble("maxSpeedKmh", 0.0).finiteNonNegativeOrZero().toFloat(),
            score = obj.optInt("score", 100).coerceIn(0, 100),
            harshBrakeCount = obj.optInt("harshBrakeCount", 0).coerceAtLeast(0),
            harshAccelCount = obj.optInt("harshAccelCount", 0).coerceAtLeast(0),
            sharpTurnCount = obj.optInt("sharpTurnCount", 0).coerceAtLeast(0),
            presetUsed = obj.optString("presetUsed", MotionConfig.PRESET_CAR_MOTO),
            patternUsed = obj.optString("patternUsed", MotionConfig.PATTERN_STANDARD),
            hadAutoPause = obj.optBoolean("hadAutoPause", false),
            hadTunnelHold = obj.optBoolean("hadTunnelHold", false),
            gpsOff = obj.optBoolean("gpsOff", false)
        )
    } catch (_: Throwable) {
        null
    }
}
