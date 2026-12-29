package com.tenangjalan

import android.content.Context
import android.content.SharedPreferences
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import java.util.Locale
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
import kotlin.math.tanh
import kotlin.random.Random

object MotionConfig {
    const val PREFS_NAME = "tenangjalan_prefs"
    private const val KEY_SCHEMA_VERSION = "schema_version"
    private const val CURRENT_SCHEMA_VERSION = 4

    const val ACTION_UPDATE_STYLE = "com.tenangjalan.UPDATE_STYLE"
    const val ACTION_TOGGLE_PAUSE = "com.tenangjalan.ACTION_TOGGLE_PAUSE"
    const val ACTION_STOP_SERVICE = "com.tenangjalan.ACTION_STOP_SERVICE"
    const val ACTION_TRIP_HISTORY_UPDATED = "com.tenangjalan.TRIP_HISTORY_UPDATED"

    // SharedPreferences Keys (v1–v2)
    const val KEY_COLOR = "dot_color"
    const val KEY_DOT_HUE = "dot_hue"
    const val KEY_DOT_SAT = "dot_sat"
    const val KEY_DOT_VAL = "dot_val"
    const val KEY_INTENSITY = "dot_intensity" // Legacy v1.x fallback
    const val KEY_OPACITY = "dot_opacity"
    const val KEY_SIZE = "dot_size"
    const val KEY_SENSITIVITY = "dot_sensitivity"
    const val KEY_PRESET = "motion_preset"
    const val KEY_PATTERN = "dot_pattern"
    const val KEY_AREA_MODE = "dot_area_mode"
    const val KEY_DENSITY = "dot_density"
    const val KEY_SIDE_COUNT = "side_dot_count" // Legacy v1.2.0 fallback
    const val KEY_SPREAD_PERCENT = "dot_spread_percent"
    const val KEY_SHAPE = "dot_shape"
    const val KEY_EXTRUDE_ENABLED = "extrude_enabled"
    const val KEY_EXTRUDE_MODE = "extrude_mode"
    const val KEY_EXTRUDE_STYLE = "extrude_style"
    const val KEY_EXTRUDE_LENGTH = "extrude_length"
    const val KEY_EXTRUDE_THICKNESS = "extrude_thickness"
    const val KEY_EXTRUDE_INTENSITY = "extrude_intensity"
    const val KEY_SMART_PAUSE = "smart_pause_enabled"
    // Bangunkan overlay dari Smart Pause saat service aktif & GPS Master menyala (Opsi A)
    const val KEY_AUTO_START = "auto_start_vehicle"
    const val KEY_SERVICE_ENABLED = "service_enabled"
    const val KEY_PAUSED = "service_paused"

    // SharedPreferences Keys (v3–v4 — GPS Master Gate & Tambahan Satu Pintu)
    const val KEY_GPS_MASTER_ENABLED = "gps_master_enabled"
    const val KEY_EDGE_PILL_ENABLED = "edge_pill_enabled"
    const val KEY_EDGE_PILL_SIDE = "edge_pill_side"
    const val KEY_EDGE_PILL_Y_PERCENT = "edge_pill_y_percent"
    const val KEY_EDGE_PILL_SIZE = "edge_pill_size"
    const val KEY_EDGE_PILL_OPACITY = "edge_pill_opacity"
    const val KEY_SMART_PAUSE_MINUTES = "smart_pause_minutes"
    const val KEY_AUTO_STOP_ENABLED = "auto_stop_enabled"
    const val KEY_AUTO_STOP_MINUTES = "auto_stop_minutes"
    const val KEY_SMOOTHNESS_ENABLED = "smoothness_enabled"
    const val KEY_PREVIEW_THEME = "preview_theme"
    const val KEY_PREVIEW_DARK = "preview_dark"
    const val KEY_AUTO_THEME_COLOR = "auto_theme_color"
    const val KEY_DUAL_CONTRAST_HALO = "dual_contrast_halo"

    const val AUTO_COLOR_DARK_BG = 0xFFF4F6FA.toInt()
    const val AUTO_COLOR_LIGHT_BG = 0xFF1A1F29.toInt()

    // Profil kendaraan (3+1)
    const val PRESET_STOP_GO = "stop_n_go"
    const val PRESET_CAR_MOTO = "car_moto"
    const val PRESET_RAIL = "rail"
    const val PRESET_CUSTOM = "kustom"

    // Pola gerak
    const val PATTERN_STANDARD = "standard"
    const val PATTERN_DYNAMIC = "dynamic"
    const val PATTERN_RAINDROP = "rintik"

    // Area dot (mode lama selain pinggir/full dimigrasikan ke AREA_FULL)
    const val AREA_SIDES = "pinggir"
    const val AREA_FULL = "full"

    // Jumlah rintik / satelit
    const val DENSITY_LOW = "sedikit"
    const val DENSITY_NORMAL = "normal"
    const val DENSITY_HIGH = "banyak"

    // Bentuk titik
    const val SHAPE_CIRCLE = "circle"
    const val SHAPE_SQUARE = "square"
    const val SHAPE_TRIANGLE = "triangle"
    const val SHAPE_DIAMOND = "diamond"
    const val SHAPE_STAR = "star"

    // Running extrude
    const val EXTRUDE_MODE_IMPULSE = "impulse"
    const val EXTRUDE_MODE_SPEED = "speed"
    const val EXTRUDE_STYLE_SOLID = "solid"
    const val EXTRUDE_STYLE_DASHED = "dashed"

    // Edge Pill ("Stealth Speed" + AssistiveTouch drag & snap)
    const val EDGE_PILL_LEFT = "kiri"
    const val EDGE_PILL_RIGHT = "kanan"
    const val MIN_EDGE_PILL_Y = 10
    const val MAX_EDGE_PILL_Y = 85
    const val DEFAULT_EDGE_PILL_Y = 28

    const val MIN_EDGE_PILL_SIZE = 70
    const val MAX_EDGE_PILL_SIZE = 180
    const val DEFAULT_EDGE_PILL_SIZE = 100

    const val MIN_EDGE_PILL_OPACITY = 30
    const val MAX_EDGE_PILL_OPACITY = 100
    const val DEFAULT_EDGE_PILL_OPACITY = 85

    const val EDGE_PILL_SNAP_MARGIN_DP = 6f
    const val EDGE_PILL_HIT_PADDING_DP = 8f
    const val EDGE_PILL_MIN_TOUCH_SLOP_DP = 10f
    const val EDGE_PILL_IDLE_DIM_FACTOR = 0.50f // Halus (~45–55% alpha, bukan hilang total)
    const val EDGE_PILL_IDLE_TIMEOUT_MS = 3_200L

    // Teks Onboarding Izin (1 kalimat)
    const val ONBOARDING_OVERLAY_TEXT =
        "Dipakai untuk menampilkan titik acuan gerak di atas layar lain saat lu di kendaraan."
    const val ONBOARDING_GPS_TEXT =
        "Dipakai untuk baca kecepatan & auto-pause saat berhenti—kalau dimatikan, mode tetap jalan pakai sensor gerak."

    // Ekspektasi Battery Drain (Card Daya / Sistem)
    const val BATTERY_DRAIN_STANDARD_GPS = "Standar + GPS: ~6–12%/jam"
    const val BATTERY_DRAIN_STANDARD_NO_GPS = "Standar (GPS mati): ~3–7%/jam"
    const val BATTERY_DRAIN_RINTIK_EXTRUDE = "Rintik + Extrude: ~8–15%/jam"
    const val BATTERY_DRAIN_PAUSED_STANDBY = "Smart Pause / Standby: < 1–2%/jam" 

    // Smart Pause & Auto-Stop
    const val MIN_SMART_PAUSE_MINUTES = 1
    const val MAX_SMART_PAUSE_MINUTES = 30
    const val DEFAULT_SMART_PAUSE_MINUTES = 3

    const val MIN_AUTO_STOP_MINUTES = 5
    const val MAX_AUTO_STOP_MINUTES = 60
    const val DEFAULT_AUTO_STOP_MINUTES = 15

    // Live Preview Background Themes
    const val PREVIEW_THEME_MIDNIGHT = "midnight_slate"
    const val PREVIEW_THEME_OBSIDIAN = "obsidian_teal"
    const val PREVIEW_LIGHT_START = 0xFFF4F6FA.toInt()
    const val PREVIEW_LIGHT_END = 0xFFE6ECF5.toInt()

    // Adaptive GPS Polling & Tunnel Handling (single source of truth)
    const val GPS_MAX_ACCURACY_M = 28f
    const val GPS_EMA_ALPHA = 0.35f
    const val GPS_TUNNEL_HOLD_MS = 12_000L
    const val GPS_SIGNAL_STALE_MS = 8_000L
    const val GPS_POLL_ACTIVE_MS = 1_500L
    const val GPS_POLL_ACTIVE_DIST_M = 5f
    const val GPS_POLL_IDLE_MS = 10_000L
    const val GPS_POLL_IDLE_DIST_M = 18f
    const val GPS_POLL_STANDBY_MS = 18_000L
    const val GPS_POLL_STANDBY_DIST_M = 30f
    const val GPS_IDLE_DOWNSHIFT_MS = 45_000L
    const val GPS_AUTO_START_KMH = 10f

    // Smoothness Score Hysteresis, Thresholds & Storage Rules
    const val SMOOTH_START_SPEED_KMH = 30f
    const val SMOOTH_START_HOLD_MS = 4_000L
    const val SMOOTH_STOP_SPEED_KMH = 5f
    const val SMOOTH_STOP_HOLD_MS = 6L * 60L * 1000L
    const val SMOOTH_MIN_DURATION_MS = 3L * 60L * 1000L
    const val SMOOTH_MIN_DISTANCE_M = 1_000f
    const val SMOOTH_MAX_HISTORY = 40

    const val SMOOTH_SCORE_EXCELLENT = 88
    const val SMOOTH_SCORE_GOOD = 72
    const val SMOOTH_SCORE_FAIR = 55

    // Bounds & Defaults
    const val MIN_OPACITY = 25
    const val MAX_OPACITY = 100
    const val DEFAULT_OPACITY = 68

    const val MIN_DOT_SIZE = 40
    const val MAX_DOT_SIZE = 750 // (500 * 1.5f).roundToInt() — 1.5x batas lama
    const val DEFAULT_DOT_SIZE = 460

    const val MIN_SENSITIVITY = 40
    const val MAX_SENSITIVITY = 300
    const val DEFAULT_SENSITIVITY = 100

    const val MIN_SPREAD = 0
    const val MAX_SPREAD = 100
    const val DEFAULT_SPREAD = 50

