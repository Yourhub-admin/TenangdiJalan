package com.tenangjalan

import android.content.SharedPreferences
import android.graphics.Color
import kotlin.math.roundToInt

object MotionConfig {
    const val PREFS_NAME = "tenangjalan_prefs"

    const val KEY_SERVICE_ENABLED = "service_enabled"
    const val KEY_PAUSED = "paused"
    const val KEY_SMART_PAUSE = "smart_pause_enabled"
    const val KEY_AUTO_START = "auto_start_enabled"

    const val KEY_PRESET = "preset"
    const val KEY_SENSITIVITY = "sensitivity"
    const val KEY_AREA_MODE = "area_mode"
    const val KEY_DENSITY = "density"
    const val KEY_SHAPE = "shape"
    const val KEY_PATTERN = "pattern"
    const val KEY_SPREAD = "spread_percent"
    const val KEY_OPACITY = "opacity"
    const val KEY_DOT_SIZE = "dot_size"
    const val KEY_DOT_COLOR = "dot_color"

    const val KEY_EXTRUDE_ENABLED = "extrude_enabled"
    const val KEY_EXTRUDE_MODE = "extrude_mode"
    const val KEY_EXTRUDE_STYLE = "extrude_style"
    const val KEY_EXTRUDE_INTENSITY = "extrude_intensity"
    const val KEY_EXTRUDE_LENGTH = "extrude_length"
    const val KEY_EXTRUDE_THICKNESS = "extrude_thickness"

    const val KEY_GPS_MASTER_ENABLED = "gps_master_enabled"
    const val KEY_EDGE_PILL_ENABLED = "edge_pill_enabled"
    const val KEY_EDGE_PILL_SIDE = "edge_pill_side"
    const val KEY_EDGE_PILL_Y_PERCENT = "edge_pill_y_percent"

    const val KEY_CONFIG_VERSION = "config_version"
    const val CURRENT_CONFIG_VERSION = 2

    const val PRESET_CAR_MOTO = "car_moto"
    const val PRESET_BUS_TRAIN = "bus_train"
    const val PRESET_SENSITIVE = "sensitive"
    const val PRESET_CUSTOM = "custom"

    const val AREA_SIDES = "sides"
    const val AREA_FULL = "full"

    const val DENSITY_LOW = "low"
    const val DENSITY_NORMAL = "normal"
    const val DENSITY_HIGH = "high"

    const val SHAPE_CIRCLE = "circle"
    const val SHAPE_ROUNDED_SQUARE = "rounded_square"
    const val SHAPE_DIAMOND = "diamond"
    const val SHAPE_CAPSULE = "capsule"

    const val PATTERN_DYNAMIC = "dynamic"
    const val PATTERN_RAINDROP = "raindrop"
    const val PATTERN_STANDARD = "standard"

    const val EXTRUDE_MODE_IMPULSE = "impulse"
    const val EXTRUDE_MODE_CONTINUOUS = "continuous"

    const val EXTRUDE_STYLE_SOFT = "soft"
    const val EXTRUDE_STYLE_CRISP = "crisp"
    const val EXTRUDE_STYLE_RIBBON = "ribbon"

    const val EDGE_PILL_RIGHT = "right"
    const val EDGE_PILL_LEFT = "left"

    const val MIN_SENSITIVITY = 40
    const val MAX_SENSITIVITY = 180
    const val DEFAULT_SENSITIVITY = 100

    const val MIN_SPREAD = 15
    const val MAX_SPREAD = 100
    const val DEFAULT_SPREAD = 55

    const val MIN_OPACITY = 20
    const val MAX_OPACITY = 100
    const val DEFAULT_OPACITY = 85

    const val MIN_DOT_SIZE = 40
    const val MAX_DOT_SIZE = 400
    const val DEFAULT_DOT_SIZE = 100

    const val MIN_EXTRUDE_INTENSITY = 20
    const val MAX_EXTRUDE_INTENSITY = 150
    const val DEFAULT_EXTRUDE_INTENSITY = 90

    const val MIN_EXTRUDE_LENGTH = 30
    const val MAX_EXTRUDE_LENGTH = 200
    const val DEFAULT_EXTRUDE_LENGTH = 100

