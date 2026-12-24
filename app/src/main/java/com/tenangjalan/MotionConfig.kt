package com.tenangjalan

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

object MotionConfig {

    // SharedPreferences & Schema
    const val PREFS_NAME = "tenang_jalan_prefs"
    const val SCHEMA_VERSION = 2

    // Service Actions (single source of truth lintas Activity, Service, & Tile)
    const val ACTION_START = "com.tenangjalan.action.START"
    const val ACTION_STOP = "com.tenangjalan.action.STOP"
    const val ACTION_TOGGLE = "com.tenangjalan.action.TOGGLE"
    const val ACTION_RELOAD_SETTINGS = "com.tenangjalan.action.RELOAD_SETTINGS"
    const val ACTION_STATE_CHANGED = "com.tenangjalan.action.STATE_CHANGED"
    const val EXTRA_IS_RUNNING = "extra_is_running"

    // Default Values
    const val DEFAULT_COLOR: Int = 0xFFFFFFFF.toInt()
    const val DEFAULT_DOT_SIZE_PERCENT = 100
    const val MIN_DOT_SIZE_PERCENT = 50
    const val MAX_DOT_SIZE_PERCENT = 350

    // Preference Keys
    const val KEY_SCHEMA_VERSION = "schema_version"
    const val KEY_SERVICE_RUNNING = "service_running"
    const val KEY_PRESET = "preset"
    const val KEY_VEHICLE_PROFILE = "vehicle_profile"
    const val KEY_SENSITIVITY = "sensitivity"
    const val KEY_GAIN = "gain"
    const val KEY_DAMPING = "damping"
    const val KEY_COLOR = "dot_color"
    const val KEY_OPACITY = "dot_opacity"
    const val KEY_SIZE = "dot_size_percent"
    const val KEY_EDGE_MODE = "edge_mode"
    const val KEY_SIDE_DOT_COUNT = "side_dot_count"
    const val KEY_DENSITY = "dot_density"
    const val KEY_DOT_SHAPE = "dot_shape"
    const val KEY_PATTERN_MODE = "pattern_mode"
    const val KEY_STAGGER_CYCLE_SEC = "stagger_cycle_sec"
    const val KEY_CLUSTER_SIZE = "cluster_size"
    const val KEY_EXTRUDE_MODE = "extrude_mode"
    const val KEY_EXTRUDE_INTENSITY = "extrude_intensity"
    const val KEY_SENSOR_MODE = "sensor_mode"
    const val KEY_GPS_MASTER_ENABLED = "gps_master_enabled"
    const val KEY_GPS_PILL_ENABLED = "gps_pill_enabled"
    const val KEY_GPS_PILL_SIZE = "gps_pill_size_percent"
    const val KEY_GPS_PILL_OPACITY = "gps_pill_opacity_percent"
    const val KEY_GPS_PILL_POSITION = "gps_pill_position"
    const val KEY_GPS_MIN_SPEED_KMH = "gps_min_speed_kmh"
    const val KEY_SMART_PAUSE_ENABLED = "smart_pause_enabled"
    const val KEY_SMART_PAUSE_DELAY_SEC = "smart_pause_delay_sec"
    const val KEY_AUTO_DISABLE_ENABLED = "auto_disable_enabled"
    const val KEY_AUTO_DISABLE_MINUTES = "auto_disable_minutes"

    enum class MotionPreset(val id: String, val label: String) {
        HALUS("halus", "Halus"),
        SEIMBANG("seimbang", "Seimbang"),
        RESPONSIF("responsif", "Responsif"),
        CUSTOM("custom", "Kustom");

        companion object {
            fun fromId(id: String?): MotionPreset =
                values().firstOrNull { it.id == id } ?: SEIMBANG
        }
    }

    enum class VehicleProfile(val id: String, val label: String) {
        STOP_GO("stop_go", "Stop & Go"),
        CAR_MOTO("car_moto", "Mobil / Motor"),
        RAIL("rail", "Kereta / Bus");

        companion object {
            fun fromId(id: String?): VehicleProfile =
                values().firstOrNull { it.id == id } ?: CAR_MOTO
        }
    }

