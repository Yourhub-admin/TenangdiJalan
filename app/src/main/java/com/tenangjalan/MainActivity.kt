package com.tenangjalan

import android.Manifest
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Region
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.ClipDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Space
import android.widget.Switch
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

class MainActivity : Activity(), LocationListener {

    companion object {
        const val PREFS_NAME = "tenangjalan_prefs"
        const val KEY_COLOR = "dot_color"
        const val KEY_INTENSITY = "dot_intensity"
        const val ACTION_UPDATE_STYLE = "com.tenangjalan.UPDATE_STYLE"
        private const val REQ_NOTIF_PERMISSION = 101
        private const val REQ_LOCATION_PERMISSION = 102
        private const val REQ_LOCATION_AUTO_START = 103

        @Volatile
        var isRunning: Boolean = false
    }

    private data class MotionPreset(
        val id: String,
        val label: String,
        val opacity: Int,
        val size: Int,
        val sensitivity: Int
    )

    private val presetOptions = listOf(
        MotionPreset(MotionOverlayService.PRESET_SMOOTH, "Halus", opacity = 55, size = 80, sensitivity = 65),
        MotionPreset(MotionOverlayService.PRESET_BALANCED, "Seimbang", opacity = 80, size = 110, sensitivity = 100),
        MotionPreset(MotionOverlayService.PRESET_RESPONSIVE, "Responsif", opacity = 95, size = 150, sensitivity = 145)
    )

    private val patternOptions = listOf(
        MotionOverlayService.PATTERN_REGULAR to "Regular",
        MotionOverlayService.PATTERN_DYNAMIC to "Dynamic"
    )

    private val areaOptions = listOf(
        MotionOverlayService.AREA_SIDES to "Pinggir",
        MotionOverlayService.AREA_NO_TOP to "Tanpa Atas",
        MotionOverlayService.AREA_FULL to "Full Sisi"
    )

    private val densityOptions = listOf(
        MotionOverlayService.DENSITY_LOW to "Sedikit",
        MotionOverlayService.DENSITY_NORMAL to "Normal",
        MotionOverlayService.DENSITY_HIGH to "Banyak"
    )

    private val sideCountOptions = listOf(
        MotionOverlayService.SIDE_COUNT_ONE to "1 Baris",
        MotionOverlayService.SIDE_COUNT_TWO to "2 Baris",
        MotionOverlayService.SIDE_COUNT_AUTO to "Otomatis"
    )

    private val shapeOptions = listOf(
        MotionOverlayService.SHAPE_CIRCLE to "Bulat",
        MotionOverlayService.SHAPE_SQUARE to "Kotak",
        MotionOverlayService.SHAPE_TRIANGLE to "Segitiga",
        MotionOverlayService.SHAPE_DIAMOND to "Wajik",
        MotionOverlayService.SHAPE_STAR to "Bintang"
    )

    private val swatchOptions = listOf(
        "Putih" to Color.WHITE,
        "Biru" to Color.parseColor("#2F80ED"),
        "Emas" to Color.parseColor("#F2C94C"),
        "Hijau" to Color.parseColor("#34C759"),
        "Gelap" to Color.parseColor("#111318")
    )

    private var selectedColor = Color.WHITE
    private var dotOpacity = 80
    private var dotSize = 110
    private var dotSensitivity = 100
    private var selectedPreset = MotionOverlayService.PRESET_BALANCED
    private var selectedPattern = MotionOverlayService.PATTERN_REGULAR
    private var selectedAreaMode = MotionOverlayService.AREA_FULL
    private var selectedDensity = MotionOverlayService.DENSITY_NORMAL
    private var selectedSideCount = MotionOverlayService.SIDE_COUNT_AUTO
    private var selectedShape = MotionOverlayService.SHAPE_CIRCLE
    private var smartPauseEnabled = true
    private var autoStartEnabled = false

    private var locationManager: LocationManager? = null
    private var isLocationListening = false
    private var smoothedSpeedKmh = 0f

    private lateinit var statusDot: View
    private lateinit var statusTitle: TextView
    private lateinit var statusHint: TextView
    private lateinit var toggleButton: TextView
    private lateinit var batteryStatusText: TextView
    private lateinit var batteryActionBtn: TextView
    private lateinit var smartPauseSwitch: Switch
    private lateinit var autoStartSwitch: Switch

    private lateinit var speedValueText: TextView
    private lateinit var speedHintText: TextView
    private lateinit var speedActionBtn: TextView

    private lateinit var previewView: DotPreviewView
    private lateinit var colorLabel: TextView
    private lateinit var presetStatusLabel: TextView
    private lateinit var opacitySeekBar: SeekBar
    private lateinit var sizeSeekBar: SeekBar
    private lateinit var sensitivitySeekBar: SeekBar

    private val swatchRings = mutableListOf<Pair<Int, View>>()
    private val presetButtons = mutableListOf<Pair<String, TextView>>()
    private val patternButtons = mutableListOf<Pair<String, TextView>>()
    private val areaButtons = mutableListOf<Pair<String, TextView>>()
    private val densityButtons = mutableListOf<Pair<String, TextView>>()
    private val sideCountButtons = mutableListOf<Pair<String, TextView>>()
    private val shapeButtons = mutableListOf<Pair<String, TextView>>()
    private var isUpdatingProgrammatically = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        locationManager = getSystemService(Context.LOCATION_SERVICE) as? LocationManager
        loadPreferences()