    const val MIN_EXTRUDE_THICKNESS = 40
    const val MAX_EXTRUDE_THICKNESS = 180
    const val DEFAULT_EXTRUDE_THICKNESS = 100

    const val MIN_EDGE_PILL_Y = 12
    const val MAX_EDGE_PILL_Y = 82
    const val DEFAULT_EDGE_PILL_Y = 58

    const val DEFAULT_DOT_COLOR: Int = 0xFFFFFFFF.toInt()

    const val GPS_AUTO_START_KMH = 12f
    const val GPS_IDLE_DOWNSHIFT_MS = 120_000L
    const val GPS_POLL_ACTIVE_MS = 1_500L
    const val GPS_POLL_ACTIVE_DIST_M = 5f
    const val GPS_POLL_IDLE_MS = 4_000L
    const val GPS_POLL_IDLE_DIST_M = 15f
    const val GPS_POLL_STANDBY_MS = 10_000L
    const val GPS_POLL_STANDBY_DIST_M = 50f

    const val ACTION_TOGGLE_PAUSE = "com.tenangjalan.action.TOGGLE_PAUSE"
    const val ACTION_STOP_SERVICE = "com.tenangjalan.action.STOP_SERVICE"
    const val ACTION_UPDATE_STYLE = "com.tenangjalan.action.UPDATE_STYLE"

    data class PresetProfile(
        val id: String,
        val label: String,
        val subtitle: String,
        val sensitivity: Int,
        val areaMode: String,
        val density: String,
        val spreadPercent: Int,
        val shape: String,
        val pattern: String,
        val opacity: Int,
        val size: Int,
        val extrudeEnabled: Boolean,
        val extrudeMode: String,
        val extrudeStyle: String,
        val extrudeIntensity: Int,
        val extrudeLength: Int,
        val extrudeThickness: Int
    )

    data class PhysicsTuning(
        val gainXDp: Float,
        val gainYDp: Float,
        val yawGainDp: Float,
        val lateralGainScale: Float,
        val longitudinalGainScale: Float,
        val dampingX: Float,
        val dampingY: Float,
        val maxSpeedDp: Float,
        val deadzoneX: Float,
        val deadzoneY: Float,
        val deadzoneYaw: Float,
        val accelSmoothingRate: Float,
        val rintikTimeScale: Float
    )

    data class MotionSettings(
        val preset: String,
        val sensitivity: Int,
        val areaMode: String,
        val density: String,
        val spreadPercent: Int,
        val shape: String,
        val pattern: String,
        val opacity: Int,
        val size: Int,
        val dotColor: Int,
        val extrudeEnabled: Boolean,
        val extrudeMode: String,
        val extrudeStyle: String,
        val extrudeIntensity: Int,
        val extrudeLength: Int,
        val extrudeThickness: Int,
        val smartPauseEnabled: Boolean,
        val gpsMasterEnabled: Boolean,
        val edgePillEnabled: Boolean,
        val edgePillSide: String,
        val edgePillYPercent: Int
    )

    val presets: List<PresetProfile> = listOf(
        PresetProfile(
            id = PRESET_CAR_MOTO,
            label = "Mobil & Motor",
            subtitle = "Responsif untuk tikungan, rem, dan akselerasi harian",
            sensitivity = 105,
            areaMode = AREA_FULL,
            density = DENSITY_NORMAL,
            spreadPercent = 55,
            shape = SHAPE_CIRCLE,
            pattern = PATTERN_STANDARD,
            opacity = 85,
            size = 100,
            extrudeEnabled = true,
            extrudeMode = EXTRUDE_MODE_IMPULSE,
            extrudeStyle = EXTRUDE_STYLE_SOFT,
            extrudeIntensity = 90,
            extrudeLength = 100,
            extrudeThickness = 100
        ),
        PresetProfile(
            id = PRESET_BUS_TRAIN,
            label = "Bus & Kereta",
            subtitle = "Lebih tenang untuk guncangan panjang dan kabin luas",
            sensitivity = 85,
            areaMode = AREA_FULL,
            density = DENSITY_LOW,
            spreadPercent = 45,
            shape = SHAPE_CIRCLE,
            pattern = PATTERN_RAINDROP,
            opacity = 78,
            size = 105,
            extrudeEnabled = true,
            extrudeMode = EXTRUDE_MODE_IMPULSE,
            extrudeStyle = EXTRUDE_STYLE_SOFT,
            extrudeIntensity = 75,
            extrudeLength = 90,
            extrudeThickness = 95
        ),
        PresetProfile(
            id = PRESET_SENSITIVE,
            label = "Sensitif",
            subtitle = "Cepat merespons gerakan halus sejak awal jalan",
            sensitivity = 135,
            areaMode = AREA_FULL,
            density = DENSITY_HIGH,
            spreadPercent = 70,
            shape = SHAPE_CIRCLE,
            pattern = PATTERN_STANDARD,
            opacity = 90,
            size = 105,
            extrudeEnabled = true,
            extrudeMode = EXTRUDE_MODE_CONTINUOUS,
            extrudeStyle = EXTRUDE_STYLE_CRISP,
            extrudeIntensity = 105,
            extrudeLength = 115,
            extrudeThickness = 105
        )
    )