    enum class EdgeMode(val id: String, val label: String) {
        PINGGIR("pinggir", "Pinggir"),
        TANPA_ATAS("tanpa_atas", "Tanpa Atas"),
        FULL_SISI("full_sisi", "Full Sisi");

        companion object {
            fun fromId(id: String?): EdgeMode =
                values().firstOrNull { it.id == id } ?: PINGGIR
        }
    }

    enum class SideDotCount(val id: String, val label: String) {
        SATU("satu", "1 Titik"),
        DUA("dua", "2 Titik"),
        OTOMATIS("otomatis", "Otomatis");

        companion object {
            fun fromId(id: String?): SideDotCount =
                values().firstOrNull { it.id == id } ?: OTOMATIS
        }
    }

    enum class DotDensity(val id: String, val label: String) {
        SEDIKIT("sedikit", "Sedikit"),
        NORMAL("normal", "Normal"),
        BANYAK("banyak", "Banyak");

        companion object {
            fun fromId(id: String?): DotDensity =
                values().firstOrNull { it.id == id } ?: NORMAL
        }
    }

    enum class DotShape(val id: String, val label: String) {
        CIRCLE("circle", "Lingkaran"),
        ROUNDED_SQUARE("rounded_square", "Kotak"),
        DIAMOND("diamond", "Berlian"),
        STAR("star", "Bintang"),
        CAPSULE("capsule", "Kapsul");

        companion object {
            fun fromId(id: String?): DotShape =
                values().firstOrNull { it.id == id } ?: CIRCLE
        }
    }

    enum class PatternMode(val id: String, val label: String) {
        CONTINUOUS("continuous", "Kontinu"),
        RAINDROP("raindrop", "Rintik");

        companion object {
            fun fromId(id: String?): PatternMode =
                values().firstOrNull { it.id == id } ?: RAINDROP
        }
    }

    enum class ExtrudeMode(val id: String, val label: String) {
        OFF("off", "Mati"),
        SMOOTH_TRAIL("smooth_trail", "Jejak Halus"),
        IMPULSE_ONLY("impulse_only", "Impuls Saja");

        companion object {
            fun fromId(id: String?): ExtrudeMode =
                values().firstOrNull { it.id == id } ?: SMOOTH_TRAIL
        }
    }

    enum class SensorMode(val id: String, val label: String) {
        AUTO("auto", "Otomatis"),
        LINEAR_ACCELERATION("linear", "Linear Accel"),
        ACCELEROMETER("accel", "Accelerometer");

        companion object {
            fun fromId(id: String?): SensorMode =
                values().firstOrNull { it.id == id } ?: AUTO
        }
    }

    enum class GpsPillPosition(val id: String, val label: String) {
        TOP_CENTER("top_center", "Atas Tengah"),
        LEFT_MID("left_mid", "Kiri"),
        RIGHT_MID("right_mid", "Kanan"),
        BOTTOM_CENTER("bottom_center", "Bawah Tengah");

        companion object {
            fun fromId(id: String?): GpsPillPosition =
                values().firstOrNull { it.id == id } ?: TOP_CENTER
        }
    }

    data class VehicleProfileTuning(
        val sensitivity: Float,
        val gain: Float,
        val damping: Float,
        val deadzone: Float,
        val maxOffsetDp: Float,
        val defaultMinSpeedKmh: Float
    )

