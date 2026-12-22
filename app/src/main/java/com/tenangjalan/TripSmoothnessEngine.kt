
package com.tenangjalan

import android.content.Context
import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

data class LiveTripStatus(
    val isRecording: Boolean = false,
    val score: Int = 100,
    val durationSec: Long = 0L,
    val distanceKm: Float = 0f,
    val maxSpeedKmh: Float = 0f,
    val harshEvents: Int = 0
)

data class TripRecord(
    val startedAtMs: Long,
    val endedAtMs: Long,
    val durationSec: Long,
    val distanceKm: Float,
    val maxSpeedKmh: Float,
    val score: Int,
    val harshEvents: Int
)

class TripSmoothnessEngine {

    companion object {
        private const val START_SPEED_KMH = 10f
        private const val STOP_IDLE_TIMEOUT_MS = 180_000L // 3 menit berhenti = trip selesai
        private const val MIN_TRIP_DURATION_SEC = 30L
        private const val HARSH_ACCEL_THRESHOLD_MS2 = 3.2f
        private const val HARSH_COOLDOWN_MS = 1_500L
    }

    private var recording = false
    private var tripStartWallMs = 0L
    private var tripStartMonoMs = 0L
    private var lastMovingMonoMs = 0L
    private var lastGpsMonoMs = 0L
    private var lastHarshMonoMs = 0L

    private var distanceMeters = 0f
    private var maxSpeedKmh = 0f
    private var harshEvents = 0
    private var penaltyPoints = 0f
    private var currentSpeedKmh = 0f

    fun onGpsSample(sample: GpsSpeedSample, nowMonoMs: Long = SystemClock.elapsedRealtime()) {
        if (!sample.isValid || !sample.hasFix) return

        currentSpeedKmh = sample.speedKmh
        if (sample.speedKmh >= START_SPEED_KMH) {
            if (!recording) {
                recording = true
                tripStartWallMs = System.currentTimeMillis()
                tripStartMonoMs = nowMonoMs
                distanceMeters = 0f
                maxSpeedKmh = sample.speedKmh
                harshEvents = 0
                penaltyPoints = 0f
                lastHarshMonoMs = 0L
            }
            lastMovingMonoMs = nowMonoMs
        }

        if (recording) {
            if (sample.speedKmh > maxSpeedKmh) maxSpeedKmh = sample.speedKmh
            if (lastGpsMonoMs > 0L) {
                val dtSec = ((nowMonoMs - lastGpsMonoMs) / 1000f).coerceIn(0f, 5f)
                distanceMeters += (sample.speedKmh / 3.6f) * dtSec
            }
        }
        lastGpsMonoMs = nowMonoMs
    }

    fun onSensorSample(
        ax: Float,
        ay: Float,
        az: Float,
        nowMonoMs: Long = SystemClock.elapsedRealtime()
    ) {
        if (!recording || currentSpeedKmh < 5f) return

        val mag = sqrt(ax * ax + ay * ay + az * az)
        if (mag >= HARSH_ACCEL_THRESHOLD_MS2 && (nowMonoMs - lastHarshMonoMs) >= HARSH_COOLDOWN_MS) {
            harshEvents++
            val excess = (mag - HARSH_ACCEL_THRESHOLD_MS2).coerceIn(0f, 4f)
            penaltyPoints += 2.5f + excess * 1.8f
            lastHarshMonoMs = nowMonoMs
        } else if (mag >= 1.8f) {
            penaltyPoints += abs(mag - 1.8f) * 0.015f
        }
    }

    fun liveStatus(nowMonoMs: Long = SystemClock.elapsedRealtime()): LiveTripStatus {
        val durationSec = if (recording && tripStartMonoMs > 0L) {
            ((nowMonoMs - tripStartMonoMs) / 1000L).coerceAtLeast(0L)
        } else {
            0L
        }
        val score = (100f - penaltyPoints).roundToInt().coerceIn(0, 100)
        return LiveTripStatus(
            isRecording = recording,
            score = score,
            durationSec = durationSec,
            distanceKm = distanceMeters / 1000f,
            maxSpeedKmh = maxSpeedKmh,
            harshEvents = harshEvents
        )
    }

    fun flushIfEligible(
        force: Boolean = false,
        nowMonoMs: Long = SystemClock.elapsedRealtime()
    ): TripRecord? {
        if (!recording) return null
        val idleMs = nowMonoMs - lastMovingMonoMs
        if (!force && idleMs < STOP_IDLE_TIMEOUT_MS) return null

        val status = liveStatus(nowMonoMs)
        val record = if (status.durationSec >= MIN_TRIP_DURATION_SEC && distanceMeters >= 100f) {
            TripRecord(
                startedAtMs = tripStartWallMs,
                endedAtMs = System.currentTimeMillis(),
                durationSec = status.durationSec,
                distanceKm = status.distanceKm,
                maxSpeedKmh = status.maxSpeedKmh,
                score = status.score,
                harshEvents = status.harshEvents
            )
        } else {
            null
        }

        recording = false
        tripStartWallMs = 0L
        tripStartMonoMs = 0L
        lastMovingMonoMs = 0L
        lastGpsMonoMs = 0L
        lastHarshMonoMs = 0L
        distanceMeters = 0f
        maxSpeedKmh = 0f
        harshEvents = 0
        penaltyPoints = 0f
        currentSpeedKmh = 0f
        return record
    }
}

object TripHistoryStore {
    private const val PREFS_NAME = "tenangjalan_trips"
    private const val KEY_HISTORY = "trip_history_json"
    private const val MAX_RECORDS = 30

    fun saveRecord(context: Context, record: TripRecord) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val existing = loadArray(prefs.getString(KEY_HISTORY, null))

        val obj = JSONObject().apply {
            put("startedAtMs", record.startedAtMs)
            put("endedAtMs", record.endedAtMs)
            put("durationSec", record.durationSec)
            put("distanceKm", record.distanceKm.toDouble())
            put("maxSpeedKmh", record.maxSpeedKmh.toDouble())
            put("score", record.score)
            put("harshEvents", record.harshEvents)
        }

        val updated = JSONArray()
        updated.put(obj)
        val keep = existing.length().coerceAtMost(MAX_RECORDS - 1)
        for (i in 0 until keep) {
            updated.put(existing.getJSONObject(i))
        }

        prefs.edit().putString(KEY_HISTORY, updated.toString()).apply()
    }

    fun loadRecords(context: Context): List<TripRecord> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val arr = loadArray(prefs.getString(KEY_HISTORY, null))
        val list = ArrayList<TripRecord>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            list.add(
                TripRecord(
                    startedAtMs = o.optLong("startedAtMs", 0L),
                    endedAtMs = o.optLong("endedAtMs", 0L),
                    durationSec = o.optLong("durationSec", 0L),
                    distanceKm = o.optDouble("distanceKm", 0.0).toFloat(),
                    maxSpeedKmh = o.optDouble("maxSpeedKmh", 0.0).toFloat(),
                    score = o.optInt("score", 100),
                    harshEvents = o.optInt("harshEvents", 0)
                )
            )
        }
        return list
    }

    private fun loadArray(raw: String?): JSONArray {
        if (raw.isNullOrBlank()) return JSONArray()
        return try {
            JSONArray(raw)
        } catch (_: Throwable) {
            JSONArray()
        }
    }
}