    fun profileById(id: String): PresetProfile? = presets.firstOrNull { it.id == id }

    fun spreadFraction(spreadPercent: Int): Float {
        val clamped = spreadPercent.coerceIn(MIN_SPREAD, MAX_SPREAD)
        return ((clamped - MIN_SPREAD).toFloat() / (MAX_SPREAD - MIN_SPREAD).toFloat()).coerceIn(0f, 1f)
    }

    fun normalizePattern(raw: String?): String = when (raw) {
        PATTERN_STANDARD, PATTERN_RAINDROP, PATTERN_DYNAMIC -> raw
        else -> PATTERN_STANDARD
    }

    fun patternLabel(pattern: String): String = when (normalizePattern(pattern)) {
        PATTERN_STANDARD -> "Standar iOS"
        PATTERN_RAINDROP -> "Rintik Tenang"
        else -> "Dinamis"
    }

    fun physicsForPreset(preset: String): PhysicsTuning = when (preset) {
        PRESET_BUS_TRAIN -> PhysicsTuning(
            gainXDp = 185f,
            gainYDp = 165f,
            yawGainDp = 135f,
            lateralGainScale = 0.88f,
            longitudinalGainScale = 0.82f,
            dampingX = 4.6f,
            dampingY = 5.0f,
            maxSpeedDp = 340f,
            deadzoneX = 0.14f,
            deadzoneY = 0.16f,
            deadzoneYaw = 0.08f,
            accelSmoothingRate = 11f,
            rintikTimeScale = 0.85f
        )
        PRESET_SENSITIVE -> PhysicsTuning(
            gainXDp = 275f,
            gainYDp = 240f,
            yawGainDp = 205f,
            lateralGainScale = 1.15f,
            longitudinalGainScale = 1.05f,
            dampingX = 5.8f,
            dampingY = 6.2f,
            maxSpeedDp = 520f,
            deadzoneX = 0.07f,
            deadzoneY = 0.09f,
            deadzoneYaw = 0.045f,
            accelSmoothingRate = 19f,
            rintikTimeScale = 1.12f
        )
        PRESET_CUSTOM -> PhysicsTuning(
            gainXDp = 230f,
            gainYDp = 205f,
            yawGainDp = 170f,
            lateralGainScale = 1.0f,
            longitudinalGainScale = 0.95f,
            dampingX = 5.2f,
            dampingY = 5.6f,
            maxSpeedDp = 430f,
            deadzoneX = 0.10f,
            deadzoneY = 0.12f,
            deadzoneYaw = 0.06f,
            accelSmoothingRate = 15f,
            rintikTimeScale = 1.0f
        )
        else -> PhysicsTuning(
            gainXDp = 235f,
            gainYDp = 210f,
            yawGainDp = 175f,
            lateralGainScale = 1.02f,
            longitudinalGainScale = 0.96f,
            dampingX = 5.3f,
            dampingY = 5.7f,
            maxSpeedDp = 450f,
            deadzoneX = 0.10f,
            deadzoneY = 0.12f,
            deadzoneYaw = 0.06f,
            accelSmoothingRate = 15.5f,
            rintikTimeScale = 1.0f
        )
    }

