package com.tenangjalan

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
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
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextWatcher
import android.transition.AutoTransition
import android.transition.TransitionManager
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

class MainActivity : AppCompatActivity() {

    companion object {
        private const val BROADCAST_THROTTLE_MS = 50L
        private const val PREF_EXP_PREFIX = "ui_card_expanded_"

        private const val CARD_PROFILE = "profile"
        private const val CARD_DOTS = "dots"
        private const val CARD_EXTRUDE = "extrude"
        private const val CARD_GPS = "gps"
        private const val CARD_AUTO = "auto"
        private const val CARD_UPDATE = "update"

        private val COLOR_BG = 0xFF0A0F1C.toInt()
        private val COLOR_CARD = 0xFF111827.toInt()
        private val COLOR_SURFACE = 0xFF1E293B.toInt()
        private val COLOR_ACCENT = 0xFF2F80ED.toInt()
        private val COLOR_CYAN = 0xFF38BDF8.toInt()
        private val COLOR_GREEN = 0xFF34D399.toInt()
        private val COLOR_RED = 0xFFEF4444.toInt()
        private val COLOR_TEXT_PRIMARY = 0xFFE2E8F0.toInt()
        private val COLOR_TEXT_SECONDARY = 0xFF94A3B8.toInt()
        private val COLOR_TEXT_MUTED = 0xFF64748B.toInt()
        private val COLOR_DIVIDER = 0x1AFFFFFF
    }

    private data class SliderHolder(
        val seekBar: SeekBar,
        val valueText: TextView,
        val min: Int,
        val suffix: String
    )

    private data class AccordionHolder(
        val body: LinearLayout,
        val chevron: ChevronView
    )

    private val prefs: SharedPreferences by lazy {
        getSharedPreferences(MotionConfig.PREFS_NAME, Context.MODE_PRIVATE)
    }
    private val mainHandler = Handler(Looper.getMainLooper())

    private lateinit var settings: MotionConfig.MotionSettings
    private var edgePillSize = MotionOverlayService.DEFAULT_EDGE_PILL_SIZE
    private var edgePillOpacity = MotionOverlayService.DEFAULT_EDGE_PILL_OPACITY
    private var gpsMode = MotionOverlayService.GPS_MODE_ADAPTIVE
    private var smartPauseDelaySec = MotionOverlayService.DEFAULT_SMART_PAUSE_SEC
    private var autoDisableEnabled = true
    private var autoDisableDelayMin = MotionOverlayService.DEFAULT_AUTO_DISABLE_MIN

    private var currentHue = 0f
    private var currentSat = 0f
    private var currentVal = 1f
    private var isSyncingUi = false
    private var lastBroadcastMs = 0L
    private var lastSyncedColor = 0

    private val pendingBroadcastRunnable = Runnable {
        lastBroadcastMs = SystemClock.uptimeMillis()
        notifyOverlayService()
    }

    // Root & Header
    private lateinit var scrollView: ScrollView
    private lateinit var contentLayout: LinearLayout
    private lateinit var statusText: TextView
    private lateinit var toggleServiceBtn: Button

    // Preview Card
    private lateinit var phonePreview: PhoneOverlayPreviewView
    private lateinit var sumProfile: TextView
    private lateinit var sumSpread: TextView
    private lateinit var sumColor: TextView
    private lateinit var sumColorSwatch: View
    private lateinit var sumMotion: TextView
    private lateinit var sumGps: TextView
    private lateinit var sumPause: TextView
    private lateinit var simBtn: TextView
    private lateinit var previewModeBtn: TextView

    // Color Picker
    private lateinit var spectrumView: SpectrumColorPickerView
    private lateinit var valueSlider: ValueSliderView
    private lateinit var hexCodeText: TextView
    private lateinit var colorPreviewSwatch: View

    // Accordions
    private val accordions = HashMap<String, AccordionHolder>()
    private val expandedState = HashMap<String, Boolean>()

    // Chips
    private val profileChips = HashMap<String, TextView>()
    private val patternChips = HashMap<String, TextView>()
    private val areaChips = HashMap<String, TextView>()
    private val densityChips = HashMap<String, TextView>()
    private val shapeChips = HashMap<String, TextView>()
    private val extrudeModeChips = HashMap<String, TextView>()
    private val extrudeStyleChips = HashMap<String, TextView>()
    private val pillSideChips = HashMap<String, TextView>()
    private val gpsModeChips = HashMap<String, TextView>()
    private val smartPausePresetChips = HashMap<Int, TextView>()
    private val autoDisablePresetChips = HashMap<Int, TextView>()

    // Sliders
    private lateinit var sizeSlider: SliderHolder
    private lateinit var opacitySlider: SliderHolder
    private lateinit var spreadSlider: SliderHolder
    private lateinit var sensSlider: SliderHolder
    private lateinit var extLenSlider: SliderHolder
    private lateinit var extThickSlider: SliderHolder
    private lateinit var extIntSlider: SliderHolder
    private lateinit var pillSizeSlider: SliderHolder
    private lateinit var pillOpacitySlider: SliderHolder

    // Switches & Conditional Containers
    private lateinit var extrudeSwitch: Switch
    private lateinit var extrudeSubWrap: LinearLayout
    private lateinit var extrudeOffHint: TextView

    private lateinit var gpsMasterSwitch: Switch
    private lateinit var edgePillSwitch: Switch
    private lateinit var gpsSubWrap: LinearLayout
    private lateinit var gpsOffHint: TextView

    private lateinit var smartPauseSwitch: Switch
    private lateinit var smartPauseSubText: TextView
    private lateinit var smartPausePresetRow: LinearLayout

    private lateinit var autoDisableSwitch: Switch
    private lateinit var autoDisableSubText: TextView
    private lateinit var autoDisablePresetRow: LinearLayout

    private val locationPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        val granted = result[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            result[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        if (granted) {
            commitSettings(immediate = true, animateLayout = true) {
                putBoolean(MotionConfig.KEY_GPS_MASTER_ENABLED, true)
            }
        } else {
            Toast.makeText(this, "Izin lokasi diperlukan untuk GPS & Edge Pill", Toast.LENGTH_SHORT).show()
            commitSettings(immediate = true, animateLayout = true) {
                putBoolean(MotionConfig.KEY_GPS_MASTER_ENABLED, false)
            }
        }
    }

    private val notifPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ ->
        startOverlayIfPermitted()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        loadAllState(syncHsv = true)
        loadAccordionStates()
        buildUiOnce()
        syncAllViewsFromState(animateLayout = false)
    }

    override fun onResume() {
        super.onResume()
        val prevColor = lastSyncedColor
        loadAllState(syncHsv = false)
        if (prevColor != settings.dotColor) {
            syncHsvFromColor(settings.dotColor)
        }
        syncAllViewsFromState(animateLayout = false)
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(pendingBroadcastRunnable)
        super.onDestroy()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()

    private fun dpF(value: Float): Float = value * resources.displayMetrics.density

    private fun hasLocationPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            this, Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(
                this, Manifest.permission.ACCESS_COARSE_LOCATION
            ) == PackageManager.PERMISSION_GRANTED
    }

    private fun isServiceEnabled(): Boolean =
        prefs.getBoolean(MotionConfig.KEY_SERVICE_ENABLED, false)

    private fun loadAllState(syncHsv: Boolean) {
        settings = MotionConfig.loadAndMigrate(prefs)
        edgePillSize = prefs.getInt(
            MotionOverlayService.KEY_EDGE_PILL_SIZE,
            MotionOverlayService.DEFAULT_EDGE_PILL_SIZE
        ).coerceIn(MotionOverlayService.MIN_EDGE_PILL_SIZE, MotionOverlayService.MAX_EDGE_PILL_SIZE)

        edgePillOpacity = prefs.getInt(
            MotionOverlayService.KEY_EDGE_PILL_OPACITY,
            MotionOverlayService.DEFAULT_EDGE_PILL_OPACITY
        ).coerceIn(MotionOverlayService.MIN_EDGE_PILL_OPACITY, MotionOverlayService.MAX_EDGE_PILL_OPACITY)

        gpsMode = prefs.getString(
            MotionOverlayService.KEY_GPS_MODE,
            MotionOverlayService.GPS_MODE_ADAPTIVE
        )?.takeIf {
            it == MotionOverlayService.GPS_MODE_SENSOR_ONLY ||
                it == MotionOverlayService.GPS_MODE_ADAPTIVE
        } ?: MotionOverlayService.GPS_MODE_ADAPTIVE

        smartPauseDelaySec = prefs.getInt(
            MotionOverlayService.KEY_SMART_PAUSE_DELAY_SEC,
            MotionOverlayService.DEFAULT_SMART_PAUSE_SEC
        ).coerceIn(5, 300)

        autoDisableEnabled = prefs.getBoolean(MotionOverlayService.KEY_AUTO_DISABLE_ENABLED, true)
        autoDisableDelayMin = prefs.getInt(
            MotionOverlayService.KEY_AUTO_DISABLE_DELAY_MIN,
            MotionOverlayService.DEFAULT_AUTO_DISABLE_MIN
        ).coerceIn(1, 60)

        if (syncHsv) {
            syncHsvFromColor(settings.dotColor)
        }
        lastSyncedColor = settings.dotColor
    }

    private fun syncHsvFromColor(color: Int) {
        val hsv = FloatArray(3)
        Color.colorToHSV(color, hsv)
        currentHue = hsv[0]
        currentSat = hsv[1]
        currentVal = hsv[2]
    }

    private fun loadAccordionStates() {
        expandedState[CARD_PROFILE] = prefs.getBoolean(PREF_EXP_PREFIX + CARD_PROFILE, true)
        expandedState[CARD_DOTS] = prefs.getBoolean(PREF_EXP_PREFIX + CARD_DOTS, true)
        expandedState[CARD_EXTRUDE] = prefs.getBoolean(PREF_EXP_PREFIX + CARD_EXTRUDE, true)
        expandedState[CARD_GPS] = prefs.getBoolean(PREF_EXP_PREFIX + CARD_GPS, true)
        expandedState[CARD_AUTO] = prefs.getBoolean(PREF_EXP_PREFIX + CARD_AUTO, true)
        expandedState[CARD_UPDATE] = prefs.getBoolean(PREF_EXP_PREFIX + CARD_UPDATE, false)
    }

