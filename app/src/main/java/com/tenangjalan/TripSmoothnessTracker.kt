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
    val presetUsed: String
) {
    val totalEvents: Int
        get() = harshBrakeCount + harshAccelCount + sharpTurnCount

    val comfortLabel: String
        get() = when {
            score >= 88 -> "Sangat Halus"
            score >= 72 -> "Halus"
            score >= 55 -> "Cukup"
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
 * Filter kecepatan GPS anti-lonjakan dengan EMA adaptif dan tahanan terowongan
 * berbasis gerak akselerometer.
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
    private var tunnelHoldActive = false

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
        tunnelHoldActive = false
        gpsAccelTrendMs2 = 0f
    }

    fun noteAccelMotion(nowElapsedMs: Long) {
        lastMovementAccelMs = nowElapsedMs
    }

    /**
     * Memproses fix GPS baru. Mengembalikan null jika titik dibuang karena akurasi buruk
     * atau lonjakan teleport tidak masuk akal.
     */
    fun onLocation(location: Location, nowElapsedMs: Long): GpsSpeedSample? {
        if (!location.hasAccuracy()) return null
        val acc = location.accuracy
        if (acc.isNaN() || acc <= 0f || acc > MotionConfig.GPS_MAX_ACCURACY_M) {
            return null
        }

        val lat = location.latitude
        val lon = location.longitude
        if (lat.isNaN() || lon.isNaN() || abs(lat) > 90.0 || abs(lon) > 180.0) {
            return null
        }

        val dtSec = if (hasAcceptedFix && lastFixElapsedMs > 0L) {
            ((nowElapsedMs - lastFixElapsedMs) / 1000f)
        } else {
            -1f
        }

        var distM = 0f
        if (hasAcceptedFix && !lastLat.isNaN() && !lastLon.isNaN()) {
            Location.distanceBetween(lastLat, lastLon, lat, lon, distBuf)
            distM = distBuf[0].coerceAtLeast(0f)
            if (dtSec in 0.25f..30f) {
                val impliedKmh = (distM / dtSec) * 3.6f
                if (impliedKmh > MAX_REASONABLE_KMH) {
                    return null
                }
            }
        }

        var rawKmh: Float
        if (location.hasSpeed() && !location.speed.isNaN() && location.speed >= 0f) {
            rawKmh = location.speed * 3.6f
            if (location.hasSpeedAccuracy()) {
                val speedAccMs = location.speedAccuracyMetersPerSecond
                if (!speedAccMs.isNaN() && speedAccMs > MAX_SPEED_ACCURACY_MS && rawKmh > 15f) {
                    return null
                }
            }
        } else if (dtSec in 0.5f..15f) {
            rawKmh = (distM / dtSec) * 3.6f
        } else {
            rawKmh = 0f
        }

        if (rawKmh > MAX_REASONABLE_KMH) return null

        // Abaikan spike lonjakan kecepatan yang mustahil dalam rentang waktu singkat
        if (hasAcceptedFix && dtSec in 0.2f..5f && abs(rawKmh - emaSpeedKmh) > MAX_JUMP_KMH) {
            return null
        }

        // Redam GPS drift kecil ketika kendaraan praktis berhenti
        if (rawKmh < 1.5f || (rawKmh < 1.9f && distM < 3.5f && hasAcceptedFix)) {
            rawKmh = 0f
        }

        val addedDistM = if (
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

        val prevEma = emaSpeedKmh
        if (!hasAcceptedFix || dtSec > 20f || dtSec < 0f) {
            emaSpeedKmh = rawKmh
            gpsAccelTrendMs2 = 0f
        } else {
            // Sedikit lebih responsif saat deselerasi agar pengereman terasa cepat di Edge Pill
            val alpha = if (rawKmh < emaSpeedKmh) {
                maxOf(MotionConfig.GPS_EMA_ALPHA, 0.45f)
            } else {
                MotionConfig.GPS_EMA_ALPHA
            }
            emaSpeedKmh += (rawKmh - emaSpeedKmh) * alpha
            if (rawKmh == 0f && emaSpeedKmh < 2.2f) {
                emaSpeedKmh = 0f
            }

            if (dtSec >= 0.4f) {
                val dvMs = (rawKmh - prevEma) / 3.6f
                val instAccel = (dvMs / dtSec).coerceIn(-10f, 10f)
                gpsAccelTrendMs2 = gpsAccelTrendMs2 * 0.4f + instAccel * 0.6f
            }
        }

        hasAcceptedFix = true
        lastFixElapsedMs = nowElapsedMs
        lastAccuracyM = acc
        lastRawSpeedKmh = rawKmh
        lastLat = lat
        lastLon = lon
        tunnelHoldActive = false

        return GpsSpeedSample(
            speedKmh = emaSpeedKmh.coerceAtLeast(0f),
            rawSpeedKmh = rawKmh,
            hasFix = true,
            isTunnelHold = false,
            accuracyM = acc,
            lastFixElapsedMs = nowElapsedMs,
            addedDistanceM = addedDistM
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
            tunnelHoldActive = false
            gpsAccelTrendMs2 = 0f
            return GpsSpeedSample(0f, 0f, false, false, -1f, 0L, 0f)
        }

        val sinceFixMs = (nowElapsedMs - lastFixElapsedMs).coerceAtLeast(0L)
        if (sinceFixMs > 5_000L) {
            gpsAccelTrendMs2 *= 0.85f
            if (abs(gpsAccelTrendMs2) < 0.05f) gpsAccelTrendMs2 = 0f
        }

        if (sinceFixMs <= MotionConfig.GPS_SIGNAL_STALE_MS) {
            tunnelHoldActive = false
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
            tunnelHoldActive = true
            val overSec = (sinceFixMs - MotionConfig.GPS_SIGNAL_STALE_MS) / 1000f
            val heldKmh = (emaSpeedKmh * (1f - 0.015f * overSec)).coerceAtLeast(emaSpeedKmh * 0.78f)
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

        tunnelHoldActive = false
        if (sinceFixMs > maxHoldTotalMs) {
            emaSpeedKmh = 0f
            lastRawSpeedKmh = 0f
            gpsAccelTrendMs2 = 0f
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

    fun isKeepingVehicleAlive(sample: GpsSpeedSample): Boolean =
        sample.hasFix && (sample.speedKmh >= 4.5f || sample.isTunnelHold)

    companion object {
        private const val MAX_REASONABLE_KMH = 220f
        private const val MAX_SPEED_ACCURACY_MS = 6.5f
        private const val MAX_JUMP_KMH = 45f
        private const val ACCEL_TUNNEL_GRACE_MS = 4_500L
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

    // State filter sensor (~4 Hz low-pass agar lubang jalan tidak memicu penalti)
    private var sAx = 0f
    private var sAy = 0f
    private var sYaw = 0f
    private var prevSAx = 0f
    private var prevSAy = 0f
    private var sensorInitialized = false
    private var lastSensorElapsedMs = 0L
    private var lastBrakeEventMs = 0L
    private var lastAccelEventMs = 0L
    private var lastTurnEventMs = 0L

    // State GPS decel/accel cepat untuk event backup
    private var lastGpsBrakeMs = 0L
    private var lastGpsAccelMs = 0L

    fun onGpsSample(
        sample: GpsSpeedSample,
        gpsAccelTrendMs2: Float,
        presetId: String,
        enabled: Boolean,
        nowWallMs: Long,
        nowElapsedMs: Long
    ): TripRecord? {
        currentSpeedKmh = if (sample.hasFix) sample.speedKmh else 0f
        currentTunnelHold = sample.isTunnelHold

        if (!enabled) {
            return if (isRecording) finalizeIfEligible(nowWallMs, nowElapsedMs) else {
                candidateStartElapsedMs = 0L
                null
            }
        }

        if (!isRecording) {
            if (sample.hasFix && sample.speedKmh >= MotionConfig.SMOOTH_START_SPEED_KMH) {
                if (candidateStartElapsedMs == 0L) {
                    candidateStartElapsedMs = nowElapsedMs
                } else if (nowElapsedMs - candidateStartElapsedMs >= MotionConfig.SMOOTH_START_HOLD_MS) {
                    beginTrip(sample, presetId, nowWallMs, nowElapsedMs)
                }
            } else if (!sample.isTunnelHold) {
                candidateStartElapsedMs = 0L
            }
            return null
        }

        // Sedang merekam perjalanan aktif
        activePreset = presetId
        if (sample.addedDistanceM > 0f) {
            distanceM += sample.addedDistanceM
        }
        if (sample.hasFix) {
            if (sample.speedKmh > maxSpeedKmh) maxSpeedKmh = sample.speedKmh
            if (!sample.isTunnelHold && sample.speedKmh >= 1f) {
                speedSumKmh += sample.speedKmh.toDouble()
                speedSampleCount++
            }
            if (!sample.isTunnelHold) {
                if (gpsAccelTrendMs2 <= -3.2f && nowElapsedMs - lastGpsBrakeMs >= EVENT_COOLDOWN_MS &&
                    nowElapsedMs - lastBrakeEventMs >= EVENT_COOLDOWN_MS
                ) {
                    harshBrakeCount++
                    lastGpsBrakeMs = nowElapsedMs
                    lastBrakeEventMs = nowElapsedMs
                } else if (gpsAccelTrendMs2 >= 2.9f && nowElapsedMs - lastGpsAccelMs >= EVENT_COOLDOWN_MS &&
                    nowElapsedMs - lastAccelEventMs >= EVENT_COOLDOWN_MS
                ) {
                    harshAccelCount++
                    lastGpsAccelMs = nowElapsedMs
                    lastAccelEventMs = nowElapsedMs
                }
            }
        }

        val moving = sample.hasFix && (sample.speedKmh >= MotionConfig.SMOOTH_STOP_SPEED_KMH || sample.isTunnelHold)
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
     */
    fun onSensorSample(
        linearAx: Float,
        linearAy: Float,
        yawRadSec: Float,
        gpsAccelTrendMs2: Float,
        nowElapsedMs: Long
    ) {
        if (!isRecording || currentSpeedKmh < MIN_SCORE_SPEED_KMH) {
            sensorInitialized = false
            return
        }

        val rawDt = if (lastSensorElapsedMs == 0L) {
            0.016f
        } else {
            (nowElapsedMs - lastSensorElapsedMs) / 1000f
        }
        lastSensorElapsedMs = nowElapsedMs

        if (!sensorInitialized || rawDt <= 0f || rawDt > 0.25f) {
            sAx = linearAx
            sAy = linearAy
            sYaw = yawRadSec
            prevSAx = linearAx
            prevSAy = linearAy
            sensorInitialized = true
            return
        }

        val dt = rawDt.coerceIn(0.005f, 0.08f)
        val alpha = 1f - exp(-dt * LOWPASS_HZ)
        prevSAx = sAx
        prevSAy = sAy
        sAx += (linearAx - sAx) * alpha
        sAy += (linearAy - sAy) * alpha
        sYaw += (yawRadSec - sYaw) * alpha

        val jerkMag = hypot((sAx - prevSAx) / dt, (sAy - prevSAy) / dt)
        val horizMag = hypot(sAx, sAy)

        // Beban kekasaran kontinu ringan di atas ambang nyaman
        if (horizMag >= 1.2f && jerkMag > 3.2f) {
            val excess = ((jerkMag - 3.2f) / 8.0f).coerceIn(0f, 1.0f)
            jerkLoad += excess * dt
        }

        // Event tajam dengan cooldown agar 1 pengereman tidak dihitung berulang
        if (horizMag >= 3.6f && jerkMag >= 5.2f) {
            when {
                gpsAccelTrendMs2 <= -0.5f && nowElapsedMs - lastBrakeEventMs >= EVENT_COOLDOWN_MS -> {
                    harshBrakeCount++
                    lastBrakeEventMs = nowElapsedMs
                }
                gpsAccelTrendMs2 >= 0.5f && nowElapsedMs - lastAccelEventMs >= EVENT_COOLDOWN_MS -> {
                    harshAccelCount++
                    lastAccelEventMs = nowElapsedMs
                }
                abs(sYaw) >= 0.48f && currentSpeedKmh >= 15f && nowElapsedMs - lastTurnEventMs >= TURN_COOLDOWN_MS -> {
                    sharpTurnCount++
                    lastTurnEventMs = nowElapsedMs
                }
                nowElapsedMs - lastBrakeEventMs >= EVENT_COOLDOWN_MS -> {
                    harshBrakeCount++
                    lastBrakeEventMs = nowElapsedMs
                }
            }
        } else if (
            currentSpeedKmh >= 15f &&
            abs(sYaw) >= 0.58f &&
            horizMag >= 2.2f &&
            nowElapsedMs - lastTurnEventMs >= TURN_COOLDOWN_MS
        ) {
            sharpTurnCount++
            lastTurnEventMs = nowElapsedMs
        }
    }

    /**
     * Tutup sesi aktif jika user mematikan GPS Master atau service dimatikan.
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
            currentSpeedKmh = currentSpeedKmh,
            isTunnelHold = currentTunnelHold,
            liveScore = if (isRecording) computeScore(dur) else 100,
            distanceM = distanceM,
            durationMs = dur,
            totalEvents = harshBrakeCount + harshAccelCount + sharpTurnCount,
            candidateHoldSec = holdSec
        )
    }

    private fun beginTrip(
        sample: GpsSpeedSample,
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
        maxSpeedKmh = sample.speedKmh
        speedSumKmh = sample.speedKmh.toDouble()
        speedSampleCount = 1

        harshBrakeCount = 0
        harshAccelCount = 0
        sharpTurnCount = 0
        jerkLoad = 0f
        activePreset = presetId

        sensorInitialized = false
        lastSensorElapsedMs = 0L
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

        val eligible = durationMs >= MotionConfig.SMOOTH_MIN_DURATION_MS ||
            distanceM >= MotionConfig.SMOOTH_MIN_DISTANCE_M

        val record = if (eligible) {
            val avgFromDist = if (durationMs >= 10_000L && distanceM >= 50f) {
                (distanceM / (durationMs / 1000f)) * 3.6f
            } else {
                0f
            }
            val avgFromSamples = if (speedSampleCount > 0) {
                (speedSumKmh / speedSampleCount.toDouble()).toFloat()
            } else {
                0f
            }
            val avgKmh = (if (avgFromDist > 0f) avgFromDist else avgFromSamples)
                .coerceIn(0f, maxOf(maxSpeedKmh, 1f))

            TripRecord(
                id = startWallMs,
                startTimeMs = startWallMs,
                endTimeMs = endWall,
                durationMs = durationMs,
                distanceM = distanceM,
                avgSpeedKmh = avgKmh,
                maxSpeedKmh = maxSpeedKmh,
                score = computeScore(durationMs),
                harshBrakeCount = harshBrakeCount,
                harshAccelCount = harshAccelCount,
                sharpTurnCount = sharpTurnCount,
                presetUsed = activePreset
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
        val eventsPerMin = weightedEvents / activeMin
        val jerkRate = (jerkLoad / activeMin).coerceAtMost(12f)
        val penalty = eventsPerMin * 16f + jerkRate * 2.2f
        return (100f - penalty).roundToInt().coerceIn(0, 100)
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
    }

    companion object {
        private const val MIN_SCORE_SPEED_KMH = 10f
        private const val LOWPASS_HZ = 4.0f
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
            val raw = file.readText()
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
            list.subList(0, MotionConfig.SMOOTH_MAX_HISTORY).toList()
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
        return if (distanceM < 1000f) {
            "${distanceM.roundToInt()} m"
        } else {
            String.format(Locale.US, "%.1f km", distanceM / 1000f)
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
        val arr = JSONArray()
        for (r in records) {
            arr.put(toJson(r))
        }
        val payload = arr.toString()
        val target = File(context.filesDir, FILE_NAME)
        val tmp = File(context.filesDir, TMP_NAME)
        try {
            tmp.writeText(payload)
            if (!tmp.renameTo(target)) {
                target.writeText(payload)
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
        put("endTimeMs", r.endTimeMs)
        put("durationMs", r.durationMs)
        put("distanceM", r.distanceM.toDouble())
        put("avgSpeedKmh", r.avgSpeedKmh.toDouble())
        put("maxSpeedKmh", r.maxSpeedKmh.toDouble())
        put("score", r.score)
        put("harshBrakeCount", r.harshBrakeCount)
        put("harshAccelCount", r.harshAccelCount)
        put("sharpTurnCount", r.sharpTurnCount)
        put("presetUsed", r.presetUsed)
    }

    private fun parseRecord(obj: JSONObject): TripRecord? = try {
        val start = obj.getLong("startTimeMs")
        TripRecord(
            id = obj.optLong("id", start),
            startTimeMs = start,
            endTimeMs = obj.optLong("endTimeMs", start),
            durationMs = obj.optLong("durationMs", 0L),
            distanceM = obj.optDouble("distanceM", 0.0).toFloat(),
            avgSpeedKmh = obj.optDouble("avgSpeedKmh", 0.0).toFloat(),
            maxSpeedKmh = obj.optDouble("maxSpeedKmh", 0.0).toFloat(),
            score = obj.optInt("score", 100).coerceIn(0, 100),
            harshBrakeCount = obj.optInt("harshBrakeCount", 0).coerceAtLeast(0),
            harshAccelCount = obj.optInt("harshAccelCount", 0).coerceAtLeast(0),
            sharpTurnCount = obj.optInt("sharpTurnCount", 0).coerceAtLeast(0),
            presetUsed = obj.optString("presetUsed", MotionConfig.PRESET_CAR_MOTO)
        )
    } catch (_: Throwable) {
        null
    }
}
