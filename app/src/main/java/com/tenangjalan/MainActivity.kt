package com.tenangjalan

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

class MainActivity : Activity() {

    companion object {
        const val PREFS_NAME = MotionConfig.PREFS_NAME
        const val ACTION_UPDATE_STYLE = MotionConfig.ACTION_UPDATE_STYLE
        const val KEY_SERVICE_ENABLED = MotionConfig.KEY_SERVICE_ENABLED
        const val KEY_PAUSED = MotionConfig.KEY_PAUSED
        const val KEY_COLOR = MotionConfig.KEY_COLOR
        const val KEY_OPACITY = MotionConfig.KEY_OPACITY
        const val KEY_SIZE = MotionConfig.KEY_SIZE
        const val KEY_SENSITIVITY = MotionConfig.KEY_SENSITIVITY
        const val KEY_PRESET = MotionConfig.KEY_PRESET
        const val KEY_PATTERN = MotionConfig.KEY_PATTERN
        const val KEY_AREA_MODE = MotionConfig.KEY_AREA_MODE
        const val KEY_DENSITY = MotionConfig.KEY_DENSITY
        const val KEY_SPREAD_PERCENT = MotionConfig.KEY_SPREAD_PERCENT
        const val KEY_SHAPE = MotionConfig.KEY_SHAPE
        const val KEY_SMART_PAUSE = MotionConfig.KEY_SMART_PAUSE
        const val KEY_AUTO_START = MotionConfig.KEY_AUTO_START

        private const val ACTION_START_SERVICE = "com.tenangjalan.ACTION_START_SERVICE"
        private const val REQ_NOTIF = 1002
        private const val REQ_LOCATION = 1003
        private const val DRAG_SAVE_THROTTLE_MS = 45L

        // Palette UI dark minimalist agar warna dot (termasuk putih) langsung kontras
        private const val COL_BG = 0xFF0B111A.toInt()
        private const val COL_CARD = 0xFF131C2B.toInt()
        private const val COL_CARD_STROKE = 0xFF233147.toInt()
        private const val COL_TEXT_PRIMARY = 0xFFF1F5F9.toInt()
        private const val COL_TEXT_MUTED = 0xFF94A3B8.toInt()
        private const val COL_ACCENT = 0xFF38BDF8.toInt()
        private const val COL_ACCENT_SOFT = 0xFF16324A.toInt()
        private const val COL_GREEN = 0xFF34D399.toInt()
        private const val COL_AMBER = 0xFFFBBF24.toInt()
        private const val COL_RED = 0xFFF87171.toInt()
        private const val COL_CHIP_IDLE = 0xFF1B273A.toInt()

        @Volatile
        var isRunning: Boolean = false

        @Volatile
        var isPaused: Boolean = false
    }

    private lateinit var prefs: SharedPreferences
    private val uiHandler = Handler(Looper.getMainLooper())
    private var suppressCallbacks = false
    private var lastDragSaveMs = 0L
    private var hexRgbExpanded = false

    // State aktif (sinkron dengan MotionConfig)
    private var dotColor = Color.WHITE
    private var dotHue = 0f
    private var dotSat = 0f
    private var dotVal = 1f
    private var opacity = MotionConfig.DEFAULT_OPACITY
    private var dotSize = MotionConfig.DEFAULT_DOT_SIZE
    private var sensitivity = MotionConfig.DEFAULT_SENSITIVITY
    private var preset = MotionConfig.PRESET_CAR_MOTO
    private var pattern = MotionConfig.PATTERN_RAINDROP
    private var areaMode = MotionConfig.AREA_FULL
    private var densityMode = MotionConfig.DENSITY_NORMAL
    private var spreadPercent = MotionConfig.DEFAULT_SPREAD
    private var shapeMode = MotionConfig.SHAPE_CIRCLE
    private var extrudeEnabled = false
    private var extrudeMode = MotionConfig.EXTRUDE_MODE_IMPULSE
    private var extrudeStyle = MotionConfig.EXTRUDE_STYLE_SOLID
    private var extrudeLength = MotionConfig.DEFAULT_EXTRUDE_LENGTH
    private var extrudeThickness = MotionConfig.DEFAULT_EXTRUDE_THICKNESS
    private var extrudeIntensity = MotionConfig.DEFAULT_EXTRUDE_INTENSITY
    private var smartPauseEnabled = true
    private var autoStartEnabled = false

    // Header & service controls
    private lateinit var statusBadge: TextView
    private lateinit var overlayWarnCard: LinearLayout
    private lateinit var btnPrimary: Button
    private lateinit var btnPause: Button
    private lateinit var previewView: LivePreviewView
    private lateinit var profileDescText: TextView

    // Chip maps
    private val presetChips = LinkedHashMap<String, TextView>()
    private val patternChips = LinkedHashMap<String, TextView>()
    private val areaChips = LinkedHashMap<String, TextView>()
    private val densityChips = LinkedHashMap<String, TextView>()
    private val shapeChips = LinkedHashMap<String, TextView>()
    private val extrudeModeChips = LinkedHashMap<String, TextView>()
    private val extrudeStyleChips = LinkedHashMap<String, TextView>()

    // Color controls (Kotak Spektrum 2D + Kecerahan + expandable Hex/RGB)
    private lateinit var colorSwatchBox: View
    private lateinit var colorHexText: TextView
    private lateinit var spectrumView: ColorSpectrumView
    private lateinit var brightnessSeek: SeekBar
    private lateinit var brightnessValText: TextView
    private lateinit var brightnessTrackView: View
    private lateinit var brightnessGradient: GradientDrawable
    private val brightnessColors = intArrayOf(Color.BLACK, Color.WHITE)
    private lateinit var btnToggleHexRgb: TextView
    private lateinit var rgbSummaryText: TextView
    private lateinit var hexRgbPanel: LinearLayout
    private lateinit var hexInput: EditText
    private lateinit var rInput: EditText
    private lateinit var gInput: EditText
    private lateinit var bInput: EditText

    // Core sliders
    private lateinit var opacitySlider: SliderRow
    private lateinit var sizeSlider: SliderRow
    private lateinit var sensitivitySlider: SliderRow
    private lateinit var spreadSlider: SliderRow

    // Extrude controls
    private lateinit var extrudeSwitch: Switch
    private lateinit var extrudeDetailsBox: LinearLayout
    private lateinit var extrudeLenSlider: SliderRow
    private lateinit var extrudeThickSlider: SliderRow
    private lateinit var extrudeIntSlider: SliderRow

    // Smart controls
    private lateinit var smartPauseSwitch: Switch
    private lateinit var autoStartSwitch: Switch

    private data class SliderRow(
        val container: LinearLayout,
        val seekBar: SeekBar,
        val valueText: TextView
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = getSharedPreferences(MotionConfig.PREFS_NAME, Context.MODE_PRIVATE)
        setupSystemBars()
        loadStateFromPrefs()
        setContentView(buildUi())
        applyStateToUi()
        updateServiceUi()
    }

    override fun onResume() {
        super.onResume()
        loadStateFromPrefs()
        applyStateToUi()
        updateServiceUi()
        if (::previewView.isInitialized) previewView.startAnimation()
    }

    override fun onPause() {
        super.onPause()
        if (::previewView.isInitialized) previewView.stopAnimation()
    }

    override fun onDestroy() {
        super.onDestroy()
        uiHandler.removeCallbacksAndMessages(null)
        if (::previewView.isInitialized) previewView.stopAnimation()
    }