    private fun commitSettings(
        immediate: Boolean,
        animateLayout: Boolean = false,
        syncHsv: Boolean = false,
        block: SharedPreferences.Editor.() -> Unit
    ) {
        prefs.edit().apply(block).apply()
        loadAllState(syncHsv = syncHsv)
        syncAllViewsFromState(animateLayout = animateLayout)

        if (immediate) {
            mainHandler.removeCallbacks(pendingBroadcastRunnable)
            lastBroadcastMs = SystemClock.uptimeMillis()
            notifyOverlayService()
        } else {
            val now = SystemClock.uptimeMillis()
            val elapsed = now - lastBroadcastMs
            mainHandler.removeCallbacks(pendingBroadcastRunnable)
            if (elapsed >= BROADCAST_THROTTLE_MS) {
                lastBroadcastMs = now
                notifyOverlayService()
            } else {
                mainHandler.postDelayed(pendingBroadcastRunnable, BROADCAST_THROTTLE_MS - elapsed)
            }
        }
    }

    private fun notifyOverlayService() {
        if (!isServiceEnabled() || !Settings.canDrawOverlays(this)) return
        try {
            if (MotionOverlayService.isRunning) {
                val broadcast = Intent(MotionConfig.ACTION_UPDATE_STYLE).apply {
                    setPackage(packageName)
                }
                sendBroadcast(broadcast)
            } else {
                val intent = Intent(this, MotionOverlayService::class.java).apply {
                    action = MotionConfig.ACTION_UPDATE_STYLE
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    startForegroundService(intent)
                } else {
                    startService(intent)
                }
            }
        } catch (_: Throwable) {}
    }

    private fun startOverlayIfPermitted() {
        if (!Settings.canDrawOverlays(this)) {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            startActivity(intent)
            Toast.makeText(this, "Aktifkan izin tampilkan di atas aplikasi lain", Toast.LENGTH_LONG).show()
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }

        prefs.edit()
            .putBoolean(MotionConfig.KEY_SERVICE_ENABLED, true)
            .putBoolean(MotionConfig.KEY_PAUSED, false)
            .apply()

        val intent = Intent(this, MotionOverlayService::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(intent)
        } else {
            startService(intent)
        }
        updateServiceStatusUi()
    }

    private fun stopOverlay() {
        prefs.edit().putBoolean(MotionConfig.KEY_SERVICE_ENABLED, false).apply()
        val intent = Intent(this, MotionOverlayService::class.java).apply {
            action = MotionConfig.ACTION_STOP_SERVICE
        }
        try {
            startService(intent)
        } catch (_: Throwable) {}
        updateServiceStatusUi()
    }

    private fun formatHex(color: Int): String =
        String.format(Locale.US, "#%06X", color and 0xFFFFFF)

    private fun parseHexInput(raw: String): Int? {
        val cleaned = raw.trim().removePrefix("#").uppercase(Locale.US)
        if (!Regex("^[0-9A-F]{6}$").matches(cleaned)) return null
        return try {
            Color.parseColor("#$cleaned")
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private fun roundedBg(
        color: Int,
        radiusPx: Int,
        strokeColor: Int = 0,
        strokeW: Int = 0
    ): GradientDrawable {
        return GradientDrawable().apply {
            setColor(color)
            cornerRadius = radiusPx.toFloat()
            if (strokeW > 0) setStroke(strokeW, strokeColor)
        }
    }

    private fun ovalBg(color: Int, strokeColor: Int = 0, strokeW: Int = 0): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(color)
            if (strokeW > 0) setStroke(strokeW, strokeColor)
        }
    }

    private fun buildSwitchTint(): Pair<ColorStateList, ColorStateList> {
        val states = arrayOf(
            intArrayOf(android.R.attr.state_checked),
            intArrayOf(-android.R.attr.state_checked)
        )
        val thumb = ColorStateList(states, intArrayOf(Color.WHITE, 0xFFCBD5E1.toInt()))
        val track = ColorStateList(states, intArrayOf(COLOR_ACCENT, 0xFF334155.toInt()))
        return thumb to track
    }

    private fun styleSwitch(sw: Switch) {
        val (thumb, track) = buildSwitchTint()
        sw.thumbTintList = thumb
        sw.trackTintList = track
        sw.isFocusable = false
        sw.isFocusableInTouchMode = false
    }

    private fun updateChipVisual(chip: TextView, selected: Boolean, compact: Boolean = false) {
        chip.setTextColor(if (selected) Color.WHITE else 0xFFCBD5E1.toInt())
        chip.typeface = Typeface.create(
            Typeface.DEFAULT,
            if (selected) Typeface.BOLD else Typeface.NORMAL
        )
        chip.background = roundedBg(
            if (selected) COLOR_ACCENT else COLOR_SURFACE,
            dp(if (compact) 8 else 10),
            if (selected) 0x5538BDF8 else 0x1AFFFFFF,
            dp(1)
        )
    }