    // Aliases kompatibilitas untuk MotionOverlayService
    const val MIN_SPREAD_PERCENT = MIN_SPREAD
    const val MAX_SPREAD_PERCENT = MAX_SPREAD
    const val DEFAULT_SPREAD_PERCENT = DEFAULT_SPREAD

    const val MIN_EXTRUDE_LENGTH = 20
    const val MAX_EXTRUDE_LENGTH = 150
    const val DEFAULT_EXTRUDE_LENGTH = 65

    const val MIN_EXTRUDE_THICKNESS = 20
    const val MAX_EXTRUDE_THICKNESS = 120
    const val DEFAULT_EXTRUDE_THICKNESS = 60

    const val MIN_EXTRUDE_INTENSITY = 10
    const val MAX_EXTRUDE_INTENSITY = 100
    const val DEFAULT_EXTRUDE_INTENSITY = 60

    data class PreviewThemePalette(
        val id: String,
        val label: String,
        val startColor: Int,
        val endColor: Int
    )

    val previewThemes: List<PreviewThemePalette> = listOf(
        PreviewThemePalette(
            id = PREVIEW_THEME_MIDNIGHT,
            label = "Midnight Slate",
            startColor = 0xFF0A0F1C.toInt(),
            endColor = 0xFF131F36.toInt()
        ),
        PreviewThemePalette(
            id = PREVIEW_THEME_OBSIDIAN,
            label = "Obsidian Teal",
            startColor = 0xFF090E12.toInt(),
            endColor = 0xFF102029.toInt()
        )
    )

    fun previewThemeById(id: String): PreviewThemePalette =
        previewThemes.firstOrNull { it.id == id } ?: previewThemes.first()

    fun patternLabel(pattern: String): String = when (pattern) {
        PATTERN_STANDARD -> "Standar"
        PATTERN_RAINDROP -> "Rintik"
        else -> "Dinamis"
    }

    /**
     * Skala sensitivitas progresif:
     * 40%..100% -> 0.40x..1.00x (linear halus)
     * 100%..300% -> 1.00x..3.60x (headroom ekstra tanpa memotong cepat di 180%)
     */
    fun sensitivityScale(sensitivityPercent: Int): Float {
        val clamped = sensitivityPercent.coerceIn(MIN_SENSITIVITY, MAX_SENSITIVITY)
        return if (clamped <= 100) {
            clamped / 100f
        } else {
            val over = (clamped - 100) / (MAX_SENSITIVITY - 100).toFloat()
            1f + over * 2.6f
        }
    }

    /**
     * Pengali akselerasi adaptif terhadap besar impuls (effMag):
     * - Gerakan mikro (aspal kasar / getaran halus) tetap kalem (~1.0x)
     * - Manuver/goyang cepat langsung diperkuat secara progresif hingga ~2.7x
     */
    fun adaptiveMotionMultiplier(effMag: Float): Float {
        val m = if (effMag.isFinite()) effMag.coerceAtLeast(0f) else 0f
        val norm = (m / 3.2f).coerceIn(0f, 1.6f)
        return 1f + 0.95f * norm.pow(1.25f)
    }

    /**
     * Membuka plafon kecepatan saat impuls tinggi supaya gerak cepat ikut terasa kencang.
     */
    fun adaptiveMaxSpeedBoost(effMag: Float): Float {
        val m = if (effMag.isFinite()) effMag.coerceAtLeast(0f) else 0f
        val norm = (m / 3.2f).coerceIn(0f, 1.5f)
        return 1f + 0.50f * norm
    }

    data class VehicleProfileTuning(
        val id: String,
        val label: String,
        val description: String,
        val deadzoneX: Float,
        val deadzoneY: Float,
        val deadzoneYaw: Float,
        val gainXDp: Float,
        val gainYDp: Float,
        val yawGainDp: Float,
        val dampingX: Float,
        val dampingY: Float,
        val maxSpeedDp: Float,
        val accelSmoothingRate: Float,
        val lateralGainScale: Float,
        val longitudinalGainScale: Float,
        val rintikTimeScale: Float,
        val opacity: Int,
        val size: Int,
        val sensitivity: Int,
        val spreadPercent: Int,
        val areaMode: String,
        val densityMode: String,
        val extrudeEnabled: Boolean,
        val extrudeStyle: String,
        val extrudeMode: String,
        val extrudeLength: Int,
        val extrudeThickness: Int,
        val extrudeIntensity: Int
    ) {
        val accelSmoothRate: Float get() = accelSmoothingRate
        val raindropTimeScale: Float get() = rintikTimeScale
    }

    val vehicleProfiles: List<VehicleProfileTuning> = listOf(
        VehicleProfileTuning(
            id = PRESET_STOP_GO,
            label = "Stop & Go",
            description = "Macet kota · fade cepat, responsif di gas-rem tipis",
            deadzoneX = 0.14f,
            deadzoneY = 0.18f,
            deadzoneYaw = 0.05f,
            gainXDp = 280f,
            gainYDp = 220f,
            yawGainDp = 820f,
            dampingX = 3.8f,
            dampingY = 3.8f,
            maxSpeedDp = 680f,
            accelSmoothingRate = 24f,
            lateralGainScale = 0.85f,
            longitudinalGainScale = 0.96f,
            rintikTimeScale = 1.25f,
            opacity = 52,
            size = 420,
            sensitivity = 95,
            spreadPercent = 28,
            areaMode = AREA_SIDES,
            densityMode = DENSITY_LOW,
            extrudeEnabled = true,
            extrudeStyle = EXTRUDE_STYLE_DASHED,
            extrudeMode = EXTRUDE_MODE_IMPULSE,
            extrudeLength = 48,
            extrudeThickness = 55,
            extrudeIntensity = 48
        ),
        VehicleProfileTuning(
            id = PRESET_CAR_MOTO,
            label = "Car / Moto",
            description = "Mobil & motor · seimbang buat belok & akselerasi spontan",
            deadzoneX = 0.10f,
            deadzoneY = 0.16f,
            deadzoneYaw = 0.04f,
            gainXDp = 360f,
            gainYDp = 260f,
            yawGainDp = 1120f,
            dampingX = 2.8f,
            dampingY = 2.8f,
            maxSpeedDp = 960f,
            accelSmoothingRate = 30f,
            lateralGainScale = 1.0f,
            longitudinalGainScale = 1.0f,
            rintikTimeScale = 1.0f,
            opacity = DEFAULT_OPACITY,
            size = DEFAULT_DOT_SIZE,
            sensitivity = DEFAULT_SENSITIVITY,
            spreadPercent = DEFAULT_SPREAD,
            areaMode = AREA_FULL,
            densityMode = DENSITY_NORMAL,
            extrudeEnabled = false,
            extrudeStyle = EXTRUDE_STYLE_SOLID,
            extrudeMode = EXTRUDE_MODE_IMPULSE,
            extrudeLength = DEFAULT_EXTRUDE_LENGTH,
            extrudeThickness = DEFAULT_EXTRUDE_THICKNESS,
            extrudeIntensity = DEFAULT_EXTRUDE_INTENSITY
        ),
        VehicleProfileTuning(
            id = PRESET_RAIL,
            label = "Rail",
            description = "KRL / MRT · filter getaran rel, fokus maju-mundur",
            deadzoneX = 0.16f,
            deadzoneY = 0.11f,
            deadzoneYaw = 0.06f,
            gainXDp = 210f,
            gainYDp = 320f,
            yawGainDp = 560f,
            dampingX = 3.2f,
            dampingY = 2.4f,
            maxSpeedDp = 840f,
            accelSmoothingRate = 14f,
            lateralGainScale = 0.38f,
            longitudinalGainScale = 1.28f,
            rintikTimeScale = 0.85f,
            opacity = 62,
            size = 480,
            sensitivity = 115,
            spreadPercent = 45,
            areaMode = AREA_SIDES,
            densityMode = DENSITY_NORMAL,
            extrudeEnabled = true,
            extrudeStyle = EXTRUDE_STYLE_SOLID,
            extrudeMode = EXTRUDE_MODE_SPEED,
            extrudeLength = 75,
            extrudeThickness = 50,
            extrudeIntensity = 52
        )
    )

    fun profileById(id: String): VehicleProfileTuning? =
        vehicleProfiles.firstOrNull { it.id == id }

    fun physicsForPreset(id: String): VehicleProfileTuning =
        profileById(id) ?: profileById(PRESET_CAR_MOTO)!!

    data class MotionSettings(
        val dotColor: Int,
        val dotHue: Float,
        val dotSat: Float,
        val dotVal: Float,
        val opacity: Int,
        val size: Int,
        val sensitivity: Int,
        val preset: String,
        val pattern: String,
        val areaMode: String,
        val density: String,
        val spreadPercent: Int,
        val shape: String,
        val extrudeEnabled: Boolean,
        val extrudeMode: String,
        val extrudeStyle: String,
        val extrudeLength: Int,
        val extrudeThickness: Int,
        val extrudeIntensity: Int,
        val smartPauseEnabled: Boolean,
        val autoStartEnabled: Boolean,
        val gpsMasterEnabled: Boolean = false,
        val edgePillEnabled: Boolean = true,
        val edgePillSide: String = EDGE_PILL_RIGHT,
        val edgePillYPercent: Int = DEFAULT_EDGE_PILL_Y,
        val smoothnessEnabled: Boolean = true,
        val previewTheme: String = PREVIEW_THEME_MIDNIGHT,
        val previewDark: Boolean = true,
        val edgePillSize: Int = DEFAULT_EDGE_PILL_SIZE,
        val edgePillOpacity: Int = DEFAULT_EDGE_PILL_OPACITY,
        val smartPauseMinutes: Int = DEFAULT_SMART_PAUSE_MINUTES,
        val autoStopEnabled: Boolean = true,
        val autoStopMinutes: Int = DEFAULT_AUTO_STOP_MINUTES,
        val autoThemeColor: Boolean = false,
        val dualContrastHalo: Boolean = true
    ) {
        val color: Int get() = dotColor
        val basePhysics: String get() = preset
        val patternMode: String get() = pattern
        val densityMode: String get() = density
        val shapeMode: String get() = shape

        // Status efektif sesuai Opsi A (Master Gate): sub-fitur tetap tersimpan,
        // tapi hanya aktif menarik GPS ketika GPS Master menyala.
        val effectiveAutoStart: Boolean get() = gpsMasterEnabled && autoStartEnabled
        val effectiveEdgePill: Boolean get() = gpsMasterEnabled && edgePillEnabled
        val effectiveSmoothness: Boolean get() = gpsMasterEnabled && smoothnessEnabled
    }