    data class MotionSettings(
        val preset: MotionPreset = MotionPreset.SEIMBANG,
        val vehicleProfile: VehicleProfile = VehicleProfile.CAR_MOTO,
        val sensitivity: Float = 1.0f,
        val gain: Float = 1.0f,
        val damping: Float = 0.84f,
        val colorInt: Int = DEFAULT_COLOR,
        val opacityPercent: Int = 85,
        val dotSizePercent: Int = DEFAULT_DOT_SIZE_PERCENT,
        val edgeMode: EdgeMode = EdgeMode.PINGGIR,
        val sideDotCount: SideDotCount = SideDotCount.OTOMATIS,
        val density: DotDensity = DotDensity.NORMAL,
        val dotShape: DotShape = DotShape.CIRCLE,
        val patternMode: PatternMode = PatternMode.RAINDROP,
        val staggerCycleSec: Float = 4.5f,
        val clusterSize: Int = 2,
        val extrudeMode: ExtrudeMode = ExtrudeMode.SMOOTH_TRAIL,
        val extrudeIntensity: Float = 0.65f,
        val sensorMode: SensorMode = SensorMode.AUTO,
        val gpsMasterEnabled: Boolean = true,
        val gpsPillEnabled: Boolean = true,
        val gpsPillSizePercent: Int = 100,
        val gpsPillOpacityPercent: Int = 85,
        val gpsPillPosition: GpsPillPosition = GpsPillPosition.TOP_CENTER,
        val gpsMinSpeedKmh: Float = 8.0f,
        val smartPauseEnabled: Boolean = true,
        val smartPauseDelaySec: Int = 30,
        val autoDisableEnabled: Boolean = false,
        val autoDisableMinutes: Int = 15
    ) {
        fun effectiveTuning(): VehicleProfileTuning {
            val base = profileTuning(vehicleProfile)
            return base.copy(
                sensitivity = (base.sensitivity * sensitivity).coerceIn(0.25f, 3.0f),
                gain = (base.gain * gain).coerceIn(0.25f, 3.0f),
                damping = damping.coerceIn(0.50f, 0.97f)
            )
        }
    }

    fun profileTuning(profile: VehicleProfile): VehicleProfileTuning = when (profile) {
        VehicleProfile.STOP_GO -> VehicleProfileTuning(
            sensitivity = 1.15f,
            gain = 1.10f,
            damping = 0.80f,
            deadzone = 0.08f,
            maxOffsetDp = 42f,
            defaultMinSpeedKmh = 5f
        )
        VehicleProfile.CAR_MOTO -> VehicleProfileTuning(
            sensitivity = 1.0f,
            gain = 1.0f,
            damping = 0.84f,
            deadzone = 0.10f,
            maxOffsetDp = 36f,
            defaultMinSpeedKmh = 8f
        )
        VehicleProfile.RAIL -> VehicleProfileTuning(
            sensitivity = 0.78f,
            gain = 0.85f,
            damping = 0.90f,
            deadzone = 0.12f,
            maxOffsetDp = 28f,
            defaultMinSpeedKmh = 12f
        )
    }

    fun applyPreset(preset: MotionPreset, current: MotionSettings): MotionSettings = when (preset) {
        MotionPreset.HALUS -> current.copy(
            preset = preset,
            sensitivity = 0.75f,
            gain = 0.80f,
            damping = 0.90f,
            extrudeIntensity = 0.45f
        )
        MotionPreset.SEIMBANG -> current.copy(
            preset = preset,
            sensitivity = 1.0f,
            gain = 1.0f,
            damping = 0.84f,
            extrudeIntensity = 0.65f
        )
        MotionPreset.RESPONSIF -> current.copy(
            preset = preset,
            sensitivity = 1.40f,
            gain = 1.30f,
            damping = 0.76f,
            extrudeIntensity = 0.85f
        )
        MotionPreset.CUSTOM -> current.copy(preset = preset)
    }