    fun loadAndMigrate(prefs: SharedPreferences): MotionSettings {
        val version = prefs.getInt(KEY_CONFIG_VERSION, 1)
        val editor = prefs.edit()
        var dirty = false

        val rawPreset = prefs.getString(KEY_PRESET, PRESET_CAR_MOTO) ?: PRESET_CAR_MOTO
        val preset = if (rawPreset in setOf(PRESET_CAR_MOTO, PRESET_BUS_TRAIN, PRESET_SENSITIVE, PRESET_CUSTOM)) {
            rawPreset
        } else {
            dirty = true
            PRESET_CAR_MOTO
        }

        val profile = profileById(preset)
        val sensitivity = prefs.getInt(KEY_SENSITIVITY, profile?.sensitivity ?: DEFAULT_SENSITIVITY)
            .coerceIn(MIN_SENSITIVITY, MAX_SENSITIVITY)

        val rawArea = prefs.getString(KEY_AREA_MODE, profile?.areaMode ?: AREA_FULL) ?: AREA_FULL
        val areaMode = if (rawArea == AREA_SIDES || rawArea == AREA_FULL) rawArea else AREA_FULL

        val rawDensity = prefs.getString(KEY_DENSITY, profile?.density ?: DENSITY_NORMAL) ?: DENSITY_NORMAL
        val density = if (rawDensity in setOf(DENSITY_LOW, DENSITY_NORMAL, DENSITY_HIGH)) rawDensity else DENSITY_NORMAL

        val spreadPercent = prefs.getInt(KEY_SPREAD, profile?.spreadPercent ?: DEFAULT_SPREAD)
            .coerceIn(MIN_SPREAD, MAX_SPREAD)

        val rawShape = prefs.getString(KEY_SHAPE, profile?.shape ?: SHAPE_CIRCLE) ?: SHAPE_CIRCLE
        val shape = if (rawShape in setOf(SHAPE_CIRCLE, SHAPE_ROUNDED_SQUARE, SHAPE_DIAMOND, SHAPE_CAPSULE)) {
            rawShape
        } else {
            SHAPE_CIRCLE
        }

        val rawPattern = prefs.getString(KEY_PATTERN, profile?.pattern ?: PATTERN_STANDARD)
        val pattern = normalizePattern(rawPattern)
        if (rawPattern != pattern) {
            editor.putString(KEY_PATTERN, pattern)
            dirty = true
        }

        val opacity = prefs.getInt(KEY_OPACITY, profile?.opacity ?: DEFAULT_OPACITY)
            .coerceIn(MIN_OPACITY, MAX_OPACITY)
        val size = prefs.getInt(KEY_DOT_SIZE, profile?.size ?: DEFAULT_DOT_SIZE)
            .coerceIn(MIN_DOT_SIZE, MAX_DOT_SIZE)

        val rawColor = prefs.getInt(KEY_DOT_COLOR, DEFAULT_DOT_COLOR)
        val dotColor = if (Color.alpha(rawColor) == 0) DEFAULT_DOT_COLOR else rawColor

        val extrudeEnabled = prefs.getBoolean(KEY_EXTRUDE_ENABLED, profile?.extrudeEnabled ?: true)
        val rawExtrudeMode = prefs.getString(KEY_EXTRUDE_MODE, profile?.extrudeMode ?: EXTRUDE_MODE_IMPULSE)
        val extrudeMode = if (rawExtrudeMode == EXTRUDE_MODE_CONTINUOUS) EXTRUDE_MODE_CONTINUOUS else EXTRUDE_MODE_IMPULSE

        val rawExtrudeStyle = prefs.getString(KEY_EXTRUDE_STYLE, profile?.extrudeStyle ?: EXTRUDE_STYLE_SOFT)
        val extrudeStyle = when (rawExtrudeStyle) {
            EXTRUDE_STYLE_CRISP, EXTRUDE_STYLE_RIBBON, EXTRUDE_STYLE_SOFT -> rawExtrudeStyle
            else -> EXTRUDE_STYLE_SOFT
        }

        val extrudeIntensity = prefs.getInt(KEY_EXTRUDE_INTENSITY, profile?.extrudeIntensity ?: DEFAULT_EXTRUDE_INTENSITY)
            .coerceIn(MIN_EXTRUDE_INTENSITY, MAX_EXTRUDE_INTENSITY)
        val extrudeLength = prefs.getInt(KEY_EXTRUDE_LENGTH, profile?.extrudeLength ?: DEFAULT_EXTRUDE_LENGTH)
            .coerceIn(MIN_EXTRUDE_LENGTH, MAX_EXTRUDE_LENGTH)
        val extrudeThickness = prefs.getInt(KEY_EXTRUDE_THICKNESS, profile?.extrudeThickness ?: DEFAULT_EXTRUDE_THICKNESS)
            .coerceIn(MIN_EXTRUDE_THICKNESS, MAX_EXTRUDE_THICKNESS)

        val smartPauseEnabled = prefs.getBoolean(KEY_SMART_PAUSE, true)
        val gpsMasterEnabled = prefs.getBoolean(KEY_GPS_MASTER_ENABLED, prefs.getBoolean(KEY_AUTO_START, false))
        val edgePillEnabled = prefs.getBoolean(KEY_EDGE_PILL_ENABLED, true)
        val rawPillSide = prefs.getString(KEY_EDGE_PILL_SIDE, EDGE_PILL_RIGHT)
        val edgePillSide = if (rawPillSide == EDGE_PILL_LEFT) EDGE_PILL_LEFT else EDGE_PILL_RIGHT
        val edgePillYPercent = prefs.getInt(KEY_EDGE_PILL_Y_PERCENT, DEFAULT_EDGE_PILL_Y)
            .coerceIn(MIN_EDGE_PILL_Y, MAX_EDGE_PILL_Y)

        if (version < CURRENT_CONFIG_VERSION) {
            editor.putInt(KEY_CONFIG_VERSION, CURRENT_CONFIG_VERSION)
            dirty = true
        }
        if (dirty) editor.apply()

        return MotionSettings(
            preset = preset,
            sensitivity = sensitivity,
            areaMode = areaMode,
            density = density,
            spreadPercent = spreadPercent,
            shape = shape,
            pattern = pattern,
            opacity = opacity,
            size = size,
            dotColor = dotColor,
            extrudeEnabled = extrudeEnabled,
            extrudeMode = extrudeMode,
            extrudeStyle = extrudeStyle,
            extrudeIntensity = extrudeIntensity,
            extrudeLength = extrudeLength,
            extrudeThickness = extrudeThickness,
            smartPauseEnabled = smartPauseEnabled,
            gpsMasterEnabled = gpsMasterEnabled,
            edgePillEnabled = edgePillEnabled,
            edgePillSide = edgePillSide,
            edgePillYPercent = edgePillYPercent
        )
    }