    internal fun safeGetInt(prefs: SharedPreferences, key: String, default: Int): Int {
        return try {
            prefs.getInt(key, default)
        } catch (_: ClassCastException) {
            when (val raw = prefs.all[key]) {
                is Float -> if (raw.isFinite()) raw.roundToInt() else default
                is Double -> if (raw.isFinite()) raw.roundToInt() else default
                is Number -> raw.toInt()
                is String -> raw.toIntOrNull()
                    ?: raw.toFloatOrNull()?.takeIf { it.isFinite() }?.roundToInt()
                    ?: default
                else -> default
            }
        }
    }

    internal fun safeGetColor(prefs: SharedPreferences, key: String, default: Int): Int {
        return try {
            prefs.getInt(key, default)
        } catch (_: ClassCastException) {
            when (val raw = prefs.all[key]) {
                is Number -> raw.toInt()
                is String -> try {
                    Color.parseColor(raw.trim())
                } catch (_: IllegalArgumentException) {
                    default
                }
                else -> default
            }
        }
    }

    internal fun safeGetFloat(prefs: SharedPreferences, key: String, default: Float): Float {
        val value = try {
            prefs.getFloat(key, default)
        } catch (_: ClassCastException) {
            when (val raw = prefs.all[key]) {
                is Number -> raw.toFloat()
                is String -> raw.toFloatOrNull() ?: default
                else -> default
            }
        }
        return if (value.isFinite()) value else default
    }

    internal fun safeGetString(prefs: SharedPreferences, key: String, default: String): String {
        return try {
            prefs.getString(key, default) ?: default
        } catch (_: ClassCastException) {
            when (val raw = prefs.all[key]) {
                is String -> raw
                is Number -> raw.toString()
                is Boolean -> raw.toString()
                else -> default
            }
        }
    }

    internal fun safeGetBoolean(prefs: SharedPreferences, key: String, default: Boolean): Boolean {
        return try {
            prefs.getBoolean(key, default)
        } catch (_: ClassCastException) {
            when (val raw = prefs.all[key]) {
                is Boolean -> raw
                is Number -> raw.toInt() != 0
                is String -> when (raw.trim().lowercase(Locale.ROOT)) {
                    "true", "1" -> true
                    "false", "0" -> false
                    else -> default
                }
                else -> default
            }
        }
    }

    fun loadSettings(context: Context): MotionSettings {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return loadAndMigrate(prefs)
    }

    fun loadAndMigrate(prefs: SharedPreferences): MotionSettings {
        val schema = safeGetInt(prefs, KEY_SCHEMA_VERSION, 1)
        val editor = prefs.edit()
        var dirty = false

        val legacyIntensity = safeGetInt(prefs, KEY_INTENSITY, DEFAULT_DOT_SIZE)
        val dotColor = safeGetColor(prefs, KEY_COLOR, Color.WHITE)

        val hsv = FloatArray(3)
        Color.colorToHSV(dotColor, hsv)
        val dotHue = if (prefs.contains(KEY_DOT_HUE)) {
            safeGetFloat(prefs, KEY_DOT_HUE, hsv[0]).coerceIn(0f, 360f)
        } else {
            hsv[0]
        }
        val dotSat = if (prefs.contains(KEY_DOT_SAT)) {
            safeGetFloat(prefs, KEY_DOT_SAT, hsv[1]).coerceIn(0f, 1f)
        } else {
            hsv[1]
        }
        val dotVal = if (prefs.contains(KEY_DOT_VAL)) {
            safeGetFloat(prefs, KEY_DOT_VAL, hsv[2]).coerceIn(0f, 1f)
        } else {
            hsv[2]
        }

        val rawPattern = safeGetString(prefs, KEY_PATTERN, PATTERN_RAINDROP)
        val pattern = when (rawPattern) {
            PATTERN_STANDARD -> PATTERN_STANDARD
            PATTERN_DYNAMIC -> PATTERN_DYNAMIC
            PATTERN_RAINDROP -> PATTERN_RAINDROP
            "regular" -> PATTERN_RAINDROP
            else -> PATTERN_RAINDROP
        }
        if (rawPattern != pattern) {
            editor.putString(KEY_PATTERN, pattern)
            dirty = true
        }

        // Hanya AREA_SIDES dan AREA_FULL yang valid; nilai lama dipetakan aman ke AREA_FULL.
        val rawArea = safeGetString(prefs, KEY_AREA_MODE, AREA_FULL)
        val areaMode = when (rawArea) {
            AREA_SIDES -> AREA_SIDES
            AREA_FULL -> AREA_FULL
            else -> AREA_FULL
        }
        if (rawArea != areaMode) {
            editor.putString(KEY_AREA_MODE, areaMode)
            dirty = true
        }

        val rawDensity = safeGetString(prefs, KEY_DENSITY, DENSITY_NORMAL)
        val density = when (rawDensity) {
            DENSITY_LOW, DENSITY_NORMAL, DENSITY_HIGH -> rawDensity
            else -> DENSITY_NORMAL
        }
        if (rawDensity != density) {
            editor.putString(KEY_DENSITY, density)
            dirty = true
        }

        val spreadPercent = if (prefs.contains(KEY_SPREAD_PERCENT)) {
            safeGetInt(prefs, KEY_SPREAD_PERCENT, DEFAULT_SPREAD).coerceIn(MIN_SPREAD, MAX_SPREAD)
        } else {
            val migrated = when (safeGetString(prefs, KEY_SIDE_COUNT, "dua").trim().lowercase(Locale.ROOT)) {
                "satu", "1" -> 12
                "otomatis", "0", "auto" -> 92
                else -> DEFAULT_SPREAD
            }
            editor.putInt(KEY_SPREAD_PERCENT, migrated)
            dirty = true
            migrated
        }

        val rawPreset = safeGetString(prefs, KEY_PRESET, PRESET_CAR_MOTO)
        val preset = when (rawPreset) {
            PRESET_STOP_GO, PRESET_CAR_MOTO, PRESET_RAIL, PRESET_CUSTOM -> rawPreset
            "halus" -> PRESET_STOP_GO
            "seimbang" -> PRESET_CAR_MOTO
            "responsif" -> PRESET_CUSTOM
            else -> PRESET_CAR_MOTO
        }
        if (rawPreset != preset) {
            editor.putString(KEY_PRESET, preset)
            dirty = true
        }

        val rawShape = safeGetString(prefs, KEY_SHAPE, SHAPE_CIRCLE)
        val shape = when (rawShape) {
            SHAPE_CIRCLE, SHAPE_SQUARE, SHAPE_TRIANGLE, SHAPE_DIAMOND, SHAPE_STAR -> rawShape
            else -> SHAPE_CIRCLE
        }
        if (rawShape != shape) {
            editor.putString(KEY_SHAPE, shape)
            dirty = true
        }

        val rawExtrudeMode = safeGetString(prefs, KEY_EXTRUDE_MODE, EXTRUDE_MODE_IMPULSE)
        val extrudeMode = if (rawExtrudeMode == EXTRUDE_MODE_SPEED) EXTRUDE_MODE_SPEED else EXTRUDE_MODE_IMPULSE
        if (rawExtrudeMode != extrudeMode) {
            editor.putString(KEY_EXTRUDE_MODE, extrudeMode)
            dirty = true
        }

        val rawExtrudeStyle = safeGetString(prefs, KEY_EXTRUDE_STYLE, EXTRUDE_STYLE_SOLID)
        val extrudeStyle = if (rawExtrudeStyle == EXTRUDE_STYLE_DASHED) EXTRUDE_STYLE_DASHED else EXTRUDE_STYLE_SOLID
        if (rawExtrudeStyle != extrudeStyle) {
            editor.putString(KEY_EXTRUDE_STYLE, extrudeStyle)
            dirty = true
        }

        val opacity = safeGetInt(prefs, KEY_OPACITY, DEFAULT_OPACITY).coerceIn(MIN_OPACITY, MAX_OPACITY)
        val size = safeGetInt(prefs, KEY_SIZE, legacyIntensity).coerceIn(MIN_DOT_SIZE, MAX_DOT_SIZE)
        val sensitivity = safeGetInt(prefs, KEY_SENSITIVITY, legacyIntensity).coerceIn(MIN_SENSITIVITY, MAX_SENSITIVITY)
        val extrudeEnabled = safeGetBoolean(prefs, KEY_EXTRUDE_ENABLED, false)
        val extrudeLength = safeGetInt(prefs, KEY_EXTRUDE_LENGTH, DEFAULT_EXTRUDE_LENGTH)
            .coerceIn(MIN_EXTRUDE_LENGTH, MAX_EXTRUDE_LENGTH)
        val extrudeThickness = safeGetInt(prefs, KEY_EXTRUDE_THICKNESS, DEFAULT_EXTRUDE_THICKNESS)
            .coerceIn(MIN_EXTRUDE_THICKNESS, MAX_EXTRUDE_THICKNESS)
        val extrudeIntensity = safeGetInt(prefs, KEY_EXTRUDE_INTENSITY, DEFAULT_EXTRUDE_INTENSITY)
            .coerceIn(MIN_EXTRUDE_INTENSITY, MAX_EXTRUDE_INTENSITY)
        val smartPause = safeGetBoolean(prefs, KEY_SMART_PAUSE, true)
        val smartPauseMinutes = safeGetInt(prefs, KEY_SMART_PAUSE_MINUTES, DEFAULT_SMART_PAUSE_MINUTES)
            .coerceIn(MIN_SMART_PAUSE_MINUTES, MAX_SMART_PAUSE_MINUTES)
        val autoStopEnabled = safeGetBoolean(prefs, KEY_AUTO_STOP_ENABLED, true)
        val autoStopMinutes = safeGetInt(prefs, KEY_AUTO_STOP_MINUTES, DEFAULT_AUTO_STOP_MINUTES)
            .coerceIn(MIN_AUTO_STOP_MINUTES, MAX_AUTO_STOP_MINUTES)

        // Opsi A: GPS Master jadi sakelar utama hardware, tetapi preferensi sub-toggle
        // (Auto-Start, Edge Pill, Skor Kehalusan) disimpan utuh tanpa di-override balik.
        val gpsMaster = safeGetBoolean(prefs, KEY_GPS_MASTER_ENABLED, false)
        val autoStart = safeGetBoolean(prefs, KEY_AUTO_START, true)
        val edgePillEnabled = safeGetBoolean(prefs, KEY_EDGE_PILL_ENABLED, true)
        val rawPillSide = safeGetString(prefs, KEY_EDGE_PILL_SIDE, EDGE_PILL_RIGHT)
        val edgePillSide = if (rawPillSide == EDGE_PILL_LEFT) EDGE_PILL_LEFT else EDGE_PILL_RIGHT
        if (rawPillSide != edgePillSide) {
            editor.putString(KEY_EDGE_PILL_SIDE, edgePillSide)
            dirty = true
        }
        val edgePillY = safeGetInt(prefs, KEY_EDGE_PILL_Y_PERCENT, DEFAULT_EDGE_PILL_Y)
            .coerceIn(MIN_EDGE_PILL_Y, MAX_EDGE_PILL_Y)
        val edgePillSize = safeGetInt(prefs, KEY_EDGE_PILL_SIZE, DEFAULT_EDGE_PILL_SIZE)
            .coerceIn(MIN_EDGE_PILL_SIZE, MAX_EDGE_PILL_SIZE)
        val edgePillOpacity = safeGetInt(prefs, KEY_EDGE_PILL_OPACITY, DEFAULT_EDGE_PILL_OPACITY)
            .coerceIn(MIN_EDGE_PILL_OPACITY, MAX_EDGE_PILL_OPACITY)
        val smoothnessEnabled = safeGetBoolean(prefs, KEY_SMOOTHNESS_ENABLED, true)
        val rawPreviewTheme = safeGetString(prefs, KEY_PREVIEW_THEME, PREVIEW_THEME_MIDNIGHT)
        val previewTheme = if (rawPreviewTheme == PREVIEW_THEME_OBSIDIAN) PREVIEW_THEME_OBSIDIAN else PREVIEW_THEME_MIDNIGHT
        if (rawPreviewTheme != previewTheme) {
            editor.putString(KEY_PREVIEW_THEME, previewTheme)
            dirty = true
        }
        val previewDark = safeGetBoolean(prefs, KEY_PREVIEW_DARK, true)
        val autoThemeColor = safeGetBoolean(prefs, KEY_AUTO_THEME_COLOR, false)
        val dualContrastHalo = safeGetBoolean(prefs, KEY_DUAL_CONTRAST_HALO, true)

        if (schema < CURRENT_SCHEMA_VERSION) {
            editor.putInt(KEY_SCHEMA_VERSION, CURRENT_SCHEMA_VERSION)
            editor.putInt(KEY_COLOR, dotColor)
            editor.putFloat(KEY_DOT_HUE, dotHue)
            editor.putFloat(KEY_DOT_SAT, dotSat)
            editor.putFloat(KEY_DOT_VAL, dotVal)
            editor.putInt(KEY_OPACITY, opacity)
            editor.putInt(KEY_SIZE, size)
            editor.putInt(KEY_SENSITIVITY, sensitivity)
            editor.putString(KEY_PRESET, preset)
            editor.putString(KEY_PATTERN, pattern)
            editor.putString(KEY_AREA_MODE, areaMode)
            editor.putString(KEY_DENSITY, density)
            editor.putInt(KEY_SPREAD_PERCENT, spreadPercent)
            editor.putString(KEY_SHAPE, shape)
            editor.putBoolean(KEY_EXTRUDE_ENABLED, extrudeEnabled)
            editor.putString(KEY_EXTRUDE_MODE, extrudeMode)
            editor.putString(KEY_EXTRUDE_STYLE, extrudeStyle)
            editor.putInt(KEY_EXTRUDE_LENGTH, extrudeLength)
            editor.putInt(KEY_EXTRUDE_THICKNESS, extrudeThickness)
            editor.putInt(KEY_EXTRUDE_INTENSITY, extrudeIntensity)
            editor.putBoolean(KEY_SMART_PAUSE, smartPause)
            editor.putInt(KEY_SMART_PAUSE_MINUTES, smartPauseMinutes)
            editor.putBoolean(KEY_AUTO_STOP_ENABLED, autoStopEnabled)
            editor.putInt(KEY_AUTO_STOP_MINUTES, autoStopMinutes)
            editor.putBoolean(KEY_GPS_MASTER_ENABLED, gpsMaster)
            editor.putBoolean(KEY_AUTO_START, autoStart)
            editor.putBoolean(KEY_EDGE_PILL_ENABLED, edgePillEnabled)
            editor.putString(KEY_EDGE_PILL_SIDE, edgePillSide)
            editor.putInt(KEY_EDGE_PILL_Y_PERCENT, edgePillY)
            editor.putInt(KEY_EDGE_PILL_SIZE, edgePillSize)
            editor.putInt(KEY_EDGE_PILL_OPACITY, edgePillOpacity)
            editor.putBoolean(KEY_SMOOTHNESS_ENABLED, smoothnessEnabled)
            editor.putString(KEY_PREVIEW_THEME, previewTheme)
            editor.putBoolean(KEY_PREVIEW_DARK, previewDark)
            editor.putBoolean(KEY_AUTO_THEME_COLOR, autoThemeColor)
            editor.putBoolean(KEY_DUAL_CONTRAST_HALO, dualContrastHalo)
            dirty = true
        }
        if (dirty) editor.apply()

        return MotionSettings(
            dotColor = dotColor,
            dotHue = dotHue,
            dotSat = dotSat,
            dotVal = dotVal,
            opacity = opacity,
            size = size,
            sensitivity = sensitivity,
            preset = preset,
            pattern = pattern,
            areaMode = areaMode,
            density = density,
            spreadPercent = spreadPercent,
            shape = shape,
            extrudeEnabled = extrudeEnabled,
            extrudeMode = extrudeMode,
            extrudeStyle = extrudeStyle,
            extrudeLength = extrudeLength,
            extrudeThickness = extrudeThickness,
            extrudeIntensity = extrudeIntensity,
            smartPauseEnabled = smartPause,
            autoStartEnabled = autoStart,
            gpsMasterEnabled = gpsMaster,
            edgePillEnabled = edgePillEnabled,
            edgePillSide = edgePillSide,
            edgePillYPercent = edgePillY,
            smoothnessEnabled = smoothnessEnabled,
            previewTheme = previewTheme,
            previewDark = previewDark,
            edgePillSize = edgePillSize,
            edgePillOpacity = edgePillOpacity,
            smartPauseMinutes = smartPauseMinutes,
            autoStopEnabled = autoStopEnabled,
            autoStopMinutes = autoStopMinutes,
            autoThemeColor = autoThemeColor,
            dualContrastHalo = dualContrastHalo
        )
    }