    // SharedPreferences Helpers
    fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun load(context: Context): MotionSettings {
        val sp = prefs(context)
        migrateIfNeeded(sp)
        return MotionSettings(
            preset = MotionPreset.fromId(safeString(sp, KEY_PRESET, MotionPreset.SEIMBANG.id)),
            vehicleProfile = VehicleProfile.fromId(safeString(sp, KEY_VEHICLE_PROFILE, VehicleProfile.CAR_MOTO.id)),
            sensitivity = safeFloat(sp, KEY_SENSITIVITY, 1.0f).coerceIn(0.3f, 2.5f),
            gain = safeFloat(sp, KEY_GAIN, 1.0f).coerceIn(0.3f, 2.5f),
            damping = safeFloat(sp, KEY_DAMPING, 0.84f).coerceIn(0.50f, 0.97f),
            colorInt = safeInt(sp, KEY_COLOR, DEFAULT_COLOR),
            opacityPercent = safeInt(sp, KEY_OPACITY, 85).coerceIn(15, 100),
            dotSizePercent = safeInt(sp, KEY_SIZE, DEFAULT_DOT_SIZE_PERCENT)
                .coerceIn(MIN_DOT_SIZE_PERCENT, MAX_DOT_SIZE_PERCENT),
            edgeMode = EdgeMode.fromId(safeString(sp, KEY_EDGE_MODE, EdgeMode.PINGGIR.id)),
            sideDotCount = SideDotCount.fromId(safeString(sp, KEY_SIDE_DOT_COUNT, SideDotCount.OTOMATIS.id)),
            density = DotDensity.fromId(safeString(sp, KEY_DENSITY, DotDensity.NORMAL.id)),
            dotShape = DotShape.fromId(safeString(sp, KEY_DOT_SHAPE, DotShape.CIRCLE.id)),
            patternMode = PatternMode.fromId(safeString(sp, KEY_PATTERN_MODE, PatternMode.RAINDROP.id)),
            staggerCycleSec = safeFloat(sp, KEY_STAGGER_CYCLE_SEC, 4.5f).coerceIn(3.0f, 6.0f),
            clusterSize = safeInt(sp, KEY_CLUSTER_SIZE, 2).coerceIn(1, 3),
            extrudeMode = ExtrudeMode.fromId(safeString(sp, KEY_EXTRUDE_MODE, ExtrudeMode.SMOOTH_TRAIL.id)),
            extrudeIntensity = safeFloat(sp, KEY_EXTRUDE_INTENSITY, 0.65f).coerceIn(0.0f, 1.0f),
            sensorMode = SensorMode.fromId(safeString(sp, KEY_SENSOR_MODE, SensorMode.AUTO.id)),
            gpsMasterEnabled = safeBoolean(sp, KEY_GPS_MASTER_ENABLED, true),
            gpsPillEnabled = safeBoolean(sp, KEY_GPS_PILL_ENABLED, true),
            gpsPillSizePercent = safeInt(sp, KEY_GPS_PILL_SIZE, 100).coerceIn(60, 200),
            gpsPillOpacityPercent = safeInt(sp, KEY_GPS_PILL_OPACITY, 85).coerceIn(20, 100),
            gpsPillPosition = GpsPillPosition.fromId(safeString(sp, KEY_GPS_PILL_POSITION, GpsPillPosition.TOP_CENTER.id)),
            gpsMinSpeedKmh = safeFloat(sp, KEY_GPS_MIN_SPEED_KMH, 8.0f).coerceIn(3.0f, 30.0f),
            smartPauseEnabled = safeBoolean(sp, KEY_SMART_PAUSE_ENABLED, true),
            smartPauseDelaySec = safeInt(sp, KEY_SMART_PAUSE_DELAY_SEC, 30).coerceIn(10, 120),
            autoDisableEnabled = safeBoolean(sp, KEY_AUTO_DISABLE_ENABLED, false),
            autoDisableMinutes = safeInt(sp, KEY_AUTO_DISABLE_MINUTES, 15).coerceIn(5, 60)
        )
    }