        val root = FrameLayout(this)
        root.addView(
            AmbientBgView(this),
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        val scrollView = ScrollView(this).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
        }

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20f), dp(24f), dp(20f), dp(24f))
        }

        applySafePadding(content)

        content.addView(buildHeader())
        content.addView(spacer(20f))
        content.addView(buildStatusCard())
        content.addView(spacer(14f))
        content.addView(buildSpeedCard())
        content.addView(spacer(14f))
        content.addView(buildSettingsCard())
        content.addView(spacer(14f))
        content.addView(buildStabilityCard())

        content.addView(
            Space(this),
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        )
        content.addView(spacer(22f))

        val footer = TextView(this).apply {
            text = "Created by Maru"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(Color.argb(115, 255, 255, 255))
            letterSpacing = 0.04f
            gravity = Gravity.CENTER
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
        content.addView(footer, matchWrap())

        scrollView.addView(
            content,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        root.addView(
            scrollView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        setContentView(root)
        setupEdgeToEdge()
        content.requestApplyInsets()
        updatePresetHighlights()
        updatePatternHighlights()
        updateAreaHighlights()
        updateDensityHighlights()
        updateSideCountHighlights()
        updateShapeHighlights()
        updateSwatchHighlights()
        updatePreview()
        refreshStatusUI()
        refreshBatteryUI()
        refreshSpeedUI()
    }

    override fun onResume() {
        super.onResume()
        refreshStatusUI()
        refreshBatteryUI()
        startSpeedUpdatesIfPermitted()
    }

    override fun onPause() {
        super.onPause()
        stopSpeedUpdates()
    }

    private fun setupEdgeToEdge() {
        try {
            @Suppress("DEPRECATION")
            window.statusBarColor = Color.TRANSPARENT
            @Suppress("DEPRECATION")
            window.navigationBarColor = Color.TRANSPARENT

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                window.setDecorFitsSystemWindows(false)
                window.decorView.post {
                    try {
                        window.insetsController?.setSystemBarsAppearance(
                            0,
                            WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                                WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
                        )
                    } catch (_: Throwable) {
                    }
                }
            } else {
                @Suppress("DEPRECATION")
                window.decorView.systemUiVisibility =
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                        View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                        View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
            }
        } catch (_: Throwable) {
        }
    }

    private fun applySafePadding(target: View) {
        target.setOnApplyWindowInsetsListener { view, insets ->
            val top: Int
            val bottom: Int
            val left: Int
            val right: Int
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val bars = insets.getInsets(
                    WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
                )
                top = maxOf(bars.top + dp(14f), dp(24f))
                bottom = maxOf(bars.bottom + dp(18f), dp(24f))
                left = maxOf(bars.left + dp(20f), dp(20f))
                right = maxOf(bars.right + dp(20f), dp(20f))
            } else {
                @Suppress("DEPRECATION")
                top = maxOf(insets.systemWindowInsetTop + dp(14f), dp(24f))
                @Suppress("DEPRECATION")
                bottom = maxOf(insets.systemWindowInsetBottom + dp(18f), dp(24f))
                @Suppress("DEPRECATION")
                left = maxOf(insets.systemWindowInsetLeft + dp(20f), dp(20f))
                @Suppress("DEPRECATION")
                right = maxOf(insets.systemWindowInsetRight + dp(20f), dp(20f))
            }
            view.setPadding(left, top, right, bottom)
            insets
        }
    }

    private fun buildHeader(): LinearLayout {
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val logo = TDotLogoView(this)
        header.addView(logo, LinearLayout.LayoutParams(dp(44f), dp(44f)))

        val textCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14f), 0, 0, 0)
        }

        val title = TextView(this).apply {
            text = "TenangdiJalan"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f)
            setTextColor(Color.WHITE)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            letterSpacing = -0.02f
        }
        val subtitle = TextView(this).apply {
            text = "Motion cues adaptif untuk perjalanan"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(Color.argb(150, 226, 234, 246))
        }
        textCol.addView(title)
        textCol.addView(subtitle)

        header.addView(textCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        return header
    }

    private fun buildStatusCard(): LinearLayout {
        val card = glassCard(paddingDp = 18f)

        val statusRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        statusDot = View(this)
        statusRow.addView(statusDot, LinearLayout.LayoutParams(dp(10f), dp(10f)))

        val statusCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10f), 0, 0, 0)
        }

        statusTitle = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            setTextColor(Color.WHITE)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
        statusHint = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTextColor(Color.argb(155, 220, 228, 242))
        }
        statusCol.addView(statusTitle)
        statusCol.addView(statusHint)
        statusRow.addView(statusCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        card.addView(statusRow, matchWrap())
        card.addView(spacer(16f))

        toggleButton = TextView(this).apply {
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            letterSpacing = 0.01f
            setPadding(dp(20f), dp(14f), dp(20f), dp(14f))
            isClickable = true
            isFocusable = true
            setOnClickListener { handleToggleClick() }
        }
        card.addView(toggleButton, matchWrap())

        return card
    }

    private fun buildSpeedCard(): LinearLayout {
        val card = glassCard(paddingDp = 16f)

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val leftCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        val label = TextView(this).apply {
            text = "KECEPATAN SAAT INI"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTextColor(Color.argb(135, 220, 230, 245))
            letterSpacing = 0.09f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }

        val valueRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.BOTTOM
        }
        speedValueText = TextView(this).apply {
            text = "0"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 30f)
            setTextColor(Color.WHITE)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            fontFeatureSettings = "tnum"
        }
        val unitText = TextView(this).apply {
            text = " km/h"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTextColor(Color.argb(165, 220, 228, 242))
            setPadding(0, 0, 0, dp(4f))
        }
        valueRow.addView(speedValueText)
        valueRow.addView(unitText)

        speedHintText = TextView(this).apply {
            text = "Estimasi GPS saat layar aplikasi aktif"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTextColor(Color.argb(130, 210, 220, 238))
        }

        leftCol.addView(label)
        leftCol.addView(valueRow)
        leftCol.addView(speedHintText)

        speedActionBtn = TextView(this).apply {
            text = "Aktifkan GPS"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTextColor(Color.WHITE)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setPadding(dp(14f), dp(8f), dp(14f), dp(8f))
            background = pillBg(Color.parseColor("#2F80ED"), Color.argb(80, 255, 255, 255))
            isClickable = true
            isFocusable = true
            setOnClickListener { requestLocationPermission(REQ_LOCATION_PERMISSION) }
        }

        row.addView(leftCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(speedActionBtn)
        card.addView(row, matchWrap())
        return card
    }

    private fun buildSettingsCard(): LinearLayout {
        val card = glassCard(paddingDp = 18f)

        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val sectionTitle = TextView(this).apply {
            text = "TAMPILAN & GERAK"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTextColor(Color.argb(135, 220, 230, 245))
            letterSpacing = 0.09f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
        val resetBtn = TextView(this).apply {
            text = "Reset"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTextColor(Color.parseColor("#64A8FF"))
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setPadding(dp(8f), dp(4f), 0, dp(4f))
            isClickable = true
            isFocusable = true
            setOnClickListener { resetPreferences() }
        }
        topRow.addView(sectionTitle, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        topRow.addView(resetBtn)
        card.addView(topRow, matchWrap())
        card.addView(spacer(10f))

        previewView = DotPreviewView(this).apply {
            isClickable = true
            isFocusable = true
            setOnClickListener { triggerTurnPreview() }
        }
        card.addView(
            previewView,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(176f))
        )
        card.addView(spacer(16f))

        // Baris warna
        val colorHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val colorTitle = TextView(this).apply {
            text = "Warna titik"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            setTextColor(Color.WHITE)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
        colorLabel = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(Color.argb(175, 225, 234, 248))
        }
        colorHeader.addView(colorTitle, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        colorHeader.addView(colorLabel)
        card.addView(colorHeader, matchWrap())
        card.addView(spacer(10f))

        val swatchRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        swatchRings.clear()
        for ((index, pair) in swatchOptions.withIndex()) {
            val colorValue = pair.second
            val ring = FrameLayout(this).apply {
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    selectedColor = colorValue
                    saveColorAndNotify()
                }
            }
            val innerDot = View(this).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(colorValue)
                    setStroke(dp(1f), Color.argb(65, 255, 255, 255))
                }
            }
            ring.addView(innerDot, FrameLayout.LayoutParams(dp(26f), dp(26f), Gravity.CENTER))
            swatchRings.add(colorValue to ring)

            val ringLp = LinearLayout.LayoutParams(dp(38f), dp(38f)).apply {
                if (index < swatchOptions.lastIndex) rightMargin = dp(10f)
            }
            swatchRow.addView(ring, ringLp)
        }
        card.addView(swatchRow, matchWrap())
        card.addView(divider())

        // Bentuk Titik
        addSegmentedRow(
            parent = card,
            title = "Bentuk titik",
            options = shapeOptions,
            targetList = shapeButtons,
            textSizeSp = 11.5f
        ) { id ->
            selectedShape = id
            getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(MotionOverlayService.KEY_SHAPE, selectedShape)
                .apply()
            updateShapeHighlights()
            updatePreview()
            notifyStyleUpdated()
        }
        card.addView(divider())

        // Pola Gerak (Regular vs Dynamic)
        addSegmentedRow(
            parent = card,
            title = "Pola gerak",
            options = patternOptions,
            targetList = patternButtons,
            textSizeSp = 13f
        ) { id ->
            selectedPattern = id
            getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(MotionOverlayService.KEY_PATTERN, selectedPattern)
                .apply()
            updatePatternHighlights()
            updatePreview()
            notifyStyleUpdated()
        }
        card.addView(divider())

        // Area Dot (Pinggir / Tanpa Atas / Full Sisi)
        addSegmentedRow(
            parent = card,
            title = "Area dot",
            options = areaOptions,
            targetList = areaButtons,
            textSizeSp = 12.5f
        ) { id ->
            selectedAreaMode = id
            getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(MotionOverlayService.KEY_AREA_MODE, selectedAreaMode)
                .apply()
            updateAreaHighlights()
            updatePreview()
            notifyStyleUpdated()
        }
        card.addView(divider())

        // Kerapatan Titik
        addSegmentedRow(
            parent = card,
            title = "Kerapatan titik",
            options = densityOptions,
            targetList = densityButtons,
            textSizeSp = 13f
        ) { id ->
            selectedDensity = id
            getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(MotionOverlayService.KEY_DENSITY, selectedDensity)
                .apply()
            updateDensityHighlights()
            updatePreview()
            notifyStyleUpdated()
        }
        card.addView(divider())

        // Baris Titik Sisi (1 Baris / 2 Baris / Otomatis zigzag)
        addSegmentedRow(
            parent = card,
            title = "Baris titik sisi",
            options = sideCountOptions,
            targetList = sideCountButtons,
            textSizeSp = 13f
        ) { id ->
            selectedSideCount = id
            getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(MotionOverlayService.KEY_SIDE_COUNT, selectedSideCount)
                .apply()
            updateSideCountHighlights()
            updatePreview()
            notifyStyleUpdated()
        }
        card.addView(divider())

        // Preset Profil Kendaraan
        val presetHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val presetTitle = TextView(this).apply {
            text = "Profil kendaraan"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            setTextColor(Color.WHITE)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
        presetStatusLabel = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTextColor(Color.argb(175, 225, 234, 248))
        }
        presetHeader.addView(presetTitle, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        presetHeader.addView(presetStatusLabel)
        card.addView(presetHeader, matchWrap())
        card.addView(spacer(10f))

        val presetRow = segmentedContainer()
        presetButtons.clear()
        for (preset in presetOptions) {
            val btn = segmentedItem(preset.label, 13f) { applyPreset(preset) }
            presetButtons.add(preset.id to btn)
            presetRow.addView(btn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
        card.addView(presetRow, matchWrap())
        card.addView(divider())

        // Slider 1: Transparansi (35% - 100%)
        opacitySeekBar = addSliderRow(
            parent = card,
            title = "Transparansi",
            minValue = 35,
            maxValue = 100,
            initialValue = dotOpacity,
            formatValue = { v -> if (v == 100) "100% Solid" else "$v%" },
            onValueChanged = { v ->
                dotOpacity = v
                onManualSliderChanged(MotionOverlayService.KEY_OPACITY, v, refreshPreview = true)
            }
        )
        card.addView(divider())

        // Slider 2: Ukuran titik (40% - 500%)
        sizeSeekBar = addSliderRow(
            parent = card,
            title = "Ukuran titik",
            minValue = MotionOverlayService.MIN_DOT_SIZE,
            maxValue = MotionOverlayService.MAX_DOT_SIZE,
            initialValue = dotSize,
            formatValue = { v -> "$v%" },
            onValueChanged = { v ->
                dotSize = v
                onManualSliderChanged(MotionOverlayService.KEY_SIZE, v, refreshPreview = true)
            }
        )
        card.addView(divider())

        // Slider 3: Sensitivitas gerak (40% - 180%)
        sensitivitySeekBar = addSliderRow(
            parent = card,
            title = "Sensitivitas gerak",
            minValue = 40,
            maxValue = 180,
            initialValue = dotSensitivity,
            formatValue = { v -> "$v%" },
            onValueChanged = { v ->
                dotSensitivity = v
                onManualSliderChanged(MotionOverlayService.KEY_SENSITIVITY, v, refreshPreview = false)
            }
        )

        return card
    }

    private fun buildStabilityCard(): LinearLayout {
        val card = glassCard(paddingDp = 18f)

        val sectionTitle = TextView(this).apply {
            text = "DAYA & STABILITAS"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTextColor(Color.argb(135, 220, 230, 245))
            letterSpacing = 0.09f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
        card.addView(sectionTitle, matchWrap())
        card.addView(spacer(12f))

        // Row 1: Smart Pause
        val pauseRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val pauseCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val pauseTitle = TextView(this).apply {
            text = "Smart Pause"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            setTextColor(Color.WHITE)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
        val pauseHint = TextView(this).apply {
            text = "Jeda setelah 3 mnt diam, berhenti di 15 mnt"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(Color.argb(150, 220, 228, 242))
        }
        pauseCol.addView(pauseTitle)
        pauseCol.addView(pauseHint)

        smartPauseSwitch = Switch(this).apply {
            isChecked = smartPauseEnabled
            setOnCheckedChangeListener { _, isChecked ->
                smartPauseEnabled = isChecked
                getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putBoolean(MotionOverlayService.KEY_SMART_PAUSE, isChecked)
                    .apply()
                notifyStyleUpdated()
            }
        }
        pauseRow.addView(pauseCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        pauseRow.addView(smartPauseSwitch)
        card.addView(pauseRow, matchWrap())
        card.addView(divider())

        // Row 2: Auto-Start di Kendaraan
        val autoRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val autoCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val autoTitle = TextView(this).apply {
            text = "Auto-Start di kendaraan"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            setTextColor(Color.WHITE)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
        val autoHint = TextView(this).apply {
            text = "Pantau gerak GPS saat standby (lebih boros baterai)"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(Color.argb(150, 220, 228, 242))
        }
        autoCol.addView(autoTitle)
        autoCol.addView(autoHint)

        autoStartSwitch = Switch(this).apply {
            isChecked = autoStartEnabled
            setOnCheckedChangeListener { _, isChecked ->
                if (isUpdatingProgrammatically) return@setOnCheckedChangeListener
                if (isChecked) {
                    showAutoStartConfirmDialog()
                } else {
                    setAutoStartEnabled(false)
                }
            }
        }
        autoRow.addView(autoCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        autoRow.addView(autoStartSwitch)
        card.addView(autoRow, matchWrap())
        card.addView(divider())

        // Row 3: Optimasi Baterai
        val batteryRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val batteryCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val batteryTitle = TextView(this).apply {
            text = "Baterai latar belakang"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            setTextColor(Color.WHITE)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
        batteryStatusText = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(Color.argb(150, 220, 228, 242))
        }
        batteryCol.addView(batteryTitle)
        batteryCol.addView(batteryStatusText)

        batteryActionBtn = TextView(this).apply {
            text = "Atur"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTextColor(Color.parseColor("#64A8FF"))
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setPadding(dp(12f), dp(7f), dp(12f), dp(7f))
            background = pillBg(Color.argb(30, 47, 128, 237), Color.argb(90, 100, 168, 255))
            isClickable = true
            isFocusable = true
            setOnClickListener { openBatteryOptimizationSettings() }
        }
        batteryRow.addView(batteryCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        batteryRow.addView(batteryActionBtn)
        card.addView(batteryRow, matchWrap())

        return card
    }

    private fun showAutoStartConfirmDialog() {
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Aktifkan Auto-Start di kendaraan?")
            .setMessage(
                "Fitur ini memantau kecepatan GPS secara berkala saat overlay sedang standby/dijeda " +
                    "agar otomatis aktif kembali begitu kendaraan bergerak (~10 km/h ke atas).\n\n" +
                    "• Konsumsi baterai sedikit lebih tinggi.\n" +
                    "• Membutuhkan izin lokasi.\n" +
                    "• Akurasi bisa berkurang di terowongan atau KRL."
            )
            .setPositiveButton("Aktifkan") { _, _ ->
                if (hasLocationPermission()) {
                    setAutoStartEnabled(true)
                } else {
                    setAutoStartCheckedSilently(false)
                    requestLocationPermission(REQ_LOCATION_AUTO_START)
                }
            }
            .setNegativeButton("Batal") { _, _ ->
                setAutoStartCheckedSilently(false)
            }
            .setOnCancelListener {
                setAutoStartCheckedSilently(false)
            }
            .show()
    }

    private fun setAutoStartCheckedSilently(checked: Boolean) {
        isUpdatingProgrammatically = true
        autoStartSwitch.isChecked = checked
        isUpdatingProgrammatically = false
    }

    private fun setAutoStartEnabled(enabled: Boolean) {
        autoStartEnabled = enabled
        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(MotionOverlayService.KEY_AUTO_START, enabled)
            .apply()
        setAutoStartCheckedSilently(enabled)
        notifyStyleUpdated()
    }

    private fun addSegmentedRow(
        parent: LinearLayout,
        title: String,
        options: List<Pair<String, String>>,
        targetList: MutableList<Pair<String, TextView>>,
        textSizeSp: Float,
        onSelect: (String) -> Unit
    ) {
        val label = TextView(this).apply {
            text = title
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            setTextColor(Color.WHITE)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
        parent.addView(label, matchWrap())
        parent.addView(spacer(10f))

        val row = segmentedContainer()
        targetList.clear()
        for ((id, text) in options) {
            val btn = segmentedItem(text, textSizeSp) { onSelect(id) }
            targetList.add(id to btn)
            row.addView(btn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
        parent.addView(row, matchWrap())
    }

    private fun segmentedContainer(): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4f), dp(4f), dp(4f), dp(4f))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpF(999f)
                setColor(Color.argb(24, 255, 255, 255))
                setStroke(dp(1f), Color.argb(30, 255, 255, 255))
            }
        }
    }

    private fun segmentedItem(label: String, textSizeSp: Float, onClick: () -> Unit): TextView {
        return TextView(this).apply {
            text = label
            gravity = Gravity.CENTER
            maxLines = 1
            setTextSize(TypedValue.COMPLEX_UNIT_SP, textSizeSp)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setPadding(dp(4f), dp(9f), dp(4f), dp(9f))
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }
    }

    private fun addSliderRow(
        parent: LinearLayout,
        title: String,
        minValue: Int,
        maxValue: Int,
        initialValue: Int,
        formatValue: (Int) -> String,
        onValueChanged: (Int) -> Unit
    ): SeekBar {
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titleView = TextView(this).apply {
            text = title
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            setTextColor(Color.WHITE)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
        val valueView = TextView(this).apply {
            text = formatValue(initialValue)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(Color.argb(190, 225, 234, 248))
            fontFeatureSettings = "tnum"
        }
        header.addView(titleView, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(valueView)
        parent.addView(header, matchWrap())
        parent.addView(spacer(4f))

        val seekBar = SeekBar(this).apply {
            max = maxValue - minValue
            progress = (initialValue - minValue).coerceIn(0, max)
            splitTrack = false
            background = null
            setPadding(dp(10f), 0, dp(10f), 0)
            thumb = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setSize(dp(20f), dp(20f))
                setColor(Color.WHITE)
                setStroke(dp(1f), Color.argb(40, 0, 0, 0))
            }
            thumbOffset = dp(10f)
            progressDrawable = buildTrackDrawable()
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                    val value = minValue + progress
                    valueView.text = formatValue(value)
                    if (fromUser && !isUpdatingProgrammatically) {
                        onValueChanged(value)
                    }
                }

                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        parent.addView(
            seekBar,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(34f))
        )
        return seekBar
    }

    private fun buildTrackDrawable(): LayerDrawable {
        val bgTrack = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dpF(2f)
            setColor(Color.argb(52, 255, 255, 255))
        }
        val activeTrack = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dpF(2f)
            setColor(Color.parseColor("#2F80ED"))
        }
        return LayerDrawable(
            arrayOf(
                bgTrack,
                ClipDrawable(activeTrack, Gravity.START, ClipDrawable.HORIZONTAL)
            )
        ).apply {
            setId(0, android.R.id.background)
            setId(1, android.R.id.progress)
            setLayerHeight(0, dp(4f))
            setLayerGravity(0, Gravity.CENTER_VERTICAL)
            setLayerHeight(1, dp(4f))
            setLayerGravity(1, Gravity.CENTER_VERTICAL)
        }
    }

    private fun handleToggleClick() {
        if (isRunning) {
            if (MotionOverlayService.isPaused) {
                startForegroundService(
                    Intent(this, MotionOverlayService::class.java).apply {
                        action = MotionOverlayService.ACTION_TOGGLE_PAUSE
                    }
                )
            } else {
                getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putBoolean(MotionOverlayService.KEY_SERVICE_ENABLED, false)
                    .putBoolean(MotionOverlayService.KEY_PAUSED, false)
                    .apply()
                val stopIntent = Intent(this, MotionOverlayService::class.java).apply {
                    action = MotionOverlayService.ACTION_STOP_SERVICE
                }
                try {
                    startService(stopIntent)
                } catch (_: Throwable) {
                    stopService(Intent(this, MotionOverlayService::class.java))
                }
                isRunning = false
                MotionOverlayService.isPaused = false
            }
            refreshStatusUI()
            toggleButton.postDelayed({ if (!isFinishing) refreshStatusUI() }, 250)
            return
        }
        if (!Settings.canDrawOverlays(this)) {
            showOverlayPermissionDialog()
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIF_PERMISSION)
            return
        }
        startOverlayService()
    }

    private fun showOverlayPermissionDialog() {
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Izin overlay diperlukan")
            .setMessage("Izinkan TenangdiJalan tampil di atas aplikasi lain supaya titik gerak bisa muncul saat membuka aplikasi apa pun.")
            .setPositiveButton("Buka Pengaturan") { _, _ ->
                val intent = Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")
                )
                startActivity(intent)
            }
            .setNegativeButton("Nanti", null)
            .show()
    }

    private fun hasLocationPermission(): Boolean {
        return checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
    }

    private fun requestLocationPermission(requestCode: Int) {
        if (hasLocationPermission()) {
            if (requestCode == REQ_LOCATION_AUTO_START) {
                setAutoStartEnabled(true)
            } else {
                startSpeedUpdatesIfPermitted()
            }
            return
        }
        requestPermissions(
            arrayOf(
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION
            ),
            requestCode
        )
    }

    @SuppressLint("MissingPermission")
    private fun startSpeedUpdatesIfPermitted() {
        if (!hasLocationPermission()) {
            refreshSpeedUI()
            return
        }
        val lm = locationManager ?: return
        if (isLocationListening) return
        try {
            if (lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 600L, 0f, this)
                isLocationListening = true
                speedHintText.text = "Mencari sinyal GPS…"
            } else {
                speedHintText.text = "Aktifkan GPS HP untuk membaca kecepatan"
            }
        } catch (_: Throwable) {
            speedHintText.text = "GPS tidak tersedia pada perangkat ini"
        }
        refreshSpeedUI()
    }

    private fun stopSpeedUpdates() {
        if (!isLocationListening) return
        try {
            locationManager?.removeUpdates(this)
        } catch (_: Throwable) {
        }
        isLocationListening = false
    }

    override fun onLocationChanged(location: Location) {
        if (!location.hasSpeed()) return
        if (location.hasAccuracy() && location.accuracy > 25f) return

        val rawKmh = (location.speed * 3.6f).coerceAtLeast(0f)
        val filtered = if (rawKmh < 2.5f) 0f else rawKmh
        smoothedSpeedKmh = if (filtered == 0f) {
            0f
        } else {
            smoothedSpeedKmh * 0.65f + filtered * 0.35f
        }
        speedValueText.text = smoothedSpeedKmh.roundToInt().toString()
        speedHintText.text = "Estimasi GPS (±${location.accuracy.roundToInt()} m)"
    }

    @Deprecated("Deprecated in Java")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}

    override fun onProviderEnabled(provider: String) {
        startSpeedUpdatesIfPermitted()
    }

    override fun onProviderDisabled(provider: String) {
        smoothedSpeedKmh = 0f
        speedValueText.text = "0"
        speedHintText.text = "Aktifkan GPS HP untuk membaca kecepatan"
    }

    private fun refreshSpeedUI() {
        if (hasLocationPermission()) {
            speedActionBtn.visibility = View.GONE
        } else {
            speedActionBtn.visibility = View.VISIBLE
            speedValueText.text = "--"
            speedHintText.text = "Izin lokasi opsional untuk estimasi kecepatan"
        }
    }

    private fun isIgnoringBatteryOptimizations(): Boolean {
        return try {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            pm.isIgnoringBatteryOptimizations(packageName)
        } catch (_: Throwable) {
            false
        }
    }

    private fun refreshBatteryUI() {
        if (isIgnoringBatteryOptimizations()) {
            batteryStatusText.text = "Tanpa batasan — stabil di latar belakang"
            batteryActionBtn.text = "Aman"
            batteryActionBtn.setTextColor(Color.parseColor("#30D158"))
            batteryActionBtn.background = pillBg(
                Color.argb(34, 48, 209, 88),
                Color.argb(90, 48, 209, 88)
            )
        } else {
            batteryStatusText.text = "Disarankan: atur ke Tanpa batasan (HyperOS)"
            batteryActionBtn.text = "Atur"
            batteryActionBtn.setTextColor(Color.parseColor("#64A8FF"))
            batteryActionBtn.background = pillBg(
                Color.argb(30, 47, 128, 237),
                Color.argb(90, 100, 168, 255)
            )
        }
    }

    private fun openBatteryOptimizationSettings() {
        try {
            val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                data = Uri.parse("package:$packageName")
            }
            startActivity(intent)
        } catch (_: Throwable) {
            try {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            } catch (_: Throwable) {
                startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                        data = Uri.parse("package:$packageName")
                    }
                )
            }
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        when (requestCode) {
            REQ_NOTIF_PERMISSION -> {
                if (Settings.canDrawOverlays(this)) startOverlayService()
            }
            REQ_LOCATION_PERMISSION -> {
                startSpeedUpdatesIfPermitted()
            }
            REQ_LOCATION_AUTO_START -> {
                if (hasLocationPermission()) {
                    setAutoStartEnabled(true)
                    startSpeedUpdatesIfPermitted()
                } else {
                    setAutoStartEnabled(false)
                }
            }
        }
    }

    private fun startOverlayService() {
        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(MotionOverlayService.KEY_SERVICE_ENABLED, true)
            .putBoolean(MotionOverlayService.KEY_PAUSED, false)
            .apply()
        startForegroundService(Intent(this, MotionOverlayService::class.java))
        isRunning = true
        MotionOverlayService.isPaused = false
        refreshStatusUI()
        toggleButton.postDelayed({ if (!isFinishing) refreshStatusUI() }, 300)
    }

    private fun refreshStatusUI() {
        val hasOverlay = Settings.canDrawOverlays(this)
        val dotColor: Int
        if (isRunning && MotionOverlayService.isPaused) {
            dotColor = Color.parseColor("#F2C94C")
            statusTitle.text = "Dijeda"
            statusHint.text = if (autoStartEnabled) {
                "Auto-start memantau gerak kendaraan"
            } else {
                "Ketuk Lanjutkan untuk menampilkan titik lagi"
            }
            toggleButton.text = "Lanjutkan Overlay"
            toggleButton.setTextColor(Color.WHITE)
            toggleButton.background = pillBg(
                fillColor = Color.parseColor("#2F80ED"),
                strokeColor = Color.argb(85, 255, 255, 255)
            )
        } else if (isRunning) {
            dotColor = Color.parseColor("#30D158")
            statusTitle.text = "Aktif"
            statusHint.text = "Titik gerak berjalan di pinggir layar"
            toggleButton.text = "Hentikan Overlay"
            toggleButton.setTextColor(Color.parseColor("#FF6961"))
            toggleButton.background = pillBg(
                fillColor = Color.argb(46, 255, 69, 58),
                strokeColor = Color.argb(100, 255, 105, 97)
            )
        } else if (!hasOverlay) {
            dotColor = Color.parseColor("#F2C94C")
            statusTitle.text = "Perlu izin overlay"
            statusHint.text = "Ketuk tombol di bawah untuk mengaktifkan"
            toggleButton.text = "Izinkan & Aktifkan"
            toggleButton.setTextColor(Color.WHITE)
            toggleButton.background = pillBg(
                fillColor = Color.parseColor("#2F80ED"),
                strokeColor = Color.argb(85, 255, 255, 255)
            )
        } else {
            dotColor = Color.argb(120, 255, 255, 255)
            statusTitle.text = "Siap digunakan"
            statusHint.text = "Ketuk saat mulai perjalanan"
            toggleButton.text = "Aktifkan Overlay"
            toggleButton.setTextColor(Color.WHITE)
            toggleButton.background = pillBg(
                fillColor = Color.parseColor("#2F80ED"),
                strokeColor = Color.argb(85, 255, 255, 255)
            )
        }

        statusDot.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(dotColor)
        }
    }

    private fun loadPreferences() {
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val legacy = prefs.getInt(KEY_INTENSITY, 100)
        selectedColor = prefs.getInt(KEY_COLOR, Color.WHITE)
        dotOpacity = prefs.getInt(MotionOverlayService.KEY_OPACITY, 80).coerceIn(35, 100)
        dotSize = prefs.getInt(MotionOverlayService.KEY_SIZE, legacy)
            .coerceIn(MotionOverlayService.MIN_DOT_SIZE, MotionOverlayService.MAX_DOT_SIZE)
        dotSensitivity = prefs.getInt(MotionOverlayService.KEY_SENSITIVITY, legacy).coerceIn(40, 180)
        selectedPreset = prefs.getString(MotionOverlayService.KEY_PRESET, MotionOverlayService.PRESET_BALANCED)
            ?: MotionOverlayService.PRESET_BALANCED
        selectedPattern = prefs.getString(MotionOverlayService.KEY_PATTERN, MotionOverlayService.PATTERN_REGULAR)
            ?: MotionOverlayService.PATTERN_REGULAR
        selectedAreaMode = prefs.getString(MotionOverlayService.KEY_AREA_MODE, MotionOverlayService.AREA_FULL)
            ?: MotionOverlayService.AREA_FULL
        selectedDensity = prefs.getString(MotionOverlayService.KEY_DENSITY, MotionOverlayService.DENSITY_NORMAL)
            ?: MotionOverlayService.DENSITY_NORMAL
        selectedSideCount = prefs.getString(MotionOverlayService.KEY_SIDE_COUNT, MotionOverlayService.SIDE_COUNT_AUTO)
            ?: MotionOverlayService.SIDE_COUNT_AUTO
        selectedShape = prefs.getString(MotionOverlayService.KEY_SHAPE, MotionOverlayService.SHAPE_CIRCLE)
            ?: MotionOverlayService.SHAPE_CIRCLE
        smartPauseEnabled = prefs.getBoolean(MotionOverlayService.KEY_SMART_PAUSE, true)
        autoStartEnabled = prefs.getBoolean(MotionOverlayService.KEY_AUTO_START, false)
    }

    private fun applyPreset(preset: MotionPreset) {
        selectedPreset = preset.id
        dotOpacity = preset.opacity
        dotSize = preset.size
        dotSensitivity = preset.sensitivity

        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(MotionOverlayService.KEY_PRESET, selectedPreset)
            .putInt(MotionOverlayService.KEY_OPACITY, dotOpacity)
            .putInt(MotionOverlayService.KEY_SIZE, dotSize)
            .putInt(MotionOverlayService.KEY_SENSITIVITY, dotSensitivity)
            .apply()

        isUpdatingProgrammatically = true
        opacitySeekBar.progress = dotOpacity - 35
        sizeSeekBar.progress = dotSize - MotionOverlayService.MIN_DOT_SIZE
        sensitivitySeekBar.progress = dotSensitivity - 40
        isUpdatingProgrammatically = false

        updatePresetHighlights()
        updatePreview()
        notifyStyleUpdated()
    }

    private fun onManualSliderChanged(key: String, value: Int, refreshPreview: Boolean) {
        selectedPreset = MotionOverlayService.PRESET_CUSTOM
        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putInt(key, value)
            .putString(MotionOverlayService.KEY_PRESET, selectedPreset)
            .apply()
        updatePresetHighlights()
        if (refreshPreview) updatePreview()
        notifyStyleUpdated()
    }

    private fun saveColorAndNotify() {
        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_COLOR, selectedColor)
            .apply()
        updateSwatchHighlights()
        updatePreview()
        notifyStyleUpdated()
    }

    private fun resetPreferences() {
        selectedColor = Color.WHITE
        selectedPattern = MotionOverlayService.PATTERN_REGULAR
        selectedAreaMode = MotionOverlayService.AREA_FULL
        selectedDensity = MotionOverlayService.DENSITY_NORMAL
        selectedSideCount = MotionOverlayService.SIDE_COUNT_AUTO
        selectedShape = MotionOverlayService.SHAPE_CIRCLE
        val defaultPreset = presetOptions.first { it.id == MotionOverlayService.PRESET_BALANCED }
        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_COLOR, selectedColor)
            .putInt(KEY_INTENSITY, 100)
            .putString(MotionOverlayService.KEY_PATTERN, selectedPattern)
            .putString(MotionOverlayService.KEY_AREA_MODE, selectedAreaMode)
            .putString(MotionOverlayService.KEY_DENSITY, selectedDensity)
            .putString(MotionOverlayService.KEY_SIDE_COUNT, selectedSideCount)
            .putString(MotionOverlayService.KEY_SHAPE, selectedShape)
            .apply()
        applyPreset(defaultPreset)
        updatePatternHighlights()
        updateAreaHighlights()
        updateDensityHighlights()
        updateSideCountHighlights()
        updateShapeHighlights()
        updateSwatchHighlights()
    }

    private fun notifyStyleUpdated() {
        val intent = Intent(ACTION_UPDATE_STYLE).apply { setPackage(packageName) }
        sendBroadcast(intent)
    }

    private fun highlightSegment(buttons: List<Pair<String, TextView>>, activeId: String) {
        for ((id, btn) in buttons) {
            if (id == activeId) {
                btn.setTextColor(Color.WHITE)
                btn.background = pillBg(Color.parseColor("#2F80ED"), Color.argb(80, 255, 255, 255))
            } else {
                btn.setTextColor(Color.argb(175, 220, 230, 245))
                btn.background = null
            }
        }
    }

    private fun updatePresetHighlights() {
        val label = presetOptions.firstOrNull { it.id == selectedPreset }?.label ?: "Kustom"
        presetStatusLabel.text = label
        highlightSegment(presetButtons, selectedPreset)
    }

    private fun updatePatternHighlights() = highlightSegment(patternButtons, selectedPattern)
    private fun updateAreaHighlights() = highlightSegment(areaButtons, selectedAreaMode)
    private fun updateDensityHighlights() = highlightSegment(densityButtons, selectedDensity)
    private fun updateSideCountHighlights() = highlightSegment(sideCountButtons, selectedSideCount)
    private fun updateShapeHighlights() = highlightSegment(shapeButtons, selectedShape)

    private fun updateSwatchHighlights() {
        val name = swatchOptions.firstOrNull { it.second == selectedColor }?.first ?: "Kustom"
        colorLabel.text = name
        for ((colorValue, ring) in swatchRings) {
            ring.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.TRANSPARENT)
                if (colorValue == selectedColor) {
                    setStroke(dp(2f), Color.WHITE)
                } else {
                    setStroke(dp(1f), Color.argb(30, 255, 255, 255))
                }
            }
        }
    }

    private fun updatePreview() {
        previewView.setStyle(
            color = selectedColor,
            opacity = dotOpacity,
            size = dotSize / 100f,
            shape = selectedShape,
            areaMode = selectedAreaMode,
            densityMode = selectedDensity,
            sideCountMode = selectedSideCount,
            patternMode = selectedPattern
        )
    }

    private fun glassCard(paddingDp: Float): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = dp(paddingDp)
            setPadding(pad, pad, pad, pad)
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(
                    Color.argb(28, 255, 255, 255),
                    Color.argb(14, 210, 224, 255)
                )
            ).apply {
                cornerRadius = dpF(24f)
                setStroke(dp(1f), Color.argb(46, 255, 255, 255))
            }
        }
    }

    private fun pillBg(fillColor: Int, strokeColor: Int): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dpF(999f)
            setColor(fillColor)
            setStroke(dp(1f), strokeColor)
        }
    }

    private fun divider(): View {
        return View(this).apply {
            setBackgroundColor(Color.argb(24, 255, 255, 255))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(1f)
            ).apply {
                topMargin = dp(12f)
                bottomMargin = dp(12f)
            }
        }
    }

    private fun spacer(heightDp: Float): View {
        return View(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(heightDp)
            )
        }
    }

    private fun matchWrap(): LinearLayout.LayoutParams {
        return LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
    }

    private fun dp(value: Float): Int = (value * resources.displayMetrics.density).roundToInt()
    private fun dpF(value: Float): Float = value * resources.displayMetrics.density

    private class AmbientBgView(context: Context) : View(context) {
        private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private var topGlow: RadialGradient? = null
        private var bottomGlow: RadialGradient? = null

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            if (w <= 0 || h <= 0) return
            topGlow = RadialGradient(
                w * 0.18f,
                h * 0.08f,
                w * 0.85f,
                Color.argb(58, 47, 128, 237),
                Color.TRANSPARENT,
                Shader.TileMode.CLAMP
            )
            bottomGlow = RadialGradient(
                w * 0.90f,
                h * 0.88f,
                w * 0.78f,
                Color.argb(38, 120, 155, 220),
                Color.TRANSPARENT,
                Shader.TileMode.CLAMP
            )
        }

        override fun onDraw(canvas: Canvas) {
            bgPaint.color = Color.parseColor("#0B0E14")
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)
            topGlow?.let {
                glowPaint.shader = it
                canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), glowPaint)
            }
            bottomGlow?.let {
                glowPaint.shader = it
                canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), glowPaint)
            }
        }
    }

    private class TDotLogoView(context: Context) : View(context) {
        private val density = resources.displayMetrics.density
        private val rect = RectF()
        private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1f * density
            color = Color.argb(46, 255, 255, 255)
        }
        private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.WHITE
        }
        private var glowShader: RadialGradient? = null

        private val logoDots = arrayOf(
            floatArrayOf(0.18f, 0.25f, 0.042f),
            floatArrayOf(0.34f, 0.25f, 0.055f),
            floatArrayOf(0.50f, 0.25f, 0.063f),
            floatArrayOf(0.66f, 0.25f, 0.055f),
            floatArrayOf(0.82f, 0.25f, 0.042f),
            floatArrayOf(0.30f, 0.40f, 0.040f),
            floatArrayOf(0.50f, 0.40f, 0.049f),
            floatArrayOf(0.70f, 0.40f, 0.040f),
            floatArrayOf(0.41f, 0.55f, 0.040f),
            floatArrayOf(0.59f, 0.55f, 0.040f),
            floatArrayOf(0.50f, 0.69f, 0.039f),
            floatArrayOf(0.50f, 0.81f, 0.026f)
        )

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            if (w <= 0 || h <= 0) return
            glowShader = RadialGradient(
                w * 0.5f,
                h * 0.40f,
                w * 0.55f,
                Color.argb(66, 47, 128, 237),
                Color.TRANSPARENT,
                Shader.TileMode.CLAMP
            )
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            val halfStroke = strokePaint.strokeWidth / 2f
            val corner = 12f * density
            rect.set(halfStroke, halfStroke, w - halfStroke, h - halfStroke)

            bgPaint.shader = null
            bgPaint.color = Color.parseColor("#0B0E14")
            canvas.drawRoundRect(rect, corner, corner, bgPaint)

            glowShader?.let {
                bgPaint.shader = it
                canvas.drawRoundRect(rect, corner, corner, bgPaint)
            }
            bgPaint.shader = null
            canvas.drawRoundRect(rect, corner, corner, strokePaint)

            val s = minOf(w, h)
            for (d in logoDots) {
                canvas.drawCircle(d[0] * w, d[1] * h, d[2] * s, dotPaint)
            }
        }
    }

    private class DotPreviewView(context: Context) : View(context) {
        private val density = resources.displayMetrics.density
        private val scaledDensity = resources.displayMetrics.scaledDensity

        // Paint & geometry pools
        private val cardRect = RectF()
        private val bezelRect = RectF()
        private val screenRect = RectF()
        private val screenClipPath = Path()
        private val islandRect = RectF()
        private val sterileRect = RectF()
        private val sterilePath = Path()
        private val pillRect = RectF()
        private val pillClipPath = Path()
        private val shapePath = Path()
        private val shapeRect = RectF()
        private val ctaRect = RectF()

        private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1f * density
        }
        private val sterileBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 0.9f * density
            color = Color.argb(85, 255, 255, 255)
        }
        private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val shadowInnerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val shadowOuterPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
        private val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }
        private val descPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        }

        // Metrik mini phone & lattice titik (mirror InfiniteSheetDotsView)
        private var frameLeft = 0f
        private var frameTop = 0f
        private var frameRight = 0f
        private var frameBottom = 0f
        private var usableW = 0f
        private var usableH = 0f
        private var sideBandW = 0f
        private var horizBandH = 0f
        private var innerGrowBandPx = 0f
        private var sterileCornerRadius = 0f
        private var colSpacingX = 1f
        private var rowSpacingY = 1f
        private var originX = 0f
        private var originY = 0f
        private var useStagger = true
        private var periodCols = 2
        private var periodRows = 2
        private var tileW = 1f
        private var tileH = 1f

        // State tampilan
        private var dotColor = Color.WHITE
        private var opacityPercent = 80
        private var sizeScale = 1.1f
        private var shapeMode = MotionOverlayService.SHAPE_CIRCLE
        private var areaMode = MotionOverlayService.AREA_FULL
        private var densityMode = MotionOverlayService.DENSITY_NORMAL
        private var sideCountMode = MotionOverlayService.SIDE_COUNT_AUTO
        private var patternMode = MotionOverlayService.PATTERN_REGULAR

        // State demo simulasi belok
        private var demoAnimator: ValueAnimator? = null
        private var isDemoRunning = false
        private var worldOffsetX = 0f
        private var shapeAngle = 0f
        private var dynamicPhase = 0f
        private var prevShiftTiles = 0f

        private val swatchBgColors = intArrayOf(
            Color.parseColor("#10141E"),
            Color.parseColor("#2F69B0"),
            Color.parseColor("#E6ECF4")
        )

        private fun dp(v: Float): Float = v * density
        private fun sp(v: Float): Float = v * scaledDensity

        fun setStyle(
            color: Int,
            opacity: Int,
            size: Float,
            shape: String,
            areaMode: String,
            densityMode: String,
            sideCountMode: String,
            patternMode: String
        ) {
            this.dotColor = color
            this.opacityPercent = opacity.coerceIn(35, 100)
            this.sizeScale = size.coerceIn(
                MotionOverlayService.MIN_DOT_SIZE / 100f,
                MotionOverlayService.MAX_DOT_SIZE / 100f
            )
            this.shapeMode = shape
            this.areaMode = areaMode
            this.densityMode = densityMode
            this.sideCountMode = sideCountMode
            this.patternMode = patternMode
            if (!isDemoRunning) {
                worldOffsetX = 0f
                shapeAngle = 0f
                dynamicPhase = if (patternMode == MotionOverlayService.PATTERN_DYNAMIC) 0.9f else 0f
            }
            updateMiniMetrics(width, height)
            invalidate()
        }

        fun triggerTurnPreview() {
            demoAnimator?.cancel()
            isDemoRunning = true
            prevShiftTiles = 0f
            worldOffsetX = 0f
            shapeAngle = 0f
            demoAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 2800L
                interpolator = LinearInterpolator()
                addUpdateListener { anim ->
                    val t = anim.animatedValue as Float
                    // Simulasi: belok kiri panjang (2 tile) -> jeda lurus -> belok kanan balik ke 0
                    val shiftTiles = when {
                        t < 0.44f -> {
                            val u = t / 0.44f
                            -2.0f * (u * u * (3f - 2f * u))
                        }
                        t < 0.56f -> -2.0f
                        else -> {
                            val u = (t - 0.56f) / 0.44f
                            -2.0f + 2.0f * (u * u * (3f - 2f * u))
                        }
                    }
                    val deltaTiles = shiftTiles - prevShiftTiles
                    prevShiftTiles = shiftTiles
                    worldOffsetX = wrapMod(shiftTiles * tileW, tileW)
                    shapeAngle = (shapeAngle + deltaTiles * 140f) % 360f
                    if (patternMode == MotionOverlayService.PATTERN_DYNAMIC) {
                        dynamicPhase = 0.9f + t * 10f
                    }
                    invalidate()
                }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        isDemoRunning = false
                        worldOffsetX = 0f
                        shapeAngle = 0f
                        dynamicPhase = if (patternMode == MotionOverlayService.PATTERN_DYNAMIC) 0.9f else 0f
                        invalidate()
                    }

                    override fun onAnimationCancel(animation: Animator) {
                        isDemoRunning = false
                    }
                })
                start()
            }
        }

        override fun onDetachedFromWindow() {
            super.onDetachedFromWindow()
            demoAnimator?.cancel()
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            updateMiniMetrics(w, h)
        }

        private fun updateMiniMetrics(w: Int, h: Int) {
            if (w <= 0 || h <= 0) return

            val padV = dp(11f)
            val padL = dp(14f)
            val phoneH = (h - padV * 2f).coerceAtLeast(dp(80f))
            val phoneW = minOf(w * 0.34f, phoneH * 0.63f).coerceAtLeast(dp(64f))
            bezelRect.set(padL, padV, padL + phoneW, padV + phoneH)

            val bezelSide = dp(2.5f)
            val bezelTop = dp(9.5f)
            val bezelBottom = dp(2.5f)
            frameLeft = bezelRect.left + bezelSide
            frameRight = bezelRect.right - bezelSide
            frameTop = bezelRect.top + bezelTop
            frameBottom = bezelRect.bottom - bezelBottom
            screenRect.set(frameLeft, frameTop, frameRight, frameBottom)

            val islandW = phoneW * 0.28f
            val islandH = dp(4.2f)
            val islandCx = bezelRect.centerX()
            val islandTop = bezelRect.top + (bezelTop - islandH) * 0.5f + dp(0.4f)
            islandRect.set(islandCx - islandW * 0.5f, islandTop, islandCx + islandW * 0.5f, islandTop + islandH)

            usableW = (frameRight - frameLeft).coerceAtLeast(dp(40f))
            usableH = (frameBottom - frameTop).coerceAtLeast(dp(60f))

            val extraSize = (sizeScale - 2.2f).coerceAtLeast(0f)
            val autoBonus = if (sideCountMode == MotionOverlayService.SIDE_COUNT_AUTO) dp(1.2f) else 0f
            sideBandW = (usableW * 0.21f + autoBonus + extraSize * dp(1.2f)).coerceAtMost(usableW * 0.29f)
            horizBandH = (usableH * 0.145f + autoBonus + extraSize * dp(0.9f)).coerceAtMost(usableH * 0.22f)
            sterileCornerRadius = dp(9.5f)

            val offscreenPad = dp(120f)
            val sLeft = frameLeft + sideBandW
            val sRight = frameRight - sideBandW
            val sTop = when (areaMode) {
                MotionOverlayService.AREA_SIDES,
                MotionOverlayService.AREA_NO_TOP -> frameTop - offscreenPad
                else -> frameTop + horizBandH
            }
            val sBottom = when (areaMode) {
                MotionOverlayService.AREA_SIDES -> frameBottom + offscreenPad
                else -> frameBottom - horizBandH
            }
            sterileRect.set(sLeft, sTop, sRight, sBottom)
            sterileCornerRadius = minOf(
                sterileCornerRadius,
                minOf(sterileRect.width(), sterileRect.height()) * 0.4f
            )
            sterilePath.reset()
            sterilePath.addRoundRect(
                sterileRect,
                sterileCornerRadius,
                sterileCornerRadius,
                Path.Direction.CW
            )
            innerGrowBandPx = minOf(sideBandW, horizBandH) * 0.22f

            when (sideCountMode) {
                MotionOverlayService.SIDE_COUNT_ONE -> {
                    useStagger = false
                    periodCols = 4
                    periodRows = 4
                    val centerSpan = (usableW - sideBandW).coerceAtLeast(dp(20f))
                    val numCols = maxOf(2, (centerSpan / sideBandW).roundToInt())
                    colSpacingX = centerSpan / numCols
                    originX = frameLeft + sideBandW * 0.5f
                }
                MotionOverlayService.SIDE_COUNT_TWO -> {
                    useStagger = false
                    periodCols = 4
                    periodRows = 4
                    val outerOff = sideBandW * 0.25f
                    val outerSpan = (usableW - 2f * outerOff).coerceAtLeast(dp(20f))
                    val numCols = maxOf(4, (outerSpan / (sideBandW * 0.48f)).roundToInt())
                    colSpacingX = outerSpan / numCols
                    originX = frameLeft + outerOff
                }
                else -> {
                    useStagger = true
                    periodCols = 2
                    periodRows = 2
                    val outerOff = sideBandW * 0.24f
                    val outerSpan = (usableW - 2f * outerOff).coerceAtLeast(dp(20f))
                    val numCols = maxOf(3, (outerSpan / (sideBandW * 0.85f)).roundToInt())
                    colSpacingX = outerSpan / numCols
                    originX = frameLeft + outerOff
                }
            }

            val desiredRow = when (densityMode) {
                MotionOverlayService.DENSITY_LOW -> dp(19.5f)
                MotionOverlayService.DENSITY_HIGH -> dp(9.5f)
                else -> dp(13.5f)
            }
            val topOriginOff = if (useStagger) horizBandH * 0.28f else horizBandH * 0.36f
            val vSpan = (usableH - 2f * topOriginOff).coerceAtLeast(dp(30f))
            val rawRows = maxOf(4f, vSpan / desiredRow)
            val numRows = if (useStagger) {
                maxOf(4, (rawRows / 2f).roundToInt() * 2)
            } else {
                maxOf(4, rawRows.roundToInt())
            }
            rowSpacingY = vSpan / numRows
            originY = frameTop + topOriginOff

            tileW = colSpacingX * periodCols
            tileH = rowSpacingY * periodRows
        }

        private fun wrapMod(value: Float, mod: Float): Float {
            if (mod <= 0f) return 0f
            val m = value % mod
            return if (m < 0f) m + mod else m
        }

        private fun distanceToSterile(px: Float, py: Float): Float {
            val cx = sterileRect.centerX()
            val cy = sterileRect.centerY()
            val hx = sterileRect.width() * 0.5f
            val hy = sterileRect.height() * 0.5f
            val cr = sterileCornerRadius

            val dx = abs(px - cx) - (hx - cr)
            val dy = abs(py - cy) - (hy - cr)
            val outsideX = maxOf(dx, 0f)
            val outsideY = maxOf(dy, 0f)
            val outsideDist = sqrt(outsideX * outsideX + outsideY * outsideY)
            val insideDist = minOf(maxOf(dx, dy), 0f)
            return outsideDist + insideDist - cr
        }

        private fun buildShapePath(radius: Float) {
            shapePath.reset()
            when (shapeMode) {
                MotionOverlayService.SHAPE_SQUARE -> {
                    val c = radius * 0.28f
                    shapeRect.set(-radius, -radius, radius, radius)
                    shapePath.addRoundRect(shapeRect, c, c, Path.Direction.CW)
                }
                MotionOverlayService.SHAPE_TRIANGLE -> {
                    for (i in 0 until 3) {
                        val a = Math.toRadians((i * 120 - 90).toDouble())
                        val px = (cos(a) * radius * 1.18f).toFloat()
                        val py = (sin(a) * radius * 1.18f).toFloat()
                        if (i == 0) shapePath.moveTo(px, py) else shapePath.lineTo(px, py)
                    }
                    shapePath.close()
                }
                MotionOverlayService.SHAPE_DIAMOND -> {
                    shapePath.moveTo(0f, -radius * 1.18f)
                    shapePath.lineTo(radius * 0.92f, 0f)
                    shapePath.lineTo(0f, radius * 1.18f)
                    shapePath.lineTo(-radius * 0.92f, 0f)
                    shapePath.close()
                }
                MotionOverlayService.SHAPE_STAR -> {
                    val outer = radius * 1.24f
                    val inner = radius * 0.54f
                    for (i in 0 until 10) {
                        val r = if (i % 2 == 0) outer else inner
                        val a = Math.toRadians((i * 36 - 90).toDouble())
                        val px = (cos(a) * r).toFloat()
                        val py = (sin(a) * r).toFloat()
                        if (i == 0) shapePath.moveTo(px, py) else shapePath.lineTo(px, py)
                    }
                    shapePath.close()
                }
            }
        }

        private fun drawSingleShape(
            canvas: Canvas,
            x: Float,
            y: Float,
            radius: Float,
            rot: Float,
            shiftY: Float,
            innerPad: Float,
            outerPad: Float
        ) {
            if (shapeMode == MotionOverlayService.SHAPE_CIRCLE) {
                canvas.drawCircle(x, y + shiftY, radius + outerPad, shadowOuterPaint)
                canvas.drawCircle(x, y + shiftY, radius + innerPad, shadowInnerPaint)
                canvas.drawCircle(x, y, radius, dotPaint)
                return
            }
            canvas.save()
            canvas.translate(x, y)
            canvas.rotate(rot)

            canvas.save()
            canvas.translate(0f, shiftY)
            buildShapePath(radius + outerPad)
            canvas.drawPath(shapePath, shadowOuterPaint)
            buildShapePath(radius + innerPad)
            canvas.drawPath(shapePath, shadowInnerPaint)
            canvas.restore()

            buildShapePath(radius)
            canvas.drawPath(shapePath, dotPaint)
            canvas.restore()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return

            // Kartu preview luar
            val cardCorner = dp(18f)
            cardRect.set(0f, 0f, w, h)
            bgPaint.color = Color.argb(115, 10, 14, 22)
            canvas.drawRoundRect(cardRect, cardCorner, cardCorner, bgPaint)

            // Bezel mini HP
            val bezelCorner = dp(14f)
            bgPaint.color = Color.parseColor("#0A0D13")
            canvas.drawRoundRect(bezelRect, bezelCorner, bezelCorner, bgPaint)

            // Notch / cutout atas mini HP (visual referensi mode Tanpa Atas)
            bgPaint.color = Color.argb(215, 34, 42, 58)
            canvas.drawRoundRect(islandRect, islandRect.height() * 0.5f, islandRect.height() * 0.5f, bgPaint)

            // Layar mini HP dibagi 3 pita kontras (gelap / biru / terang)
            val screenCorner = dp(11f)
            screenClipPath.reset()
            screenClipPath.addRoundRect(
                bezelRect.left + dp(2.5f),
                bezelRect.top + dp(2.5f),
                bezelRect.right - dp(2.5f),
                bezelRect.bottom - dp(2.5f),
                screenCorner,
                screenCorner,
                Path.Direction.CW
            )

            canvas.save()
            canvas.clipPath(screenClipPath)

            // Strip atas di belakang status bar (nuansa gelap)
            bgPaint.color = swatchBgColors[0]
            canvas.drawRect(bezelRect.left, bezelRect.top, bezelRect.right, frameTop, bgPaint)

            val bandH = usableH / 3f
            for (i in 0 until 3) {
                bgPaint.color = swatchBgColors[i]
                val bTop = frameTop + i * bandH
                val bBottom = if (i == 2) bezelRect.bottom else bTop + bandH
                canvas.drawRect(bezelRect.left, bTop, bezelRect.right, bBottom, bgPaint)
            }

            // Parameter warna & ukuran titik
            val userAlpha = (opacityPercent / 100f * 255f).roundToInt().coerceIn(89, 255)
            val isDarkDot = Color.luminance(dotColor) < 0.35f
            val shadowRgb = if (isDarkDot) 255 else 0
            val rCol = Color.red(dotColor)
            val gCol = Color.green(dotColor)
            val bCol = Color.blue(dotColor)

            val padScale = sizeScale.coerceAtMost(2.5f)
            val baseMiniRadius = dp(2.05f) * sqrt(sizeScale.coerceIn(0.4f, 5.0f))
            val shapeReach = if (shapeMode == MotionOverlayService.SHAPE_CIRCLE) 1.0f else 1.24f
            val isDynamic = patternMode == MotionOverlayService.PATTERN_DYNAMIC
            val bleedMargin = dp(10f) * sizeScale.coerceAtMost(2.5f)

            val innerLeft = sterileRect.left + sterileCornerRadius
            val innerRight = sterileRect.right - sterileCornerRadius
            val innerTop = sterileRect.top + sterileCornerRadius
            val innerBottom = sterileRect.bottom - sterileCornerRadius
            val hasInnerReject = innerLeft < innerRight && innerTop < innerBottom

            val baseOriginX = originX + worldOffsetX
            val cStart = floor((frameLeft - bleedMargin - baseOriginX) / colSpacingX).toInt() - 1
            val cEnd = ceil((frameRight + bleedMargin - baseOriginX) / colSpacingX).toInt() + 1
            val rStart = floor((frameTop - bleedMargin - originY) / rowSpacingY).toInt() - 1
            val rEnd = ceil((frameBottom + bleedMargin - originY) / rowSpacingY).toInt() + 1
            val organicAmp = minOf(horizBandH * 0.18f, rowSpacingY * 0.3f)
            val midBlendW = dp(10f)

            // Clip luar layar aman (bawah notch) & pagar keras Layar Steril
            canvas.save()
            canvas.clipRect(frameLeft, frameTop, frameRight, frameBottom)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                canvas.clipOutPath(sterilePath)
            } else {
                @Suppress("DEPRECATION")
                canvas.clipPath(sterilePath, Region.Op.DIFFERENCE)
            }

            for (r in rStart..rEnd) {
                val rowClass = ((r % periodRows) + periodRows) % periodRows
                val rowShiftX = if (useStagger && (rowClass and 1) == 1) colSpacingX * 0.5f else 0f
                val baseY = originY + r * rowSpacingY

                for (c in cStart..cEnd) {
                    val colClass = ((c % periodCols) + periodCols) % periodCols
                    val seed = rowClass * 31 + colClass * 17 + 5

                    var drawX = baseOriginX + c * colSpacingX + rowShiftX
                    var drawY = baseY

                    if (!useStagger && areaMode != MotionOverlayService.AREA_SIDES) {
                        val minMidDist = minOf(
                            drawX - (frameLeft + sideBandW),
                            (frameRight - sideBandW) - drawX
                        )
                        if (minMidDist > 0f) {
                            val tMid = (minMidDist / midBlendW).coerceIn(0f, 1f)
                            val inMidX = tMid * tMid * (3f - 2f * tMid)
                            drawY += inMidX * organicAmp * sin(colClass * 1.9f + rowClass * 2.3f)
                        }
                    }

                    if (isDynamic) {
                        drawX += dp(1.2f) * sin(dynamicPhase * 0.9f + seed * 1.13f)
                        drawY += dp(1.2f) * cos(dynamicPhase * 0.85f + seed * 1.47f)
                    }

                    if (hasInnerReject &&
                        drawX > innerLeft && drawX < innerRight &&
                        drawY > innerTop && drawY < innerBottom
                    ) {
                        continue
                    }

                    val sdf = distanceToSterile(drawX, drawY)
                    if (sdf <= 0f) continue

                    val sizeJitter = if (useStagger) 1f else (0.92f + 0.12f * sin(seed * 1.7f))
                    val dynScale = if (isDynamic) (0.86f + 0.24f * sin(dynamicPhase + seed * 1.37f)) else 1f
                    val fullRadius = baseMiniRadius * sizeJitter * dynScale

                    val growDist = maxOf(innerGrowBandPx, fullRadius * shapeReach * 1.25f)
                    val tNorm = (sdf / growDist).coerceIn(0f, 1f)
                    val smoothScale = tNorm * tNorm * (3f - 2f * tNorm)
                    val roundFitScale = (sdf / (fullRadius * shapeReach)).coerceIn(0f, 1f)
                    val sterileScale = minOf(smoothScale, roundFitScale)
                    if (sterileScale <= 0.04f) continue

                    val radius = fullRadius * sterileScale
                    val alphaFactor = if (sterileScale < 0.35f) (sterileScale / 0.35f) else 1f
                    val dotAlpha = (userAlpha * alphaFactor).roundToInt().coerceIn(0, 255)
                    if (dotAlpha < 4) continue

                    val shScale = sterileScale.coerceIn(0.2f, 1f)
                    shadowOuterPaint.color = Color.argb((dotAlpha * 0.24f).toInt(), shadowRgb, shadowRgb, shadowRgb)
                    shadowInnerPaint.color = Color.argb((dotAlpha * 0.48f).toInt(), shadowRgb, shadowRgb, shadowRgb)
                    dotPaint.color = Color.argb(dotAlpha, rCol, gCol, bCol)

                    val rot = shapeAngle + if (isDynamic) seed * 18f else 0f
                    drawSingleShape(
                        canvas = canvas,
                        x = drawX,
                        y = drawY,
                        radius = radius,
                        rot = rot,
                        shiftY = dp(0.35f) * padScale * shScale,
                        innerPad = dp(0.55f) * padScale * shScale,
                        outerPad = dp(1.1f) * padScale * shScale
                    )
                }
            }
            canvas.restore()

            // Garis batas halus Layar Steril + label tengah
            canvas.save()
            canvas.clipRect(frameLeft, frameTop, frameRight, frameBottom)
            canvas.drawPath(sterilePath, sterileBorderPaint)
            canvas.restore()

            labelPaint.color = Color.argb(150, 255, 255, 255)
            labelPaint.textSize = sp(7.2f)
            labelPaint.letterSpacing = 0.14f
            labelPaint.textAlign = Paint.Align.CENTER
            val midY = frameTop + usableH * 0.5f - (labelPaint.descent() + labelPaint.ascent()) * 0.5f
            canvas.drawText("STERIL", bezelRect.centerX(), midY, labelPaint)

            // Cutout pill dirender di atas strip status bar
            bgPaint.color = Color.argb(230, 8, 11, 16)
            canvas.drawRoundRect(islandRect, islandRect.height() * 0.5f, islandRect.height() * 0.5f, bgPaint)

            canvas.restore()

            // Border luar bezel mini HP
            borderPaint.color = Color.argb(85, 255, 255, 255)
            canvas.drawRoundRect(bezelRect, bezelCorner, bezelCorner, borderPaint)

            // --- Panel info & 3 sampel kontras di kanan mini HP ---
            val infoLeft = bezelRect.right + dp(16f)
            val infoRight = w - dp(14f)
            val infoW = infoRight - infoLeft
            if (infoW > dp(60f)) {
                val (areaName, line1, line2) = when (areaMode) {
                    MotionOverlayService.AREA_SIDES -> Triple(
                        "Pinggir",
                        "Kiri & kanan penuh",
                        "atas–bawah tengah kosong"
                    )
                    MotionOverlayService.AREA_NO_TOP -> Triple(
                        "Tanpa Atas",
                        "Kiri, kanan & bawah",
                        "tengah atas dikosongkan"
                    )
                    else -> Triple(
                        "Full Sisi",
                        "Bingkai penuh 4 sisi",
                        "mengelilingi layar steril"
                    )
                }

                var cursorY = bezelRect.top + dp(12f)
                labelPaint.textAlign = Paint.Align.LEFT
                labelPaint.letterSpacing = 0.09f
                labelPaint.textSize = sp(9.5f)
                labelPaint.color = Color.argb(135, 210, 224, 245)
                canvas.drawText("PREVIEW AREA", infoLeft, cursorY, labelPaint)

                cursorY += dp(20f)
                titlePaint.textAlign = Paint.Align.LEFT
                titlePaint.textSize = sp(15f)
                titlePaint.color = Color.WHITE
                canvas.drawText(areaName, infoLeft, cursorY, titlePaint)

                cursorY += dp(16f)
                descPaint.textAlign = Paint.Align.LEFT
                descPaint.textSize = sp(10.5f)
                descPaint.color = Color.argb(165, 220, 230, 245)
                canvas.drawText(line1, infoLeft, cursorY, descPaint)
                cursorY += dp(13.5f)
                canvas.drawText(line2, infoLeft, cursorY, descPaint)

                // 3 pill sampel kontras (Gelap / Biru / Terang)
                val pillGap = dp(6f)
                val pillW = (infoW - pillGap * 2f) / 3f
                val pillH = dp(34f)
                val pillTop = cursorY + dp(14f)
                val pillCorner = dp(9f)
                val pillRadius = (dp(2.6f) * sizeScale).coerceIn(dp(1.8f), pillH * 0.29f)

                shadowOuterPaint.color = Color.argb((userAlpha * 0.24f).toInt(), shadowRgb, shadowRgb, shadowRgb)
                shadowInnerPaint.color = Color.argb((userAlpha * 0.48f).toInt(), shadowRgb, shadowRgb, shadowRgb)
                dotPaint.color = Color.argb(userAlpha, rCol, gCol, bCol)

                for (i in 0 until 3) {
                    val pLeft = infoLeft + i * (pillW + pillGap)
                    pillRect.set(pLeft, pillTop, pLeft + pillW, pillTop + pillH)
                    pillClipPath.reset()
                    pillClipPath.addRoundRect(pillRect, pillCorner, pillCorner, Path.Direction.CW)

                    canvas.save()
                    canvas.clipPath(pillClipPath)
                    bgPaint.color = swatchBgColors[i]
                    canvas.drawRect(pillRect, bgPaint)
                    drawSingleShape(
                        canvas = canvas,
                        x = pillRect.centerX(),
                        y = pillRect.centerY(),
                        radius = pillRadius,
                        rot = shapeAngle,
                        shiftY = dp(0.55f) * padScale,
                        innerPad = dp(0.9f) * padScale,
                        outerPad = dp(1.9f) * padScale
                    )
                    canvas.restore()

                    borderPaint.color = Color.argb(46, 255, 255, 255)
                    canvas.drawRoundRect(pillRect, pillCorner, pillCorner, borderPaint)
                }

                // Tombol indikator interaktif di bawah
                val ctaH = dp(24f)
                val ctaBottom = bezelRect.bottom - dp(2f)
                val ctaTop = ctaBottom - ctaH
                ctaRect.set(infoLeft, ctaTop, infoRight, ctaBottom)

                bgPaint.color = if (isDemoRunning) {
                    Color.parseColor("#2F80ED")
                } else {
                    Color.argb(30, 47, 128, 237)
                }
                borderPaint.color = if (isDemoRunning) {
                    Color.argb(120, 255, 255, 255)
                } else {
                    Color.argb(95, 100, 168, 255)
                }
                canvas.drawRoundRect(ctaRect, ctaH * 0.5f, ctaH * 0.5f, bgPaint)
                canvas.drawRoundRect(ctaRect, ctaH * 0.5f, ctaH * 0.5f, borderPaint)

                labelPaint.textAlign = Paint.Align.CENTER
                labelPaint.letterSpacing = 0.01f
                labelPaint.textSize = sp(10f)
                labelPaint.color = if (isDemoRunning) Color.WHITE else Color.parseColor("#8BC0FF")
                val ctaText = if (isDemoRunning) "Simulasi belok aktif…" else "Ketuk untuk tes belok"
                val ctaTextY = ctaRect.centerY() - (labelPaint.descent() + labelPaint.ascent()) * 0.5f
                canvas.drawText(ctaText, ctaRect.centerX(), ctaTextY, labelPaint)
            }

            // Border luar kartu preview
            val half = borderPaint.strokeWidth / 2f
            cardRect.set(half, half, w - half, h - half)
            borderPaint.color = Color.argb(46, 255, 255, 255)
            canvas.drawRoundRect(cardRect, cardCorner, cardCorner, borderPaint)
        }
    }
}