    fun isSystemDarkMode(context: Context): Boolean {
        val nightMask = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        return nightMask == Configuration.UI_MODE_NIGHT_YES
    }

    fun resolveEffectiveDotColor(context: Context, settings: MotionSettings): Int {
        if (!settings.autoThemeColor) return settings.dotColor
        return if (isSystemDarkMode(context)) AUTO_COLOR_DARK_BG else AUTO_COLOR_LIGHT_BG
    }

    fun spreadFraction(spreadPercent: Int): Float =
        spreadPercent.coerceIn(MIN_SPREAD, MAX_SPREAD) / 100f

    fun spreadDensityMultiplier(spreadPercent: Int): Float {
        val t = spreadFraction(spreadPercent)
        return 1.0f + t * 1.2f
    }

    enum class RuntimeStatus {
        ACTIVE,
        STANDBY,
        PAUSED,
        BLOCKED
    }

    fun resolveRuntimeStatus(
        hasOverlayPerm: Boolean,
        fgsAllowed: Boolean,
        manualPaused: Boolean,
        softPaused: Boolean,
        isTunnelHold: Boolean,
        gpsMasterOn: Boolean,
        hasGpsFix: Boolean
    ): RuntimeStatus = when {
        !hasOverlayPerm || !fgsAllowed -> RuntimeStatus.BLOCKED
        manualPaused || softPaused || isTunnelHold -> RuntimeStatus.PAUSED
        !gpsMasterOn || !hasGpsFix -> RuntimeStatus.STANDBY
        else -> RuntimeStatus.ACTIVE
    }

    fun runtimeStatusLabel(status: RuntimeStatus): String = when (status) {
        RuntimeStatus.ACTIVE -> "Aktif"
        RuntimeStatus.STANDBY -> "Standby"
        RuntimeStatus.PAUSED -> "Paused"
        RuntimeStatus.BLOCKED -> "Blocked"
    }

    fun maxSizeScale(): Float = MAX_DOT_SIZE / 100f

    fun effectiveScale(sizeScale: Float): Float {
        val safe = if (sizeScale.isFinite()) sizeScale else 1f
        val clamped = safe.coerceIn(0.4f, maxSizeScale())
        return if (clamped <= 1.5f) clamped else 1.5f + (clamped - 1.5f) * 0.42f
    }

    /**
     * Damped curve (sqrt + cap proporsional) untuk halo agar titik raksasa 1.5x tetap tajam,
     * bukan jadi blok buram.
     */
    fun dampedHaloRadius(dotRadiusPx: Float, sizeScale: Float): Float {
        val safeR = if (dotRadiusPx.isFinite()) dotRadiusPx.coerceAtLeast(0f) else 0f
        val safeScale = (if (sizeScale.isFinite()) sizeScale else 1f).coerceIn(0.4f, maxSizeScale())
        val damped = sqrt(safeScale)
        val multiplier = (1.28f + 0.14f / damped).coerceIn(1.18f, 1.55f)
        return safeR * multiplier
    }

    /**
     * Damped curve untuk ketebalan extrude agar di ukuran maksimal 1.5x tetap proporsional & tajam.
     */
    fun dampedExtrudeThickness(baseThicknessPx: Float, sizeScale: Float): Float {
        val safeT = if (baseThicknessPx.isFinite()) baseThicknessPx.coerceAtLeast(0.5f) else 1f
        val safeScale = (if (sizeScale.isFinite()) sizeScale else 1f).coerceIn(0.4f, maxSizeScale())
        val dampedRatio = (sqrt(safeScale) / 1.35f).coerceIn(0.55f, 2.2f)
        return safeT * dampedRatio
    }

    /**
     * Margin bleed tambahan saat ukuran titik > 200% supaya titik besar & extrude tidak terpotong clip.
     */
    fun extraBleedMarginPx(sizePercent: Int, effScale: Float, pxPerDp: Float): Float {
        val safePxPerDp = if (pxPerDp.isFinite()) pxPerDp.coerceAtLeast(0.1f) else 1f
        val safeEff = if (effScale.isFinite()) effScale.coerceAtLeast(0.4f) else 1f
        return if (sizePercent > 200) {
            val ratio = (sizePercent / 100f).coerceAtLeast(1f)
            24f * safePxPerDp * sqrt(ratio) * (safeEff.coerceAtMost(3.5f) / 1.8f).coerceAtLeast(1f)
        } else {
            20f * safePxPerDp * safeEff.coerceAtMost(2.5f)
        }
    }

    internal fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t