    fun applyPreset(prefs: SharedPreferences, presetId: String): MotionSettings {
        val profile = profileById(presetId) ?: presets.first()
        prefs.edit()
            .putString(KEY_PRESET, profile.id)
            .putInt(KEY_SENSITIVITY, profile.sensitivity)
            .putString(KEY_AREA_MODE, profile.areaMode)
            .putString(KEY_DENSITY, profile.density)
            .putInt(KEY_SPREAD, profile.spreadPercent)
            .putString(KEY_SHAPE, profile.shape)
            .putString(KEY_PATTERN, profile.pattern)
            .putInt(KEY_OPACITY, profile.opacity)
            .putInt(KEY_DOT_SIZE, profile.size)
            .putBoolean(KEY_EXTRUDE_ENABLED, profile.extrudeEnabled)
            .putString(KEY_EXTRUDE_MODE, profile.extrudeMode)
            .putString(KEY_EXTRUDE_STYLE, profile.extrudeStyle)
            .putInt(KEY_EXTRUDE_INTENSITY, profile.extrudeIntensity)
            .putInt(KEY_EXTRUDE_LENGTH, profile.extrudeLength)
            .putInt(KEY_EXTRUDE_THICKNESS, profile.extrudeThickness)
            .putInt(KEY_CONFIG_VERSION, CURRENT_CONFIG_VERSION)
            .apply()
        return loadAndMigrate(prefs)
    }

    fun formatPercent(value: Int): String = "${value.roundToInt()}%"
}