    fun save(context: Context, settings: MotionSettings) {
        prefs(context).edit()
            .putInt(KEY_SCHEMA_VERSION, SCHEMA_VERSION)
            .putString(KEY_PRESET, settings.preset.id)
            .putString(KEY_VEHICLE_PROFILE, settings.vehicleProfile.id)
            .putFloat(KEY_SENSITIVITY, settings.sensitivity.coerceIn(0.3f, 2.5f))
            .putFloat(KEY_GAIN, settings.gain.coerceIn(0.3f, 2.5f))
            .putFloat(KEY_DAMPING, settings.damping.coerceIn(0.50f, 0.97f))
            .putInt(KEY_COLOR, settings.colorInt)
            .putInt(KEY_OPACITY, settings.opacityPercent.coerceIn(15, 100))
            .putInt(KEY_SIZE, settings.dotSizePercent.coerceIn(MIN_DOT_SIZE_PERCENT, MAX_DOT_SIZE_PERCENT))
            .putString(KEY_EDGE_MODE, settings.edgeMode.id)
            .putString(KEY_SIDE_DOT_COUNT, settings.sideDotCount.id)
            .putString(KEY_DENSITY, settings.density.id)
            .putString(KEY_DOT_SHAPE, settings.dotShape.id)
            .putString(KEY_PATTERN_MODE, settings.patternMode.id)
            .putFloat(KEY_STAGGER_CYCLE_SEC, settings.staggerCycleSec.coerceIn(3.0f, 6.0f))
            .putInt(KEY_CLUSTER_SIZE, settings.clusterSize.coerceIn(1, 3))
            .putString(KEY_EXTRUDE_MODE, settings.extrudeMode.id)
            .putFloat(KEY_EXTRUDE_INTENSITY, settings.extrudeIntensity.coerceIn(0.0f, 1.0f))
            .putString(KEY_SENSOR_MODE, settings.sensorMode.id)
            .putBoolean(KEY_GPS_MASTER_ENABLED, settings.gpsMasterEnabled)
            .putBoolean(KEY_GPS_PILL_ENABLED, settings.gpsPillEnabled)
            .putInt(KEY_GPS_PILL_SIZE, settings.gpsPillSizePercent.coerceIn(60, 200))
            .putInt(KEY_GPS_PILL_OPACITY, settings.gpsPillOpacityPercent.coerceIn(20, 100))
            .putString(KEY_GPS_PILL_POSITION, settings.gpsPillPosition.id)
            .putFloat(KEY_GPS_MIN_SPEED_KMH, settings.gpsMinSpeedKmh.coerceIn(3.0f, 30.0f))
            .putBoolean(KEY_SMART_PAUSE_ENABLED, settings.smartPauseEnabled)
            .putInt(KEY_SMART_PAUSE_DELAY_SEC, settings.smartPauseDelaySec.coerceIn(10, 120))
            .putBoolean(KEY_AUTO_DISABLE_ENABLED, settings.autoDisableEnabled)
            .putInt(KEY_AUTO_DISABLE_MINUTES, settings.autoDisableMinutes.coerceIn(5, 60))
            .apply()
    }

    fun resetToDefaults(context: Context): MotionSettings {
        val defaults = MotionSettings()
        save(context, defaults)
        return defaults
    }

    fun isServiceRunning(context: Context): Boolean =
        safeBoolean(prefs(context), KEY_SERVICE_RUNNING, false)

    fun setServiceRunning(context: Context, running: Boolean) {
        prefs(context).edit().putBoolean(KEY_SERVICE_RUNNING, running).apply()
    }

    // Card UI state helper (accordion tetap konsisten antar restart)
    fun isCardExpanded(context: Context, cardId: String, defaultExpanded: Boolean): Boolean =
        safeBoolean(prefs(context), "card_expanded_$cardId", defaultExpanded)

    fun setCardExpanded(context: Context, cardId: String, expanded: Boolean) {
        prefs(context).edit().putBoolean("card_expanded_$cardId", expanded).apply()
    }

    private fun migrateIfNeeded(sp: SharedPreferences) {
        val currentVersion = safeInt(sp, KEY_SCHEMA_VERSION, 1)
        if (currentVersion >= SCHEMA_VERSION) return
        val editor = sp.edit()
        // Normalisasi nilai size dari versi lama yang masih dibatasi 230%
        val oldSize = safeInt(sp, KEY_SIZE, DEFAULT_DOT_SIZE_PERCENT)
        editor.putInt(KEY_SIZE, oldSize.coerceIn(MIN_DOT_SIZE_PERCENT, MAX_DOT_SIZE_PERCENT))
        editor.putInt(KEY_SCHEMA_VERSION, SCHEMA_VERSION)
        editor.apply()
    }

    private fun safeInt(sp: SharedPreferences, key: String, fallback: Int): Int = try {
        sp.getInt(key, fallback)
    } catch (_: ClassCastException) {
        fallback
    }

    private fun safeFloat(sp: SharedPreferences, key: String, fallback: Float): Float = try {
        sp.getFloat(key, fallback)
    } catch (_: ClassCastException) {
        fallback
    }

    private fun safeBoolean(sp: SharedPreferences, key: String, fallback: Boolean): Boolean = try {
        sp.getBoolean(key, fallback)
    } catch (_: ClassCastException) {
        fallback
    }

    private fun safeString(sp: SharedPreferences, key: String, fallback: String): String = try {
        sp.getString(key, fallback) ?: fallback
    } catch (_: ClassCastException) {
        fallback
    }