    fun computeBandsPx(
        usableW: Float,
        usableH: Float,
        isLandscape: Boolean,
        spreadPercent: Int,
        sizeScale: Float,
        pxPerDp: Float
    ): Pair<Float, Float> {
        val safeW = if (usableW.isFinite()) usableW.coerceAtLeast(0f) else 0f
        val safeH = if (usableH.isFinite()) usableH.coerceAtLeast(0f) else 0f
        val safePxPerDp = if (pxPerDp.isFinite()) pxPerDp.coerceAtLeast(0.1f) else 1f

        val t = spreadFraction(spreadPercent)
        val eff = effectiveScale(sizeScale)
        val extraDp = (eff - 1.5f).coerceAtLeast(0f) * 3.5f

        val sideFrac: Float
        val horizFrac: Float
        val minSideDp: Float
        val minHorizDp: Float
        val maxSideFrac: Float
        val maxHorizFrac: Float

        if (isLandscape) {
            sideFrac = lerp(0.075f, 0.265f, t)
            horizFrac = lerp(0.100f, 0.275f, t)
            minSideDp = lerp(34f, 110f, t)
            minHorizDp = lerp(30f, 76f, t)
            maxSideFrac = 0.31f
            maxHorizFrac = 0.33f
        } else {
            sideFrac = lerp(0.085f, 0.305f, t)
            horizFrac = lerp(0.072f, 0.185f, t)
            minSideDp = lerp(30f, 96f, t)
            minHorizDp = lerp(42f, 108f, t)
            maxSideFrac = 0.35f
            maxHorizFrac = 0.23f
        }

        val sidePx = (safeW * sideFrac + extraDp * safePxPerDp)
            .coerceAtLeast(minSideDp * safePxPerDp)
            .coerceAtMost(safeW * maxSideFrac)
        val horizPx = (safeH * horizFrac + extraDp * 0.7f * safePxPerDp)
            .coerceAtLeast(minHorizDp * safePxPerDp)
            .coerceAtMost(safeH * maxHorizFrac)
        return sidePx to horizPx
    }

    fun colorToHex(color: Int): String = String.format(Locale.ROOT, "#%06X", 0xFFFFFF and color)

    fun buildShapePathInto(path: Path, rect: RectF, shapeMode: String, radius: Float) {
        path.reset()
        if (!radius.isFinite() || radius <= 0.01f) return
        when (shapeMode) {
            SHAPE_SQUARE -> {
                val c = radius * 0.28f
                rect.set(-radius, -radius, radius, radius)
                path.addRoundRect(rect, c, c, Path.Direction.CW)
            }
            SHAPE_TRIANGLE -> {
                for (i in 0 until 3) {
                    val a = Math.toRadians((i * 120 - 90).toDouble())
                    val px = (cos(a) * radius * 1.18f).toFloat()
                    val py = (sin(a) * radius * 1.18f).toFloat()
                    if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
                }
                path.close()
            }
            SHAPE_DIAMOND -> {
                path.moveTo(0f, -radius * 1.18f)
                path.lineTo(radius * 0.92f, 0f)
                path.lineTo(0f, radius * 1.18f)
                path.lineTo(-radius * 0.92f, 0f)
                path.close()
            }
            SHAPE_STAR -> {
                val outer = radius * 1.24f
                val inner = radius * 0.54f
                for (i in 0 until 10) {
                    val r = if (i % 2 == 0) outer else inner
                    val a = Math.toRadians((i * 36 - 90).toDouble())
                    val px = (cos(a) * r).toFloat()
                    val py = (sin(a) * r).toFloat()
                    if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
                }
                path.close()
            }
            else -> {
                path.addCircle(0f, 0f, radius, Path.Direction.CW)
            }
        }
    }
}

internal object ShapeRenderer {
    fun buildShapePath(shapeMode: String, radius: Float, outPath: Path, outRect: RectF) {
        MotionConfig.buildShapePathInto(outPath, outRect, shapeMode, radius)
    }
}

/**
 * Single source of truth untuk Mode Standar ala iOS Vehicle Motion Cues:
 * - Titik jangkar (anchor) simetris di tepi layar dengan ruang aman sudut/notch/landscape cutout
 * - Titik satelit bertingkat yang lebih kecil & lembut (mengikuti Kepadatan)
 * - Sebaran Pinggir menggeser margin rail & jarak satelit tanpa masuk area tengah
 * - Fisika pegas teredam adaptif (gerak pelan tetap halus, gerak kenceng makin snappy)
 */
internal class StandardSpringState {
    // Koordinat jangkar dasar disimpan immutable di AnchorDot.homeX/homeY.
    // Offset animasi dipisah agar tidak pernah drift saat stop/reset.
    var anchorOffsetX: Float = 0f
    var anchorOffsetY: Float = 0f

    // Alias kompatibilitas ke kode lama selama migrasi file lain
    var dispX: Float
        get() = anchorOffsetX
        set(value) { anchorOffsetX = value }
    var dispY: Float
        get() = anchorOffsetY
        set(value) { anchorOffsetY = value }

    var velX: Float = 0f
    var velY: Float = 0f
    var prevDispX: Float = 0f
    var prevDispY: Float = 0f

    // State pulse halus anchor & wrap-around loop saat gerak cepat
    var pulsePhase: Float = 0f
    var wrapFadeAlpha: Float = 1f
    var isWrapping: Boolean = false
    var timeSec: Float = 0f

    var energy: Float = 0f
    var calmDimFactor: Float = 1f
    val extrudeState = SmoothExtrudeState()

    fun pulseScale(): Float = 1f + 0.045f * sin(pulsePhase)

    fun reset() {
        anchorOffsetX = 0f
        anchorOffsetY = 0f
        velX = 0f
        velY = 0f
        prevDispX = 0f
        prevDispY = 0f
        pulsePhase = 0f
        wrapFadeAlpha = 1f
        isWrapping = false
        energy = 0f
        calmDimFactor = 1f
        extrudeState.reset()
    }

    fun resetExtrude() {
        extrudeState.reset()
    }
}

internal object StandardLayout {
    const val BASE_DOT_DP = 2.85f
    private const val SPRING_OMEGA_MIN = 11.5f
    private const val SPRING_OMEGA_MAX = 20.5f
    private const val SPRING_DAMPING_RATIO = 0.80f
    private const val VEL_REF_DP_PER_SEC = 105f

    // Mode Standar Baru: satelit lokal & wrap-around loop
    const val SATELLITE_MAX_RADIUS_RATIO = 0.45f
    const val ANCHOR_EXTRUDE_THICKNESS_RATIO = 0.45f
    const val SATELLITE_MICRO_EXTRUDE_RATIO = 0.28f
    private const val WRAP_SPEED_THRESHOLD_DP_PER_SEC = 145f
    private const val WRAP_IDLE_SPEED_DP_PER_SEC = 28f
    private const val WRAP_FADE_SPEED = 8.5f
    private const val PULSE_RAD_PER_SEC = 2.15f

    data class AnchorDot(
        val homeX: Float,
        val homeY: Float,
        val sizeFactor: Float,
        val alphaFactor: Float,
        val depthScale: Float,
        val isPrimary: Boolean,
        val seed: Int
    )

    fun maxDisplacementPx(
        usableW: Float,
        usableH: Float,
        spreadPercent: Int,
        pxPerDp: Float
    ): Float {
        val safeW = if (usableW.isFinite()) usableW.coerceAtLeast(1f) else 1f
        val safeH = if (usableH.isFinite()) usableH.coerceAtLeast(1f) else 1f
        val safePxPerDp = if (pxPerDp.isFinite()) pxPerDp.coerceAtLeast(0.08f) else 1f
        val t = MotionConfig.spreadFraction(spreadPercent)
        val raw = MotionConfig.lerp(18f, 44f, t) * safePxPerDp
        return raw.coerceAtMost(minOf(safeW * 0.135f, safeH * 0.105f)).coerceAtLeast(1f)
    }