    private fun setupSystemBars() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.setDecorFitsSystemWindows(false)
        }
        if (Build.VERSION.SDK_INT < 35) {
            @Suppress("DEPRECATION")
            window.statusBarColor = COL_BG
            @Suppress("DEPRECATION")
            window.navigationBarColor = COL_BG
        }
    }

    private fun loadStateFromPrefs() {
        val s = MotionConfig.loadSettings(this)
        dotColor = s.dotColor
        dotHue = s.dotHue
        dotSat = s.dotSat
        dotVal = s.dotVal
        opacity = s.opacity
        dotSize = s.size
        sensitivity = s.sensitivity
        preset = s.preset
        pattern = s.pattern
        areaMode = s.areaMode
        densityMode = s.density
        spreadPercent = s.spreadPercent
        shapeMode = s.shape
        extrudeEnabled = s.extrudeEnabled
        extrudeMode = s.extrudeMode
        extrudeStyle = s.extrudeStyle
        extrudeLength = s.extrudeLength
        extrudeThickness = s.extrudeThickness
        extrudeIntensity = s.extrudeIntensity
        smartPauseEnabled = s.smartPauseEnabled
        autoStartEnabled = s.autoStartEnabled
    }

    private fun saveAndNotify(markCustom: Boolean = false) {
        if (markCustom && preset != MotionConfig.PRESET_CUSTOM) {
            preset = MotionConfig.PRESET_CUSTOM
            refreshChipStyles()
            updateProfileDescription()
        }
        prefs.edit()
            .putInt(MotionConfig.KEY_COLOR, dotColor)
            .putFloat(MotionConfig.KEY_DOT_HUE, dotHue)
            .putFloat(MotionConfig.KEY_DOT_SAT, dotSat)
            .putFloat(MotionConfig.KEY_DOT_VAL, dotVal)
            .putInt(MotionConfig.KEY_OPACITY, opacity)
            .putInt(MotionConfig.KEY_SIZE, dotSize)
            .putInt(MotionConfig.KEY_SENSITIVITY, sensitivity)
            .putString(MotionConfig.KEY_PRESET, preset)
            .putString(MotionConfig.KEY_PATTERN, pattern)
            .putString(MotionConfig.KEY_AREA_MODE, areaMode)
            .putString(MotionConfig.KEY_DENSITY, densityMode)
            .putInt(MotionConfig.KEY_SPREAD_PERCENT, spreadPercent)
            .putString(MotionConfig.KEY_SHAPE, shapeMode)
            .putBoolean(MotionConfig.KEY_EXTRUDE_ENABLED, extrudeEnabled)
            .putString(MotionConfig.KEY_EXTRUDE_MODE, extrudeMode)
            .putString(MotionConfig.KEY_EXTRUDE_STYLE, extrudeStyle)
            .putInt(MotionConfig.KEY_EXTRUDE_LENGTH, extrudeLength)
            .putInt(MotionConfig.KEY_EXTRUDE_THICKNESS, extrudeThickness)
            .putInt(MotionConfig.KEY_EXTRUDE_INTENSITY, extrudeIntensity)
            .putBoolean(MotionConfig.KEY_SMART_PAUSE, smartPauseEnabled)
            .putBoolean(MotionConfig.KEY_AUTO_START, autoStartEnabled)
            .apply()

        pushToPreview()
        broadcastStyleUpdate()
    }

    private fun broadcastStyleUpdate() {
        val intent = Intent(MotionConfig.ACTION_UPDATE_STYLE).apply {
            setPackage(packageName)
        }
        sendBroadcast(intent)
    }

    private fun applyVehicleProfile(profileId: String) {
        val p = MotionConfig.profileById(profileId) ?: return
        preset = p.id
        opacity = p.opacity
        dotSize = p.size
        sensitivity = p.sensitivity
        spreadPercent = p.spreadPercent
        areaMode = p.areaMode
        densityMode = p.densityMode
        extrudeEnabled = p.extrudeEnabled
        extrudeStyle = p.extrudeStyle
        extrudeMode = p.extrudeMode
        extrudeLength = p.extrudeLength
        extrudeThickness = p.extrudeThickness
        extrudeIntensity = p.extrudeIntensity

        applyStateToUi()
        saveAndNotify(markCustom = false)
    }

    private fun buildUi(): View {
        val scroll = ScrollView(this).apply {
            setBackgroundColor(COL_BG)
            isVerticalScrollBarEnabled = false
            clipToPadding = false
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(28))
        }

        // Safe WindowInsets handling (anti-crash API 26–36)
        scroll.setOnApplyWindowInsetsListener { v, insets ->
            val pad = extractSafeInsets(insets)
            v.setPadding(pad[0], pad[1], pad[2], pad[3])
            insets
        }

        // 1. Header
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, dp(12))
        }
        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        titleCol.addView(TextView(this).apply {
            text = "TenangdiJalan"
            setTextColor(COL_TEXT_PRIMARY)
            textSize = 22f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        })
        titleCol.addView(TextView(this).apply {
            text = "Motion cues tepi layar biar perjalanan tetap tenang"
            setTextColor(COL_TEXT_MUTED)
            textSize = 12.5f
            setPadding(0, dp(2), 0, 0)
        })
        statusBadge = TextView(this).apply {
            text = "Nonaktif"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(12), dp(6), dp(12), dp(6))
        }
        header.addView(titleCol)
        header.addView(statusBadge)
        root.addView(header)

        // 2. Peringatan izin overlay
        overlayWarnCard = createCard().apply {
            visibility = View.GONE
            background = roundRect(0xFF2B1C14.toInt(), 14f, 0xFF7C3A1D.toInt())
        }
        overlayWarnCard.addView(TextView(this).apply {
            text = "Izin tampil di atas aplikasi lain belum aktif."
            setTextColor(0xFFFED7AA.toInt())
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
        })
        overlayWarnCard.addView(TextView(this).apply {
            text = "Aktifkan izin overlay supaya titik gerak bisa muncul di atas maps atau sosmed."
            setTextColor(0xFFFDBA74.toInt())
            textSize = 12f
            setPadding(0, dp(4), 0, dp(10))
        })
        overlayWarnCard.addView(createButton("Izinkan Overlay", COL_AMBER, 0xFF1F1302.toInt()) {
            val uri = Uri.parse("package:$packageName")
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, uri))
        })
        root.addView(overlayWarnCard, bottomGap(12))

        // 3. Tombol kontrol utama + Live Preview
        val heroCard = createCard()
        previewView = LivePreviewView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(118)
            ).apply { bottomMargin = dp(12) }
        }
        heroCard.addView(previewView)

        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        btnPrimary = createButton("Aktifkan", COL_ACCENT, 0xFF061523.toInt()) {
            onPrimaryAction()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        btnPause = createButton("Jeda", COL_CHIP_IDLE, COL_TEXT_PRIMARY) {
            onPauseToggleAction()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                leftMargin = dp(10)
            }
            visibility = View.GONE
        }
        btnRow.addView(btnPrimary)
        btnRow.addView(btnPause)
        heroCard.addView(btnRow)
        root.addView(heroCard, bottomGap(12))

        // 4. Profil Kendaraan (3 + Kustom)
        val profileCard = createCard()
        profileCard.addView(sectionTitle("Profil Kendaraan"))
        val profileItems = MotionConfig.vehicleProfiles.map { it.id to it.label } +
            listOf(MotionConfig.PRESET_CUSTOM to "Kustom")
        profileCard.addView(buildChipRow(profileItems, presetChips) { chosen ->
            if (chosen == MotionConfig.PRESET_CUSTOM) {
                preset = MotionConfig.PRESET_CUSTOM
                refreshChipStyles()
                updateProfileDescription()
                saveAndNotify(markCustom = false)
            } else {
                applyVehicleProfile(chosen)
            }
        })
        profileDescText = TextView(this).apply {
            setTextColor(COL_TEXT_MUTED)
            textSize = 12f
            setPadding(0, dp(8), 0, 0)
        }
        profileCard.addView(profileDescText)
        root.addView(profileCard, bottomGap(12))

        // 5. Pola, Area, Jumlah & Bentuk
        val layoutCard = createCard()
        layoutCard.addView(sectionTitle("Pola & Sebaran"))

        layoutCard.addView(subLabel("Pola Gerak"))
        layoutCard.addView(buildChipRow(
            listOf(
                MotionConfig.PATTERN_RAINDROP to "Rintik",
                MotionConfig.PATTERN_DYNAMIC to "Dynamic"
            ),
            patternChips
        ) { chosen ->
            pattern = chosen
            refreshChipStyles()
            saveAndNotify(markCustom = false)
        })

        layoutCard.addView(subLabel("Area Dot"))
        layoutCard.addView(buildChipRow(
            listOf(
                MotionConfig.AREA_FULL to "Full Sisi",
                MotionConfig.AREA_SIDES to "Pinggir"
            ),
            areaChips
        ) { chosen ->
            areaMode = chosen
            refreshChipStyles()
            saveAndNotify(markCustom = true)
        })

        layoutCard.addView(subLabel("Jumlah Titik"))
        layoutCard.addView(buildChipRow(
            listOf(
                MotionConfig.DENSITY_LOW to "Sedikit",
                MotionConfig.DENSITY_NORMAL to "Normal",
                MotionConfig.DENSITY_HIGH to "Banyak"
            ),
            densityChips
        ) { chosen ->
            densityMode = chosen
            refreshChipStyles()
            saveAndNotify(markCustom = true)
        })

        layoutCard.addView(subLabel("Bentuk Titik"))
        layoutCard.addView(buildChipRow(
            listOf(
                MotionConfig.SHAPE_CIRCLE to "Bulat",
                MotionConfig.SHAPE_SQUARE to "Kotak",
                MotionConfig.SHAPE_TRIANGLE to "Segitiga",
                MotionConfig.SHAPE_DIAMOND to "Wajik",
                MotionConfig.SHAPE_STAR to "Bintang"
            ),
            shapeChips
        ) { chosen ->
            shapeMode = chosen
            refreshChipStyles()
            saveAndNotify(markCustom = false)
        })

        opacitySlider = addSlider(
            layoutCard, "Transparansi", MotionConfig.MIN_OPACITY, MotionConfig.MAX_OPACITY, "%"
        ) { v ->
            opacity = v
            saveAndNotify(markCustom = true)
        }
        sizeSlider = addSlider(
            layoutCard, "Ukuran Titik", MotionConfig.MIN_DOT_SIZE, MotionConfig.MAX_DOT_SIZE, "%"
        ) { v ->
            dotSize = v
            saveAndNotify(markCustom = true)
        }
        sensitivitySlider = addSlider(
            layoutCard, "Sensitivitas", MotionConfig.MIN_SENSITIVITY, MotionConfig.MAX_SENSITIVITY, "%"
        ) { v ->
            sensitivity = v
            saveAndNotify(markCustom = true)
        }
        spreadSlider = addSlider(
            layoutCard, "Sebaran Tepi", MotionConfig.MIN_SPREAD, MotionConfig.MAX_SPREAD, "%"
        ) { v ->
            spreadPercent = v
            saveAndNotify(markCustom = true)
        }
        root.addView(layoutCard, bottomGap(12))

        // 6. Warna Titik (Swatch + Kotak Spektrum 2D + Kecerahan + expandable Hex/RGB)
        root.addView(buildColorCard(), bottomGap(12))

        // 7. Jejak Gerak / Running Extrude
        val extrudeCard = createCard()
        val extSwitchRow = createSwitchRow(
            "Jejak Gerak (Extrude)",
            "Ekor halus 120Hz mengikuti arah sentakan atau kecepatan"
        ) { checked ->
            extrudeEnabled = checked
            extrudeDetailsBox.visibility = if (checked) View.VISIBLE else View.GONE
            saveAndNotify(markCustom = true)
        }
        extrudeSwitch = extSwitchRow.second
        extrudeCard.addView(extSwitchRow.first)

        extrudeDetailsBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(6), 0, 0)
        }
        extrudeDetailsBox.addView(subLabel("Pemicu"))
        extrudeDetailsBox.addView(buildChipRow(
            listOf(
                MotionConfig.EXTRUDE_MODE_IMPULSE to "Sentakan",
                MotionConfig.EXTRUDE_MODE_SPEED to "Kecepatan"
            ),
            extrudeModeChips
        ) { chosen ->
            extrudeMode = chosen
            refreshChipStyles()
            saveAndNotify(markCustom = true)
        })

        extrudeDetailsBox.addView(subLabel("Gaya Ekor"))
        extrudeDetailsBox.addView(buildChipRow(
            listOf(
                MotionConfig.EXTRUDE_STYLE_SOLID to "Solid",
                MotionConfig.EXTRUDE_STYLE_DASHED to "Putus-putus"
            ),
            extrudeStyleChips
        ) { chosen ->
            extrudeStyle = chosen
            refreshChipStyles()
            saveAndNotify(markCustom = true)
        })

        extrudeLenSlider = addSlider(
            extrudeDetailsBox, "Panjang Ekor", MotionConfig.MIN_EXTRUDE_LENGTH, MotionConfig.MAX_EXTRUDE_LENGTH, "%"
        ) { v ->
            extrudeLength = v
            saveAndNotify(markCustom = true)
        }
        extrudeThickSlider = addSlider(
            extrudeDetailsBox, "Ketebalan Ekor", MotionConfig.MIN_EXTRUDE_THICKNESS, MotionConfig.MAX_EXTRUDE_THICKNESS, "%"
        ) { v ->
            extrudeThickness = v
            saveAndNotify(markCustom = true)
        }
        extrudeIntSlider = addSlider(
            extrudeDetailsBox, "Intensitas Ekor", MotionConfig.MIN_EXTRUDE_INTENSITY, MotionConfig.MAX_EXTRUDE_INTENSITY, "%"
        ) { v ->
            extrudeIntensity = v
            saveAndNotify(markCustom = true)
        }
        extrudeCard.addView(extrudeDetailsBox)
        root.addView(extrudeCard, bottomGap(12))

        // 8. Penghematan Daya & Otomatis
        val smartCard = createCard()
        smartCard.addView(sectionTitle("Pintar & Baterai"))

        val spRow = createSwitchRow(
            "Smart Pause",
            "Redup setelah 3 menit diam, mati otomatis di 15 menit"
        ) { checked ->
            smartPauseEnabled = checked
            saveAndNotify(markCustom = false)
        }
        smartPauseSwitch = spRow.second
        smartCard.addView(spRow.first)

        val divider = View(this).apply {
            setBackgroundColor(COL_CARD_STROKE)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(1)
            ).apply {
                topMargin = dp(10)
                bottomMargin = dp(10)
            }
        }
        smartCard.addView(divider)

        val asRow = createSwitchRow(
            "Auto-Start Kendaraan (GPS)",
            "Otomatis lanjut saat kecepatan ≥ 10 km/jam"
        ) { checked ->
            if (checked && !hasLocationPermission()) {
                requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION), REQ_LOCATION)
                return@createSwitchRow
            }
            autoStartEnabled = checked
            saveAndNotify(markCustom = false)
        }
        autoStartSwitch = asRow.second
        smartCard.addView(asRow.first)

        root.addView(smartCard)

        scroll.addView(root)
        return scroll
    }

    private fun buildColorCard(): LinearLayout {
        val colorCard = createCard()

        // Header warna + badge hex + preview bulat
        val colorHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(8))
        }
        colorHeader.addView(sectionTitle("Warna Titik").apply {
            setPadding(0, 0, 0, 0)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        colorHexText = TextView(this).apply {
            text = "#FFFFFF"
            setTextColor(COL_TEXT_MUTED)
            textSize = 12f
            typeface = Typeface.MONOSPACE
            setPadding(0, 0, dp(8), 0)
        }
        colorSwatchBox = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(26), dp(26))
        }
        colorHeader.addView(colorHexText)
        colorHeader.addView(colorSwatchBox)
        colorCard.addView(colorHeader)

        // Swatch cepat
        val quickRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, dp(10))
        }
        val swatches = listOf(
            Color.WHITE,
            0xFFFFD43B.toInt(),
            0xFF4DD0E1.toInt(),
            0xFF69F0AE.toInt(),
            0xFFFF9E44.toInt(),
            0xFF1A1A1A.toInt()
        )
        for (c in swatches) {
            val dot = View(this).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(c)
                    setStroke(dp(1), COL_CARD_STROKE)
                }
                layoutParams = LinearLayout.LayoutParams(dp(30), dp(30)).apply {
                    rightMargin = dp(10)
                }
                setOnClickListener {
                    val hsv = FloatArray(3)
                    Color.colorToHSV(c, hsv)
                    dotHue = hsv[0]
                    dotSat = hsv[1]
                    dotVal = hsv[2]
                    dotColor = c
                    syncColorControls(forceTextSync = true)
                    saveAndNotify(markCustom = false)
                }
            }
            quickRow.addView(dot)
        }
        colorCard.addView(quickRow)

        // Kotak Spektrum 2D: X = Hue (0°–360°), Y = Saturasi (100% atas -> 0% bawah)
        spectrumView = ColorSpectrumView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(168)
            )
            onPick = { h, s, isFinal ->
                dotHue = h
                dotSat = s
                dotColor = Color.HSVToColor(floatArrayOf(dotHue, dotSat, dotVal))
                updateColorBadge()
                updateBrightnessTrack()
                syncHexRgbInputs(force = true)
                pushToPreview()
                val now = SystemClock.uptimeMillis()
                if (isFinal || now - lastDragSaveMs >= DRAG_SAVE_THROTTLE_MS) {
                    lastDragSaveMs = now
                    saveAndNotify(markCustom = false)
                }
            }
        }
        colorCard.addView(spectrumView)

        colorCard.addView(TextView(this).apply {
            text = "Geser di kotak untuk pilih warna · turun ke bawah untuk putih/netral"
            setTextColor(COL_TEXT_MUTED)
            textSize = 11f
            setPadding(0, dp(4), 0, dp(10))
        })

        // Slider Kecerahan dengan gradasi live #000000 -> warna terpilih
        val valHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        valHeader.addView(TextView(this).apply {
            text = "Kecerahan"
            setTextColor(COL_TEXT_PRIMARY)
            textSize = 13f
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        brightnessValText = TextView(this).apply {
            text = "100%"
            setTextColor(COL_ACCENT)
            textSize = 12.5f
            typeface = Typeface.MONOSPACE
        }
        valHeader.addView(brightnessValText)
        colorCard.addView(valHeader)

        val trackFrame = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(36)
            ).apply { topMargin = dp(2) }
        }
        brightnessGradient = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, brightnessColors).apply {
            cornerRadius = dpf(999f)
            setStroke(dp(1), COL_CARD_STROKE)
        }
        brightnessTrackView = View(this).apply {
            background = brightnessGradient
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(14),
                Gravity.CENTER_VERTICAL
            ).apply {
                leftMargin = dp(10)
                rightMargin = dp(10)
            }
        }
        val thumbDrawable = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setSize(dp(20), dp(20))
            setColor(Color.WHITE)
            setStroke(dp(2), COL_BG)
        }
        brightnessSeek = SeekBar(this).apply {
            max = 100
            progress = 100
            progressDrawable = ColorDrawable(Color.TRANSPARENT)
            thumb = thumbDrawable
            thumbOffset = 0
            splitTrack = false
            setPadding(dp(10), 0, dp(10), 0)
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                    brightnessValText.text = "$progress%"
                    if (!suppressCallbacks && fromUser) {
                        dotVal = progress / 100f
                        dotColor = Color.HSVToColor(floatArrayOf(dotHue, dotSat, dotVal))
                        spectrumView.setValue(dotVal)
                        updateColorBadge()
                        syncHexRgbInputs(force = true)
                        pushToPreview()
                        val now = SystemClock.uptimeMillis()
                        if (now - lastDragSaveMs >= DRAG_SAVE_THROTTLE_MS) {
                            lastDragSaveMs = now
                            saveAndNotify(markCustom = false)
                        }
                    }
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {
                    if (!suppressCallbacks) saveAndNotify(markCustom = false)
                }
            })
        }
        trackFrame.addView(brightnessTrackView)
        trackFrame.addView(brightnessSeek)
        colorCard.addView(trackFrame)

        // Tombol expandable Hex / RGB
        val toggleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10), 0, 0)
        }
        btnToggleHexRgb = TextView(this).apply {
            text = "Hex / RGB ▾"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(COL_ACCENT)
            background = roundRect(COL_CHIP_IDLE, 999f, COL_CARD_STROKE)
            setPadding(dp(12), dp(6), dp(12), dp(6))
            setOnClickListener {
                hexRgbExpanded = !hexRgbExpanded
                hexRgbPanel.visibility = if (hexRgbExpanded) View.VISIBLE else View.GONE
                btnToggleHexRgb.text = if (hexRgbExpanded) "Hex / RGB ▴" else "Hex / RGB ▾"
                if (hexRgbExpanded) syncHexRgbInputs(force = true)
            }
        }
        rgbSummaryText = TextView(this).apply {
            text = "RGB 255, 255, 255"
            setTextColor(COL_TEXT_MUTED)
            textSize = 11.5f
            typeface = Typeface.MONOSPACE
            gravity = Gravity.END
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        toggleRow.addView(btnToggleHexRgb)
        toggleRow.addView(rgbSummaryText)
        colorCard.addView(toggleRow)

        // Panel expandable Hex / RGB
        hexRgbPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            background = roundRect(0xFF0E1624.toInt(), 12f, COL_CARD_STROKE)
            setPadding(dp(12), dp(12), dp(12), dp(12))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        }

        // Baris input Hex
        val hexRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        hexRow.addView(TextView(this).apply {
            text = "HEX  #"
            setTextColor(COL_TEXT_MUTED)
            textSize = 12f
            typeface = Typeface.MONOSPACE
            setPadding(0, 0, dp(6), 0)
        })
        val hexFilter = InputFilter { source, start, end, _, _, _ ->
            for (i in start until end) {
                val ch = source[i]
                val ok = (ch in '0'..'9') || (ch in 'a'..'f') || (ch in 'A'..'F')
                if (!ok) return@InputFilter ""
            }
            null
        }
        hexInput = createCodeEditText(
            hint = "FFFFFF",
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS,
            filters = arrayOf(hexFilter, InputFilter.LengthFilter(6))
        ).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                rightMargin = dp(8)
            }
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_DONE) {
                    applyHexInput()
                    true
                } else {
                    false
                }
            }
        }
        val btnApplyHex = createSmallActionButton("Pakai") { applyHexInput() }
        hexRow.addView(hexInput)
        hexRow.addView(btnApplyHex)
        hexRgbPanel.addView(hexRow)

        // Baris input RGB
        val rgbRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10), 0, 0)
        }
        rInput = createRgbInput()
        gInput = createRgbInput()
        bInput = createRgbInput()
        rgbRow.addView(wrapChannel("R", rInput))
        rgbRow.addView(wrapChannel("G", gInput))
        rgbRow.addView(wrapChannel("B", bInput))
        rgbRow.addView(createSmallActionButton("Set") { applyRgbInput() })
        hexRgbPanel.addView(rgbRow)

        colorCard.addView(hexRgbPanel)
        return colorCard
    }

    private fun createCodeEditText(
        hint: String,
        inputType: Int,
        filters: Array<InputFilter>
    ): EditText = EditText(this).apply {
        this.hint = hint
        setHintTextColor(0xFF55657D.toInt())
        setTextColor(COL_TEXT_PRIMARY)
        textSize = 13f
        typeface = Typeface.MONOSPACE
        setSingleLine(true)
        this.inputType = inputType
        this.filters = filters
        imeOptions = EditorInfo.IME_ACTION_DONE
        background = roundRect(COL_CHIP_IDLE, 8f, COL_CARD_STROKE)
        setPadding(dp(10), dp(7), dp(10), dp(7))
    }

    private fun createRgbInput(): EditText = createCodeEditText(
        hint = "255",
        inputType = InputType.TYPE_CLASS_NUMBER,
        filters = arrayOf(InputFilter.LengthFilter(3))
    ).apply {
        gravity = Gravity.CENTER
        setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                applyRgbInput()
                true
            } else {
                false
            }
        }
    }

    private fun wrapChannel(label: String, input: EditText): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            rightMargin = dp(6)
        }
        addView(TextView(this@MainActivity).apply {
            text = label
            setTextColor(COL_TEXT_MUTED)
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 0, dp(4), 0)
        })
        input.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        addView(input)
    }

    private fun createSmallActionButton(label: String, onClick: () -> Unit): TextView = TextView(this).apply {
        text = label
        textSize = 12f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(0xFF061523.toInt())
        background = roundRect(COL_ACCENT, 8f)
        setPadding(dp(12), dp(7), dp(12), dp(7))
        setOnClickListener { onClick() }
    }

    private fun applyHexInput() {
        val raw = hexInput.text?.toString()?.trim()?.removePrefix("#")?.uppercase() ?: ""
        val expanded = when {
            raw.length == 3 && raw.all { it in '0'..'9' || it in 'A'..'F' } ->
                "${raw[0]}${raw[0]}${raw[1]}${raw[1]}${raw[2]}${raw[2]}"
            raw.length == 6 && raw.all { it in '0'..'9' || it in 'A'..'F' } -> raw
            else -> {
                Toast.makeText(this, "Format HEX harus 3 atau 6 karakter (mis. 38BDF8)", Toast.LENGTH_SHORT).show()
                return
            }
        }
        val parsed = Color.parseColor("#$expanded")
        applyExactColor(parsed)
        hideKeyboardAndClearFocus()
    }

    private fun applyRgbInput() {
        val r = rInput.text?.toString()?.trim()?.toIntOrNull()
        val g = gInput.text?.toString()?.trim()?.toIntOrNull()
        val b = bInput.text?.toString()?.trim()?.toIntOrNull()
        if (r == null || g == null || b == null) {
            Toast.makeText(this, "Isi angka R, G, B antara 0 sampai 255", Toast.LENGTH_SHORT).show()
            return
        }
        applyExactColor(Color.rgb(r.coerceIn(0, 255), g.coerceIn(0, 255), b.coerceIn(0, 255)))
        hideKeyboardAndClearFocus()
    }

    private fun applyExactColor(color: Int) {
        val hsv = FloatArray(3)
        Color.colorToHSV(color, hsv)
        dotHue = hsv[0]
        dotSat = hsv[1]
        dotVal = hsv[2]
        dotColor = color
        syncColorControls(forceTextSync = true)
        saveAndNotify(markCustom = false)
    }

    private fun hideKeyboardAndClearFocus() {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        currentFocus?.let { focused ->
            imm?.hideSoftInputFromWindow(focused.windowToken, 0)
            focused.clearFocus()
        }
    }

    private fun extractSafeInsets(insets: WindowInsets): IntArray {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bars = insets.getInsets(
                WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
            )
            intArrayOf(bars.left, bars.top, bars.right, bars.bottom)
        } else {
            @Suppress("DEPRECATION")
            intArrayOf(
                insets.systemWindowInsetLeft,
                insets.systemWindowInsetTop,
                insets.systemWindowInsetRight,
                insets.systemWindowInsetBottom
            )
        }
    }

    private fun applyStateToUi() {
        suppressCallbacks = true

        setSlider(opacitySlider, MotionConfig.MIN_OPACITY, MotionConfig.MAX_OPACITY, opacity, "%")
        setSlider(sizeSlider, MotionConfig.MIN_DOT_SIZE, MotionConfig.MAX_DOT_SIZE, dotSize, "%")
        setSlider(sensitivitySlider, MotionConfig.MIN_SENSITIVITY, MotionConfig.MAX_SENSITIVITY, sensitivity, "%")
        setSlider(spreadSlider, MotionConfig.MIN_SPREAD, MotionConfig.MAX_SPREAD, spreadPercent, "%")

        syncColorControls(forceTextSync = true)

        extrudeSwitch.isChecked = extrudeEnabled
        extrudeDetailsBox.visibility = if (extrudeEnabled) View.VISIBLE else View.GONE
        setSlider(extrudeLenSlider, MotionConfig.MIN_EXTRUDE_LENGTH, MotionConfig.MAX_EXTRUDE_LENGTH, extrudeLength, "%")
        setSlider(extrudeThickSlider, MotionConfig.MIN_EXTRUDE_THICKNESS, MotionConfig.MAX_EXTRUDE_THICKNESS, extrudeThickness, "%")
        setSlider(extrudeIntSlider, MotionConfig.MIN_EXTRUDE_INTENSITY, MotionConfig.MAX_EXTRUDE_INTENSITY, extrudeIntensity, "%")

        smartPauseSwitch.isChecked = smartPauseEnabled
        autoStartSwitch.isChecked = autoStartEnabled

        refreshChipStyles()
        updateProfileDescription()
        pushToPreview()

        suppressCallbacks = false
    }

    private fun syncColorControls(forceTextSync: Boolean) {
        val wasSuppressed = suppressCallbacks
        suppressCallbacks = true
        spectrumView.setHsv(dotHue, dotSat, dotVal)
        val valPct = (dotVal * 100f).roundToInt().coerceIn(0, 100)
        brightnessSeek.progress = valPct
        brightnessValText.text = "$valPct%"
        updateBrightnessTrack()
        updateColorBadge()
        syncHexRgbInputs(force = forceTextSync)
        suppressCallbacks = wasSuppressed
    }

    private fun updateBrightnessTrack() {
        val vivid = Color.HSVToColor(floatArrayOf(dotHue, dotSat, 1f))
        brightnessColors[0] = Color.BLACK
        brightnessColors[1] = vivid
        brightnessGradient.colors = brightnessColors
        brightnessTrackView.invalidate()
    }

    private fun updateColorBadge() {
        colorHexText.text = MotionConfig.colorToHex(dotColor)
        rgbSummaryText.text = "RGB ${Color.red(dotColor)}, ${Color.green(dotColor)}, ${Color.blue(dotColor)}"
        colorSwatchBox.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(dotColor)
            setStroke(dp(1), COL_CARD_STROKE)
        }
    }

    private fun syncHexRgbInputs(force: Boolean) {
        if (!::hexInput.isInitialized) return
        val hexRaw = String.format("%06X", 0xFFFFFF and dotColor)
        if (force || !hexInput.hasFocus()) hexInput.setText(hexRaw)
        if (force || !rInput.hasFocus()) rInput.setText(Color.red(dotColor).toString())
        if (force || !gInput.hasFocus()) gInput.setText(Color.green(dotColor).toString())
        if (force || !bInput.hasFocus()) bInput.setText(Color.blue(dotColor).toString())
    }

    private fun refreshChipStyles() {
        styleChipGroup(presetChips, preset)
        styleChipGroup(patternChips, pattern)
        styleChipGroup(areaChips, areaMode)
        styleChipGroup(densityChips, densityMode)
        styleChipGroup(shapeChips, shapeMode)
        styleChipGroup(extrudeModeChips, extrudeMode)
        styleChipGroup(extrudeStyleChips, extrudeStyle)
    }

    private fun styleChipGroup(map: Map<String, TextView>, selectedId: String) {
        for ((id, tv) in map) {
            val active = id == selectedId
            tv.background = if (active) {
                roundRect(COL_ACCENT_SOFT, 999f, COL_ACCENT)
            } else {
                roundRect(COL_CHIP_IDLE, 999f, COL_CARD_STROKE)
            }
            tv.setTextColor(if (active) COL_ACCENT else COL_TEXT_PRIMARY)
            tv.typeface = if (active) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        }
    }

    private fun updateProfileDescription() {
        val p = MotionConfig.profileById(preset)
        profileDescText.text = p?.description
            ?: "Pengaturan kustom — angka slider disimpan manual sesuai preferensimu"
    }

    private fun pushToPreview() {
        if (!::previewView.isInitialized) return
        previewView.updateConfig(
            color = dotColor,
            opacityPercent = opacity,
            sizePercent = dotSize,
            patternMode = pattern,
            areaMode = areaMode,
            densityMode = densityMode,
            spreadPercent = spreadPercent,
            shapeMode = shapeMode,
            extrudeEnabled = extrudeEnabled,
            extrudeStyle = extrudeStyle,
            extrudeLength = extrudeLength,
            extrudeThickness = extrudeThickness,
            extrudeIntensity = extrudeIntensity
        )
    }

    private fun updateServiceUi() {
        val canOverlay = Settings.canDrawOverlays(this)
        overlayWarnCard.visibility = if (canOverlay) View.GONE else View.VISIBLE

        val running = isRunning
        val paused = if (running) MotionOverlayService.isPaused else prefs.getBoolean(MotionConfig.KEY_PAUSED, false)
        isPaused = paused

        when {
            running && paused -> {
                statusBadge.text = "Dijeda"
                statusBadge.setTextColor(COL_AMBER)
                statusBadge.background = roundRect(0xFF332611.toInt(), 999f, COL_AMBER)
                btnPrimary.text = "Matikan"
                btnPrimary.background = roundRect(COL_RED, 12f)
                btnPrimary.setTextColor(0xFF280909.toInt())
                btnPause.visibility = View.VISIBLE
                btnPause.text = "Lanjutkan"
            }
            running -> {
                statusBadge.text = "Aktif"
                statusBadge.setTextColor(COL_GREEN)
                statusBadge.background = roundRect(0xFF0E2C24.toInt(), 999f, COL_GREEN)
                btnPrimary.text = "Matikan"
                btnPrimary.background = roundRect(COL_RED, 12f)
                btnPrimary.setTextColor(0xFF280909.toInt())
                btnPause.visibility = View.VISIBLE
                btnPause.text = "Jeda"
            }
            else -> {
                statusBadge.text = "Nonaktif"
                statusBadge.setTextColor(COL_TEXT_MUTED)
                statusBadge.background = roundRect(COL_CHIP_IDLE, 999f, COL_CARD_STROKE)
                btnPrimary.text = "Aktifkan"
                btnPrimary.background = roundRect(COL_ACCENT, 12f)
                btnPrimary.setTextColor(0xFF061523.toInt())
                btnPause.visibility = View.GONE
            }
        }
    }

    private fun onPrimaryAction() {
        if (isRunning) {
            val stopIntent = Intent(this, MotionOverlayService::class.java).apply {
                action = MotionOverlayService.ACTION_STOP_SERVICE
            }
            startService(stopIntent)
            prefs.edit()
                .putBoolean(MotionConfig.KEY_SERVICE_ENABLED, false)
                .putBoolean(MotionConfig.KEY_PAUSED, false)
                .apply()
            isPaused = false
            scheduleUiSync()
            return
        }

        if (!Settings.canDrawOverlays(this)) {
            val uri = Uri.parse("package:$packageName")
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, uri))
            Toast.makeText(this, "Aktifkan izin overlay dulu ya", Toast.LENGTH_SHORT).show()
            return
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIF)
        }

        prefs.edit()
            .putBoolean(MotionConfig.KEY_SERVICE_ENABLED, true)
            .putBoolean(MotionConfig.KEY_PAUSED, false)
            .apply()
        val startIntent = Intent(this, MotionOverlayService::class.java).apply {
            action = ACTION_START_SERVICE
        }
        startForegroundService(startIntent)
        MotionTileService.requestSync(this)
        scheduleUiSync()
    }

    private fun onPauseToggleAction() {
        if (!isRunning) return
        val pauseIntent = Intent(this, MotionOverlayService::class.java).apply {
            action = MotionOverlayService.ACTION_TOGGLE_PAUSE
        }
        startService(pauseIntent)
        scheduleUiSync()
    }

    private fun scheduleUiSync() {
        uiHandler.postDelayed({ updateServiceUi() }, 220L)
        uiHandler.postDelayed({ updateServiceUi() }, 650L)
    }

    private fun hasLocationPermission(): Boolean =
        checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        val granted = grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED
        when (requestCode) {
            REQ_LOCATION -> {
                if (granted) {
                    autoStartEnabled = true
                    saveAndNotify(markCustom = false)
                } else {
                    autoStartEnabled = false
                    suppressCallbacks = true
                    autoStartSwitch.isChecked = false
                    suppressCallbacks = false
                    saveAndNotify(markCustom = false)
                    Toast.makeText(this, "Izin lokasi perlu aktif buat Auto-Start GPS", Toast.LENGTH_SHORT).show()
                }
            }
            REQ_NOTIF -> {
                if (granted && isRunning) broadcastStyleUpdate()
            }
        }
    }

    // ---- UI builder helpers ----

    private fun createCard(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = roundRect(COL_CARD, 16f, COL_CARD_STROKE)
        setPadding(dp(14), dp(14), dp(14), dp(14))
    }

    private fun sectionTitle(title: String): TextView = TextView(this).apply {
        text = title
        setTextColor(COL_TEXT_PRIMARY)
        textSize = 15f
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        setPadding(0, 0, 0, dp(8))
    }

    private fun subLabel(label: String): TextView = TextView(this).apply {
        text = label
        setTextColor(COL_TEXT_MUTED)
        textSize = 12f
        setPadding(0, dp(10), 0, dp(6))
    }

    private fun buildChipRow(
        items: List<Pair<String, String>>,
        store: MutableMap<String, TextView>,
        onSelect: (String) -> Unit
    ): HorizontalScrollView {
        val scroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        store.clear()
        for ((id, label) in items) {
            val tv = TextView(this).apply {
                text = label
                textSize = 12.5f
                setPadding(dp(14), dp(8), dp(14), dp(8))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { rightMargin = dp(8) }
                setOnClickListener {
                    if (!suppressCallbacks) onSelect(id)
                }
            }
            store[id] = tv
            row.addView(tv)
        }
        scroll.addView(row)
        return scroll
    }

    private fun addSlider(
        parent: LinearLayout,
        label: String,
        minVal: Int,
        maxVal: Int,
        suffix: String,
        onChange: (Int) -> Unit
    ): SliderRow {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(10), 0, 0)
        }
        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        topRow.addView(TextView(this).apply {
            text = label
            setTextColor(COL_TEXT_PRIMARY)
            textSize = 13f
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        val valueTv = TextView(this).apply {
            text = "$minVal$suffix"
            setTextColor(COL_ACCENT)
            textSize = 12.5f
            typeface = Typeface.MONOSPACE
        }
        topRow.addView(valueTv)
        container.addView(topRow)

        val seek = SeekBar(this).apply {
            max = maxVal - minVal
            progressTintList = ColorStateList.valueOf(COL_ACCENT)
            thumbTintList = ColorStateList.valueOf(COL_ACCENT)
            progressBackgroundTintList = ColorStateList.valueOf(COL_CARD_STROKE)
            setPadding(dp(6), dp(8), dp(6), dp(2))
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                    val v = minVal + progress
                    valueTv.text = "$v$suffix"
                    if (!suppressCallbacks && fromUser) {
                        onChange(v)
                    }
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        container.addView(seek)
        parent.addView(container)
        return SliderRow(container, seek, valueTv)
    }

    private fun setSlider(row: SliderRow, minVal: Int, maxVal: Int, value: Int, suffix: String) {
        val clamped = value.coerceIn(minVal, maxVal)
        row.seekBar.progress = clamped - minVal
        row.valueText.text = "$clamped$suffix"
    }

    private fun createSwitchRow(
        title: String,
        subtitle: String,
        onToggle: (Boolean) -> Unit
    ): Pair<LinearLayout, Switch> {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val textCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                rightMargin = dp(12)
            }
        }
        textCol.addView(TextView(this).apply {
            text = title
            setTextColor(COL_TEXT_PRIMARY)
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
        })
        textCol.addView(TextView(this).apply {
            text = subtitle
            setTextColor(COL_TEXT_MUTED)
            textSize = 12f
            setPadding(0, dp(2), 0, 0)
        })
        val sw = Switch(this).apply {
            thumbTintList = ColorStateList.valueOf(COL_TEXT_PRIMARY)
            trackTintList = ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(COL_ACCENT, COL_CARD_STROKE)
            )
            setOnCheckedChangeListener { _, checked ->
                if (!suppressCallbacks) onToggle(checked)
            }
        }
        row.addView(textCol)
        row.addView(sw)
        return row to sw
    }

    private fun createButton(
        text: String,
        bgColor: Int,
        textColor: Int,
        onClick: () -> Unit
    ): Button = Button(this).apply {
        this.text = text
        isAllCaps = false
        textSize = 14f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(textColor)
        background = roundRect(bgColor, 12f)
        setPadding(dp(14), dp(10), dp(14), dp(10))
        setOnClickListener { onClick() }
    }

    private fun roundRect(fillColor: Int, radiusDp: Float, strokeColor: Int? = null): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dpf(radiusDp)
            setColor(fillColor)
            if (strokeColor != null) setStroke(dp(1), strokeColor)
        }

    private fun bottomGap(gapDp: Int): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(gapDp) }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()
    private fun dpf(value: Float): Float = value * resources.displayMetrics.density

    /**
     * Kotak spektrum 2D (X = Hue 0..360, Y = Saturasi 1.0 atas -> 0.0 bawah).
     * Kecerahan (Value) dikendalikan slider terpisah di bawahnya + overlay redup ringan.
     */
    private class ColorSpectrumView(context: Context) : View(context) {
        private val density = resources.displayMetrics.density
        private val padPx = 10f * density
        private val cornerR = 12f * density
        private val innerRect = RectF()

        private val hueColors = intArrayOf(
            0xFFFF0000.toInt(),
            0xFFFFFF00.toInt(),
            0xFF00FF00.toInt(),
            0xFF00FFFF.toInt(),
            0xFF0000FF.toInt(),
            0xFFFF00FF.toInt(),
            0xFFFF0000.toInt()
        )
        private val huePaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val satPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val dimPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = (1f * density).coerceAtLeast(1f)
            color = 0xFF2B3B54.toInt()
        }
        private val thumbShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 3.5f * density
            color = 0xB3000000.toInt()
        }
        private val thumbFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }
        private val thumbRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2.4f * density
            color = Color.WHITE
        }

        private var hue = 0f
        private var sat = 0f
        private var value = 1f
        var onPick: ((hue: Float, sat: Float, isFinal: Boolean) -> Unit)? = null

        fun setHsv(h: Float, s: Float, v: Float) {
            hue = h.coerceIn(0f, 360f)
            sat = s.coerceIn(0f, 1f)
            value = v.coerceIn(0f, 1f)
            invalidate()
        }

        fun setValue(v: Float) {
            value = v.coerceIn(0f, 1f)
            invalidate()
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            innerRect.set(padPx, padPx, w - padPx, h - padPx)
            if (innerRect.width() > 0f && innerRect.height() > 0f) {
                huePaint.shader = LinearGradient(
                    innerRect.left, 0f, innerRect.right, 0f,
                    hueColors, null, Shader.TileMode.CLAMP
                )
                satPaint.shader = LinearGradient(
                    0f, innerRect.top, 0f, innerRect.bottom,
                    0x00FFFFFF, 0xFFFFFFFF.toInt(), Shader.TileMode.CLAMP
                )
            }
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            if (innerRect.width() <= 0f || innerRect.height() <= 0f) return

            canvas.drawRoundRect(innerRect, cornerR, cornerR, huePaint)
            canvas.drawRoundRect(innerRect, cornerR, cornerR, satPaint)

            val dimAlpha = ((1f - value) * 185f).roundToInt().coerceIn(0, 185)
            if (dimAlpha > 0) {
                dimPaint.color = Color.argb(dimAlpha, 0, 0, 0)
                canvas.drawRoundRect(innerRect, cornerR, cornerR, dimPaint)
            }

            canvas.drawRoundRect(innerRect, cornerR, cornerR, borderPaint)

            val tx = innerRect.left + (hue / 360f) * innerRect.width()
            val ty = innerRect.top + (1f - sat) * innerRect.height()
            val thumbR = 9.5f * density

            thumbFillPaint.color = Color.HSVToColor(floatArrayOf(hue, sat, value))
            canvas.drawCircle(tx, ty, thumbR, thumbShadowPaint)
            canvas.drawCircle(tx, ty, thumbR, thumbFillPaint)
            canvas.drawCircle(tx, ty, thumbR, thumbRingPaint)
        }

        override fun performClick(): Boolean {
            super.performClick()
            return true
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (innerRect.width() <= 0f || innerRect.height() <= 0f) return false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                    parent?.requestDisallowInterceptTouchEvent(true)
                    handlePointer(event.x, event.y, isFinal = false)
                    return true
                }
                MotionEvent.ACTION_UP -> {
                    parent?.requestDisallowInterceptTouchEvent(false)
                    handlePointer(event.x, event.y, isFinal = true)
                    performClick()
                    return true
                }
                MotionEvent.ACTION_CANCEL -> {
                    parent?.requestDisallowInterceptTouchEvent(false)
                    handlePointer(event.x, event.y, isFinal = true)
                    return true
                }
            }
            return super.onTouchEvent(event)
        }

        private fun handlePointer(x: Float, y: Float, isFinal: Boolean) {
            val u = ((x - innerRect.left) / innerRect.width()).coerceIn(0f, 1f)
            val v = ((y - innerRect.top) / innerRect.height()).coerceIn(0f, 1f)
            hue = u * 360f
            sat = 1f - v
            invalidate()
            onPick?.invoke(hue, sat, isFinal)
        }
    }

    /**
     * Live preview ringan berbasis pure Canvas (zero-alloc di onDraw).
     */
    private class LivePreviewView(context: Context) : View(context) {
        private val density = resources.displayMetrics.density
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val tailPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }
        private val framePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = (1f * density).coerceAtLeast(1f)
            color = 0xFF263449.toInt()
        }
        private val sterilePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = (1f * density).coerceAtLeast(1f)
            color = 0x3338BDF8
        }
        private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x6694A3B8
            textSize = 11f * density
            textAlign = Paint.Align.CENTER
        }
        private val bgRect = RectF()
        private val sterileRect = RectF()
        private val shapePath = Path()
        private val shapeRect = RectF()

        private var dotColor = Color.WHITE
        private var opacityPercent = MotionConfig.DEFAULT_OPACITY
        private var sizePercent = MotionConfig.DEFAULT_DOT_SIZE
        private var patternMode = MotionConfig.PATTERN_RAINDROP
        private var areaMode = MotionConfig.AREA_FULL
        private var densityMode = MotionConfig.DENSITY_NORMAL
        private var spreadPercent = MotionConfig.DEFAULT_SPREAD
        private var shapeMode = MotionConfig.SHAPE_CIRCLE
        private var extrudeEnabled = false
        private var extrudeStyle = MotionConfig.EXTRUDE_STYLE_SOLID
        private var extrudeLength = MotionConfig.DEFAULT_EXTRUDE_LENGTH
        private var extrudeThickness = MotionConfig.DEFAULT_EXTRUDE_THICKNESS
        private var extrudeIntensity = MotionConfig.DEFAULT_EXTRUDE_INTENSITY

        private var animRunning = false
        private var startMs = 0L
        private val tick = object : Runnable {
            override fun run() {
                if (!animRunning) return
                invalidate()
                postOnAnimation(this)
            }
        }

        fun updateConfig(
            color: Int,
            opacityPercent: Int,
            sizePercent: Int,
            patternMode: String,
            areaMode: String,
            densityMode: String,
            spreadPercent: Int,
            shapeMode: String,
            extrudeEnabled: Boolean,
            extrudeStyle: String,
            extrudeLength: Int,
            extrudeThickness: Int,
            extrudeIntensity: Int
        ) {
            this.dotColor = color
            this.opacityPercent = opacityPercent
            this.sizePercent = sizePercent
            this.patternMode = patternMode
            this.areaMode = areaMode
            this.densityMode = densityMode
            this.spreadPercent = spreadPercent
            this.shapeMode = shapeMode
            this.extrudeEnabled = extrudeEnabled
            this.extrudeStyle = extrudeStyle
            this.extrudeLength = extrudeLength
            this.extrudeThickness = extrudeThickness
            this.extrudeIntensity = extrudeIntensity
            invalidate()
        }

        fun startAnimation() {
            if (animRunning) return
            animRunning = true
            startMs = SystemClock.uptimeMillis()
            removeCallbacks(tick)
            postOnAnimation(tick)
        }

        fun stopAnimation() {
            animRunning = false
            removeCallbacks(tick)
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            startAnimation()
        }

        override fun onDetachedFromWindow() {
            super.onDetachedFromWindow()
            stopAnimation()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 4f || h <= 4f) return

            bgRect.set(1f, 1f, w - 1f, h - 1f)
            fillPaint.color = 0xFF070C13.toInt()
            canvas.drawRoundRect(bgRect, 14f * density, 14f * density, fillPaint)
            canvas.drawRoundRect(bgRect, 14f * density, 14f * density, framePaint)

            val spreadFrac = spreadPercent.coerceIn(MotionConfig.MIN_SPREAD, MotionConfig.MAX_SPREAD) / 100f
            val sideInset = (0.09f + 0.14f * spreadFrac) * w
            val topBotInset = if (areaMode == MotionConfig.AREA_FULL) {
                (0.14f + 0.12f * spreadFrac) * h
            } else {
                0f
            }
            sterileRect.set(sideInset, topBotInset + 4f * density, w - sideInset, h - topBotInset - 4f * density)
            canvas.drawRoundRect(sterileRect, 10f * density, 10f * density, sterilePaint)
            canvas.drawText(
                if (patternMode == MotionConfig.PATTERN_RAINDROP) "Preview Rintik" else "Preview Dynamic",
                w * 0.5f,
                h * 0.5f + 4f * density,
                textPaint
            )

            val tSec = (SystemClock.uptimeMillis() - startMs) / 1000f
            val eff = MotionConfig.effectiveScale(sizePercent / 100f).coerceAtMost(2.2f)
            val rBase = 3.2f * density * eff
            val baseAlpha = (opacityPercent / 100f * 255f).roundToInt().coerceIn(40, 255)
            val red = Color.red(dotColor)
            val grn = Color.green(dotColor)
            val blu = Color.blue(dotColor)

            val sideRows = when (densityMode) {
                MotionConfig.DENSITY_LOW -> 2
                MotionConfig.DENSITY_HIGH -> 4
                else -> 3
            }

            val lenNorm = (extrudeLength - MotionConfig.MIN_EXTRUDE_LENGTH).toFloat() /
                (MotionConfig.MAX_EXTRUDE_LENGTH - MotionConfig.MIN_EXTRUDE_LENGTH).toFloat()
            val thickNorm = (extrudeThickness - MotionConfig.MIN_EXTRUDE_THICKNESS).toFloat() /
                (MotionConfig.MAX_EXTRUDE_THICKNESS - MotionConfig.MIN_EXTRUDE_THICKNESS).toFloat()
            val tailLen = (10f + 26f * lenNorm) * density
            val tailAlphaBase = (baseAlpha * (0.28f + 0.52f * extrudeIntensity / 100f)).roundToInt().coerceIn(0, 255)

            // Kiri & kanan
            for (i in 0 until sideRows) {
                val frac = (i + 0.5f) / sideRows.toFloat()
                val baseY = (0.14f + 0.72f * frac) * h
                val sway = sin(tSec * 2.2f + i * 1.1f)
                val dy = sway * 10f * density
                val velY = cos(tSec * 2.2f + i * 1.1f)

                val pulse = if (patternMode == MotionConfig.PATTERN_RAINDROP) {
                    (0.55f + 0.45f * sin(tSec * 1.4f + i * 1.7f)).coerceIn(0.15f, 1f)
                } else {
                    1f
                }
                val dotAlpha = (baseAlpha * pulse).roundToInt().coerceIn(10, 255)

                val lx = (sideInset * 0.5f).coerceAtLeast(rBase + 4f * density)
                val rx = (w - sideInset * 0.5f).coerceAtMost(w - rBase - 4f * density)
                drawPreviewDot(canvas, lx, baseY + dy, rBase, red, grn, blu, dotAlpha, tSec * 35f, velY, tailLen, thickNorm, tailAlphaBase, pulse)
                drawPreviewDot(canvas, rx, baseY - dy, rBase, red, grn, blu, dotAlpha, -tSec * 35f, -velY, tailLen, thickNorm, tailAlphaBase, pulse)
            }

            // Atas & bawah bila Full Sisi
            if (areaMode == MotionConfig.AREA_FULL) {
                val cols = if (densityMode == MotionConfig.DENSITY_LOW) 2 else if (densityMode == MotionConfig.DENSITY_HIGH) 5 else 3
                for (i in 0 until cols) {
                    val frac = (i + 0.5f) / cols.toFloat()
                    val bx = sideInset + (w - sideInset * 2f) * frac + sin(tSec * 1.9f + i) * 7f * density
                    val pulse = if (patternMode == MotionConfig.PATTERN_RAINDROP) {
                        (0.5f + 0.5f * sin(tSec * 1.3f + i * 2.1f)).coerceIn(0.15f, 1f)
                    } else {
                        1f
                    }
                    val dotAlpha = (baseAlpha * pulse).roundToInt().coerceIn(10, 255)
                    val topY = (topBotInset * 0.5f).coerceAtLeast(rBase + 4f * density)
                    val botY = (h - topBotInset * 0.5f).coerceAtMost(h - rBase - 4f * density)
                    drawPreviewDot(canvas, bx, topY, rBase * 0.88f, red, grn, blu, dotAlpha, tSec * 25f, 0f, tailLen * 0.5f, thickNorm, tailAlphaBase, pulse)
                    drawPreviewDot(canvas, bx, botY, rBase * 0.88f, red, grn, blu, dotAlpha, -tSec * 25f, 0f, tailLen * 0.5f, thickNorm, tailAlphaBase, pulse)
                }
            }
        }

        private fun drawPreviewDot(
            canvas: Canvas,
            x: Float,
            y: Float,
            radius: Float,
            r: Int,
            g: Int,
            b: Int,
            alpha: Int,
            rotDeg: Float,
            dirY: Float,
            tailLen: Float,
            thickNorm: Float,
            tailAlphaBase: Int,
            pulse: Float
        ) {
            if (extrudeEnabled && tailAlphaBase > 6 && dirY != 0f) {
                val tAlpha = (tailAlphaBase * pulse).roundToInt().coerceIn(0, 255)
                val endY = y - dirY * tailLen
                if (extrudeStyle == MotionConfig.EXTRUDE_STYLE_DASHED) {
                    for (s in 1..4) {
                        val f = s / 4f
                        val sy = y + (endY - y) * f
                        val sr = (radius * (0.28f + 0.42f * thickNorm) * (1f - 0.55f * f)).coerceAtLeast(1f)
                        fillPaint.color = Color.argb((tAlpha * (1f - f * 0.75f)).roundToInt(), r, g, b)
                        canvas.drawCircle(x, sy, sr, fillPaint)
                    }
                } else {
                    tailPaint.strokeWidth = (radius * (0.35f + 0.8f * thickNorm)).coerceAtLeast(1f)
                    tailPaint.color = Color.argb((tAlpha * 0.55f).roundToInt(), r, g, b)
                    canvas.drawLine(x, y, x, endY, tailPaint)
                }
            }

            fillPaint.color = Color.argb(alpha, r, g, b)
            if (shapeMode == MotionConfig.SHAPE_CIRCLE) {
                canvas.drawCircle(x, y, radius, fillPaint)
            } else {
                canvas.save()
                canvas.translate(x, y)
                canvas.rotate(rotDeg)
                ShapeRenderer.buildShapePath(shapeMode, radius, shapePath, shapeRect)
                canvas.drawPath(shapePath, fillPaint)
                canvas.restore()
            }
        }
    }
}