    // Hex Color Utilities (mendukung #RGB, RRGGBB, #RRGGBB, #AARRGGBB)
    fun normalizeHexColor(input: String): String? {
        val clean = input.trim().removePrefix("#").uppercase(Locale.US)
        if (!clean.all { it in '0'..'9' || it in 'A'..'F' }) return null
        return when (clean.length) {
            3 -> "#${clean[0]}${clean[0]}${clean[1]}${clean[1]}${clean[2]}${clean[2]}"
            6 -> "#$clean"
            8 -> "#${clean.substring(2)}"
            else -> null
        }
    }

    fun parseHexColor(input: String, fallback: Int = DEFAULT_COLOR): Int {
        val normalized = normalizeHexColor(input) ?: return fallback
        return try {
            Color.parseColor(normalized)
        } catch (_: IllegalArgumentException) {
            fallback
        }
    }

    fun toHexString(color: Int): String =
        String.format(Locale.US, "#%06X", 0xFFFFFF and color)

    // Helper skala: besar di sisi luar, mengecil halus ke arah tengah layar
    fun edgeScaleFactor(inwardProgress: Float): Float {
        val clamped = inwardProgress.coerceIn(0f, 1f)
        return 1.0f - (0.65f * clamped)
    }
}

/**
 * Builder path bentuk titik tanpa alokasi objek per frame (aman untuk 120Hz).
 * Dipanggil dari main/UI thread.
 */
object ShapeRenderer {
    private val rect = RectF()
    private val matrix = Matrix()

    fun buildShapePath(
        outPath: Path,
        shape: MotionConfig.DotShape,
        cx: Float,
        cy: Float,
        radius: Float,
        rotationDeg: Float = 0f
    ) {
        val r = max(1f, radius)
        outPath.reset()
        when (shape) {
            MotionConfig.DotShape.CIRCLE -> {
                outPath.addCircle(cx, cy, r, Path.Direction.CW)
            }
            MotionConfig.DotShape.ROUNDED_SQUARE -> {
                val half = r * 0.88f
                val corner = half * 0.38f
                rect.set(cx - half, cy - half, cx + half, cy + half)
                outPath.addRoundRect(rect, corner, corner, Path.Direction.CW)
                if (rotationDeg != 0f) rotateAround(outPath, cx, cy, rotationDeg)
            }
            MotionConfig.DotShape.DIAMOND -> {
                val d = r * 1.12f
                outPath.moveTo(cx, cy - d)
                outPath.lineTo(cx + d, cy)
                outPath.lineTo(cx, cy + d)
                outPath.lineTo(cx - d, cy)
                outPath.close()
                if (rotationDeg != 0f) rotateAround(outPath, cx, cy, rotationDeg)
            }
            MotionConfig.DotShape.STAR -> {
                val outerR = r * 1.18f
                val innerR = r * 0.48f
                val points = 4
                val step = PI / points
                for (i in 0 until points * 2) {
                    val angle = i * step - PI / 2.0
                    val rad = if (i % 2 == 0) outerR else innerR
                    val px = cx + (cos(angle) * rad).toFloat()
                    val py = cy + (sin(angle) * rad).toFloat()
                    if (i == 0) outPath.moveTo(px, py) else outPath.lineTo(px, py)
                }
                outPath.close()
                if (rotationDeg != 0f) rotateAround(outPath, cx, cy, rotationDeg)
            }
            MotionConfig.DotShape.CAPSULE -> {
                val rx = r * 0.68f
                val ry = r * 1.25f
                rect.set(cx - rx, cy - ry, cx + rx, cy + ry)
                outPath.addRoundRect(rect, rx, rx, Path.Direction.CW)
                if (rotationDeg != 0f) rotateAround(outPath, cx, cy, rotationDeg)
            }
        }
    }

    private fun rotateAround(path: Path, cx: Float, cy: Float, rotationDeg: Float) {
        matrix.setRotate(rotationDeg, cx, cy)
        path.transform(matrix)
    }
}

/**
 * Generator posisi titik pinggir layar dengan dukungan Pinggir / Tanpa Atas / Full Sisi
 * serta klaster rintik (1-3 titik) agar tetap rapi dan bebas overlap.
 */
object RaindropLayout {
    enum class EdgeSide { LEFT, RIGHT, TOP, BOTTOM }