    fun buildAnchors(
        frameLeft: Float,
        frameTop: Float,
        frameRight: Float,
        frameBottom: Float,
        isLandscape: Boolean,
        areaMode: String,
        densityMode: String,
        spreadPercent: Int,
        sizeScale: Float,
        pxPerDp: Float,
        topExtraInsetPx: Float = 0f,
        bottomExtraInsetPx: Float = 0f,
        leftExtraInsetPx: Float = 0f,
        rightExtraInsetPx: Float = 0f
    ): List<AnchorDot> {
        val usableW = frameRight - frameLeft
        val usableH = frameBottom - frameTop
        if (!usableW.isFinite() || !usableH.isFinite() || usableW <= 2f || usableH <= 2f) {
            return emptyList()
        }

        val safePxPerDp = if (pxPerDp.isFinite()) pxPerDp.coerceAtLeast(0.08f) else 1f
        val safeTopExtra = if (topExtraInsetPx.isFinite()) topExtraInsetPx.coerceAtLeast(0f) else 0f
        val safeBottomExtra = if (bottomExtraInsetPx.isFinite()) bottomExtraInsetPx.coerceAtLeast(0f) else 0f
        val safeLeftExtra = if (leftExtraInsetPx.isFinite()) leftExtraInsetPx.coerceAtLeast(0f) else 0f
        val safeRightExtra = if (rightExtraInsetPx.isFinite()) rightExtraInsetPx.coerceAtLeast(0f) else 0f

        val t = MotionConfig.spreadFraction(spreadPercent)
        val eff = MotionConfig.effectiveScale(sizeScale)
        val baseR = BASE_DOT_DP * safePxPerDp * eff

        val sideMarginRaw = if (isLandscape) {
            MotionConfig.lerp(0.035f, 0.085f, t) * usableW
        } else {
            MotionConfig.lerp(0.042f, 0.115f, t) * usableW
        }
        val baseSideMargin = maxOf(baseR * 1.45f, 8f * safePxPerDp, sideMarginRaw)
        val leftMargin = maxOf(baseSideMargin, safeLeftExtra + baseR * 2.1f)
            .coerceAtMost(usableW * 0.24f)
        val rightMargin = maxOf(baseSideMargin, safeRightExtra + baseR * 2.1f)
            .coerceAtMost(usableW * 0.24f)

        // Padding vertikal rail kiri/kanan supaya sudut atas & bawah tetap lapang
        val basePadY = if (isLandscape) {
            maxOf(usableH * 0.14f, baseR * 3.2f, 16f * safePxPerDp)
        } else {
            maxOf(usableH * 0.105f, baseR * 3.8f, 20f * safePxPerDp)
        }
        val yTop = (frameTop + maxOf(basePadY, safeTopExtra + baseR * 2.4f))
            .coerceAtMost(frameTop + usableH * 0.30f)
        val yBottom = (frameBottom - maxOf(basePadY, safeBottomExtra + baseR * 2.4f))
            .coerceAtLeast(frameBottom - usableH * 0.30f)
        val spanY = (yBottom - yTop).coerceAtLeast(0f)

        val (sideCount, horizCount, satelliteTiers) = when (densityMode) {
            MotionConfig.DENSITY_LOW ->
                if (isLandscape) Triple(3, 4, 0) else Triple(4, 2, 0)
            MotionConfig.DENSITY_HIGH ->
                if (isLandscape) Triple(4, 6, 2) else Triple(6, 3, 2)
            else ->
                if (isLandscape) Triple(3, 5, 1) else Triple(5, 2, 1)
        }

        val leftX = frameLeft + leftMargin
        val rightX = frameRight - rightMargin

        val tierStep = maxOf(baseR * 2.6f, MotionConfig.lerp(12f, 22f, t) * safePxPerDp)
        val maxInnerSideOffset = minOf(
            (usableW * 0.28f - leftMargin).coerceAtLeast(0f),
            (usableW * 0.28f - rightMargin).coerceAtLeast(0f)
        )
        val sat1Offset = tierStep.coerceAtMost(maxInnerSideOffset)
        val canSat1 = satelliteTiers >= 1 && sideCount >= 2 && sat1Offset >= baseR * 1.5f
        val sat2Offset = (tierStep * 1.92f).coerceAtMost(maxInnerSideOffset)
        val canSat2 = satelliteTiers >= 2 && sideCount >= 4 && (sat2Offset - sat1Offset) >= baseR * 1.4f

        val result = ArrayList<AnchorDot>(44)
        var seed = 101

        // Rail vertikal kiri & kanan (Titik jangkar utama)
        for (i in 0 until sideCount) {
            val frac = if (sideCount <= 1) 0.5f else i.toFloat() / (sideCount - 1).toFloat()
            val y = yTop + spanY * frac
            val s = seed
            seed += 37
            result.add(
                AnchorDot(
                    homeX = leftX,
                    homeY = y,
                    sizeFactor = 1.0f,
                    alphaFactor = 1.0f,
                    depthScale = 1.0f,
                    isPrimary = true,
                    seed = s
                )
            )
            result.add(
                AnchorDot(
                    homeX = rightX,
                    homeY = y,
                    sizeFactor = 1.0f,
                    alphaFactor = 1.0f,
                    depthScale = 1.0f,
                    isPrimary = true,
                    seed = s + 17
                )
            )
        }

        // Satelit tier-1 staggered di sela titik utama
        if (canSat1) {
            val sLeftX = leftX + sat1Offset
            val sRightX = rightX - sat1Offset
            for (i in 0 until (sideCount - 1)) {
                val frac = (i + 0.5f) / (sideCount - 1).toFloat()
                val y = yTop + spanY * frac
                val s = seed
                seed += 41
                result.add(
                    AnchorDot(
                        homeX = sLeftX,
                        homeY = y,
                        sizeFactor = 0.58f,
                        alphaFactor = 0.72f,
                        depthScale = 0.68f,
                        isPrimary = false,
                        seed = s
                    )
                )
                result.add(
                    AnchorDot(
                        homeX = sRightX,
                        homeY = y,
                        sizeFactor = 0.58f,
                        alphaFactor = 0.72f,
                        depthScale = 0.68f,
                        isPrimary = false,
                        seed = s + 19
                    )
                )
            }
        }

        // Satelit tier-2 mikro untuk mode Banyak (area tengah tetap steril)
        if (canSat2) {
            val mLeftX = leftX + sat2Offset
            val mRightX = rightX - sat2Offset
            for (i in 1 until (sideCount - 1)) {
                val frac = i.toFloat() / (sideCount - 1).toFloat()
                val y = yTop + spanY * frac
                val s = seed
                seed += 53
                result.add(
                    AnchorDot(
                        homeX = mLeftX,
                        homeY = y,
                        sizeFactor = 0.38f,
                        alphaFactor = 0.50f,
                        depthScale = 0.44f,
                        isPrimary = false,
                        seed = s
                    )
                )
                result.add(
                    AnchorDot(
                        homeX = mRightX,
                        homeY = y,
                        sizeFactor = 0.38f,
                        alphaFactor = 0.50f,
                        depthScale = 0.44f,
                        isPrimary = false,
                        seed = s + 23
                    )
                )
            }
        }

        // Rail horizontal atas & bawah (khusus AREA_FULL, jarak aman dari sudut, notch & cutout)
        if (areaMode == MotionConfig.AREA_FULL && horizCount >= 1) {
            val horizInsetRaw = MotionConfig.lerp(0.032f, 0.072f, t) * usableH
            val horizInsetBase = maxOf(baseR * 1.45f, 9f * safePxPerDp, horizInsetRaw)
                .coerceAtMost(usableH * 0.14f)
            val topY = (frameTop + maxOf(horizInsetBase, safeTopExtra + baseR * 1.6f))
                .coerceAtMost(frameTop + usableH * 0.22f)
            val bottomY = (frameBottom - maxOf(horizInsetBase, safeBottomExtra + baseR * 1.6f))
                .coerceAtLeast(frameBottom - usableH * 0.22f)

            val horizPadLeft = maxOf(leftMargin + baseR * 3.2f, usableW * 0.18f)
                .coerceAtMost(usableW * 0.32f)
            val horizPadRight = maxOf(rightMargin + baseR * 3.2f, usableW * 0.18f)
                .coerceAtMost(usableW * 0.32f)
            val xLeft = frameLeft + horizPadLeft
            val xRight = frameRight - horizPadRight
            val spanX = (xRight - xLeft).coerceAtLeast(0f)

            if (spanX > baseR * 1.5f) {
                for (i in 0 until horizCount) {
                    val frac = if (horizCount <= 1) 0.5f else i.toFloat() / (horizCount - 1).toFloat()
                    val x = xLeft + spanX * frac
                    val s = seed
                    seed += 43
                    result.add(
                        AnchorDot(
                            homeX = x,
                            homeY = topY,
                            sizeFactor = 0.94f,
                            alphaFactor = 0.94f,
                            depthScale = 0.96f,
                            isPrimary = true,
                            seed = s
                        )
                    )
                    result.add(
                        AnchorDot(
                            homeX = x,
                            homeY = bottomY,
                            sizeFactor = 0.94f,
                            alphaFactor = 0.94f,
                            depthScale = 0.96f,
                            isPrimary = true,
                            seed = s + 29
                        )
                    )
                }

                // Maksimal tier-1 pada tepi atas/bawah supaya tetap rapi & nggak sesak
                val horizSatStep = maxOf(baseR * 2.3f, MotionConfig.lerp(9f, 15f, t) * safePxPerDp)
                    .coerceAtMost(usableH * 0.065f)
                val canHorizSat = satelliteTiers >= 1 &&
                    horizCount >= 2 &&
                    spanX > baseR * 5f &&
                    (topY + horizSatStep) < (frameTop + usableH * 0.24f) &&
                    (bottomY - horizSatStep) > (frameBottom - usableH * 0.24f)

                if (canHorizSat) {
                    for (i in 0 until (horizCount - 1)) {
                        val frac = (i + 0.5f) / (horizCount - 1).toFloat()
                        val x = xLeft + spanX * frac
                        val s = seed
                        seed += 47
                        result.add(
                            AnchorDot(
                                homeX = x,
                                homeY = topY + horizSatStep,
                                sizeFactor = 0.54f,
                                alphaFactor = 0.66f,
                                depthScale = 0.64f,
                                isPrimary = false,
                                seed = s
                            )
                        )
                        result.add(
                            AnchorDot(
                                homeX = x,
                                homeY = bottomY - horizSatStep,
                                sizeFactor = 0.54f,
                                alphaFactor = 0.66f,
                                depthScale = 0.64f,
                                isPrimary = false,
                                seed = s + 31
                            )
                        )
                    }
                }
            }
        }

        return result
    }