    private fun buildUiOnce() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(COLOR_BG)
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        // Top App Header
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), dp(18), dp(20), dp(10))
        }
        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        titleCol.addView(TextView(this).apply {
            text = "TenangdiJalan"
            textSize = 22f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(Color.WHITE)
        })
        statusText = TextView(this).apply {
            textSize = 13f
            setPadding(0, dp(2), 0, 0)
        }
        titleCol.addView(statusText)
        header.addView(titleCol)

        toggleServiceBtn = Button(this).apply {
            textSize = 13f
            isAllCaps = false
            isFocusable = false
            setTextColor(Color.WHITE)
            setPadding(dp(16), dp(10), dp(16), dp(10))
            setOnClickListener {
                if (isServiceEnabled() && Settings.canDrawOverlays(this@MainActivity)) {
                    stopOverlay()
                } else {
                    startOverlayIfPermitted()
                }
            }
        }
        header.addView(toggleServiceBtn)
        root.addView(header)

        // Single Persistent ScrollView (NEVER recreated -> fixes scroll jump to top)
        scrollView = ScrollView(this).apply {
            id = View.generateViewId()
            isVerticalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }
        contentLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(6), dp(16), dp(32))
        }

        // Card 0: Preview Tampilan Overlay (Split Phone Mockup + 6 Summary Rows)
        contentLayout.addView(buildPreviewCard())

        // Card 1: Profil Kendaraan (4 options including Kustom)
        contentLayout.addView(createAccordionCard(CARD_PROFILE, "Profil Kendaraan") { body ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            val profiles = listOf(
                MotionConfig.PRESET_STOP_GO to "Stop & Go",
                MotionConfig.PRESET_CAR_MOTO to "Car / Moto",
                MotionConfig.PRESET_RAIL to "Rail",
                MotionConfig.PRESET_CUSTOM to "Kustom"
            )
            profiles.forEachIndexed { idx, (id, label) ->
                val chip = makeChip(label, compact = true) {
                    if (id == MotionConfig.PRESET_CUSTOM) {
                        commitSettings(immediate = true) {
                            putString(MotionConfig.KEY_PRESET, MotionConfig.PRESET_CUSTOM)
                        }
                    } else {
                        MotionConfig.profileById(id)?.let { p ->
                            commitSettings(immediate = true, animateLayout = true) {
                                putString(MotionConfig.KEY_PRESET, p.id)
                                putInt(MotionConfig.KEY_OPACITY, p.opacity)
                                putInt(MotionConfig.KEY_SIZE, p.size)
                                putInt(MotionConfig.KEY_SENSITIVITY, p.sensitivity)
                                putInt(MotionConfig.KEY_SPREAD_PERCENT, p.spreadPercent)
                                putString(MotionConfig.KEY_AREA_MODE, p.areaMode)
                                putString(MotionConfig.KEY_DENSITY, p.densityMode)
                                putBoolean(MotionConfig.KEY_EXTRUDE_ENABLED, p.extrudeEnabled)
                                putString(MotionConfig.KEY_EXTRUDE_STYLE, p.extrudeStyle)
                                putString(MotionConfig.KEY_EXTRUDE_MODE, p.extrudeMode)
                                putInt(MotionConfig.KEY_EXTRUDE_LENGTH, p.extrudeLength)
                                putInt(MotionConfig.KEY_EXTRUDE_THICKNESS, p.extrudeThickness)
                                putInt(MotionConfig.KEY_EXTRUDE_INTENSITY, p.extrudeIntensity)
                            }
                        }
                    }
                }
                val lp = chip.layoutParams as LinearLayout.LayoutParams
                lp.marginEnd = if (idx < profiles.lastIndex) dp(5) else 0
                chip.layoutParams = lp
                profileChips[id] = chip
                row.addView(chip)
            }
            body.addView(row)
        })

        // Card 2: Tampilan Titik + 2D Color Spectrum + Brightness + Manual Hex Input
        contentLayout.addView(createAccordionCard(CARD_DOTS, "Tampilan Titik") { body ->
            body.addView(buildChipGroup(
                "Pola",
                listOf(
                    MotionConfig.PATTERN_RAINDROP to "Rintik",
                    MotionConfig.PATTERN_DYNAMIC to "Dinamis"
                ),
                patternChips
            ) { v ->
                commitSettings(immediate = true) { putString(MotionConfig.KEY_PATTERN, v) }
            })

            body.addView(buildChipGroup(
                "Area",
                listOf(
                    MotionConfig.AREA_SIDES to "Pinggir",
                    MotionConfig.AREA_FULL to "Full Sisi"
                ),
                areaChips
            ) { v ->
                commitSettings(immediate = true) {
                    putString(MotionConfig.KEY_AREA_MODE, v)
                    putString(MotionConfig.KEY_PRESET, MotionConfig.PRESET_CUSTOM)
                }
            })

            body.addView(buildChipGroup(
                "Kepadatan",
                listOf(
                    MotionConfig.DENSITY_LOW to "Sedikit",
                    MotionConfig.DENSITY_NORMAL to "Normal",
                    MotionConfig.DENSITY_HIGH to "Banyak"
                ),
                densityChips
            ) { v ->
                commitSettings(immediate = true) {
                    putString(MotionConfig.KEY_DENSITY, v)
                    putString(MotionConfig.KEY_PRESET, MotionConfig.PRESET_CUSTOM)
                }
            })

            body.addView(buildChipGroup(
                "Bentuk",
                listOf(
                    MotionConfig.SHAPE_CIRCLE to "Bulat",
                    MotionConfig.SHAPE_SQUARE to "Kotak",
                    MotionConfig.SHAPE_DIAMOND to "Wajik",
                    MotionConfig.SHAPE_TRIANGLE to "Segitiga",
                    MotionConfig.SHAPE_STAR to "Bintang"
                ),
                shapeChips,
                compact = true,
                textSizeSp = 11f
            ) { v ->
                commitSettings(immediate = true) { putString(MotionConfig.KEY_SHAPE, v) }
            })

            body.addView(buildColorPickerSection())

            sizeSlider = createSlider(
                "Ukuran Titik",
                MotionConfig.MIN_DOT_SIZE,
                MotionConfig.MAX_DOT_SIZE,
                "%"
            ) { v, isFinal ->
                commitSettings(immediate = isFinal) {
                    putInt(MotionConfig.KEY_SIZE, v)
                    putString(MotionConfig.KEY_PRESET, MotionConfig.PRESET_CUSTOM)
                }
            }.also { body.addView(it.first) }.second

            opacitySlider = createSlider(
                "Opasitas",
                MotionConfig.MIN_OPACITY,
                MotionConfig.MAX_OPACITY,
                "%"
            ) { v, isFinal ->
                commitSettings(immediate = isFinal) {
                    putInt(MotionConfig.KEY_OPACITY, v)
                    putString(MotionConfig.KEY_PRESET, MotionConfig.PRESET_CUSTOM)
                }
            }.also { body.addView(it.first) }.second

            spreadSlider = createSlider(
                "Sebaran Pinggir",
                MotionConfig.MIN_SPREAD,
                MotionConfig.MAX_SPREAD,
                "%"
            ) { v, isFinal ->
                commitSettings(immediate = isFinal) {
                    putInt(MotionConfig.KEY_SPREAD_PERCENT, v)
                    putString(MotionConfig.KEY_PRESET, MotionConfig.PRESET_CUSTOM)
                }
            }.also { body.addView(it.first) }.second

            sensSlider = createSlider(
                "Sensitivitas Gerak",
                MotionConfig.MIN_SENSITIVITY,
                MotionConfig.MAX_SENSITIVITY,
                "%"
            ) { v, isFinal ->
                commitSettings(immediate = isFinal) {
                    putInt(MotionConfig.KEY_SENSITIVITY, v)
                    putString(MotionConfig.KEY_PRESET, MotionConfig.PRESET_CUSTOM)
                }
            }.also { body.addView(it.first) }.second
        })

        // Card 3: Running Extrude (Header Switch + Collapsible)
        extrudeSwitch = Switch(this).apply {
            styleSwitch(this)
            setOnCheckedChangeListener { _, isChecked ->
                if (isSyncingUi) return@setOnCheckedChangeListener
                commitSettings(immediate = true, animateLayout = true) {
                    putBoolean(MotionConfig.KEY_EXTRUDE_ENABLED, isChecked)
                    putString(MotionConfig.KEY_PRESET, MotionConfig.PRESET_CUSTOM)
                }
            }
        }
        contentLayout.addView(
            createAccordionCard(CARD_EXTRUDE, "Running Extrude (Ekor Gerak)", extrudeSwitch) { body ->
                extrudeOffHint = TextView(this).apply {
                    text = "Aktifkan sakelar di header untuk menampilkan ekor gerak saat berakselerasi atau berbelok."
                    textSize = 12f
                    setTextColor(COLOR_TEXT_SECONDARY)
                    setPadding(0, dp(2), 0, dp(2))
                }
                body.addView(extrudeOffHint)

                extrudeSubWrap = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

                val modeAndStyleRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(0, dp(2), 0, dp(6))
                }
                val modeCol = buildChipGroup(
                    "Mode",
                    listOf(
                        MotionConfig.EXTRUDE_MODE_IMPULSE to "Impulse",
                        MotionConfig.EXTRUDE_MODE_SPEED to "Speed"
                    ),
                    extrudeModeChips,
                    compact = true
                ) { v ->
                    commitSettings(immediate = true) { putString(MotionConfig.KEY_EXTRUDE_MODE, v) }
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginEnd = dp(8)
                    }
                }
                val styleCol = buildChipGroup(
                    "Gaya",
                    listOf(
                        MotionConfig.EXTRUDE_STYLE_SOLID to "Solid",
                        MotionConfig.EXTRUDE_STYLE_DASHED to "Putus"
                    ),
                    extrudeStyleChips,
                    compact = true
                ) { v ->
                    commitSettings(immediate = true) { putString(MotionConfig.KEY_EXTRUDE_STYLE, v) }
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                }
                modeAndStyleRow.addView(modeCol)
                modeAndStyleRow.addView(styleCol)
                extrudeSubWrap.addView(modeAndStyleRow)

                extLenSlider = createSlider(
                    "Panjang Ekor",
                    MotionConfig.MIN_EXTRUDE_LENGTH,
                    MotionConfig.MAX_EXTRUDE_LENGTH,
                    "%"
                ) { v, isFinal ->
                    commitSettings(immediate = isFinal) { putInt(MotionConfig.KEY_EXTRUDE_LENGTH, v) }
                }.also { extrudeSubWrap.addView(it.first) }.second

                extThickSlider = createSlider(
                    "Ketebalan",
                    MotionConfig.MIN_EXTRUDE_THICKNESS,
                    MotionConfig.MAX_EXTRUDE_THICKNESS,
                    "%"
                ) { v, isFinal ->
                    commitSettings(immediate = isFinal) { putInt(MotionConfig.KEY_EXTRUDE_THICKNESS, v) }
                }.also { extrudeSubWrap.addView(it.first) }.second

                extIntSlider = createSlider(
                    "Intensitas",
                    MotionConfig.MIN_EXTRUDE_INTENSITY,
                    MotionConfig.MAX_EXTRUDE_INTENSITY,
                    "%"
                ) { v, isFinal ->
                    commitSettings(immediate = isFinal) { putInt(MotionConfig.KEY_EXTRUDE_INTENSITY, v) }
                }.also { extrudeSubWrap.addView(it.first) }.second

                body.addView(extrudeSubWrap)
            }
        )

        // Card 4: GPS & Kecepatan (Header Switch + Edge Pill Size & Opacity + Mode GPS)
        gpsMasterSwitch = Switch(this).apply {
            styleSwitch(this)
            setOnCheckedChangeListener { _, isChecked ->
                if (isSyncingUi) return@setOnCheckedChangeListener
                if (isChecked && !hasLocationPermission()) {
                    locationPermLauncher.launch(
                        arrayOf(
                            Manifest.permission.ACCESS_FINE_LOCATION,
                            Manifest.permission.ACCESS_COARSE_LOCATION
                        )
                    )
                } else {
                    commitSettings(immediate = true, animateLayout = true) {
                        putBoolean(MotionConfig.KEY_GPS_MASTER_ENABLED, isChecked)
                    }
                }
            }
        }
        contentLayout.addView(
            createAccordionCard(CARD_GPS, "GPS & Kecepatan", gpsMasterSwitch) { body ->
                gpsOffHint = TextView(this).apply {
                    text = "GPS nonaktif. Aktifkan sakelar di header untuk memakai mode adaptif & Edge Pill kecepatan."
                    textSize = 12f
                    setTextColor(COLOR_TEXT_SECONDARY)
                    setPadding(0, dp(2), 0, dp(2))
                }
                body.addView(gpsOffHint)

                gpsSubWrap = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

                val pillSwitchPair = createSwitchRow("Aktifkan GPS Overlay (Edge Pill)", null) { checked ->
                    commitSettings(immediate = true) {
                        putBoolean(MotionConfig.KEY_EDGE_PILL_ENABLED, checked)
                    }
                }
                edgePillSwitch = pillSwitchPair.second
                gpsSubWrap.addView(pillSwitchPair.first)

                pillSizeSlider = createSlider(
                    "Ukuran Edge Pill",
                    MotionOverlayService.MIN_EDGE_PILL_SIZE,
                    MotionOverlayService.MAX_EDGE_PILL_SIZE,
                    "%"
                ) { v, isFinal ->
                    commitSettings(immediate = isFinal) {
                        putInt(MotionOverlayService.KEY_EDGE_PILL_SIZE, v)
                    }
                }.also { gpsSubWrap.addView(it.first) }.second

                pillOpacitySlider = createSlider(
                    "Opasitas Edge Pill",
                    MotionOverlayService.MIN_EDGE_PILL_OPACITY,
                    MotionOverlayService.MAX_EDGE_PILL_OPACITY,
                    "%"
                ) { v, isFinal ->
                    commitSettings(immediate = isFinal) {
                        putInt(MotionOverlayService.KEY_EDGE_PILL_OPACITY, v)
                    }
                }.also { gpsSubWrap.addView(it.first) }.second

                gpsSubWrap.addView(buildChipGroup(
                    "Sisi Pill",
                    listOf(
                        MotionConfig.EDGE_PILL_LEFT to "Kiri",
                        MotionConfig.EDGE_PILL_RIGHT to "Kanan"
                    ),
                    pillSideChips,
                    compact = true
                ) { v ->
                    commitSettings(immediate = true) { putString(MotionConfig.KEY_EDGE_PILL_SIDE, v) }
                })

                gpsSubWrap.addView(buildChipGroup(
                    "Mode GPS",
                    listOf(
                        MotionOverlayService.GPS_MODE_SENSOR_ONLY to "Sensor Murni",
                        MotionOverlayService.GPS_MODE_ADAPTIVE to "GPS Adaptif"
                    ),
                    gpsModeChips,
                    compact = true
                ) { v ->
                    commitSettings(immediate = true) { putString(MotionOverlayService.KEY_GPS_MODE, v) }
                })

                body.addView(gpsSubWrap)
            }
        )

        // Card 5: Otomatisasi & Hemat Daya (Smart Pause + Auto Disable)
        contentLayout.addView(
            createAccordionCard(CARD_AUTO, "Otomatisasi & Hemat Daya") { body ->
                val spSub = TextView(this).apply {
                    textSize = 11.5f
                    setTextColor(COLOR_TEXT_SECONDARY)
                    setPadding(0, dp(2), 0, 0)
                }
                smartPauseSubText = spSub
                val spRow = createSwitchRow("Smart Pause (Jeda Otomatis)", spSub) { checked ->
                    commitSettings(immediate = true, animateLayout = true) {
                        putBoolean(MotionConfig.KEY_SMART_PAUSE, checked)
                    }
                }
                smartPauseSwitch = spRow.second
                body.addView(spRow.first)

                smartPausePresetRow = buildIntPresetRow(
                    listOf(10 to "10d", 15 to "15d", 20 to "20d", 30 to "30d"),
                    smartPausePresetChips
                ) { sec ->
                    commitSettings(immediate = true) {
                        putInt(MotionOverlayService.KEY_SMART_PAUSE_DELAY_SEC, sec)
                    }
                }
                body.addView(smartPausePresetRow)

                body.addView(makeDivider(topMarginDp = 12, bottomMarginDp = 10))

                val adSub = TextView(this).apply {
                    textSize = 11.5f
                    setTextColor(COLOR_TEXT_SECONDARY)
                    setPadding(0, dp(2), 0, 0)
                }
                autoDisableSubText = adSub
                val adRow = createSwitchRow("Auto Disable (Mati Otomatis)", adSub) { checked ->
                    commitSettings(immediate = true, animateLayout = true) {
                        putBoolean(MotionOverlayService.KEY_AUTO_DISABLE_ENABLED, checked)
                    }
                }
                autoDisableSwitch = adRow.second
                body.addView(adRow.first)

                autoDisablePresetRow = buildIntPresetRow(
                    listOf(3 to "3m", 5 to "5m", 10 to "10m"),
                    autoDisablePresetChips
                ) { min ->
                    commitSettings(immediate = true) {
                        putInt(MotionOverlayService.KEY_AUTO_DISABLE_DELAY_MIN, min)
                    }
                }
                body.addView(autoDisablePresetRow)

                body.addView(TextView(this).apply {
                    text = "Tips: Jika berhenti lama dan ingin Auto-Start GPS tetap standby, nonaktifkan Auto Disable atau naikkan ke 10m."
                    textSize = 11f
                    setTextColor(COLOR_TEXT_MUTED)
                    setPadding(0, dp(10), 0, 0)
                })
            }
        )

        // Card 6: Pembaruan Aplikasi (Collapsed by default)
        contentLayout.addView(
            createAccordionCard(CARD_UPDATE, "Pembaruan Aplikasi") { body ->
                val currentVersion = try {
                    packageManager.getPackageInfo(packageName, 0).versionName ?: "2.0.0"
                } catch (_: Exception) {
                    "2.0.0"
                }
                body.addView(TextView(this).apply {
                    text = "Versi saat ini: v$currentVersion"
                    textSize = 12f
                    setTextColor(COLOR_TEXT_SECONDARY)
                    setPadding(0, 0, 0, dp(10))
                })
                body.addView(Button(this).apply {
                    text = "Cek Update Sekarang"
                    textSize = 13f
                    isAllCaps = false
                    isFocusable = false
                    setTextColor(Color.WHITE)
                    background = roundedBg(COLOR_SURFACE, dp(10), 0x33FFFFFF, dp(1))
                    setPadding(dp(12), dp(10), dp(12), dp(10))
                    setOnClickListener {
                        Toast.makeText(this@MainActivity, "Mengecek versi terbaru...", Toast.LENGTH_SHORT).show()
                        UpdateChecker.checkForUpdate(this@MainActivity, currentVersion)
                    }
                })
            }
        )

        scrollView.addView(contentLayout)
        root.addView(scrollView)
        setContentView(root)
    }

    private fun buildPreviewCard(): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBg(COLOR_CARD, dp(16), COLOR_DIVIDER, dp(1))
            setPadding(dp(14), dp(12), dp(14), dp(12))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
        }

        card.addView(TextView(this).apply {
            text = "Preview Tampilan Overlay"
            textSize = 13.5f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(COLOR_TEXT_PRIMARY)
            setPadding(0, 0, 0, dp(10))
        })

        // Split Row: Left phone frame, Right 6-row summary
        val split = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        phonePreview = PhoneOverlayPreviewView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(96), dp(196)).apply {
                marginEnd = dp(14)
            }
            onSimulationStateChanged = { running ->
                if (::simBtn.isInitialized) {
                    simBtn.text = if (running) "Berjalan..." else "Simulasi Gerak"
                    simBtn.background = roundedBg(
                        if (running) 0xFF1E3A5F.toInt() else COLOR_SURFACE,
                        dp(8),
                        if (running) COLOR_CYAN else 0x33FFFFFF,
                        dp(1)
                    )
                    simBtn.setTextColor(if (running) Color.WHITE else COLOR_TEXT_PRIMARY)
                }
            }
        }
        split.addView(phonePreview)

        val summaryCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }

        val r1 = addSummaryRow(summaryCol, "Profil kendaraan :", hasSwatch = false, includeDivider = true)
        sumProfile = r1.first
        val r2 = addSummaryRow(summaryCol, "Pola Sebaran :", hasSwatch = false, includeDivider = true)
        sumSpread = r2.first
        val r3 = addSummaryRow(summaryCol, "Warna :", hasSwatch = true, includeDivider = true)
        sumColor = r3.first
        sumColorSwatch = r3.second!!
        val r4 = addSummaryRow(summaryCol, "Jarak gerak :", hasSwatch = false, includeDivider = true)
        sumMotion = r4.first
        val r5 = addSummaryRow(summaryCol, "GPS & kecepatan :", hasSwatch = false, includeDivider = true)
        sumGps = r5.first
        val r6 = addSummaryRow(summaryCol, "Smart Pause :", hasSwatch = false, includeDivider = false)
        sumPause = r6.first

        split.addView(summaryCol)
        card.addView(split)

        // Bottom-right controls inside Preview Card
        val controlsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            setPadding(0, dp(10), 0, 0)
        }

        simBtn = TextView(this).apply {
            text = "Simulasi Gerak"
            textSize = 11.5f
            isFocusable = false
            setTextColor(COLOR_TEXT_PRIMARY)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            background = roundedBg(COLOR_SURFACE, dp(8), 0x33FFFFFF, dp(1))
            setPadding(dp(12), dp(7), dp(12), dp(7))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(8) }
            setOnClickListener {
                phonePreview.triggerSimulation()
            }
        }
        controlsRow.addView(simBtn)

        previewModeBtn = TextView(this).apply {
            textSize = 11.5f
            isFocusable = false
            setTextColor(Color.WHITE)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            background = roundedBg(0xFF334155.toInt(), dp(8), 0x33FFFFFF, dp(1))
            setPadding(dp(12), dp(7), dp(12), dp(7))
            setOnClickListener {
                commitSettings(immediate = false) {
                    putBoolean(MotionConfig.KEY_PREVIEW_DARK, !settings.previewDark)
                }
            }
        }
        controlsRow.addView(previewModeBtn)

        card.addView(controlsRow)
        return card
    }

    private fun addSummaryRow(
        parent: LinearLayout,
        label: String,
        hasSwatch: Boolean,
        includeDivider: Boolean
    ): Pair<TextView, View?> {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(5), 0, dp(5))
        }
        row.addView(TextView(this).apply {
            text = label
            textSize = 11f
            setTextColor(COLOR_TEXT_SECONDARY)
            setPadding(0, 0, dp(6), 0)
        })
        val valueTv = TextView(this).apply {
            textSize = 11f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(COLOR_CYAN)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            maxLines = 2
        }
        row.addView(valueTv)

        var swatch: View? = null
        if (hasSwatch) {
            swatch = View(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(14), dp(14)).apply {
                    marginStart = dp(6)
                }
            }
            row.addView(swatch)
        }
        parent.addView(row)
        if (includeDivider) {
            parent.addView(makeDivider(0, 0))
        }
        return valueTv to swatch
    }

    private fun buildColorPickerSection(): View {
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.TOP
            setPadding(0, dp(8), 0, dp(6))
        }

        // Left: 2D Hue×Saturation Spectrum Box + Value/Brightness Slider underneath
        val leftCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.15f).apply {
                marginEnd = dp(12)
            }
        }

        spectrumView = SpectrumColorPickerView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(88)
            ).apply { bottomMargin = dp(8) }
            onHueSatChanged = { hue, sat, isFinal ->
                currentHue = hue
                currentSat = sat
                val newColor = Color.HSVToColor(floatArrayOf(currentHue, currentSat, currentVal))
                valueSlider.setHueSat(currentHue, currentSat, currentVal)
                commitSettings(immediate = isFinal) {
                    putInt(MotionConfig.KEY_COLOR, newColor)
                }
            }
        }
        leftCol.addView(spectrumView)

        valueSlider = ValueSliderView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(22)
            )
            onValueChanged = { value, isFinal ->
                currentVal = value
                val newColor = Color.HSVToColor(floatArrayOf(currentHue, currentSat, currentVal))
                spectrumView.setHsv(currentHue, currentSat, currentVal)
                commitSettings(immediate = isFinal) {
                    putInt(MotionConfig.KEY_COLOR, newColor)
                }
            }
        }
        leftCol.addView(valueSlider)
        wrap.addView(leftCol)

        // Right: Clickable Hex Input Card + Color Preview Swatch
        val rightCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.95f)
        }

        val inputRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val hexBox = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = roundedBg(COLOR_SURFACE, dp(10), 0x33FFFFFF, dp(1))
            setPadding(dp(10), dp(10), dp(10), dp(10))
            isFocusable = false
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(8)
            }
            setOnClickListener { showHexInputDialog() }
        }

        val hexTextCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        hexTextCol.addView(TextView(this).apply {
            text = "Input Hex:"
            textSize = 10f
            setTextColor(COLOR_TEXT_SECONDARY)
        })
        hexCodeText = TextView(this).apply {
            text = "#FFFFFF"
            textSize = 13.5f
            typeface = Typeface.MONOSPACE
            setTextColor(Color.WHITE)
        }
        hexTextCol.addView(hexCodeText)
        hexBox.addView(hexTextCol)
        hexBox.addView(EditIconView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(18), dp(18))
        })
        inputRow.addView(hexBox)

        colorPreviewSwatch = View(this).apply {
            isFocusable = false
            layoutParams = LinearLayout.LayoutParams(dp(36), dp(36))
            setOnClickListener { showHexInputDialog() }
        }
        inputRow.addView(colorPreviewSwatch)

        rightCol.addView(inputRow)
        rightCol.addView(TextView(this).apply {
            text = "Ketuk hex atau preview untuk input manual 6 digit"
            textSize = 10.5f
            setTextColor(COLOR_TEXT_MUTED)
            setPadding(dp(2), dp(6), 0, 0)
        })

        wrap.addView(rightCol)
        return wrap
    }

    private fun showHexInputDialog() {
        val dialog = AlertDialog.Builder(this).create()
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBg(COLOR_CARD, dp(18), 0x33FFFFFF, dp(1))
            setPadding(dp(20), dp(18), dp(20), dp(16))
        }

        container.addView(TextView(this).apply {
            text = "Input Kode Warna Hex"
            textSize = 15f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(Color.WHITE)
        })
        container.addView(TextView(this).apply {
            text = "Masukkan 6 digit kode RGB (contoh: #FFFFFF atau 38BDF8)"
            textSize = 11.5f
            setTextColor(COLOR_TEXT_SECONDARY)
            setPadding(0, dp(4), 0, dp(12))
        })

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val liveSwatch = View(this).apply {
            background = ovalBg(settings.dotColor, 0x66FFFFFF, dp(1))
            layoutParams = LinearLayout.LayoutParams(dp(40), dp(40)).apply {
                marginEnd = dp(10)
            }
        }
        row.addView(liveSwatch)

        val editText = EditText(this).apply {
            setText(formatHex(settings.dotColor))
            setSelection(text.length)
            setTextColor(Color.WHITE)
            setHintTextColor(COLOR_TEXT_MUTED)
            hint = "#FFFFFF"
            textSize = 15f
            typeface = Typeface.MONOSPACE
            background = roundedBg(COLOR_SURFACE, dp(10), 0x4438BDF8, dp(1))
            setPadding(dp(12), dp(10), dp(12), dp(10))
            inputType = InputType.TYPE_CLASS_TEXT or
                InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            filters = arrayOf(InputFilter.LengthFilter(7))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        row.addView(editText)
        container.addView(row)

        val errorText = TextView(this).apply {
            textSize = 11f
            setTextColor(0xFFF87171.toInt())
            visibility = View.GONE
            setPadding(0, dp(6), 0, 0)
        }
        container.addView(errorText)

        editText.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                val input = s?.toString().orEmpty()
                val parsed = parseHexInput(input)
                if (parsed != null) {
                    liveSwatch.background = ovalBg(parsed, 0x66FFFFFF, dp(1))
                    errorText.visibility = View.GONE
                } else {
                    val trimmed = input.trim().removePrefix("#")
                    errorText.text = if (trimmed.length == 5) {
                        "Kurang 1 karakter: gunakan 6 digit RGB (contoh #FFFFFF)."
                    } else {
                        "Format belum valid (gunakan 6 karakter 0–9 / A–F)."
                    }
                    errorText.visibility = if (trimmed.isEmpty()) View.GONE else View.VISIBLE
                }
            }
        })

        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPadding(0, dp(16), 0, 0)
        }

        btnRow.addView(TextView(this).apply {
            text = "Batal"
            textSize = 13f
            setTextColor(COLOR_TEXT_SECONDARY)
            setPadding(dp(14), dp(9), dp(14), dp(9))
            setOnClickListener { dialog.dismiss() }
        })

        btnRow.addView(TextView(this).apply {
            text = "Terapkan"
            textSize = 13f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(Color.WHITE)
            background = roundedBg(COLOR_ACCENT, dp(9))
            setPadding(dp(16), dp(9), dp(16), dp(9))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(8) }
            setOnClickListener {
                val parsed = parseHexInput(editText.text.toString())
                if (parsed == null) {
                    val trimmed = editText.text.toString().trim().removePrefix("#")
                    errorText.text = if (trimmed.length == 5) {
                        "Gunakan 6 digit RGB (contoh #FFFFFF, bukan 5 digit)."
                    } else {
                        "Masukkan 6 digit hex valid (contoh #38BDF8)."
                    }
                    errorText.visibility = View.VISIBLE
                } else {
                    commitSettings(immediate = true, syncHsv = true) {
                        putInt(MotionConfig.KEY_COLOR, parsed)
                    }
                    dialog.dismiss()
                }
            }
        })
        container.addView(btnRow)

        dialog.setView(container)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        dialog.show()
    }

    private fun createAccordionCard(
        cardId: String,
        title: String,
        headerSwitch: Switch? = null,
        builder: (LinearLayout) -> Unit
    ): LinearLayout {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBg(COLOR_CARD, dp(16), COLOR_DIVIDER, dp(1))
            setPadding(dp(16), dp(12), dp(16), dp(12))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
        }

        val chevron = ChevronView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(24), dp(24)).apply {
                marginStart = dp(8)
            }
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isFocusable = false
            setPadding(0, dp(2), 0, dp(2))
            addView(TextView(this@MainActivity).apply {
                text = title
                textSize = 14f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                setTextColor(COLOR_TEXT_PRIMARY)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            if (headerSwitch != null) {
                addView(headerSwitch)
            }
            addView(chevron)
        }

        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(10), 0, dp(2))
        }
        builder(body)

        val initiallyExpanded = expandedState[cardId] != false
        body.visibility = if (initiallyExpanded) View.VISIBLE else View.GONE
        chevron.rotation = if (initiallyExpanded) 0f else 180f

        header.setOnClickListener {
            val nextExpanded = !(expandedState[cardId] != false)
            expandedState[cardId] = nextExpanded
            prefs.edit().putBoolean(PREF_EXP_PREFIX + cardId, nextExpanded).apply()
            TransitionManager.beginDelayedTransition(contentLayout, AutoTransition().apply {
                duration = 180L
            })
            body.visibility = if (nextExpanded) View.VISIBLE else View.GONE
            chevron.animate().rotation(if (nextExpanded) 0f else 180f).setDuration(180L).start()
        }

        accordions[cardId] = AccordionHolder(body, chevron)
        card.addView(header)
        card.addView(body)
        return card
    }

    private fun makeChip(
        label: String,
        compact: Boolean = false,
        textSizeSp: Float = 12f,
        onClick: () -> Unit
    ): TextView {
        return TextView(this).apply {
            text = label
            textSize = textSizeSp
            maxLines = 1
            gravity = Gravity.CENTER
            isFocusable = false
            isFocusableInTouchMode = false
            setPadding(dp(if (compact) 4 else 8), dp(8), dp(if (compact) 4 else 8), dp(8))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener { onClick() }
        }
    }

    private fun buildChipGroup(
        label: String,
        options: List<Pair<String, String>>,
        map: MutableMap<String, TextView>,
        compact: Boolean = false,
        textSizeSp: Float = 12f,
        onSelect: (String) -> Unit
    ): LinearLayout {
        val wrapper = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(4), 0, dp(6))
        }
        wrapper.addView(TextView(this).apply {
            text = label
            textSize = 11.5f
            setTextColor(COLOR_TEXT_SECONDARY)
            setPadding(0, 0, 0, dp(5))
        })
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        options.forEachIndexed { idx, (id, textLabel) ->
            val chip = makeChip(textLabel, compact = compact, textSizeSp = textSizeSp) {
                onSelect(id)
            }
            val lp = chip.layoutParams as LinearLayout.LayoutParams
            lp.marginEnd = if (idx < options.lastIndex) dp(5) else 0
            chip.layoutParams = lp
            map[id] = chip
            row.addView(chip)
        }
        wrapper.addView(row)
        return wrapper
    }

    private fun buildIntPresetRow(
        options: List<Pair<Int, String>>,
        map: MutableMap<Int, TextView>,
        onSelect: (Int) -> Unit
    ): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(6), 0, dp(2))
        }
        options.forEachIndexed { idx, (value, label) ->
            val chip = makeChip(label, compact = true, textSizeSp = 12f) {
                onSelect(value)
            }
            val lp = chip.layoutParams as LinearLayout.LayoutParams
            lp.marginEnd = if (idx < options.lastIndex) dp(6) else 0
            chip.layoutParams = lp
            map[value] = chip
            row.addView(chip)
        }
        return row
    }

    private fun createSwitchRow(
        label: String,
        subtitleView: TextView?,
        onChanged: (Boolean) -> Unit
    ): Pair<LinearLayout, Switch> {
        val sw = Switch(this).apply {
            styleSwitch(this)
            setOnCheckedChangeListener { _, isChecked ->
                if (!isSyncingUi) onChanged(isChecked)
            }
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, dp(4))
            val textCol = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(10)
                }
            }
            textCol.addView(TextView(this@MainActivity).apply {
                text = label
                textSize = 13f
                setTextColor(COLOR_TEXT_PRIMARY)
            })
            if (subtitleView != null) {
                textCol.addView(subtitleView)
            }
            addView(textCol)
            addView(sw)
        }
        return row to sw
    }

    private fun createSlider(
        label: String,
        min: Int,
        max: Int,
        suffix: String,
        onChanged: (Int, Boolean) -> Unit
    ): Pair<LinearLayout, SliderHolder> {
        val wrapper = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(6), 0, dp(4))
        }
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val valueTv = TextView(this).apply {
            text = "$min$suffix"
            textSize = 12f
            setTextColor(COLOR_CYAN)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        top.addView(TextView(this).apply {
            text = label
            textSize = 12f
            setTextColor(0xFFCBD5E1.toInt())
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        top.addView(valueTv)
        wrapper.addView(top)

        val seek = SeekBar(this).apply {
            this.max = (max - min).coerceAtLeast(1)
            isFocusable = false
            isFocusableInTouchMode = false
            progressTintList = ColorStateList.valueOf(COLOR_CYAN)
            thumbTintList = ColorStateList.valueOf(0xFFBAE6FD.toInt())
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    val v = min + progress
                    valueTv.text = "$v$suffix"
                    if (!isSyncingUi && fromUser) onChanged(v, false)
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
                override fun onStopTrackingTouch(seekBar: SeekBar?) {
                    if (!isSyncingUi) {
                        val v = min + (seekBar?.progress ?: 0)
                        onChanged(v, true)
                    }
                }
            })
        }
        wrapper.addView(seek)
        return wrapper to SliderHolder(seek, valueTv, min, suffix)
    }

    private fun makeDivider(topMarginDp: Int, bottomMarginDp: Int): View {
        return View(this).apply {
            setBackgroundColor(COLOR_DIVIDER)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                1.coerceAtLeast(dpF(0.8f).roundToInt())
            ).apply {
                topMargin = dp(topMarginDp)
                bottomMargin = dp(bottomMarginDp)
            }
        }
    }

    private fun updateServiceStatusUi() {
        val enabled = isServiceEnabled() && Settings.canDrawOverlays(this)
        val profileLabel = MotionConfig.profileById(settings.preset)?.label ?: "Kustom"
        statusText.text = if (enabled) {
            "Aktif · Profil $profileLabel"
        } else {
            "Nonaktif · Siap digunakan"
        }
        statusText.setTextColor(if (enabled) COLOR_GREEN else COLOR_TEXT_SECONDARY)
        toggleServiceBtn.text = if (enabled) "Matikan Overlay" else "Aktifkan Overlay"
        toggleServiceBtn.background = roundedBg(
            if (enabled) COLOR_RED else COLOR_ACCENT,
            dp(14)
        )
    }

    private fun syncSlider(holder: SliderHolder, value: Int) {
        val clamped = (value - holder.min).coerceIn(0, holder.seekBar.max)
        if (holder.seekBar.progress != clamped) {
            holder.seekBar.progress = clamped
        }
        holder.valueText.text = "${holder.min + clamped}${holder.suffix}"
    }

    private fun syncAllViewsFromState(animateLayout: Boolean) {
        if (!::scrollView.isInitialized) return

        if (animateLayout) {
            TransitionManager.beginDelayedTransition(contentLayout, AutoTransition().apply {
                duration = 160L
            })
        }

        isSyncingUi = true
        try {
            updateServiceStatusUi()

            // Preview card + 6 summary rows
            phonePreview.applySettings(
                s = settings,
                edgePillSizePercent = edgePillSize,
                edgePillOpacityPercent = edgePillOpacity,
                gpsMode = gpsMode
            )

            val profileLabel = MotionConfig.profileById(settings.preset)?.label ?: "Kustom"
            val patternLabel = if (settings.pattern == MotionConfig.PATTERN_RAINDROP) "Rintik" else "Dinamis"
            val areaLabel = if (settings.areaMode == MotionConfig.AREA_SIDES) "pinggir" else "full sisi"
            val densityLabel = when (settings.density) {
                MotionConfig.DENSITY_LOW -> "sedikit"
                MotionConfig.DENSITY_HIGH -> "banyak"
                else -> "normal"
            }
            val shapeLabel = when (settings.shape) {
                MotionConfig.SHAPE_SQUARE -> "kotak"
                MotionConfig.SHAPE_DIAMOND -> "wajik"
                MotionConfig.SHAPE_TRIANGLE -> "segitiga"
                MotionConfig.SHAPE_STAR -> "bintang"
                else -> "bulat"
            }
            val hexStr = formatHex(settings.dotColor)
            val motionStr = if (!settings.extrudeEnabled) {
                "Nonaktif"
            } else {
                val m = if (settings.extrudeMode == MotionConfig.EXTRUDE_MODE_IMPULSE) "Sentakan" else "Speed"
                val st = if (settings.extrudeStyle == MotionConfig.EXTRUDE_STYLE_SOLID) "solid" else "putus"
                "$m, $st"
            }
            val gpsStr = when {
                !settings.gpsMasterEnabled -> "Nonaktif"
                gpsMode == MotionOverlayService.GPS_MODE_SENSOR_ONLY -> "Sensor Murni"
                else -> "Aktif"
            }
            val pauseStr = if (settings.smartPauseEnabled) {
                "Aktif (${smartPauseDelaySec}d)"
            } else {
                "Nonaktif"
            }

            sumProfile.text = profileLabel
            sumSpread.text = "$patternLabel, $areaLabel, $densityLabel, $shapeLabel"
            sumColor.text = "Spektrum ; $hexStr"
            sumColorSwatch.background = ovalBg(settings.dotColor, 0x66FFFFFF, dp(1))
            sumMotion.text = motionStr
            sumGps.text = gpsStr
            sumPause.text = pauseStr

            previewModeBtn.text = if (settings.previewDark) "Mode Gelap" else "Mode Terang"
            previewModeBtn.background = roundedBg(
                if (settings.previewDark) 0xFF334155.toInt() else 0xFFE2E8F0.toInt(),
                dp(8),
                0x44FFFFFF,
                dp(1)
            )
            previewModeBtn.setTextColor(if (settings.previewDark) Color.WHITE else 0xFF0F172A.toInt())

            // Chips
            profileChips.forEach { (id, chip) -> updateChipVisual(chip, settings.preset == id, compact = true) }
            patternChips.forEach { (id, chip) -> updateChipVisual(chip, settings.pattern == id) }
            areaChips.forEach { (id, chip) -> updateChipVisual(chip, settings.areaMode == id) }
            densityChips.forEach { (id, chip) -> updateChipVisual(chip, settings.density == id) }
            shapeChips.forEach { (id, chip) -> updateChipVisual(chip, settings.shape == id, compact = true) }
            extrudeModeChips.forEach { (id, chip) -> updateChipVisual(chip, settings.extrudeMode == id, compact = true) }
            extrudeStyleChips.forEach { (id, chip) -> updateChipVisual(chip, settings.extrudeStyle == id, compact = true) }
            pillSideChips.forEach { (id, chip) -> updateChipVisual(chip, settings.edgePillSide == id, compact = true) }
            gpsModeChips.forEach { (id, chip) -> updateChipVisual(chip, gpsMode == id, compact = true) }
            smartPausePresetChips.forEach { (sec, chip) -> updateChipVisual(chip, smartPauseDelaySec == sec, compact = true) }
            autoDisablePresetChips.forEach { (min, chip) -> updateChipVisual(chip, autoDisableDelayMin == min, compact = true) }

            // Color Picker
            spectrumView.setHsv(currentHue, currentSat, currentVal)
            valueSlider.setHueSat(currentHue, currentSat, currentVal)
            hexCodeText.text = hexStr
            colorPreviewSwatch.background = ovalBg(settings.dotColor, 0x66FFFFFF, dp(2))

            // Sliders
            syncSlider(sizeSlider, settings.size)
            syncSlider(opacitySlider, settings.opacity)
            syncSlider(spreadSlider, settings.spreadPercent)
            syncSlider(sensSlider, settings.sensitivity)
            syncSlider(extLenSlider, settings.extrudeLength)
            syncSlider(extThickSlider, settings.extrudeThickness)
            syncSlider(extIntSlider, settings.extrudeIntensity)
            syncSlider(pillSizeSlider, edgePillSize)
            syncSlider(pillOpacitySlider, edgePillOpacity)

            // Switches & Conditional Sections
            extrudeSwitch.isChecked = settings.extrudeEnabled
            extrudeSubWrap.visibility = if (settings.extrudeEnabled) View.VISIBLE else View.GONE
            extrudeOffHint.visibility = if (settings.extrudeEnabled) View.GONE else View.VISIBLE

            gpsMasterSwitch.isChecked = settings.gpsMasterEnabled
            edgePillSwitch.isChecked = settings.edgePillEnabled
            gpsSubWrap.visibility = if (settings.gpsMasterEnabled) View.VISIBLE else View.GONE
            gpsOffHint.visibility = if (settings.gpsMasterEnabled) View.GONE else View.VISIBLE

            smartPauseSwitch.isChecked = settings.smartPauseEnabled
            smartPauseSubText.text = if (settings.smartPauseEnabled) {
                "Jeda overlay saat kendaraan berhenti > $smartPauseDelaySec detik"
            } else {
                "Nonaktif — overlay tetap berjalan saat berhenti"
            }
            smartPausePresetRow.visibility = if (settings.smartPauseEnabled) View.VISIBLE else View.GONE

            autoDisableSwitch.isChecked = autoDisableEnabled
            autoDisableSubText.text = if (autoDisableEnabled) {
                "Matikan overlay otomatis setelah $autoDisableDelayMin menit diam"
            } else {
                "Nonaktif — layanan tetap aktif sampai dimatikan manual"
            }
            autoDisablePresetRow.visibility = if (autoDisableEnabled) View.VISIBLE else View.GONE
        } finally {
            isSyncingUi = false
        }
    }

    // --- Custom Vector Chevron Icon (zero external drawable dependency) ---
    private class ChevronView(context: Context) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF94A3B8.toInt()
            style = Paint.Style.STROKE
            strokeWidth = 2f * context.resources.displayMetrics.density
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val path = Path()

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val cx = width / 2f
            val cy = height / 2f
            val halfW = width * 0.24f
            val halfH = height * 0.13f
            path.reset()
            path.moveTo(cx - halfW, cy + halfH)
            path.lineTo(cx, cy - halfH)
            path.lineTo(cx + halfW, cy + halfH)
            canvas.drawPath(path, paint)
        }
    }

    // --- Custom Vector Pencil Icon ---
    private class EditIconView(context: Context) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFCBD5E1.toInt()
            style = Paint.Style.STROKE
            strokeWidth = 1.6f * context.resources.displayMetrics.density
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val path = Path()

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            path.reset()
            path.moveTo(w * 0.22f, h * 0.78f)
            path.lineTo(w * 0.28f, h * 0.56f)
            path.lineTo(w * 0.68f, h * 0.16f)
            path.lineTo(w * 0.84f, h * 0.32f)
            path.lineTo(w * 0.44f, h * 0.72f)
            path.close()
            canvas.drawPath(path, paint)
            canvas.drawLine(w * 0.60f, h * 0.24f, w * 0.76f, h * 0.40f, paint)
        }
    }

    // --- 2D Hue × Saturation Spectrum Picker (matches reference rainbow spectrum) ---
    private class SpectrumColorPickerView(context: Context) : View(context) {
        var onHueSatChanged: ((hue: Float, sat: Float, isFinal: Boolean) -> Unit)? = null

        private val pxPerDp = context.resources.displayMetrics.density
        private val cornerR = 10f * pxPerDp
        private val rect = RectF()
        private val clipPath = Path()
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val cursorOuterPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xAA000000.toInt()
            style = Paint.Style.STROKE
            strokeWidth = 3f * pxPerDp
        }
        private val cursorInnerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = 1.8f * pxPerDp
        }

        private val hueColors = intArrayOf(
            Color.HSVToColor(floatArrayOf(0f, 1f, 1f)),
            Color.HSVToColor(floatArrayOf(60f, 1f, 1f)),
            Color.HSVToColor(floatArrayOf(120f, 1f, 1f)),
            Color.HSVToColor(floatArrayOf(180f, 1f, 1f)),
            Color.HSVToColor(floatArrayOf(240f, 1f, 1f)),
            Color.HSVToColor(floatArrayOf(300f, 1f, 1f)),
            Color.HSVToColor(floatArrayOf(360f, 1f, 1f))
        )

        private var hueShader: LinearGradient? = null
        private var satShader: LinearGradient? = null
        private var lastW = 0
        private var lastH = 0

        private var hue = 0f
        private var sat = 0f
        private var value = 1f

        fun setHsv(h: Float, s: Float, v: Float) {
            hue = h.coerceIn(0f, 360f)
            sat = s.coerceIn(0f, 1f)
            value = v.coerceIn(0f, 1f)
            invalidate()
        }

        private fun ensureShaders(w: Int, h: Int) {
            if (w == lastW && h == lastH && hueShader != null && satShader != null) return
            lastW = w
            lastH = h
            hueShader = LinearGradient(
                0f, 0f, w.toFloat(), 0f,
                hueColors, null, Shader.TileMode.CLAMP
            )
            satShader = LinearGradient(
                0f, 0f, 0f, h.toFloat(),
                Color.TRANSPARENT, Color.WHITE, Shader.TileMode.CLAMP
            )
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            if (width <= 0 || height <= 0) return
            ensureShaders(width, height)
            rect.set(0f, 0f, width.toFloat(), height.toFloat())
            clipPath.reset()
            clipPath.addRoundRect(rect, cornerR, cornerR, Path.Direction.CW)

            canvas.save()
            canvas.clipPath(clipPath)

            // Exact HSV decomposition: V * ((1 - S) * White + S * Hue)
            paint.shader = hueShader
            paint.color = Color.WHITE
            canvas.drawRect(rect, paint)

            paint.shader = satShader
            canvas.drawRect(rect, paint)

            val darkAlpha = ((1f - value) * 255f).roundToInt().coerceIn(0, 255)
            if (darkAlpha > 0) {
                paint.shader = null
                paint.color = Color.argb(darkAlpha, 0, 0, 0)
                canvas.drawRect(rect, paint)
            }
            canvas.restore()

            val cx = (hue / 360f).coerceIn(0f, 1f) * width
            val cy = (1f - sat).coerceIn(0f, 1f) * height
            val radius = 7f * pxPerDp
            canvas.drawCircle(cx, cy, radius, cursorOuterPaint)
            canvas.drawCircle(cx, cy, radius, cursorInnerPaint)
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (width <= 0 || height <= 0) return false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                    parent?.requestDisallowInterceptTouchEvent(true)
                    hue = (event.x / width.toFloat()).coerceIn(0f, 1f) * 360f
                    sat = 1f - (event.y / height.toFloat()).coerceIn(0f, 1f)
                    invalidate()
                    onHueSatChanged?.invoke(hue, sat, false)
                    return true
                }
                MotionEvent.ACTION_UP -> {
                    parent?.requestDisallowInterceptTouchEvent(false)
                    hue = (event.x / width.toFloat()).coerceIn(0f, 1f) * 360f
                    sat = 1f - (event.y / height.toFloat()).coerceIn(0f, 1f)
                    invalidate()
                    onHueSatChanged?.invoke(hue, sat, true)
                    performClick()
                    return true
                }
                MotionEvent.ACTION_CANCEL -> {
                    parent?.requestDisallowInterceptTouchEvent(false)
                    onHueSatChanged?.invoke(hue, sat, true)
                    return true
                }
            }
            return super.onTouchEvent(event)
        }

        override fun performClick(): Boolean = super.performClick()
    }

    // --- Brightness / Value Slider directly beneath 2D Spectrum ---
    private class ValueSliderView(context: Context) : View(context) {
        var onValueChanged: ((value: Float, isFinal: Boolean) -> Unit)? = null

        private val pxPerDp = context.resources.displayMetrics.density
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val barRect = RectF()
        private val thumbStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xAA0F172A.toInt()
            style = Paint.Style.STROKE
            strokeWidth = 2f * pxPerDp
        }
        private val thumbFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }

        private var hue = 0f
        private var sat = 0f
        private var value = 1f
        private val hsvTmp = FloatArray(3)

        fun setHueSat(h: Float, s: Float, v: Float) {
            hue = h.coerceIn(0f, 360f)
            sat = s.coerceIn(0f, 1f)
            value = v.coerceIn(0f, 1f)
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            if (width <= 0 || height <= 0) return
            val pad = 8f * pxPerDp
            val barH = 10f * pxPerDp
            val top = (height - barH) * 0.5f
            barRect.set(pad, top, (width - pad).coerceAtLeast(pad + 1f), top + barH)

            hsvTmp[0] = hue
            hsvTmp[1] = sat
            hsvTmp[2] = 1f
            val endColor = Color.HSVToColor(hsvTmp)

            paint.shader = LinearGradient(
                barRect.left, 0f, barRect.right, 0f,
                Color.BLACK, endColor, Shader.TileMode.CLAMP
            )
            val rad = barH * 0.5f
            canvas.drawRoundRect(barRect, rad, rad, paint)

            val tx = barRect.left + value * barRect.width()
            val ty = height * 0.5f
            val tr = 8.5f * pxPerDp
            canvas.drawCircle(tx, ty, tr, thumbFill)
            canvas.drawCircle(tx, ty, tr, thumbStroke)
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (width <= 0) return false
            val pad = 8f * pxPerDp
            val span = (width - pad * 2f).coerceAtLeast(1f)
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                    parent?.requestDisallowInterceptTouchEvent(true)
                    value = ((event.x - pad) / span).coerceIn(0f, 1f)
                    invalidate()
                    onValueChanged?.invoke(value, false)
                    return true
                }
                MotionEvent.ACTION_UP -> {
                    parent?.requestDisallowInterceptTouchEvent(false)
                    value = ((event.x - pad) / span).coerceIn(0f, 1f)
                    invalidate()
                    onValueChanged?.invoke(value, true)
                    performClick()
                    return true
                }
                MotionEvent.ACTION_CANCEL -> {
                    parent?.requestDisallowInterceptTouchEvent(false)
                    onValueChanged?.invoke(value, true)
                    return true
                }
            }
            return super.onTouchEvent(event)
        }

        override fun performClick(): Boolean = super.performClick()
    }

    // --- Minimalist Phone Frame Live Preview + Simulasi Gerak + Mini Edge Pill ---
    private class PhoneOverlayPreviewView(context: Context) : View(context) {
        var onSimulationStateChanged: ((Boolean) -> Unit)? = null

        private var activeSettings: MotionConfig.MotionSettings? = null
        private var cachedDensity = ""
        private var points: List<RaindropLayout.DropPoint> = emptyList()
        private var pillSizePercent = MotionOverlayService.DEFAULT_EDGE_PILL_SIZE
        private var pillOpacityPercent = MotionOverlayService.DEFAULT_EDGE_PILL_OPACITY
        private var gpsMode = MotionOverlayService.GPS_MODE_ADAPTIVE

        private val pxPerDp = context.resources.displayMetrics.density
        private val frameRect = RectF()
        private val screenRect = RectF()
        private val screenClip = Path()
        private val shapePath = Path()
        private val shapeRect = RectF()
        private val pillRect = RectF()

        private val bezelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF1F2937.toInt()
            style = Paint.Style.FILL
        }
        private val bezelStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x8894A3B8.toInt()
            style = Paint.Style.STROKE
            strokeWidth = 1.6f * pxPerDp
        }
        private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val trailPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }
        private val notchPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF0F172A.toInt()
            style = Paint.Style.FILL
        }
        private val pillBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val pillBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val pillNumPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        private val pillUnitPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
        }

        private var dashEffect: DashPathEffect? = null
        private var lastDashKey = -1f

        private var animTime = 0f
        private var simActive = false
        private var simStartMs = 0L
        private val simDurationMs = 2_600L

        private val ticker = object : Runnable {
            override fun run() {
                animTime += 0.032f
                if (simActive && (SystemClock.uptimeMillis() - simStartMs) >= simDurationMs) {
                    simActive = false
                    onSimulationStateChanged?.invoke(false)
                }
                invalidate()
                postDelayed(this, 32L)
            }
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            post(ticker)
        }

        override fun onDetachedFromWindow() {
            removeCallbacks(ticker)
            super.onDetachedFromWindow()
        }

        fun applySettings(
            s: MotionConfig.MotionSettings,
            edgePillSizePercent: Int,
            edgePillOpacityPercent: Int,
            gpsMode: String
        ) {
            activeSettings = s
            pillSizePercent = edgePillSizePercent
            pillOpacityPercent = edgePillOpacityPercent
            this.gpsMode = gpsMode
            if (cachedDensity != s.density) {
                cachedDensity = s.density
                points = RaindropLayout.generateTile(s.density)
            }
            invalidate()
        }

        fun triggerSimulation() {
            simActive = true
            simStartMs = SystemClock.uptimeMillis()
            onSimulationStateChanged?.invoke(true)
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val s = activeSettings ?: return
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 4f || h <= 4f) return

            // Phone bezel & inner screen
            val bezelPad = 1.5f * pxPerDp
            val outerR = 17f * pxPerDp
            frameRect.set(bezelPad, bezelPad, w - bezelPad, h - bezelPad)
            canvas.drawRoundRect(frameRect, outerR, outerR, bezelPaint)
            canvas.drawRoundRect(frameRect, outerR, outerR, bezelStrokePaint)

            val inset = 4.2f * pxPerDp
            val innerR = 13.5f * pxPerDp
            screenRect.set(
                frameRect.left + inset,
                frameRect.top + inset,
                frameRect.right - inset,
                frameRect.bottom - inset
            )
            screenClip.reset()
            screenClip.addRoundRect(screenRect, innerR, innerR, Path.Direction.CW)

            canvas.save()
            canvas.clipPath(screenClip)

            val palette = MotionConfig.previewThemeById(s.previewTheme)
            val c1 = if (s.previewDark) palette.startColor else MotionConfig.PREVIEW_LIGHT_START
            val c2 = if (s.previewDark) palette.endColor else MotionConfig.PREVIEW_LIGHT_END
            bgPaint.shader = LinearGradient(
                screenRect.left, screenRect.top, screenRect.right, screenRect.bottom,
                c1, c2, Shader.TileMode.CLAMP
            )
            canvas.drawRect(screenRect, bgPaint)

            // Motion simulation curve (idle gentle drift vs burst test)
            val sw = screenRect.width()
            val sh = screenRect.height()
            val sensScale = (s.sensitivity / 100f).coerceIn(0.4f, 1.8f)

            val driftX: Float
            val driftY: Float
            val velX: Float
            val velY: Float
            val simSpeedKmh: Int

            if (simActive) {
                val u = ((SystemClock.uptimeMillis() - simStartMs).toFloat() / simDurationMs).coerceIn(0f, 1f)
                val envelope = sin(u * PI).toFloat()
                val wave = sin(u * PI * 3.0).toFloat()
                driftX = wave * envelope * 26f * pxPerDp * sensScale
                driftY = cos(u * PI * 2.0).toFloat() * envelope * 16f * pxPerDp * sensScale
                velX = cos(u * PI * 3.0).toFloat() * envelope * 1.1f * sensScale
                velY = -sin(u * PI * 2.0).toFloat() * envelope * 0.7f * sensScale
                simSpeedKmh = (envelope * 48f).roundToInt()
            } else {
                driftX = sin(animTime * 0.8f) * 6f * pxPerDp * sensScale
                driftY = 0f
                velX = cos(animTime * 0.8f) * 0.25f * sensScale
                velY = 0f
                simSpeedKmh = 0
            }

            // Peripheral band widths proportional to real screen
            val spreadFrac = (s.spreadPercent.coerceIn(0, 100) / 100f)
            val sideBand = (sw * (0.19f + 0.12f * spreadFrac))
            val horizBand = (sh * (0.11f + 0.08f * spreadFrac))

            val r = Color.red(s.dotColor)
            val g = Color.green(s.dotColor)
            val b = Color.blue(s.dotColor)
            val baseAlpha = (s.opacity / 100f) * 255f
            val baseRadius = (RaindropLayout.BASE_DOT_DP * 0.44f * pxPerDp *
                RaindropLayout.effectiveScale(s.size / 100f)).coerceIn(1.2f * pxPerDp, 6.2f * pxPerDp)

            // Trail styling for Running Extrude
            val speedMag = hypot(velX, velY)
            val extrudeBoost = if (s.extrudeMode == MotionConfig.EXTRUDE_MODE_IMPULSE) {
                if (simActive) 1.25f else 0.35f
            } else {
                0.85f
            }
            val tailLen = if (s.extrudeEnabled && speedMag > 0.05f) {
                val lenFactor = (s.extrudeLength / 100f).coerceIn(0.3f, 3.0f)
                (speedMag * 12f * pxPerDp * lenFactor * extrudeBoost).coerceAtMost(28f * pxPerDp)
            } else {
                0f
            }
            val tailStroke = (baseRadius * 0.72f * (s.extrudeThickness / 100f).coerceIn(0.4f, 2.2f))
                .coerceAtLeast(1f)
            val intScale = (s.extrudeIntensity / 100f).coerceIn(0.25f, 2.0f)

            if (s.extrudeEnabled && s.extrudeStyle == MotionConfig.EXTRUDE_STYLE_DASHED) {
                val dashKey = tailStroke
                if (abs(dashKey - lastDashKey) > 0.1f || dashEffect == null) {
                    lastDashKey = dashKey
                    dashEffect = DashPathEffect(floatArrayOf(dashKey * 2.2f, dashKey * 1.8f), 0f)
                }
                trailPaint.pathEffect = dashEffect
            } else {
                trailPaint.pathEffect = null
            }

            val dirX = if (speedMag > 0.001f) -velX / speedMag else 0f
            val dirY = if (speedMag > 0.001f) -velY / speedMag else 0f

            for (pt in points) {
                val lx = ((pt.u * sw + driftX) % sw + sw) % sw
                val ly = ((pt.v * sh + driftY) % sh + sh) % sh
                val inSide = lx <= sideBand || lx >= sw - sideBand
                val inHoriz = s.areaMode == MotionConfig.AREA_FULL &&
                    (ly <= horizBand || ly >= sh - horizBand)
                if (!inSide && !inHoriz) continue

                val drawX = screenRect.left + lx
                val drawY = screenRect.top + ly

                val life = if (s.pattern == MotionConfig.PATTERN_RAINDROP) {
                    (0.42f + 0.58f * sin(animTime * 1.15f + (pt.seed % 67) * 0.25f)).coerceIn(0.15f, 1f)
                } else {
                    1f
                }
                val alphaInt = (baseAlpha * pt.alphaFactor * life).roundToInt().coerceIn(0, 255)
                if (alphaInt < 6) continue
                val rad = baseRadius * pt.sizeFactor

                if (tailLen > 1.5f) {
                    val tAlpha = (alphaInt * 0.55f * intScale).roundToInt().coerceIn(0, 220)
                    trailPaint.color = Color.argb(tAlpha, r, g, b)
                    trailPaint.strokeWidth = tailStroke
                    canvas.drawLine(
                        drawX,
                        drawY,
                        drawX + dirX * tailLen * pt.sizeFactor.coerceAtLeast(0.6f),
                        drawY + dirY * tailLen * pt.sizeFactor.coerceAtLeast(0.6f),
                        trailPaint
                    )
                }

                dotPaint.color = Color.argb(alphaInt, r, g, b)
                if (s.shape == MotionConfig.SHAPE_CIRCLE) {
                    canvas.drawCircle(drawX, drawY, rad, dotPaint)
                } else {
                    canvas.save()
                    canvas.translate(drawX, drawY)
                    ShapeRenderer.buildShapePath(s.shape, rad, shapePath, shapeRect)
                    canvas.drawPath(shapePath, dotPaint)
                    canvas.restore()
                }
            }

            // Punch-hole camera at top center
            canvas.drawCircle(
                screenRect.centerX(),
                screenRect.top + 8f * pxPerDp,
                2.5f * pxPerDp,
                notchPaint
            )

            // Mini GPS Edge Pill preview (follows scale, opacity, side, and Y%)
            if (s.gpsMasterEnabled && gpsMode == MotionOverlayService.GPS_MODE_ADAPTIVE && s.edgePillEnabled) {
                val pScale = (pillSizePercent / 100f).coerceIn(0.7f, 2.5f)
                val pAlpha = ((pillOpacityPercent / 100f) * 255f).roundToInt().coerceIn(40, 255)
                val pillW = 14f * pxPerDp * pScale
                val pillH = 12.5f * pxPerDp * pScale
                val margin = 3f * pxPerDp

                val pLeft = if (s.edgePillSide == MotionConfig.EDGE_PILL_LEFT) {
                    screenRect.left + margin
                } else {
                    screenRect.right - margin - pillW
                }
                val rawTop = screenRect.top + sh * (s.edgePillYPercent / 100f)
                val pTop = rawTop.coerceIn(screenRect.top + 14f * pxPerDp, (screenRect.bottom - margin - pillH).coerceAtLeast(screenRect.top + 14f * pxPerDp))
                pillRect.set(pLeft, pTop, pLeft + pillW, pTop + pillH)

                val txtCol = if (Color.luminance(s.dotColor) < 0.35f) Color.WHITE else s.dotColor
                pillBgPaint.color = Color.argb((pAlpha * 0.85f).roundToInt(), 15, 23, 42)
                pillBorderPaint.color = Color.argb(
                    (pAlpha * 0.65f).roundToInt(),
                    Color.red(txtCol),
                    Color.green(txtCol),
                    Color.blue(txtCol)
                )
                pillBorderPaint.strokeWidth = (0.7f * pxPerDp * pScale).coerceAtLeast(0.8f)

                val cr = 4f * pxPerDp * pScale
                canvas.drawRoundRect(pillRect, cr, cr, pillBgPaint)
                canvas.drawRoundRect(pillRect, cr, cr, pillBorderPaint)

                pillNumPaint.color = Color.argb(pAlpha, Color.red(txtCol), Color.green(txtCol), Color.blue(txtCol))
                pillNumPaint.textSize = (4.2f * pxPerDp * pScale).coerceAtLeast(5f)
                pillUnitPaint.color = Color.argb((pAlpha * 0.72f).roundToInt(), 255, 255, 255)
                pillUnitPaint.textSize = (2.6f * pxPerDp * pScale).coerceAtLeast(3.5f)

                val pcx = pillRect.centerX()
                canvas.drawText(simSpeedKmh.toString(), pcx, pillRect.top + pillH * 0.52f, pillNumPaint)
                canvas.drawText("km/j", pcx, pillRect.top + pillH * 0.82f, pillUnitPaint)
            }

            canvas.restore()
        }
    }
}