    data class DotAnchor(
        val id: Int,
        val baseX: Float,
        val baseY: Float,
        val edge: EdgeSide,
        val phaseOffset: Float,
        val clusterIndex: Int,
        val clusterScale: Float
    )

    fun generateAnchors(
        width: Float,
        height: Float,
        edgeMode: MotionConfig.EdgeMode,
        sideDotCount: MotionConfig.SideDotCount,
        density: MotionConfig.DotDensity,
        paddingLeft: Float = 0f,
        paddingTop: Float = 0f,
        paddingRight: Float = 0f,
        paddingBottom: Float = 0f,
        marginPx: Float = 24f,
        innerOffsetPx: Float = 44f,
        clusterSize: Int = 2
    ): List<DotAnchor> {
        if (width <= 0f || height <= 0f) return emptyList()

        val safeCluster = clusterSize.coerceIn(1, 3)
        val leftX = (paddingLeft + marginPx).coerceAtMost(width * 0.42f)
        val rightX = (width - paddingRight - marginPx).coerceAtLeast(width * 0.58f)
        val topY = (paddingTop + marginPx).coerceAtMost(height * 0.42f)
        val bottomY = (height - paddingBottom - marginPx).coerceAtLeast(height * 0.58f)

        val rawRows = when (density) {
            MotionConfig.DotDensity.SEDIKIT -> 4
            MotionConfig.DotDensity.NORMAL -> 6
            MotionConfig.DotDensity.BANYAK -> 9
        }
        val minSpacingY = max(48f, height * 0.08f)
        val usableHeight = max(1f, bottomY - topY)
        val rows = min(rawRows, max(2, (usableHeight / minSpacingY).toInt() + 1))

        val columns = when (sideDotCount) {
            MotionConfig.SideDotCount.SATU -> 1
            MotionConfig.SideDotCount.DUA -> 2
            MotionConfig.SideDotCount.OTOMATIS -> if (density == MotionConfig.DotDensity.SEDIKIT) 1 else 2
        }

        val anchors = ArrayList<DotAnchor>(rows * columns * 2 + 8)
        var idCounter = 0

        fun addAnchor(x: Float, y: Float, edge: EdgeSide, localIndex: Int, isInner: Boolean) {
            val clusterIdx = idCounter / safeCluster
            val phase = ((clusterIdx * 0.6180339f) + (if (isInner) 0.14f else 0f)) % 1f
            val scale = when (localIndex % 3) {
                0 -> 1.0f
                1 -> 0.88f
                else -> 0.78f
            }
            anchors.add(DotAnchor(idCounter, x, y, edge, phase, clusterIdx, scale))
            idCounter++
        }

        // Sisi kiri & kanan
        for (row in 0 until rows) {
            val t = if (rows == 1) 0.5f else row.toFloat() / (rows - 1).toFloat()
            val y = topY + usableHeight * t
            addAnchor(leftX, y, EdgeSide.LEFT, row, isInner = false)
            addAnchor(rightX, y, EdgeSide.RIGHT, row, isInner = false)

            if (columns == 2 && row < rows - 1) {
                val staggerY = y + (usableHeight / (rows - 1).toFloat()) * 0.5f
                val leftInner = min(leftX + innerOffsetPx, width * 0.45f)
                val rightInner = max(rightX - innerOffsetPx, width * 0.55f)
                addAnchor(leftInner, staggerY, EdgeSide.LEFT, row + 1, isInner = true)
                addAnchor(rightInner, staggerY, EdgeSide.RIGHT, row + 1, isInner = true)
            }
        }

        // Sisi bawah (Tanpa Atas & Full Sisi)
        if (edgeMode == MotionConfig.EdgeMode.TANPA_ATAS || edgeMode == MotionConfig.EdgeMode.FULL_SISI) {
            val hCount = when (density) {
                MotionConfig.DotDensity.SEDIKIT -> 2
                MotionConfig.DotDensity.NORMAL -> 3
                MotionConfig.DotDensity.BANYAK -> 5
            }
            val spanX = max(1f, rightX - leftX)
            for (i in 1..hCount) {
                val bx = leftX + spanX * (i.toFloat() / (hCount + 1).toFloat())
                addAnchor(bx, bottomY, EdgeSide.BOTTOM, i, isInner = false)
            }
        }

        // Sisi atas (Full Sisi saja)
        if (edgeMode == MotionConfig.EdgeMode.FULL_SISI) {
            val hCount = when (density) {
                MotionConfig.DotDensity.SEDIKIT -> 2
                MotionConfig.DotDensity.NORMAL -> 3
                MotionConfig.DotDensity.BANYAK -> 5
            }
            val spanX = max(1f, rightX - leftX)
            for (i in 1..hCount) {
                val tx = leftX + spanX * (i.toFloat() / (hCount + 1).toFloat())
                addAnchor(tx, topY, EdgeSide.TOP, i, isInner = false)
            }
        }

        return anchors
    }
}