    fun stepSpring(
        state: StandardSpringState,
        dtSec: Float,
        inputVxPx: Float,
        inputVyPx: Float,
        usableW: Float,
        usableH: Float,
        spreadPercent: Int,
        pxPerDp: Float,
        targetCalmDim: Float,
        settings: MotionConfig.MotionSettings,
        sensitivityPercent: Int = settings.sensitivity
    ) {
        if (
            !dtSec.isFinite() ||
            !inputVxPx.isFinite() || !inputVyPx.isFinite() ||
            !pxPerDp.isFinite()
        ) {
            return
        }

        val dt = dtSec.coerceIn(0.001f, 0.05f)
        val safePxPerDp = pxPerDp.coerceAtLeast(0.08f)
        val maxDisp = maxDisplacementPx(usableW, usableH, spreadPercent, safePxPerDp)

        val sensRatio = MotionConfig.sensitivityScale(sensitivityPercent).coerceIn(0.4f, 3.6f)
        val speedDpPerSec = hypot(inputVxPx, inputVyPx) / safePxPerDp
        val speedNorm = (speedDpPerSec / 260f).coerceIn(0f, 1.5f)

        // Kekakuan pegas adaptif: gerak pelan tenang, gerak kenceng langsung snappy
        val rawOmega = MotionConfig.lerp(
            SPRING_OMEGA_MIN,
            SPRING_OMEGA_MAX,
            (speedNorm / 1.5f).coerceIn(0f, 1f)
        ) * (0.88f + 0.18f * sensRatio.coerceIn(0.5f, 2.2f))
        val clampedOmega = rawOmega.coerceIn(10f, 26f)
        val stiffness = clampedOmega * clampedOmega
        val damping = 2f * SPRING_DAMPING_RATIO * clampedOmega

        val adaptiveGain = 1f + 0.45f * speedNorm.coerceIn(0f, 1.2f)
        val velRef = (VEL_REF_DP_PER_SEC * safePxPerDp / sensRatio.coerceIn(0.75f, 1.85f))
            .coerceAtLeast(1f)

        val targetX = maxDisp * tanh((inputVxPx * adaptiveGain) / velRef)
        val targetY = maxDisp * tanh((inputVyPx * adaptiveGain) / velRef)

        state.prevDispX = state.dispX
        state.prevDispY = state.dispY

        // Sub-stepping dinamis menjaga stabilitas numerik di omega tinggi & frame drop
        val steps = maxOf(1, ceil(dt * clampedOmega / 0.25f).toInt()).coerceAtMost(8)
        val sdt = dt / steps.toFloat()
        repeat(steps) {
            val ax = (targetX - state.dispX) * stiffness - state.velX * damping
            val ay = (targetY - state.dispY) * stiffness - state.velY * damping
            state.velX += ax * sdt
            state.velY += ay * sdt
            state.dispX += state.velX * sdt
            state.dispY += state.velY * sdt
        }

        state.timeSec += dt
        if (!state.timeSec.isFinite() || state.timeSec > 86_400f) state.timeSec %= 86_400f
        state.pulsePhase += dt * PULSE_RAD_PER_SEC
        if (state.pulsePhase > 628.3185f) state.pulsePhase %= 6.283185f

        val fastMotion = speedDpPerSec >= WRAP_SPEED_THRESHOLD_DP_PER_SEC
        val stoppedMotion = speedDpPerSec <= WRAP_IDLE_SPEED_DP_PER_SEC
        val wrapLimit = maxDisp * 1.12f

        if (fastMotion) {
            // Wrap-around loop saat melewati ambang kecepatan/impuls:
            // fade out di tepi -> muncul di sisi berlawanan -> fade in
            val overX = abs(state.anchorOffsetX) > wrapLimit
            val overY = abs(state.anchorOffsetY) > wrapLimit
            if (overX || overY) {
                state.isWrapping = true
                state.wrapFadeAlpha = (state.wrapFadeAlpha - dt * WRAP_FADE_SPEED).coerceAtLeast(0f)
                if (state.wrapFadeAlpha <= 0.06f) {
                    if (overX) {
                        state.anchorOffsetX = if (state.anchorOffsetX > 0f) -wrapLimit * 0.92f else wrapLimit * 0.92f
                    }
                    if (overY) {
                        state.anchorOffsetY = if (state.anchorOffsetY > 0f) -wrapLimit * 0.92f else wrapLimit * 0.92f
                    }
                    state.prevDispX = state.anchorOffsetX
                    state.prevDispY = state.anchorOffsetY
                    state.extrudeState.reset()
                    state.isWrapping = false
                }
            } else {
                state.isWrapping = false
                state.wrapFadeAlpha = (state.wrapFadeAlpha + dt * WRAP_FADE_SPEED).coerceAtMost(1f)
            }
        } else {
            state.isWrapping = false
            state.wrapFadeAlpha = (state.wrapFadeAlpha + dt * WRAP_FADE_SPEED).coerceAtMost(1f)
            val dist = hypot(state.anchorOffsetX, state.anchorOffsetY)
            if (dist > maxDisp * 1.18f && dist > 0.001f) {
                val clampScale = (maxDisp * 1.18f) / dist
                state.anchorOffsetX *= clampScale
                state.anchorOffsetY *= clampScale
            }
        }

        val speedMag = hypot(state.velX, state.velY)
        if (
            stoppedMotion &&
            abs(targetX) < 0.04f * safePxPerDp &&
            abs(targetY) < 0.04f * safePxPerDp &&
            hypot(state.anchorOffsetX, state.anchorOffsetY) < 0.08f * safePxPerDp &&
            speedMag < 0.5f * safePxPerDp
        ) {
            state.anchorOffsetX = 0f
            state.anchorOffsetY = 0f
            state.velX = 0f
            state.velY = 0f
            state.wrapFadeAlpha = 1f
            state.isWrapping = false
        }

        val dispNorm = (hypot(state.dispX, state.dispY) / maxDisp).coerceIn(0f, 1f)
        val velNorm = (hypot(state.velX, state.velY) / (maxDisp * 6f)).coerceIn(0f, 1f)
        val targetEnergy = maxOf(dispNorm, velNorm).coerceIn(0f, 1f)
        state.energy += (targetEnergy - state.energy) * (1f - exp(-dt * 10.5f))
        if (!state.energy.isFinite() || state.energy < 0.005f) state.energy = 0f

        val clampedDim = targetCalmDim.coerceIn(0.35f, 1f)
        state.calmDimFactor += (clampedDim - state.calmDimFactor) * (1f - exp(-dt * 4.5f))

        val frameDx = state.anchorOffsetX - state.prevDispX
        val frameDy = state.anchorOffsetY - state.prevDispY
        SmoothExtrudeRenderer.update(
            state = state.extrudeState,
            dxPx = frameDx,
            dyPx = frameDy,
            vxPx = state.velX,
            vyPx = state.velY,
            dtSec = dt,
            density = safePxPerDp,
            enabled = settings.extrudeEnabled,
            mode = settings.extrudeMode,
            style = settings.extrudeStyle,
            intensityPercent = settings.extrudeIntensity,
            lengthPercent = settings.extrudeLength,
            thicknessPercent = settings.extrudeThickness
        )
    }

    /**
     * Menghitung posisi & alpha siklus fade-out/respawn asinkron untuk satelit lokal
     * di sekitar titik jangkar (bukan orbit), dengan radius maksimal <= 0.45 * anchorRadius.
     */
    data class LocalSatelliteFrame(
        val offsetX: Float,
        val offsetY: Float,
        val alpha: Float,
        val radiusScale: Float
    )

    fun computeLocalSatelliteFrame(
        anchorRadiusPx: Float,
        timeSec: Float,
        seed: Int
    ): LocalSatelliteFrame {
        val maxSatDist = (if (anchorRadiusPx.isFinite()) anchorRadiusPx.coerceAtLeast(0f) else 0f) *
            SATELLITE_MAX_RADIUS_RATIO
        val seedAbs = abs(seed.toLong())
        val periodSec = 2.6f + ((seedAbs % 17L).toFloat() / 16f) * 2.2f
        val phaseOffset = ((seedAbs * 31L) % 100L).toFloat() / 100f * periodSec
        val total = timeSec + phaseOffset
        val cycleIdx = (total / periodSec).toInt()
        val u = ((total % periodSec) / periodSec).coerceIn(0f, 1f)

        // Hash deterministik per-siklus supaya respawn pindah titik di sekitar jangkar
        val h1 = sin((seedAbs + cycleIdx * 131L).toFloat() * 12.9898f) * 43758.5453f
        val h2 = sin((seedAbs + cycleIdx * 257L).toFloat() * 78.233f) * 24634.6345f
        val frac1 = h1 - kotlin.math.floor(h1)
        val frac2 = h2 - kotlin.math.floor(h2)
        val angle = frac1 * 6.283185f
        val dist = maxSatDist * (0.28f + 0.72f * sqrt(frac2.coerceIn(0f, 1f)))

        // Fade-in -> tahan -> fade-out asinkron
        val alpha = when {
            u < 0.22f -> u / 0.22f
            u > 0.72f -> ((1f - u) / 0.28f).coerceIn(0f, 1f)
            else -> 1f
        }
        val radiusScale = 0.72f + 0.28f * alpha
        return LocalSatelliteFrame(
            offsetX = cos(angle) * dist,
            offsetY = sin(angle) * dist,
            alpha = alpha,
            radiusScale = radiusScale
        )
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

    fun spreadDensityMultiplier(spreadPercent: Int): Float =
        MotionConfig.spreadDensityMultiplier(spreadPercent)

    fun effectiveScale(sizeScale: Float): Float =
        MotionConfig.effectiveScale(sizeScale)

    fun computeBandsPx(
        usableW: Float,
        usableH: Float,
        isLandscape: Boolean,
        spreadPercent: Int,
        sizeScale: Float,
        pxPerDp: Float
    ): Pair<Float, Float> = MotionConfig.computeBandsPx(
        usableW = usableW,
        usableH = usableH,
        isLandscape = isLandscape,
        spreadPercent = spreadPercent,
        sizeScale = sizeScale,
        pxPerDp = pxPerDp
    )

    fun generateTile(densityMode: String): List<DropPoint> {
        val (targetCount, minBaseDp, gapPerSizeDp, maxAttempts, seedKey) = when (densityMode) {
            MotionConfig.DENSITY_LOW -> Params(28, 42f, 10f, 1800, 11L)
            MotionConfig.DENSITY_HIGH -> Params(64, 27f, 8f, 3400, 37L)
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

internal class SmoothExtrudeState {
    companion object {
        const val MAX_SAMPLES = 64
        const val SAMPLE_MASK = MAX_SAMPLES - 1
        const val LAYER_COUNT = 6
        const val MAX_STAMPS = 22
    }

    val bufOffX = FloatArray(MAX_SAMPLES)
    val bufOffY = FloatArray(MAX_SAMPLES)
    val bufAge = FloatArray(MAX_SAMPLES)
    var head: Int = 0
    var count: Int = 0
    var timeSincePushSec: Float = 0f

    var lastMoveDirX: Float = 0f
    var lastMoveDirY: Float = 0f

    var smoothVx: Float = 0f
    var smoothVy: Float = 0f
    var velocityInitialized: Boolean = false
    var energy: Float = 0f

    val layerPaths = Array(LAYER_COUNT) { Path() }

    val stampX = FloatArray(MAX_STAMPS)
    val stampY = FloatArray(MAX_STAMPS)
    val stampFrac = FloatArray(MAX_STAMPS)
    val stampAngleDeg = FloatArray(MAX_STAMPS)
    var stampCount: Int = 0

    var hasRenderablePath: Boolean = false
    var effectiveTailLenPx: Float = 0f

    fun slotAt(logicalIndex: Int): Int = (head - logicalIndex) and SAMPLE_MASK

    fun pushFront(offX: Float, offY: Float, age: Float) {
        if (count == 0) {
            head = 0
            count = 1
        } else {
            head = (head + 1) and SAMPLE_MASK
            if (count < MAX_SAMPLES) count++
        }
        bufOffX[head] = offX
        bufOffY[head] = offY
        bufAge[head] = age
    }

    fun reset() {
        head = 0
        count = 0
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
    private val FULL_LAYERS = intArrayOf(0, 1, 2, 3, 4, 5)
    private val COMPACT_LAYERS = intArrayOf(0, 2, 4, 5)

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
        style: String = MotionConfig.EXTRUDE_STYLE_SOLID,
        intensityPercent: Int = MotionConfig.DEFAULT_EXTRUDE_INTENSITY,
        lengthPercent: Int = MotionConfig.DEFAULT_EXTRUDE_LENGTH,
        thicknessPercent: Int = MotionConfig.DEFAULT_EXTRUDE_THICKNESS
    ) {
        if (!enabled) {
            state.reset()
            return
        }
        if (
            !dxPx.isFinite() || !dyPx.isFinite() ||
            !vxPx.isFinite() || !vyPx.isFinite() ||
            !dtSec.isFinite() || !density.isFinite()
        ) {
            return
        }

        val dt = dtSec.coerceIn(0.001f, 0.05f)
        val safeDensity = density.coerceAtLeast(0.08f)
        val intensity = intensityPercent.coerceIn(
            MotionConfig.MIN_EXTRUDE_INTENSITY,
            MotionConfig.MAX_EXTRUDE_INTENSITY
        ) / 100f
        val lengthNorm = ((lengthPercent.coerceIn(
            MotionConfig.MIN_EXTRUDE_LENGTH,
            MotionConfig.MAX_EXTRUDE_LENGTH
        ) - MotionConfig.MIN_EXTRUDE_LENGTH).toFloat() /
            (MotionConfig.MAX_EXTRUDE_LENGTH - MotionConfig.MIN_EXTRUDE_LENGTH).toFloat()).coerceIn(0f, 1f)
        val thicknessNorm = ((thicknessPercent.coerceIn(
            MotionConfig.MIN_EXTRUDE_THICKNESS,
            MotionConfig.MAX_EXTRUDE_THICKNESS
        ) - MotionConfig.MIN_EXTRUDE_THICKNESS).toFloat() /
            (MotionConfig.MAX_EXTRUDE_THICKNESS - MotionConfig.MIN_EXTRUDE_THICKNESS).toFloat()).coerceIn(0f, 1f)

        val maxAgeSec = 0.24f + 0.38f * lengthNorm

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

        val targetEnergy = if (rawEnergy.isFinite() && rawEnergy > 0f) rawEnergy.pow(0.68f) else 0f
        val attackRate = if (mode == MotionConfig.EXTRUDE_MODE_IMPULSE) 14f else 11f
        val releaseRate = if (mode == MotionConfig.EXTRUDE_MODE_IMPULSE) 5.8f else 5.0f
        val rate = if (targetEnergy > state.energy) attackRate else releaseRate

        state.energy += (targetEnergy - state.energy) * (1f - exp(-dt * rate))
        if (!state.energy.isFinite() || state.energy < 0.008f) state.energy = 0f

        for (i in 0 until state.count) {
            val s = state.slotAt(i)
            state.bufOffX[s] -= dxPx
            state.bufOffY[s] -= dyPx
            state.bufAge[s] += dt
        }
        state.timeSincePushSec += dt

        val frameDist = hypot(dxPx, dyPx)
        if (frameDist.isFinite() && frameDist > 0.05f * safeDensity) {
            val nx = dxPx / frameDist
            val ny = dyPx / frameDist
            val turned = (state.lastMoveDirX != 0f || state.lastMoveDirY != 0f) &&
                (state.lastMoveDirX * nx + state.lastMoveDirY * ny < 0.82f)
            state.lastMoveDirX = nx
            state.lastMoveDirY = ny

            val distToPrev = if (state.count > 0) {
                val latest = state.slotAt(0)
                hypot(-dxPx - state.bufOffX[latest], -dyPx - state.bufOffY[latest])
            } else {
                Float.MAX_VALUE
            }
            val shouldPush = state.count == 0 ||
                turned ||
                distToPrev >= 1.5f * safeDensity ||
                state.timeSincePushSec >= 0.015f

            if (shouldPush) {
                state.pushFront(-dxPx, -dyPx, dt)
                state.timeSincePushSec = 0f
            }
        }

        while (state.count > 0 && state.bufAge[state.slotAt(state.count - 1)] > maxAgeSec) {
            if (state.count >= 2 && state.bufAge[state.slotAt(state.count - 2)] <= maxAgeSec) break
            state.count--
        }
        if (state.count == 1 && state.bufAge[state.slotAt(0)] > maxAgeSec) {
            state.count = 0
        }

        if (state.count == 0 || state.energy <= 0.008f) {
            state.hasRenderablePath = false
            state.stampCount = 0
            state.effectiveTailLenPx = 0f
            return
        }

        var totalArcLen = 0f
        var px = 0f
        var py = 0f
        var pa = 0f
        for (i in 0 until state.count) {
            val s = state.slotAt(i)
            val rawX = state.bufOffX[s]
            val rawY = state.bufOffY[s]
            val rawA = state.bufAge[s]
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

        val maxTailPx = (18f + 78f * lengthNorm) * safeDensity * (0.45f + 0.55f * intensity)
        val effectiveLen = minOf(totalArcLen, maxTailPx) * state.energy.pow(0.40f)
        if (!effectiveLen.isFinite() || effectiveLen <= 0.5f * safeDensity) {
            state.hasRenderablePath = false
            state.stampCount = 0
            state.effectiveTailLenPx = 0f
            return
        }

        state.effectiveTailLenPx = effectiveLen
        state.hasRenderablePath = true

        if (style == MotionConfig.EXTRUDE_STYLE_DASHED) {
            for (k in 0 until SmoothExtrudeState.LAYER_COUNT) {
                state.layerPaths[k].reset()
            }
            buildStamps(
                state = state,
                maxAgeSec = maxAgeSec,
                targetLenPx = effectiveLen,
                safeDensity = safeDensity,
                thicknessNorm = thicknessNorm
            )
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
        if (!targetLenPx.isFinite() || targetLenPx <= 0.05f || state.count == 0) return

        path.moveTo(0f, 0f)
        var px = 0f
        var py = 0f
        var pa = 0f
        var accLen = 0f

        for (i in 0 until state.count) {
            val s = state.slotAt(i)
            val rawX = state.bufOffX[s]
            val rawY = state.bufOffY[s]
            val rawA = state.bufAge[s]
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
            if (segLen.isFinite() && segLen > 0.0001f) {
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

    private fun buildStamps(
        state: SmoothExtrudeState,
        maxAgeSec: Float,
        targetLenPx: Float,
        safeDensity: Float,
        thicknessNorm: Float
    ) {
        state.stampCount = 0
        if (!targetLenPx.isFinite() || targetLenPx <= 0.5f || state.count == 0) return

        val minStep = (1.6f + 0.8f * thicknessNorm) * safeDensity
        val stepLen = maxOf(targetLenPx / SmoothExtrudeState.MAX_STAMPS.toFloat(), minStep)
        var nextDist = stepLen * 0.7f
        var accLen = 0f
        var px = 0f
        var py = 0f
        var pa = 0f

        for (i in 0 until state.count) {
            val s = state.slotAt(i)
            val rawX = state.bufOffX[s]
            val rawY = state.bufOffY[s]
            val rawA = state.bufAge[s]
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
            if (segLen.isFinite() && segLen > 0.0001f) {
                while (accLen + segLen >= nextDist && nextDist <= targetLenPx && state.stampCount < SmoothExtrudeState.MAX_STAMPS) {
                    val f = ((nextDist - accLen) / segLen).coerceIn(0f, 1f)
                    val idx = state.stampCount
                    state.stampX[idx] = px + (cx - px) * f
                    state.stampY[idx] = py + (cy - py) * f
                    state.stampFrac[idx] = (nextDist / targetLenPx).coerceIn(0f, 1f)
                    state.stampAngleDeg[idx] =
                        Math.toDegrees(atan2((py - cy).toDouble(), (px - cx).toDouble())).toFloat() + 90f
                    state.stampCount++
                    nextDist += stepLen
                }
                accLen += segLen
            }
            if (accLen >= targetLenPx || state.stampCount >= SmoothExtrudeState.MAX_STAMPS || stopAfter) break
            px = cx
            py = cy
            pa = rawA
        }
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
        thicknessPercent: Int,
        compactLayers: Boolean = false
    ) {
        if (!enabled || !state.hasRenderablePath || state.energy <= 0.008f || dotAlphaInt < 3) return
        if (
            !dotX.isFinite() || !dotY.isFinite() ||
            !dotRadiusPx.isFinite() || dotRadiusPx <= 0.01f ||
            !dotLifeAlpha.isFinite() || !dotRotDeg.isFinite() ||
            !density.isFinite()
        ) {
            return
        }

        val safeDensity = density.coerceAtLeast(0.08f)
        val intensity = intensityPercent.coerceIn(
            MotionConfig.MIN_EXTRUDE_INTENSITY,
            MotionConfig.MAX_EXTRUDE_INTENSITY
        ) / 100f
        val thicknessNorm = ((thicknessPercent.coerceIn(
            MotionConfig.MIN_EXTRUDE_THICKNESS,
            MotionConfig.MAX_EXTRUDE_THICKNESS
        ) - MotionConfig.MIN_EXTRUDE_THICKNESS).toFloat() /
            (MotionConfig.MAX_EXTRUDE_THICKNESS - MotionConfig.MIN_EXTRUDE_THICKNESS).toFloat()).coerceIn(0f, 1f)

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
        paint.shader = null

        if (style == MotionConfig.EXTRUDE_STYLE_DASHED) {
            if (state.stampCount == 0) return
            paint.style = Paint.Style.FILL
            val minGapPx = maxOf(dotRadiusPx * (1.15f + 0.65f * thicknessNorm), 2.8f * safeDensity)
            var lastX = 0f
            var lastY = 0f

            for (i in 0 until state.stampCount) {
                val sx = state.stampX[i]
                val sy = state.stampY[i]
                if (!sx.isFinite() || !sy.isFinite()) continue
                if (hypot(sx - lastX, sy - lastY) < minGapPx) continue
                lastX = sx
                lastY = sy

                val frac = state.stampFrac[i]
                val taper = (1f - 0.72f * frac).coerceIn(0.20f, 1f)
                val miniR = maxOf(
                    0.45f * safeDensity,
                    dotRadiusPx * (0.24f + 0.56f * thicknessNorm) * taper
                )
                val aInt = (targetHeadAlpha * (1f - frac).pow(1.15f) * 255f).roundToInt().coerceIn(0, 255)
                if (aInt <= 2) continue

                paint.color = Color.argb(aInt, r, g, b)
                val drawX = dotX + sx
                val drawY = dotY + sy
                if (shapeMode == MotionConfig.SHAPE_CIRCLE) {
                    canvas.drawCircle(drawX, drawY, miniR, paint)
                } else {
                    canvas.save()
                    canvas.translate(drawX, drawY)
                    val rot = if (shapeMode == MotionConfig.SHAPE_SQUARE || shapeMode == MotionConfig.SHAPE_STAR) {
                        dotRotDeg * 0.6f + i * 10f
                    } else {
                        state.stampAngleDeg[i]
                    }
                    canvas.rotate(rot)
                    ShapeRenderer.buildShapePath(shapeMode, miniR, shapePath, shapeRect)
                    canvas.drawPath(shapePath, paint)
                    canvas.restore()
                }
            }
            return
        }

        val headWidthPx = minOf(
            dotRadiusPx * 1.35f,
            maxOf(dotRadiusPx * (0.24f + 0.96f * thicknessNorm), 0.45f * safeDensity)
        )

        paint.style = Paint.Style.STROKE
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeJoin = Paint.Join.ROUND

        canvas.save()
        canvas.translate(dotX, dotY)

        val layers = if (compactLayers) COMPACT_LAYERS else FULL_LAYERS
        var cumAlpha = 0f
        for (k in layers) {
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