/**
 * Renderer jejak gerak (extrude trail) berbasis ring buffer tanpa alokasi per frame.
 */
class SmoothExtrudeRenderer(private val capacity: Int = 24) {
    private val dxBuf = FloatArray(capacity)
    private val dyBuf = FloatArray(capacity)
    private val impulseBuf = FloatArray(capacity)
    private val timeBuf = LongArray(capacity)

    private var head = 0
    private var count = 0

    private val trailPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }

    fun pushSample(dx: Float, dy: Float, impulseNorm: Float, nowMs: Long) {
        dxBuf[head] = dx
        dyBuf[head] = dy
        impulseBuf[head] = impulseNorm.coerceIn(0f, 1f)
        timeBuf[head] = nowMs
        head = (head + 1) % capacity
        if (count < capacity) count++
    }

    fun reset() {
        head = 0
        count = 0
    }

    fun drawTrail(
        canvas: Canvas,
        anchorX: Float,
        anchorY: Float,
        baseRadiusPx: Float,
        baseColor: Int,
        baseAlpha: Int,
        intensity: Float,
        mode: MotionConfig.ExtrudeMode,
        nowMs: Long,
        maxAgeMs: Long = 320L,
        motionScale: Float = 1f
    ) {
        val safeIntensity = intensity.coerceIn(0f, 1f)
        if (mode == MotionConfig.ExtrudeMode.OFF || safeIntensity <= 0.01f || count < 2) return

        val latestIdx = (head - 1 + capacity) % capacity
        val red = Color.red(baseColor)
        val green = Color.green(baseColor)
        val blue = Color.blue(baseColor)
        val scaledMaxAge = (maxAgeMs * (0.55f + 0.65f * safeIntensity)).toLong().coerceAtLeast(100L)

        for (i in 0 until count - 1) {
            val idxCurr = ((latestIdx - i) % capacity + capacity) % capacity
            val idxPrev = ((latestIdx - i - 1) % capacity + capacity) % capacity

            val ageMs = nowMs - timeBuf[idxPrev]
            if (ageMs < 0L) continue
            if (ageMs > scaledMaxAge) break

            val normAge = (ageMs.toFloat() / scaledMaxAge.toFloat()).coerceIn(0f, 1f)
            val fade = (1f - normAge) * (1f - normAge)
            val impulseFactor = if (mode == MotionConfig.ExtrudeMode.IMPULSE_ONLY) {
                impulseBuf[idxCurr]
            } else {
                1f
            }
            if (impulseFactor <= 0.02f) continue

            val x1 = anchorX + dxBuf[idxCurr] * motionScale
            val y1 = anchorY + dyBuf[idxCurr] * motionScale
            val x2 = anchorX + dxBuf[idxPrev] * motionScale
            val y2 = anchorY + dyBuf[idxPrev] * motionScale

            val distSq = (x1 - x2) * (x1 - x2) + (y1 - y2) * (y1 - y2)
            if (distSq < 0.25f) continue

            val alpha = (baseAlpha * fade * safeIntensity * impulseFactor * 0.72f)
                .roundToInt()
                .coerceIn(0, 255)
            if (alpha <= 1) continue

            trailPaint.color = Color.argb(alpha, red, green, blue)
            trailPaint.strokeWidth = (baseRadiusPx * 2f * (1f - normAge * 0.72f)).coerceAtLeast(1.5f)
            canvas.drawLine(x1, y1, x2, y2, trailPaint)
        }
    }
}
