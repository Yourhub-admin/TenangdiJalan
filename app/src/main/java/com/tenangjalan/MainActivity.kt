package com.tenangjalan

import android.Manifest
import android.app.AlertDialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Region
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Choreographer
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import android.widget.ImageView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.lang.ref.WeakReference
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

private fun previewWrapModulo(value: Float, mod: Float): Float {
    if (!value.isFinite() || !mod.isFinite() || mod <= 0f) return 0f
    val m = value % mod
    return if (m < 0f) m + mod else m
}

class MainActivity : AppCompatActivity() {

    companion object {
        private const val REQ_LOCATION = 201
        private const val REQ_NOTIFICATION = 202
        private const val STATE_SCROLL_Y = "state_scroll_y"
        private const val GITHUB_RELEASES_API =
            "https://api.github.com/repos/Yourhub-admin/TenangdiJalan/releases/latest"
        private const val TRIP_HISTORY_FILENAME = "trip_smoothness_history.json"

        private const val SERVICE_SYNC_INTERVAL_MS = 120L
        private const val SERVICE_SYNC_MAX_POLLS = 6

        // UI-only persistence keys (tidak menyentuh MotionConfig)
        private const val UI_CARD_PROFILE = "ui_card_profile_expanded"
        private const val UI_CARD_APPEARANCE = "ui_card_appearance_expanded"
        private const val UI_CARD_EXTRUDE = "ui_card_extrude_expanded"
        private const val UI_CARD_GPS = "ui_card_gps_expanded"
        private const val UI_CARD_POWER = "ui_card_power_expanded"
        private const val UI_CARD_HISTORY = "ui_card_history_expanded"
        private const val UI_CARD_SYSTEM = "ui_card_system_expanded"
        private const val UI_NOTIF_PERM_REQUESTED = "ui_notif_perm_requested"
        private const val UI_LOC_PERM_REQUESTED = "ui_loc_perm_requested"

        private val CARD_PREF_KEYS = listOf(
            UI_CARD_PROFILE,
            UI_CARD_APPEARANCE,
            UI_CARD_EXTRUDE,
            UI_CARD_GPS,
            UI_CARD_POWER,
            UI_CARD_HISTORY,
            UI_CARD_SYSTEM
        )

        // Palette bersih & minimalis (dark neutral + aksen biru tegas)
        private const val COL_BG = 0xFF0B1020.toInt()
        private const val COL_CARD = 0xFF121A2D.toInt()
        private const val COL_CARD_SUBTLE = 0xFF0E1526.toInt()
        private const val COL_BORDER = 0xFF22304D.toInt()
        private const val COL_TEXT_PRIMARY = 0xFFF8FAFC.toInt()
        private const val COL_TEXT_SECONDARY = 0xFF94A3B8.toInt()
        private const val COL_TEXT_MUTED = 0xFF64748B.toInt()
        private const val COL_ACCENT = 0xFF2F80ED.toInt()
        private const val COL_ACCENT_BG = 0xFF15294A.toInt()
        private const val COL_SUCCESS = 0xFF22C55E.toInt()
        private const val COL_WARNING = 0xFFF59E0B.toInt()
        private const val COL_DANGER = 0xFFEF4444.toInt()
        private const val COL_DANGER_BG = 0xFF33151B.toInt()
    }

    private lateinit var prefs: SharedPreferences
    private lateinit var settings: MotionConfig.MotionSettings
    private val mainHandler = Handler(Looper.getMainLooper())

    // Extra prefs independen (dikelola bersama MotionOverlayService)
    private var autoStartEnabled = false
    private var edgePillSizePercent = MotionOverlayService.DEFAULT_EDGE_PILL_SIZE
    private var edgePillOpacityPercent = MotionOverlayService.DEFAULT_EDGE_PILL_OPACITY
    private var autoStopEnabled = true
    private var softPauseMinutes = MotionOverlayService.DEFAULT_SOFT_PAUSE_MINUTES
    private var autoStopMinutes = MotionOverlayService.DEFAULT_AUTO_STOP_MINUTES

    private var isBindingUi = false
    private var historyReceiverRegistered = false
    private var prefsListenerRegistered = false
    private var styleBroadcastScheduled = false
    private var isCheckingUpdate = false
    private var cachedOverlayGranted = false

    // Service state polling & double-tap guard
    private var isServiceActionPending = false
    private var expectedServiceRunning: Boolean? = null
    private var expectedServicePaused: Boolean? = null
    private var serviceSyncPollCount = 0
    private var serviceSyncRunnable: Runnable? = null

    private val styleBroadcastRunnable = Runnable {
        styleBroadcastScheduled = false
        val intent = Intent(MotionConfig.ACTION_UPDATE_STYLE).apply {
            setPackage(packageName)
        }
        sendBroadcast(intent)
    }

    private val historyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            refreshHistorySection()
        }
    }

    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (isBindingUi || isServiceActionPending) return@OnSharedPreferenceChangeListener
        if (key == MotionConfig.KEY_SERVICE_ENABLED || key == MotionConfig.KEY_PAUSED) {
            mainHandler.post {
                if (!isFinishing && !isDestroyed && !isServiceActionPending) {
                    refreshServiceStatusAndPermissions()
                }
            }
        }
    }

    // Header & Hero Views
    private lateinit var mainScrollView: ScrollView
    private lateinit var statusDotView: View
    private lateinit var statusTextView: TextView
    private lateinit var btnPrimaryToggle: TextView
    private lateinit var btnPauseToggle: TextView
    private lateinit var permissionBanner: LinearLayout
    private lateinit var permissionBannerText: TextView
    private lateinit var permissionBannerBtn: TextView

    // Preview Views
    private lateinit var livePreview: LiveDotPreviewView
    private lateinit var btnThemeDark: TextView
    private lateinit var btnThemeLight: TextView
    private val themeChipMap = LinkedHashMap<String, TextView>()
    private lateinit var btnTestMotion: TextView

    // Accordion Summaries
    private lateinit var sumProfile: TextView
    private lateinit var sumAppearance: TextView
    private lateinit var sumExtrude: TextView
    private lateinit var sumGps: TextView
    private lateinit var sumPower: TextView
    private lateinit var sumHistory: TextView
    private lateinit var sumSystem: TextView

    // Card 1: Profile
    private val presetChipMap = LinkedHashMap<String, TextView>()
    private lateinit var profileDescText: TextView
    private lateinit var sbSensitivity: SeekBar
    private lateinit var valSensitivity: TextView

    // Card 2: Appearance & Color Picker
    private lateinit var spectrumView: ColorSpectrumView
    private lateinit var sbColorValue: SeekBar
    private lateinit var valColorValue: TextView
    private lateinit var colorSwatchView: View
    private lateinit var hexInput: EditText
    private lateinit var hexErrorText: TextView
    private lateinit var btnApplyHex: TextView
    private val patternChipMap = LinkedHashMap<String, TextView>()
    private val areaChipMap = LinkedHashMap<String, TextView>()
    private val densityChipMap = LinkedHashMap<String, TextView>()
    private val shapeChipMap = LinkedHashMap<String, TextView>()
    private lateinit var sbOpacity: SeekBar
    private lateinit var valOpacity: TextView
    private lateinit var sbSize: SeekBar
    private lateinit var valSize: TextView
    private lateinit var sbSpread: SeekBar
    private lateinit var valSpread: TextView

    // Card 3: Running Extrude
    private lateinit var swExtrude: Switch
    private lateinit var extrudeControlsContainer: LinearLayout
    private val extrudeModeChipMap = LinkedHashMap<String, TextView>()
    private val extrudeStyleChipMap = LinkedHashMap<String, TextView>()
    private lateinit var sbExtrudeLength: SeekBar
    private lateinit var valExtrudeLength: TextView
    private lateinit var sbExtrudeThickness: SeekBar
    private lateinit var valExtrudeThickness: TextView
    private lateinit var sbExtrudeIntensity: SeekBar
    private lateinit var valExtrudeIntensity: TextView

    // Card 4: GPS & Edge Pill (semua switch dipisah & independen)
    private lateinit var swGpsMaster: Switch
    private lateinit var swAutoStart: Switch
    private lateinit var swEdgePill: Switch
    private val pillSideChipMap = LinkedHashMap<String, TextView>()
    private lateinit var sbPillY: SeekBar
    private lateinit var valPillY: TextView
    private lateinit var sbPillSize: SeekBar
    private lateinit var valPillSize: TextView
    private lateinit var sbPillOpacity: SeekBar
    private lateinit var valPillOpacity: TextView
    private lateinit var pillControlsContainer: LinearLayout

    // Card 5: Power Automation
    private lateinit var swSmartPause: Switch
    private lateinit var sbSoftPauseMin: SeekBar
    private lateinit var valSoftPauseMin: TextView
    private lateinit var softPauseRowContainer: LinearLayout
    private lateinit var swAutoStop: Switch
    private lateinit var sbAutoStopMin: SeekBar
    private lateinit var valAutoStopMin: TextView
    private lateinit var autoStopRowContainer: LinearLayout
    private lateinit var powerHintText: TextView

    // Card 6: Smoothness & History
    private lateinit var swSmoothness: Switch
    private lateinit var historyListContainer: LinearLayout
    private lateinit var historyEmptyText: TextView
    private lateinit var historyMoreText: TextView
    private lateinit var btnClearHistory: TextView

    // Card 7: System & Update
    private lateinit var permOverlayStatus: TextView
    private lateinit var permLocationStatus: TextView
    private lateinit var permNotifStatus: TextView
    private lateinit var btnCheckUpdate: TextView
    private lateinit var btnResetDefaults: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = getSharedPreferences(MotionConfig.PREFS_NAME, Context.MODE_PRIVATE)
        cachedOverlayGranted = Settings.canDrawOverlays(this)
        loadAllPrefs()

        buildRootUi()
        bindStateToUi()
        refreshHistorySection()
        refreshServiceStatusAndPermissions()

        val filter = IntentFilter(MotionConfig.ACTION_TRIP_HISTORY_UPDATED)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(historyReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(historyReceiver, filter)
        }
        historyReceiverRegistered = true

        savedInstanceState?.getInt(STATE_SCROLL_Y, 0)?.takeIf { it > 0 }?.let { savedY ->
            mainScrollView.post { mainScrollView.scrollTo(0, savedY) }
        }
    }

    override fun onResume() {
        super.onResume()
        cancelServiceSync()
        cachedOverlayGranted = Settings.canDrawOverlays(this)
        if (!prefsListenerRegistered) {
            prefs.registerOnSharedPreferenceChangeListener(prefsListener)
            prefsListenerRegistered = true
        }
        loadAllPrefs()
        bindStateToUi()
        refreshServiceStatusAndPermissions()
        refreshHistorySection()
        livePreview.startLoop()
    }

    override fun onPause() {
        cancelServiceSync()
        if (prefsListenerRegistered) {
            prefs.unregisterOnSharedPreferenceChangeListener(prefsListener)
            prefsListenerRegistered = false
        }
        livePreview.stopLoop()
        super.onPause()
    }

    override fun onDestroy() {
        cancelServiceSync()
        mainHandler.removeCallbacksAndMessages(null)
        livePreview.stopLoop()
        if (prefsListenerRegistered) {
            prefs.unregisterOnSharedPreferenceChangeListener(prefsListener)
            prefsListenerRegistered = false
        }
        if (historyReceiverRegistered) {
            try { unregisterReceiver(historyReceiver) } catch (_: Exception) {}
            historyReceiverRegistered = false
        }
        super.onDestroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (::mainScrollView.isInitialized) {
            outState.putInt(STATE_SCROLL_Y, mainScrollView.scrollY)
        }
    }

    override fun onRestoreInstanceState(savedInstanceState: Bundle) {
        super.onRestoreInstanceState(savedInstanceState)
        val savedY = savedInstanceState.getInt(STATE_SCROLL_Y, 0)
        if (savedY > 0 && ::mainScrollView.isInitialized) {
            mainScrollView.post { mainScrollView.scrollTo(0, savedY) }
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        when (requestCode) {
            REQ_LOCATION -> {
                refreshServiceStatusAndPermissions()
                if (hasLocationPermission()) {
                    scheduleStyleBroadcast(immediate = true)
                    Toast.makeText(this, "Izin lokasi aktif", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this, "Izin lokasi dibutuhkan untuk fitur GPS yang aktif", Toast.LENGTH_SHORT).show()
                }
            }
            REQ_NOTIFICATION -> {
                refreshServiceStatusAndPermissions()
                if (Settings.canDrawOverlays(this) && !MotionOverlayService.isRunning) {
                    startOverlayServiceInternal()
                }
            }
        }
    }

    private fun loadAllPrefs() {
        settings = MotionConfig.loadAndMigrate(prefs)
        // Dipisah dari settings.gpsMasterEnabled agar switch benar-benar independen
        autoStartEnabled = prefs.getBoolean(MotionConfig.KEY_AUTO_START, false)

        edgePillSizePercent = prefs.getInt(
            MotionOverlayService.KEY_EDGE_PILL_SIZE,
            MotionOverlayService.DEFAULT_EDGE_PILL_SIZE
        ).coerceIn(MotionOverlayService.MIN_EDGE_PILL_SIZE, MotionOverlayService.MAX_EDGE_PILL_SIZE)

        edgePillOpacityPercent = prefs.getInt(
            MotionOverlayService.KEY_EDGE_PILL_OPACITY,
            MotionOverlayService.DEFAULT_EDGE_PILL_OPACITY
        ).coerceIn(MotionOverlayService.MIN_EDGE_PILL_OPACITY, MotionOverlayService.MAX_EDGE_PILL_OPACITY)

        autoStopEnabled = prefs.getBoolean(MotionOverlayService.KEY_AUTO_STOP_ENABLED, true)

        softPauseMinutes = prefs.getInt(
            MotionOverlayService.KEY_SOFT_PAUSE_MINUTES,
            MotionOverlayService.DEFAULT_SOFT_PAUSE_MINUTES
        ).coerceIn(MotionOverlayService.MIN_SOFT_PAUSE_MINUTES, MotionOverlayService.MAX_SOFT_PAUSE_MINUTES)

        autoStopMinutes = prefs.getInt(
            MotionOverlayService.KEY_AUTO_STOP_MINUTES,
            MotionOverlayService.DEFAULT_AUTO_STOP_MINUTES
        ).coerceIn(MotionOverlayService.MIN_AUTO_STOP_MINUTES, MotionOverlayService.MAX_AUTO_STOP_MINUTES)
    }

    private fun updatePrefsAndReload(block: SharedPreferences.Editor.() -> Unit) {
        val editor = prefs.edit()
        editor.block()
        editor.apply()
        loadAllPrefs()
        livePreview.applyState(settings, edgePillSizePercent, edgePillOpacityPercent)
        refreshSummaries()
        scheduleStyleBroadcast(immediate = false)
    }

    private fun scheduleStyleBroadcast(immediate: Boolean) {
        if (immediate) {
            mainHandler.removeCallbacks(styleBroadcastRunnable)
            styleBroadcastScheduled = false
            styleBroadcastRunnable.run()
            return
        }
        if (styleBroadcastScheduled) return
        styleBroadcastScheduled = true
        mainHandler.postDelayed(styleBroadcastRunnable, 32L)
    }

    private fun markCustomPresetIfTuned(editor: SharedPreferences.Editor) {
        if (settings.preset != MotionConfig.PRESET_CUSTOM) {
            editor.putString(MotionConfig.KEY_PRESET, MotionConfig.PRESET_CUSTOM)
        }
    }

    private fun applyVehicleProfile(profile: MotionConfig.VehicleProfileTuning) {
        updatePrefsAndReload {
            putString(MotionConfig.KEY_PRESET, profile.id)
            putInt(MotionConfig.KEY_OPACITY, profile.opacity)
            putInt(MotionConfig.KEY_SIZE, profile.size)
            putInt(MotionConfig.KEY_SENSITIVITY, profile.sensitivity)
            putInt(MotionConfig.KEY_SPREAD_PERCENT, profile.spreadPercent)
            putString(MotionConfig.KEY_AREA_MODE, profile.areaMode)
            putString(MotionConfig.KEY_DENSITY, profile.densityMode)
            putBoolean(MotionConfig.KEY_EXTRUDE_ENABLED, profile.extrudeEnabled)
            putString(MotionConfig.KEY_EXTRUDE_STYLE, profile.extrudeStyle)
            putString(MotionConfig.KEY_EXTRUDE_MODE, profile.extrudeMode)
            putInt(MotionConfig.KEY_EXTRUDE_LENGTH, profile.extrudeLength)
            putInt(MotionConfig.KEY_EXTRUDE_THICKNESS, profile.extrudeThickness)
            putInt(MotionConfig.KEY_EXTRUDE_INTENSITY, profile.extrudeIntensity)
        }
        bindStateToUi()
    }

    // --- UI Construction (dibangun sekali, adaptif untuk layar pendek/landscape) ---
    private fun buildRootUi() {
        val config = resources.configuration
        val isCompactLayout =
            config.orientation == Configuration.ORIENTATION_LANDSCAPE || config.screenHeightDp < 640
        val previewWidthDp = when {
            isCompactLayout -> 96
            config.screenHeightDp < 740 -> 102
            else -> 116
        }
        val previewHeightDp = when {
            isCompactLayout -> 162
            config.screenHeightDp < 740 -> 172
            else -> 196
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(COL_BG)
            fitsSystemWindows = true
        }

        val heroSection = buildHeroPreviewSection(previewWidthDp, previewHeightDp)
        val actionStrip = buildActionStrip()
        permissionBanner = buildPermissionBanner()

        val topContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(10))
            setBackgroundColor(COL_BG)
        }
        topContainer.addView(buildHeaderRow())
        if (!isCompactLayout) {
            topContainer.addView(spacerV(10))
            topContainer.addView(heroSection)
            topContainer.addView(spacerV(10))
            topContainer.addView(actionStrip)
            topContainer.addView(permissionBanner)
        }
        root.addView(
            topContainer,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        )

        root.addView(
            View(this).apply { setBackgroundColor(COL_BORDER) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1))
        )

        mainScrollView = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            descendantFocusability = ViewGroup.FOCUS_BEFORE_DESCENDANTS
            isFocusableInTouchMode = true
        }

        val listContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(28))
        }

        if (isCompactLayout) {
            listContainer.addView(heroSection)
            listContainer.addView(spacerV(10))
            listContainer.addView(actionStrip)
            listContainer.addView(permissionBanner)
            listContainer.addView(spacerV(10))
        }

        listContainer.addView(buildProfileCard())
        listContainer.addView(spacerV(10))
        listContainer.addView(buildAppearanceCard())
        listContainer.addView(spacerV(10))
        listContainer.addView(buildExtrudeCard())
        listContainer.addView(spacerV(10))
        listContainer.addView(buildGpsCard())
        listContainer.addView(spacerV(10))
        listContainer.addView(buildPowerCard())
        listContainer.addView(spacerV(10))
        listContainer.addView(buildHistoryCard())
        listContainer.addView(spacerV(10))
        listContainer.addView(buildSystemCard())

        mainScrollView.addView(
            listContainer,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        )
        root.addView(
            mainScrollView,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        )

        setContentView(root)
    }

    private fun buildHeaderRow(): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titleCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val title = TextView(this).apply {
            text = "TenangdiJalan"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(COL_TEXT_PRIMARY)
        }
        val installedVer = readInstalledVersionName()
        val versionText = TextView(this).apply {
            text = if (installedVer != "unknown") {
                "v$installedVer · Kontrol Overlay Anti-Mual"
            } else {
                "Kontrol Overlay Anti-Mual"
            }
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTextColor(COL_TEXT_SECONDARY)
        }
        titleCol.addView(title)
        titleCol.addView(versionText)
        row.addView(titleCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val statusPill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(5), dp(10), dp(5))
            background = roundRect(COL_CARD, 20f, COL_BORDER, 1)
        }
        statusDotView = View(this).apply {
            background = roundRect(COL_TEXT_MUTED, 8f)
        }
        statusPill.addView(statusDotView, LinearLayout.LayoutParams(dp(7), dp(7)))
        statusPill.addView(spacerH(6))
        statusTextView = TextView(this).apply {
            text = "Nonaktif"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(COL_TEXT_SECONDARY)
        }
        statusPill.addView(statusTextView)
        row.addView(statusPill)
        return row
    }

    private fun buildHeroPreviewSection(previewWidthDp: Int, previewHeightDp: Int): View {
        val heroCard = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = roundRect(COL_CARD, 16f, COL_BORDER, 1)
        }

        livePreview = LiveDotPreviewView(this)
        heroCard.addView(livePreview, LinearLayout.LayoutParams(dp(previewWidthDp), dp(previewHeightDp)))
        heroCard.addView(spacerH(14))

        val controlsCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        val previewTitle = TextView(this).apply {
            text = "Preview Langsung"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(COL_TEXT_PRIMARY)
        }
        val previewHint = TextView(this).apply {
            text = "Tarik layar HP di samping buat simulasi akselerasi, belok & jejak."
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTextColor(COL_TEXT_SECONDARY)
            setLineSpacing(dpF(1f), 1.1f)
        }
        controlsCol.addView(previewTitle)
        controlsCol.addView(spacerV(3))
        controlsCol.addView(previewHint)
        controlsCol.addView(spacerV(10))

        controlsCol.addView(miniLabel("Latar Preview"))
        controlsCol.addView(spacerV(4))

        val modeRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        btnThemeDark = makeCompactChip("Gelap") {
            updatePrefsAndReload { putBoolean(MotionConfig.KEY_PREVIEW_DARK, true) }
            bindThemeControls()
        }
        btnThemeLight = makeCompactChip("Terang") {
            updatePrefsAndReload { putBoolean(MotionConfig.KEY_PREVIEW_DARK, false) }
            bindThemeControls()
        }
        modeRow.addView(btnThemeDark, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        modeRow.addView(spacerH(6))
        modeRow.addView(btnThemeLight, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        controlsCol.addView(modeRow)
        controlsCol.addView(spacerV(8))

        val paletteRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        MotionConfig.previewThemes.forEachIndexed { idx, palette ->
            if (idx > 0) paletteRow.addView(spacerH(6))
            val chipLabel = if (palette.id == MotionConfig.PREVIEW_THEME_MIDNIGHT) "Midnight" else "Obsidian"
            val chip = makeCompactChip(chipLabel) {
                updatePrefsAndReload {
                    putBoolean(MotionConfig.KEY_PREVIEW_DARK, true)
                    putString(MotionConfig.KEY_PREVIEW_THEME, palette.id)
                }
                bindThemeControls()
            }
            themeChipMap[palette.id] = chip
            paletteRow.addView(chip, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        controlsCol.addView(paletteRow)
        controlsCol.addView(spacerV(10))

        btnTestMotion = TextView(this).apply {
            text = "Tes Gerak"
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(COL_TEXT_PRIMARY)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = roundRect(COL_ACCENT_BG, 10f, COL_ACCENT, 1)
            setOnClickListener { livePreview.triggerDemoMotion() }
        }
        controlsCol.addView(
            btnTestMotion,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        )

        heroCard.addView(controlsCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        return heroCard
    }

    private fun buildActionStrip(): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        btnPrimaryToggle = TextView(this).apply {
            text = "Mulai Overlay"
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(Color.WHITE)
            setPadding(dp(14), dp(11), dp(14), dp(11))
            background = roundRect(COL_ACCENT, 12f)
            setOnClickListener { onPrimaryToggleClicked() }
        }

        btnPauseToggle = TextView(this).apply {
            text = "Jeda"
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(COL_TEXT_PRIMARY)
            setPadding(dp(16), dp(11), dp(16), dp(11))
            background = roundRect(COL_CARD, 12f, COL_BORDER, 1)
            setOnClickListener { onPauseToggleClicked() }
        }

        row.addView(btnPrimaryToggle, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.55f))
        row.addView(spacerH(8))
        row.addView(btnPauseToggle, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        return row
    }

    private fun buildPermissionBanner(): LinearLayout {
        val banner = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(8), dp(10), dp(8))
            background = roundRect(0xFF2B210E.toInt(), 10f, COL_WARNING, 1)
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        }
        permissionBannerText = TextView(this).apply {
            text = ""
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTextColor(0xFFFDE68A.toInt())
        }
        permissionBannerBtn = TextView(this).apply {
            text = "Izinkan"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(COL_BG)
            setPadding(dp(10), dp(5), dp(10), dp(5))
            background = roundRect(COL_WARNING, 8f)
        }
        banner.addView(permissionBannerText, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        banner.addView(spacerH(8))
        banner.addView(permissionBannerBtn)
        return banner
    }

    // --- Accordion Builder (tanpa scroll jump) ---
    private fun buildAccordionCard(
        prefKey: String,
        defaultExpanded: Boolean,
        title: String,
        summarySetter: (TextView) -> Unit,
        contentBuilder: (LinearLayout) -> Unit
    ): LinearLayout {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundRect(COL_CARD, 14f, COL_BORDER, 1)
        }

        val initiallyExpanded = prefs.getBoolean(prefKey, defaultExpanded)

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(13), dp(14), dp(13))
            isClickable = true
            isFocusable = false
        }

        val titleCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val titleTv = TextView(this).apply {
            text = title
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(COL_TEXT_PRIMARY)
        }
        val summaryTv = TextView(this).apply {
            text = ""
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTextColor(COL_TEXT_SECONDARY)
        }
        summarySetter(summaryTv)
        titleCol.addView(titleTv)
        titleCol.addView(spacerV(2))
        titleCol.addView(summaryTv)
        
        val chevron = ImageView(this).apply {
    setImageResource(R.drawable.ic_chevron_down)
    scaleType = ImageView.ScaleType.CENTER_INSIDE
    imageTintList = ColorStateList.valueOf(COL_TEXT_SECONDARY) // atau Color.WHITE kalau mau terang
    rotation = if (initiallyExpanded) 180f else 0f
    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    layoutParams = LinearLayout.LayoutParams(dp(22), dp(22)).apply {
        gravity = Gravity.CENTER_VERTICAL
        marginStart = dp(8)
    }
}

        header.addView(titleCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(chevron)

        val divider = View(this).apply {
            setBackgroundColor(COL_BORDER)
            visibility = if (initiallyExpanded) View.VISIBLE else View.GONE
        }

        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(14))
            visibility = if (initiallyExpanded) View.VISIBLE else View.GONE
        }
        contentBuilder(body)

        header.setOnClickListener {
            val nextExpanded = body.visibility != View.VISIBLE
            prefs.edit().putBoolean(prefKey, nextExpanded).apply()
            body.visibility = if (nextExpanded) View.VISIBLE else View.GONE
            divider.visibility = if (nextExpanded) View.VISIBLE else View.GONE
            chevron.animate()
    .rotation(if (nextExpanded) 180f else 0f)
    .setDuration(180L)
    .start()
        }

        card.addView(header)
        card.addView(divider, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)))
        card.addView(body)
        return card
    }

    // --- Card 1: Profil Kendaraan ---
    private fun buildProfileCard(): View {
        return buildAccordionCard(
            prefKey = UI_CARD_PROFILE,
            defaultExpanded = true,
            title = "Profil Kendaraan",
            summarySetter = { sumProfile = it }
        ) { body ->
            val chipRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            val labels = listOf(
                MotionConfig.PRESET_STOP_GO to "Stop & Go",
                MotionConfig.PRESET_CAR_MOTO to "Car / Moto",
                MotionConfig.PRESET_RAIL to "Rail",
                MotionConfig.PRESET_CUSTOM to "Kustom"
            )
            labels.forEachIndexed { idx, (id, label) ->
                if (idx > 0) chipRow.addView(spacerH(6))
                val chip = makeCompactChip(label) {
                    val profile = MotionConfig.profileById(id)
                    if (profile != null) {
                        applyVehicleProfile(profile)
                    } else {
                        updatePrefsAndReload { putString(MotionConfig.KEY_PRESET, MotionConfig.PRESET_CUSTOM) }
                        bindProfileControls()
                    }
                }
                presetChipMap[id] = chip
                chipRow.addView(chip, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            }
            body.addView(chipRow)
            body.addView(spacerV(8))

            profileDescText = TextView(this).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTextColor(COL_TEXT_SECONDARY)
            }
            body.addView(profileDescText)
            body.addView(spacerV(12))

            val (row, sb, valTv) = buildSliderRow(
                label = "Sensitivitas Gerak",
                min = MotionConfig.MIN_SENSITIVITY,
                max = MotionConfig.MAX_SENSITIVITY,
                unit = "%"
            ) { newVal, fromUser ->
                if (fromUser && !isBindingUi) {
                    updatePrefsAndReload {
                        putInt(MotionConfig.KEY_SENSITIVITY, newVal)
                        markCustomPresetIfTuned(this)
                    }
                    bindProfileChipHighlights()
                }
            }
            sbSensitivity = sb
            valSensitivity = valTv
            body.addView(row)
        }
    }

    // --- Card 2: Tampilan & Warna Titik (2D Spectrum + Brightness + HEX Manual) ---
    private fun buildAppearanceCard(): View {
        return buildAccordionCard(
            prefKey = UI_CARD_APPEARANCE,
            defaultExpanded = false,
            title = "Tampilan & Warna Titik",
            summarySetter = { sumAppearance = it }
        ) { body ->
            body.addView(miniLabel("Spektrum Warna"))
            body.addView(spacerV(6))

            spectrumView = ColorSpectrumView(this) { hue, sat ->
                if (hexInput.hasFocus()) {
                    hexInput.clearFocus()
                    hideKeyboard(hexInput)
                }
                val v = settings.dotVal.coerceIn(0f, 1f)
                val newColor = Color.HSVToColor(floatArrayOf(hue, sat, v))
                updatePrefsAndReload {
                    putInt(MotionConfig.KEY_COLOR, newColor)
                    putFloat(MotionConfig.KEY_DOT_HUE, hue)
                    putFloat(MotionConfig.KEY_DOT_SAT, sat)
                    putFloat(MotionConfig.KEY_DOT_VAL, v)
                }
                syncColorUi(updateHexText = true)
            }
            body.addView(
                spectrumView,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(116))
            )
            body.addView(spacerV(10))

            val (valRow, valSb, valTv) = buildSliderRow(
                label = "Kecerahan Warna",
                min = 0,
                max = 100,
                unit = "%"
            ) { newPct, fromUser ->
                if (fromUser && !isBindingUi) {
                    if (hexInput.hasFocus()) {
                        hexInput.clearFocus()
                        hideKeyboard(hexInput)
                    }
                    val v = newPct / 100f
                    val h = settings.dotHue.coerceIn(0f, 360f)
                    val s = settings.dotSat.coerceIn(0f, 1f)
                    val newColor = Color.HSVToColor(floatArrayOf(h, s, v))
                    spectrumView.setHsv(h, s, v)
                    updatePrefsAndReload {
                        putInt(MotionConfig.KEY_COLOR, newColor)
                        putFloat(MotionConfig.KEY_DOT_HUE, h)
                        putFloat(MotionConfig.KEY_DOT_SAT, s)
                        putFloat(MotionConfig.KEY_DOT_VAL, v)
                    }
                    syncColorUi(updateHexText = true)
                }
            }
            sbColorValue = valSb
            valColorValue = valTv
            body.addView(valRow)
            body.addView(spacerV(10))

            body.addView(miniLabel("Kode Warna HEX Manual"))
            body.addView(spacerV(5))

            val hexRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            colorSwatchView = View(this).apply {
                background = roundRect(settings.dotColor, 8f, COL_BORDER, 1)
            }
            hexRow.addView(colorSwatchView, LinearLayout.LayoutParams(dp(36), dp(36)))
            hexRow.addView(spacerH(8))

            hexInput = EditText(this).apply {
                hint = "#FFFFFF"
                setHintTextColor(COL_TEXT_MUTED)
                setTextColor(COL_TEXT_PRIMARY)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                typeface = Typeface.MONOSPACE
                inputType = InputType.TYPE_CLASS_TEXT or
                    InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or
                    InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                imeOptions = EditorInfo.IME_ACTION_DONE
                filters = arrayOf(InputFilter.LengthFilter(16))
                isSingleLine = true
                setPadding(dp(12), dp(8), dp(12), dp(8))
                background = roundRect(COL_CARD_SUBTLE, 9f, COL_BORDER, 1)
                setOnEditorActionListener { _, actionId, _ ->
                    if (actionId == EditorInfo.IME_ACTION_DONE) {
                        applyHexFromInput()
                        true
                    } else false
                }
                addTextChangedListener(object : TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                        if (!isBindingUi && hexErrorText.visibility == View.VISIBLE) {
                            hexErrorText.visibility = View.GONE
                            background = roundRect(COL_CARD_SUBTLE, 9f, COL_ACCENT, 1)
                        }
                    }
                    override fun afterTextChanged(s: Editable?) = Unit
                })
                setOnFocusChangeListener { _, hasFocus ->
                    if (hexErrorText.visibility != View.VISIBLE) {
                        background = roundRect(COL_CARD_SUBTLE, 9f, if (hasFocus) COL_ACCENT else COL_BORDER, 1)
                    }
                }
            }
            hexRow.addView(hexInput, LinearLayout.LayoutParams(0, dp(38), 1f))
            hexRow.addView(spacerH(8))

            btnApplyHex = TextView(this).apply {
                text = "Terapkan"
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                setTextColor(Color.WHITE)
                setPadding(dp(14), dp(9), dp(14), dp(9))
                background = roundRect(COL_ACCENT, 9f)
                setOnClickListener { applyHexFromInput() }
            }
            hexRow.addView(btnApplyHex)
            body.addView(hexRow)

            hexErrorText = TextView(this).apply {
                text = "Format HEX nggak valid. Contoh: #FFFFFF, #2F80ED, atau #FF2F80ED"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setTextColor(COL_DANGER)
                visibility = View.GONE
                setPadding(0, dp(4), 0, 0)
            }
            body.addView(hexErrorText)
            body.addView(spacerV(14))

            body.addView(miniLabel("Pola Gerak"))
            body.addView(spacerV(5))
            body.addView(buildSegmentedRow(
                items = listOf(
                    MotionConfig.PATTERN_RAINDROP to "Rintik",
                    MotionConfig.PATTERN_DYNAMIC to "Dinamis"
                ),
                mapOut = patternChipMap
            ) { id ->
                updatePrefsAndReload { putString(MotionConfig.KEY_PATTERN, id) }
                bindAppearanceChipHighlights()
            })
            body.addView(spacerV(10))

            body.addView(miniLabel("Area Titik"))
            body.addView(spacerV(5))
            body.addView(buildSegmentedRow(
                items = listOf(
                    MotionConfig.AREA_FULL to "Full Sisi",
                    MotionConfig.AREA_SIDES to "Pinggir"
                ),
                mapOut = areaChipMap
            ) { id ->
                updatePrefsAndReload {
                    putString(MotionConfig.KEY_AREA_MODE, id)
                    markCustomPresetIfTuned(this)
                }
                bindAppearanceChipHighlights()
                bindProfileChipHighlights()
            })
            body.addView(spacerV(10))

            body.addView(miniLabel("Kepadatan"))
            body.addView(spacerV(5))
            body.addView(buildSegmentedRow(
                items = listOf(
                    MotionConfig.DENSITY_LOW to "Sedikit",
                    MotionConfig.DENSITY_NORMAL to "Normal",
                    MotionConfig.DENSITY_HIGH to "Banyak"
                ),
                mapOut = densityChipMap
            ) { id ->
                updatePrefsAndReload {
                    putString(MotionConfig.KEY_DENSITY, id)
                    markCustomPresetIfTuned(this)
                }
                bindAppearanceChipHighlights()
                bindProfileChipHighlights()
            })
            body.addView(spacerV(10))

            body.addView(miniLabel("Bentuk Titik"))
            body.addView(spacerV(5))
            val shapeScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
            val shapeRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            val shapes = listOf(
                MotionConfig.SHAPE_CIRCLE to "Bulat",
                MotionConfig.SHAPE_SQUARE to "Kotak",
                MotionConfig.SHAPE_TRIANGLE to "Segitiga",
                MotionConfig.SHAPE_DIAMOND to "Wajik",
                MotionConfig.SHAPE_STAR to "Bintang"
            )
            shapes.forEachIndexed { idx, (id, label) ->
                if (idx > 0) shapeRow.addView(spacerH(6))
                val chip = makeCompactChip(label, horizontalPadDp = 12) {
                    updatePrefsAndReload { putString(MotionConfig.KEY_SHAPE, id) }
                    bindAppearanceChipHighlights()
                }
                shapeChipMap[id] = chip
                shapeRow.addView(chip)
            }
            shapeScroll.addView(shapeRow)
            body.addView(shapeScroll)
            body.addView(spacerV(12))

            val (opRow, opSb, opTv) = buildSliderRow(
                label = "Opasitas Titik",
                min = MotionConfig.MIN_OPACITY,
                max = MotionConfig.MAX_OPACITY,
                unit = "%"
            ) { newVal, fromUser ->
                if (fromUser && !isBindingUi) {
                    updatePrefsAndReload {
                        putInt(MotionConfig.KEY_OPACITY, newVal)
                        markCustomPresetIfTuned(this)
                    }
                    bindProfileChipHighlights()
                }
            }
            sbOpacity = opSb
            valOpacity = opTv
            body.addView(opRow)
            body.addView(spacerV(8))

            val (szRow, szSb, szTv) = buildSliderRow(
                label = "Ukuran Titik",
                min = MotionConfig.MIN_DOT_SIZE,
                max = MotionConfig.MAX_DOT_SIZE,
                unit = "%"
            ) { newVal, fromUser ->
                if (fromUser && !isBindingUi) {
                    updatePrefsAndReload {
                        putInt(MotionConfig.KEY_SIZE, newVal)
                        markCustomPresetIfTuned(this)
                    }
                    bindProfileChipHighlights()
                }
            }
            sbSize = szSb
            valSize = szTv
            body.addView(szRow)
            body.addView(spacerV(8))

            val (spRow, spSb, spTv) = buildSliderRow(
                label = "Sebaran Area",
                min = MotionConfig.MIN_SPREAD,
                max = MotionConfig.MAX_SPREAD,
                unit = "%"
            ) { newVal, fromUser ->
                if (fromUser && !isBindingUi) {
                    updatePrefsAndReload {
                        putInt(MotionConfig.KEY_SPREAD_PERCENT, newVal)
                        markCustomPresetIfTuned(this)
                    }
                    bindProfileChipHighlights()
                }
            }
            sbSpread = spSb
            valSpread = spTv
            body.addView(spRow)
        }
    }

    // --- Card 3: Running Extrude ---
    private fun buildExtrudeCard(): View {
        return buildAccordionCard(
            prefKey = UI_CARD_EXTRUDE,
            defaultExpanded = false,
            title = "Jejak Gerak (Running Extrude)",
            summarySetter = { sumExtrude = it }
        ) { body ->
            val (swRow, sw) = buildSwitchRow(
                title = "Aktifkan Running Extrude",
                subtitle = "Menambah ekor arah gerak saat akselerasi atau belok"
            ) { checked ->
                if (!isBindingUi) {
                    updatePrefsAndReload {
                        putBoolean(MotionConfig.KEY_EXTRUDE_ENABLED, checked)
                        markCustomPresetIfTuned(this)
                    }
                    setContainerEnabled(extrudeControlsContainer, checked)
                    bindProfileChipHighlights()
                }
            }
            swExtrude = sw
            body.addView(swRow)
            body.addView(spacerV(10))

            extrudeControlsContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

            extrudeControlsContainer.addView(miniLabel("Mode Reaksi"))
            extrudeControlsContainer.addView(spacerV(5))
            extrudeControlsContainer.addView(buildSegmentedRow(
                items = listOf(
                    MotionConfig.EXTRUDE_MODE_IMPULSE to "Impuls",
                    MotionConfig.EXTRUDE_MODE_SPEED to "Kecepatan"
                ),
                mapOut = extrudeModeChipMap
            ) { id ->
                updatePrefsAndReload {
                    putString(MotionConfig.KEY_EXTRUDE_MODE, id)
                    markCustomPresetIfTuned(this)
                }
                bindExtrudeChipHighlights()
                bindProfileChipHighlights()
            })
            extrudeControlsContainer.addView(spacerV(10))

            extrudeControlsContainer.addView(miniLabel("Gaya Jejak"))
            extrudeControlsContainer.addView(spacerV(5))
            extrudeControlsContainer.addView(buildSegmentedRow(
                items = listOf(
                    MotionConfig.EXTRUDE_STYLE_SOLID to "Solid",
                    MotionConfig.EXTRUDE_STYLE_DASHED to "Putus-putus"
                ),
                mapOut = extrudeStyleChipMap
            ) { id ->
                updatePrefsAndReload {
                    putString(MotionConfig.KEY_EXTRUDE_STYLE, id)
                    markCustomPresetIfTuned(this)
                }
                bindExtrudeChipHighlights()
                bindProfileChipHighlights()
            })
            extrudeControlsContainer.addView(spacerV(12))

            val (lenRow, lenSb, lenTv) = buildSliderRow(
                label = "Panjang Jejak",
                min = MotionConfig.MIN_EXTRUDE_LENGTH,
                max = MotionConfig.MAX_EXTRUDE_LENGTH,
                unit = "%"
            ) { newVal, fromUser ->
                if (fromUser && !isBindingUi) {
                    updatePrefsAndReload {
                        putInt(MotionConfig.KEY_EXTRUDE_LENGTH, newVal)
                        markCustomPresetIfTuned(this)
                    }
                    bindProfileChipHighlights()
                }
            }
            sbExtrudeLength = lenSb
            valExtrudeLength = lenTv
            extrudeControlsContainer.addView(lenRow)
            extrudeControlsContainer.addView(spacerV(8))

            val (thRow, thSb, thTv) = buildSliderRow(
                label = "Ketebalan",
                min = MotionConfig.MIN_EXTRUDE_THICKNESS,
                max = MotionConfig.MAX_EXTRUDE_THICKNESS,
                unit = "%"
            ) { newVal, fromUser ->
                if (fromUser && !isBindingUi) {
                    updatePrefsAndReload {
                        putInt(MotionConfig.KEY_EXTRUDE_THICKNESS, newVal)
                        markCustomPresetIfTuned(this)
                    }
                    bindProfileChipHighlights()
                }
            }
            sbExtrudeThickness = thSb
            valExtrudeThickness = thTv
            extrudeControlsContainer.addView(thRow)
            extrudeControlsContainer.addView(spacerV(8))

            val (inRow, inSb, inTv) = buildSliderRow(
                label = "Intensitas",
                min = MotionConfig.MIN_EXTRUDE_INTENSITY,
                max = MotionConfig.MAX_EXTRUDE_INTENSITY,
                unit = "%"
            ) { newVal, fromUser ->
                if (fromUser && !isBindingUi) {
                    updatePrefsAndReload {
                        putInt(MotionConfig.KEY_EXTRUDE_INTENSITY, newVal)
                        markCustomPresetIfTuned(this)
                    }
                    bindProfileChipHighlights()
                }
            }
            sbExtrudeIntensity = inSb
            valExtrudeIntensity = inTv
            extrudeControlsContainer.addView(inRow)

            body.addView(extrudeControlsContainer)
        }
    }

    // --- Card 4: GPS Adaptif & Edge Speed Pill (semua switch dipisah & independen) ---
    private fun buildGpsCard(): View {
        return buildAccordionCard(
            prefKey = UI_CARD_GPS,
            defaultExpanded = false,
            title = "GPS Adaptif & Edge Speed Pill",
            summarySetter = { sumGps = it }
        ) { body ->
            val (masterRow, masterSw) = buildSwitchRow(
                title = "GPS Master",
                subtitle = "Baca data lokasi & kecepatan GPS live secara mandiri"
            ) { checked ->
                if (!isBindingUi) {
                    updatePrefsAndReload {
                        putBoolean(MotionConfig.KEY_GPS_MASTER_ENABLED, checked)
                    }
                    if (checked) {
                        promptLocationPermissionIfNeeded()
                    }
                    updatePowerHint()
                    refreshServiceStatusAndPermissions()
                    bindGpsEnabledState()
                }
            }
            swGpsMaster = masterSw
            body.addView(masterRow)
            body.addView(spacerV(10))
            body.addView(
                View(this).apply { setBackgroundColor(COL_BORDER) },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1))
            )
            body.addView(spacerV(10))

            val (autoRow, autoSw) = buildSwitchRow(
                title = "Bangun Otomatis (Auto-Start)",
                subtitle = "Otomatis jalankan overlay saat GPS mendeteksi kendaraan bergerak"
            ) { checked ->
                if (!isBindingUi) {
                    updatePrefsAndReload { putBoolean(MotionConfig.KEY_AUTO_START, checked) }
                    if (checked) {
                        promptLocationPermissionIfNeeded()
                    }
                    updatePowerHint()
                    refreshServiceStatusAndPermissions()
                }
            }
            swAutoStart = autoSw
            body.addView(autoRow)
            body.addView(spacerV(10))
            body.addView(
                View(this).apply { setBackgroundColor(COL_BORDER) },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1))
            )
            body.addView(spacerV(10))

            val (pillRow, pillSw) = buildSwitchRow(
                title = "Tampilkan Edge Speed Pill",
                subtitle = "Indikator km/j kecil di tepi layar (independen)"
            ) { checked ->
                if (!isBindingUi) {
                    updatePrefsAndReload { putBoolean(MotionConfig.KEY_EDGE_PILL_ENABLED, checked) }
                    if (checked) {
                        promptLocationPermissionIfNeeded()
                    }
                    bindGpsEnabledState()
                    refreshServiceStatusAndPermissions()
                }
            }
            swEdgePill = pillSw
            body.addView(pillRow)
            body.addView(spacerV(10))

            pillControlsContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

            pillControlsContainer.addView(miniLabel("Sisi Layar"))
            pillControlsContainer.addView(spacerV(5))
            pillControlsContainer.addView(buildSegmentedRow(
                items = listOf(
                    MotionConfig.EDGE_PILL_LEFT to "Kiri",
                    MotionConfig.EDGE_PILL_RIGHT to "Kanan"
                ),
                mapOut = pillSideChipMap
            ) { id ->
                updatePrefsAndReload { putString(MotionConfig.KEY_EDGE_PILL_SIDE, id) }
                bindPillChipHighlights()
            })
            pillControlsContainer.addView(spacerV(12))

            val (pyRow, pySb, pyTv) = buildSliderRow(
                label = "Posisi Vertikal Pill",
                min = MotionConfig.MIN_EDGE_PILL_Y,
                max = MotionConfig.MAX_EDGE_PILL_Y,
                unit = "%"
            ) { newVal, fromUser ->
                if (fromUser && !isBindingUi) {
                    updatePrefsAndReload { putInt(MotionConfig.KEY_EDGE_PILL_Y_PERCENT, newVal) }
                }
            }
            sbPillY = pySb
            valPillY = pyTv
            pillControlsContainer.addView(pyRow)
            pillControlsContainer.addView(spacerV(8))

            val (psRow, psSb, psTv) = buildSliderRow(
                label = "Ukuran Pill",
                min = MotionOverlayService.MIN_EDGE_PILL_SIZE,
                max = MotionOverlayService.MAX_EDGE_PILL_SIZE,
                unit = "%"
            ) { newVal, fromUser ->
                if (fromUser && !isBindingUi) {
                    updatePrefsAndReload { putInt(MotionOverlayService.KEY_EDGE_PILL_SIZE, newVal) }
                }
            }
            sbPillSize = psSb
            valPillSize = psTv
            pillControlsContainer.addView(psRow)
            pillControlsContainer.addView(spacerV(8))

            val (poRow, poSb, poTv) = buildSliderRow(
                label = "Opasitas Pill",
                min = MotionOverlayService.MIN_EDGE_PILL_OPACITY,
                max = MotionOverlayService.MAX_EDGE_PILL_OPACITY,
                unit = "%"
            ) { newVal, fromUser ->
                if (fromUser && !isBindingUi) {
                    updatePrefsAndReload { putInt(MotionOverlayService.KEY_EDGE_PILL_OPACITY, newVal) }
                }
            }
            sbPillOpacity = poSb
            valPillOpacity = poTv
            pillControlsContainer.addView(poRow)
            pillControlsContainer.addView(spacerV(6))

            pillControlsContainer.addView(TextView(this).apply {
                text = "Saat overlay jalan, pill juga bisa langsung ditarik naik-turun di layar."
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setTextColor(COL_TEXT_MUTED)
            })

            body.addView(pillControlsContainer)
        }
    }

    // --- Card 5: Otomatisasi Daya ---
    private fun buildPowerCard(): View {
        return buildAccordionCard(
            prefKey = UI_CARD_POWER,
            defaultExpanded = false,
            title = "Otomatisasi Daya",
            summarySetter = { sumPower = it }
        ) { body ->
            val (spRow, spSw) = buildSwitchRow(
                title = "Jeda Otomatis (Smart Pause)",
                subtitle = "Masuk hemat daya saat perangkat diam"
            ) { checked ->
                if (!isBindingUi) {
                    updatePrefsAndReload { putBoolean(MotionConfig.KEY_SMART_PAUSE, checked) }
                    setContainerEnabled(softPauseRowContainer, checked)
                    updatePowerHint()
                }
            }
            swSmartPause = spSw
            body.addView(spRow)
            body.addView(spacerV(8))

            softPauseRowContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            val (spmRow, spmSb, spmTv) = buildSliderRow(
                label = "Waktu Jeda Otomatis",
                min = MotionOverlayService.MIN_SOFT_PAUSE_MINUTES,
                max = MotionOverlayService.MAX_SOFT_PAUSE_MINUTES,
                unit = " mnt"
            ) { newVal, fromUser ->
                if (fromUser && !isBindingUi) {
                    updatePrefsAndReload { putInt(MotionOverlayService.KEY_SOFT_PAUSE_MINUTES, newVal) }
                    updatePowerHint()
                }
            }
            sbSoftPauseMin = spmSb
            valSoftPauseMin = spmTv
            softPauseRowContainer.addView(spmRow)
            body.addView(softPauseRowContainer)
            body.addView(spacerV(10))
            body.addView(
                View(this).apply { setBackgroundColor(COL_BORDER) },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1))
            )
            body.addView(spacerV(10))

            val (asRow, asSw) = buildSwitchRow(
                title = "Matikan Otomatis (Auto-Stop)",
                subtitle = "Hentikan service total setelah lama nggak ada gerak"
            ) { checked ->
                if (!isBindingUi) {
                    updatePrefsAndReload { putBoolean(MotionOverlayService.KEY_AUTO_STOP_ENABLED, checked) }
                    setContainerEnabled(autoStopRowContainer, checked)
                    updatePowerHint()
                }
            }
            swAutoStop = asSw
            body.addView(asRow)
            body.addView(spacerV(8))

            autoStopRowContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            val (asmRow, asmSb, asmTv) = buildSliderRow(
                label = "Waktu Matikan Otomatis",
                min = MotionOverlayService.MIN_AUTO_STOP_MINUTES,
                max = MotionOverlayService.MAX_AUTO_STOP_MINUTES,
                unit = " mnt"
            ) { newVal, fromUser ->
                if (fromUser && !isBindingUi) {
                    updatePrefsAndReload { putInt(MotionOverlayService.KEY_AUTO_STOP_MINUTES, newVal) }
                    updatePowerHint()
                }
            }
            sbAutoStopMin = asmSb
            valAutoStopMin = asmTv
            autoStopRowContainer.addView(asmRow)
            body.addView(autoStopRowContainer)
            body.addView(spacerV(8))

            powerHintText = TextView(this).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setTextColor(COL_TEXT_MUTED)
            }
            body.addView(powerHintText)
        }
    }

    // --- Card 6: Skor Kehalusan & Riwayat Perjalanan ---
    private fun buildHistoryCard(): View {
        return buildAccordionCard(
            prefKey = UI_CARD_HISTORY,
            defaultExpanded = false,
            title = "Skor Kehalusan & Riwayat",
            summarySetter = { sumHistory = it }
        ) { body ->
            val (smRow, smSw) = buildSwitchRow(
                title = "Catat Skor Kehalusan",
                subtitle = "Simpan riwayat perjalanan secara mandiri"
            ) { checked ->
                if (!isBindingUi) {
                    updatePrefsAndReload { putBoolean(MotionConfig.KEY_SMOOTHNESS_ENABLED, checked) }
                    if (checked) {
                        promptLocationPermissionIfNeeded()
                    }
                    refreshServiceStatusAndPermissions()
                }
            }
            swSmoothness = smSw
            body.addView(smRow)
            body.addView(spacerV(10))

            historyEmptyText = TextView(this).apply {
                text = "Belum ada riwayat perjalanan tercatat."
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTextColor(COL_TEXT_MUTED)
                setPadding(0, dp(4), 0, dp(4))
            }
            body.addView(historyEmptyText)

            historyListContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            body.addView(historyListContainer)

            historyMoreText = TextView(this).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setTextColor(COL_TEXT_MUTED)
                setPadding(0, dp(6), 0, 0)
                visibility = View.GONE
            }
            body.addView(historyMoreText)
            body.addView(spacerV(8))

            btnClearHistory = TextView(this).apply {
                text = "Hapus Riwayat"
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                setTextColor(COL_DANGER)
                setPadding(dp(12), dp(8), dp(12), dp(8))
                background = roundRect(COL_DANGER_BG, 9f, COL_DANGER, 1)
                setOnClickListener { confirmClearHistory() }
            }
            body.addView(btnClearHistory)
        }
    }

    // --- Card 7: Pembaruan & Sistem ---
    private fun buildSystemCard(): View {
        return buildAccordionCard(
            prefKey = UI_CARD_SYSTEM,
            defaultExpanded = false,
            title = "Izin & Pembaruan",
            summarySetter = { sumSystem = it }
        ) { body ->
            val (ovRow, ovStatus) = buildInfoActionRow("Tampil di Atas Aplikasi") { openOverlayPermissionSettings() }
            permOverlayStatus = ovStatus
            body.addView(ovRow)
            body.addView(spacerV(6))

            val (locRow, locStatus) = buildInfoActionRow("Lokasi (GPS)") { requestLocationPermission() }
            permLocationStatus = locStatus
            body.addView(locRow)
            body.addView(spacerV(6))

            val (ntRow, ntStatus) = buildInfoActionRow("Notifikasi") { requestNotificationPermissionOrSettings() }
            permNotifStatus = ntStatus
            body.addView(ntRow)
            body.addView(spacerV(12))

            val btnRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            btnCheckUpdate = TextView(this).apply {
                text = "Cek Pembaruan"
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                setTextColor(COL_TEXT_PRIMARY)
                setPadding(dp(12), dp(10), dp(12), dp(10))
                background = roundRect(COL_ACCENT_BG, 10f, COL_ACCENT, 1)
                setOnClickListener { checkLatestGitHubRelease() }
            }
            btnResetDefaults = TextView(this).apply {
                text = "Reset Default"
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                setTextColor(COL_DANGER)
                setPadding(dp(12), dp(10), dp(12), dp(10))
                background = roundRect(COL_DANGER_BG, 10f, COL_DANGER, 1)
                setOnClickListener { confirmResetDefaults() }
            }
            btnRow.addView(btnCheckUpdate, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.2f))
            btnRow.addView(spacerH(8))
            btnRow.addView(btnResetDefaults, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            body.addView(btnRow)
        }
    }

    // --- UI Binding (tanpa rebuild layout) ---
    private fun bindStateToUi() {
        isBindingUi = true
        try {
            livePreview.applyState(settings, edgePillSizePercent, edgePillOpacityPercent)
            bindThemeControls()
            bindProfileControls()
            syncColorUi(updateHexText = !hexInput.hasFocus())
            bindAppearanceChipHighlights()

            sbOpacity.progress = (settings.opacity - MotionConfig.MIN_OPACITY).coerceIn(0, sbOpacity.max)
            setTextIfChanged(valOpacity, "${settings.opacity}%")
            sbSize.progress = (settings.size - MotionConfig.MIN_DOT_SIZE).coerceIn(0, sbSize.max)
            setTextIfChanged(valSize, "${settings.size}%")
            sbSpread.progress = (settings.spreadPercent - MotionConfig.MIN_SPREAD).coerceIn(0, sbSpread.max)
            setTextIfChanged(valSpread, "${settings.spreadPercent}%")

            swExtrude.isChecked = settings.extrudeEnabled
            setContainerEnabled(extrudeControlsContainer, settings.extrudeEnabled)
            bindExtrudeChipHighlights()
            sbExtrudeLength.progress = (settings.extrudeLength - MotionConfig.MIN_EXTRUDE_LENGTH).coerceIn(0, sbExtrudeLength.max)
            setTextIfChanged(valExtrudeLength, "${settings.extrudeLength}%")
            sbExtrudeThickness.progress = (settings.extrudeThickness - MotionConfig.MIN_EXTRUDE_THICKNESS).coerceIn(0, sbExtrudeThickness.max)
            setTextIfChanged(valExtrudeThickness, "${settings.extrudeThickness}%")
            sbExtrudeIntensity.progress = (settings.extrudeIntensity - MotionConfig.MIN_EXTRUDE_INTENSITY).coerceIn(0, sbExtrudeIntensity.max)
            setTextIfChanged(valExtrudeIntensity, "${settings.extrudeIntensity}%")

            swGpsMaster.isChecked = settings.gpsMasterEnabled
            swAutoStart.isChecked = autoStartEnabled
            swEdgePill.isChecked = settings.edgePillEnabled
            bindPillChipHighlights()
            sbPillY.progress = (settings.edgePillYPercent - MotionConfig.MIN_EDGE_PILL_Y).coerceIn(0, sbPillY.max)
            setTextIfChanged(valPillY, "${settings.edgePillYPercent}%")
            sbPillSize.progress = (edgePillSizePercent - MotionOverlayService.MIN_EDGE_PILL_SIZE).coerceIn(0, sbPillSize.max)
            setTextIfChanged(valPillSize, "$edgePillSizePercent%")
            sbPillOpacity.progress = (edgePillOpacityPercent - MotionOverlayService.MIN_EDGE_PILL_OPACITY).coerceIn(0, sbPillOpacity.max)
            setTextIfChanged(valPillOpacity, "$edgePillOpacityPercent%")
            bindGpsEnabledState()

            swSmartPause.isChecked = settings.smartPauseEnabled
            sbSoftPauseMin.progress = (softPauseMinutes - MotionOverlayService.MIN_SOFT_PAUSE_MINUTES).coerceIn(0, sbSoftPauseMin.max)
            setTextIfChanged(valSoftPauseMin, "$softPauseMinutes mnt")
            setContainerEnabled(softPauseRowContainer, settings.smartPauseEnabled)

            swAutoStop.isChecked = autoStopEnabled
            sbAutoStopMin.progress = (autoStopMinutes - MotionOverlayService.MIN_AUTO_STOP_MINUTES).coerceIn(0, sbAutoStopMin.max)
            setTextIfChanged(valAutoStopMin, "$autoStopMinutes mnt")
            setContainerEnabled(autoStopRowContainer, autoStopEnabled)
            updatePowerHint()

            swSmoothness.isChecked = settings.smoothnessEnabled
            refreshSummaries()
        } finally {
            isBindingUi = false
        }
    }

    private fun bindThemeControls() {
        styleChip(btnThemeDark, settings.previewDark)
        styleChip(btnThemeLight, !settings.previewDark)
        themeChipMap.forEach { (id, tv) ->
            val selected = settings.previewDark && settings.previewTheme == id
            styleChip(tv, selected)
            tv.alpha = if (settings.previewDark) 1f else 0.45f
            tv.isEnabled = true
        }
    }

    private fun bindProfileControls() {
        bindProfileChipHighlights()
        sbSensitivity.progress = (settings.sensitivity - MotionConfig.MIN_SENSITIVITY).coerceIn(0, sbSensitivity.max)
        setTextIfChanged(valSensitivity, "${settings.sensitivity}%")
    }

    private fun bindProfileChipHighlights() {
        presetChipMap.forEach { (id, tv) -> styleChip(tv, settings.preset == id) }
        val desc = MotionConfig.profileById(settings.preset)?.description
            ?: "Pengaturan kustom · disesuaikan manual"
        setTextIfChanged(profileDescText, desc)
    }

    private fun syncColorUi(updateHexText: Boolean) {
        val h = settings.dotHue.coerceIn(0f, 360f)
        val s = settings.dotSat.coerceIn(0f, 1f)
        val v = settings.dotVal.coerceIn(0f, 1f)
        spectrumView.setHsv(h, s, v)
        val pct = (v * 100f).roundToInt().coerceIn(0, 100)
        val prevBind = isBindingUi
        isBindingUi = true
        sbColorValue.progress = pct
        setTextIfChanged(valColorValue, "$pct%")
        colorSwatchView.background = roundRect(settings.dotColor, 8f, COL_BORDER, 1)
        if (updateHexText) {
            val hexStr = MotionConfig.colorToHex(settings.dotColor)
            if (hexInput.text.toString() != hexStr) {
                hexInput.setText(hexStr)
                hexInput.setSelection(hexInput.text.length)
            }
            hexErrorText.visibility = View.GONE
            hexInput.background = roundRect(COL_CARD_SUBTLE, 9f, if (hexInput.hasFocus()) COL_ACCENT else COL_BORDER, 1)
        }
        isBindingUi = prevBind
    }

    private fun bindAppearanceChipHighlights() {
        patternChipMap.forEach { (id, tv) -> styleChip(tv, settings.pattern == id) }
        areaChipMap.forEach { (id, tv) -> styleChip(tv, settings.areaMode == id) }
        densityChipMap.forEach { (id, tv) -> styleChip(tv, settings.density == id) }
        shapeChipMap.forEach { (id, tv) -> styleChip(tv, settings.shape == id) }
    }

    private fun bindExtrudeChipHighlights() {
        extrudeModeChipMap.forEach { (id, tv) -> styleChip(tv, settings.extrudeMode == id) }
        extrudeStyleChipMap.forEach { (id, tv) -> styleChip(tv, settings.extrudeStyle == id) }
    }

    private fun bindPillChipHighlights() {
        pillSideChipMap.forEach { (id, tv) -> styleChip(tv, settings.edgePillSide == id) }
    }

    private fun bindGpsEnabledState() {
        // Semua switch GPS berdiri sendiri; hanya kontrol sub-opsi pill yang mengikuti swEdgePill
        swAutoStart.isEnabled = true
        swAutoStart.alpha = 1f
        swEdgePill.isEnabled = true
        swEdgePill.alpha = 1f
        setContainerEnabled(pillControlsContainer, settings.edgePillEnabled)
    }

    private fun updatePowerHint() {
        val isConflict = autoStopEnabled && settings.smartPauseEnabled &&
            !autoStartEnabled && autoStopMinutes <= softPauseMinutes
        val msg = when {
            autoStopEnabled && autoStartEnabled ->
                "Catatan: Auto-Start aktif — Auto-Stop mengikuti status standby kendaraan."
            isConflict ->
                "Perhatian: Waktu Auto-Stop ($autoStopMinutes mnt) lebih cepat atau sama dengan Jeda Otomatis ($softPauseMinutes mnt)."
            else ->
                "Jeda Otomatis meredupkan overlay; Auto-Stop menghentikan service total."
        }
        setTextIfChanged(powerHintText, msg)
        powerHintText.setTextColor(if (isConflict) COL_WARNING else COL_TEXT_MUTED)
    }

    private fun refreshSummaries() {
        val presetName = MotionConfig.profileById(settings.preset)?.label ?: "Kustom"
        setTextIfChanged(sumProfile, "$presetName · Sensitivitas ${settings.sensitivity}%")

        val hex = MotionConfig.colorToHex(settings.dotColor)
        val patName = if (settings.pattern == MotionConfig.PATTERN_RAINDROP) "Rintik" else "Dinamis"
        val areaName = if (settings.areaMode == MotionConfig.AREA_FULL) "Full Sisi" else "Pinggir"
        setTextIfChanged(sumAppearance, "$hex · $patName · $areaName · ${settings.size}% · ${settings.opacity}%")

        val extrudeTxt = if (settings.extrudeEnabled) {
            val mode = if (settings.extrudeMode == MotionConfig.EXTRUDE_MODE_IMPULSE) "Impuls" else "Kecepatan"
            val style = if (settings.extrudeStyle == MotionConfig.EXTRUDE_STYLE_DASHED) "Putus-putus" else "Solid"
            "Aktif · $mode · $style · ${settings.extrudeIntensity}%"
        } else {
            "Nonaktif"
        }
        setTextIfChanged(sumExtrude, extrudeTxt)

        val gpsParts = mutableListOf<String>()
        gpsParts.add(if (settings.gpsMasterEnabled) "GPS on" else "GPS off")
        gpsParts.add(if (autoStartEnabled) "Auto on" else "Auto off")
        if (settings.edgePillEnabled) {
            val side = if (settings.edgePillSide == MotionConfig.EDGE_PILL_LEFT) "Kiri" else "Kanan"
            gpsParts.add("Pill $side ($edgePillSizePercent% · $edgePillOpacityPercent%)")
        } else {
            gpsParts.add("Pill off")
        }
        setTextIfChanged(sumGps, gpsParts.joinToString(" · "))

        val pauseTxt = if (settings.smartPauseEnabled) "Jeda ${softPauseMinutes}m" else "Jeda off"
        val stopTxt = if (autoStopEnabled) "Stop ${autoStopMinutes}m" else "Stop off"
        setTextIfChanged(sumPower, "$pauseTxt · $stopTxt")

        val installedVer = readInstalledVersionName()
        val verLabel = if (installedVer != "unknown") "v$installedVer" else "App"
        setTextIfChanged(
            sumSystem,
            "$verLabel · ${if (cachedOverlayGranted) "Overlay siap" else "Butuh izin overlay"}"
        )
    }

    // --- Manual HEX Parsing & Apply (termasuk paste 8-digit #AARRGGBB & spasi) ---
    private fun applyHexFromInput() {
        val raw = hexInput.text?.toString().orEmpty()
        val parsed = parseHexColor(raw)
        if (parsed == null) {
            hexErrorText.visibility = View.VISIBLE
            hexInput.background = roundRect(COL_CARD_SUBTLE, 9f, COL_DANGER, 1)
            return
        }
        val hsv = FloatArray(3)
        Color.colorToHSV(parsed, hsv)
        updatePrefsAndReload {
            putInt(MotionConfig.KEY_COLOR, parsed)
            putFloat(MotionConfig.KEY_DOT_HUE, hsv[0])
            putFloat(MotionConfig.KEY_DOT_SAT, hsv[1])
            putFloat(MotionConfig.KEY_DOT_VAL, hsv[2])
        }
        hexErrorText.visibility = View.GONE
        hexInput.clearFocus()
        hideKeyboard(hexInput)
        syncColorUi(updateHexText = true)
    }

    private fun isHexChar(ch: Char): Boolean {
        return ch in '0'..'9' || ch in 'a'..'f' || ch in 'A'..'F'
    }

    private fun parseHexColor(input: String): Int? {
        val clean = input.replace("\\s+".toRegex(), "").removePrefix("#")
        val rgbHex = when (clean.length) {
            3 -> buildString {
                clean.forEach { ch ->
                    if (!isHexChar(ch)) return null
                    append(ch).append(ch)
                }
            }
            6 -> {
                if (clean.any { !isHexChar(it) }) return null
                clean
            }
            8 -> {
                if (clean.any { !isHexChar(it) }) return null
                // Terima paste #AARRGGBB; opasitas tetap diatur oleh slider Opasitas Titik
                clean.substring(2, 8)
            }
            else -> return null
        }
        return try {
            Color.rgb(
                rgbHex.substring(0, 2).toInt(16),
                rgbHex.substring(2, 4).toInt(16),
                rgbHex.substring(4, 6).toInt(16)
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun hideKeyboard(view: View) {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(view.windowToken, 0)
    }

    // --- Service Controls, Polling Sync & Permissions ---
    private fun onPrimaryToggleClicked() {
        if (isServiceActionPending) return

        if (MotionOverlayService.isRunning) {
            val stopIntent = Intent(this, MotionOverlayService::class.java).apply {
                action = MotionConfig.ACTION_STOP_SERVICE
            }
            try {
                startService(stopIntent)
            } catch (t: Throwable) {
                Toast.makeText(this, "Gagal menghentikan overlay: ${t.message}", Toast.LENGTH_SHORT).show()
                refreshServiceStatusAndPermissions()
                return
            }
            awaitServiceState(expectedRunning = false, expectedPaused = null)
            return
        }

        if (!Settings.canDrawOverlays(this)) {
            openOverlayPermissionSettings()
            return
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !hasNotificationPermission()) {
            val alreadyAsked = prefs.getBoolean(UI_NOTIF_PERM_REQUESTED, false)
            if (!alreadyAsked) {
                prefs.edit().putBoolean(UI_NOTIF_PERM_REQUESTED, true).apply()
                ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIFICATION)
                return
            }
        }

        startOverlayServiceInternal()
    }

    private fun startOverlayServiceInternal() {
        prefs.edit()
            .putBoolean(MotionConfig.KEY_SERVICE_ENABLED, true)
            .putBoolean(MotionConfig.KEY_PAUSED, false)
            .apply()
        val intent = Intent(this, MotionOverlayService::class.java)
        try {
            ContextCompat.startForegroundService(this, intent)
        } catch (t: Throwable) {
            Toast.makeText(this, "Gagal menjalankan overlay: ${t.message}", Toast.LENGTH_SHORT).show()
            refreshServiceStatusAndPermissions()
            return
        }
        awaitServiceState(expectedRunning = true, expectedPaused = false)
    }

    private fun onPauseToggleClicked() {
        if (isServiceActionPending || !MotionOverlayService.isRunning) return
        val targetPaused = !MotionOverlayService.isPaused
        val intent = Intent(this, MotionOverlayService::class.java).apply {
            action = MotionConfig.ACTION_TOGGLE_PAUSE
        }
        try {
            startService(intent)
        } catch (t: Throwable) {
            Toast.makeText(this, "Gagal mengubah jeda overlay: ${t.message}", Toast.LENGTH_SHORT).show()
            refreshServiceStatusAndPermissions()
            return
        }
        awaitServiceState(expectedRunning = true, expectedPaused = targetPaused)
    }

    private fun awaitServiceState(expectedRunning: Boolean, expectedPaused: Boolean?) {
        cancelServiceSync()
        isServiceActionPending = true
        expectedServiceRunning = expectedRunning
        expectedServicePaused = expectedPaused
        serviceSyncPollCount = 0

        btnPrimaryToggle.isEnabled = false
        btnPrimaryToggle.alpha = 0.6f
        btnPauseToggle.isEnabled = false
        btnPauseToggle.alpha = 0.45f
        setTextIfChanged(statusTextView, "Memproses...")
        statusTextView.setTextColor(COL_TEXT_SECONDARY)

        val runnable = object : Runnable {
            override fun run() {
                if (isFinishing || isDestroyed) {
                    cancelServiceSync()
                    return
                }
                val runningNow = MotionOverlayService.isRunning
                val pausedNow = MotionOverlayService.isPaused
                val matched = runningNow == expectedServiceRunning &&
                    (expectedServicePaused == null || pausedNow == expectedServicePaused)
                serviceSyncPollCount++
                if (matched || serviceSyncPollCount >= SERVICE_SYNC_MAX_POLLS) {
                    cancelServiceSync()
                    MotionTileService.requestSync(this@MainActivity)
                    refreshServiceStatusAndPermissions()
                } else {
                    mainHandler.postDelayed(this, SERVICE_SYNC_INTERVAL_MS)
                }
            }
        }
        serviceSyncRunnable = runnable
        mainHandler.postDelayed(runnable, SERVICE_SYNC_INTERVAL_MS)
    }

    private fun cancelServiceSync() {
        serviceSyncRunnable?.let { mainHandler.removeCallbacks(it) }
        serviceSyncRunnable = null
        isServiceActionPending = false
        expectedServiceRunning = null
        expectedServicePaused = null
        serviceSyncPollCount = 0
    }

    private fun refreshServiceStatusAndPermissions() {
        cachedOverlayGranted = Settings.canDrawOverlays(this)
        val running = MotionOverlayService.isRunning
        val paused = MotionOverlayService.isPaused

        if (!isServiceActionPending) {
            btnPrimaryToggle.isEnabled = true
            btnPrimaryToggle.alpha = 1f
            when {
                running && paused -> {
                    statusDotView.background = roundRect(COL_WARNING, 8f)
                    setTextIfChanged(statusTextView, "Dijeda")
                    statusTextView.setTextColor(COL_WARNING)
                    setTextIfChanged(btnPrimaryToggle, "Berhenti")
                    btnPrimaryToggle.background = roundRect(COL_DANGER, 12f)
                    setTextIfChanged(btnPauseToggle, "Lanjutkan")
                    btnPauseToggle.isEnabled = true
                    btnPauseToggle.alpha = 1f
                }
                running -> {
                    statusDotView.background = roundRect(COL_SUCCESS, 8f)
                    setTextIfChanged(statusTextView, "Aktif")
                    statusTextView.setTextColor(COL_SUCCESS)
                    setTextIfChanged(btnPrimaryToggle, "Berhenti")
                    btnPrimaryToggle.background = roundRect(COL_DANGER, 12f)
                    setTextIfChanged(btnPauseToggle, "Jeda")
                    btnPauseToggle.isEnabled = true
                    btnPauseToggle.alpha = 1f
                }
                else -> {
                    statusDotView.background = roundRect(COL_TEXT_MUTED, 8f)
                    setTextIfChanged(statusTextView, "Nonaktif")
                    statusTextView.setTextColor(COL_TEXT_SECONDARY)
                    setTextIfChanged(btnPrimaryToggle, "Mulai Overlay")
                    btnPrimaryToggle.background = roundRect(COL_ACCENT, 12f)
                    setTextIfChanged(btnPauseToggle, "Jeda")
                    btnPauseToggle.isEnabled = false
                    btnPauseToggle.alpha = 0.45f
                }
            }
        }

        val locOk = hasLocationPermission()
        val notifOk = hasNotificationPermission()

        setTextIfChanged(permOverlayStatus, if (cachedOverlayGranted) "Diizinkan" else "Belum Aktif")
        permOverlayStatus.setTextColor(if (cachedOverlayGranted) COL_SUCCESS else COL_WARNING)

        setTextIfChanged(permLocationStatus, if (locOk) "Diizinkan" else "Belum Aktif")
        permLocationStatus.setTextColor(if (locOk) COL_SUCCESS else COL_TEXT_SECONDARY)

        setTextIfChanged(permNotifStatus, if (notifOk) "Diizinkan" else "Belum Aktif")
        permNotifStatus.setTextColor(if (notifOk) COL_SUCCESS else COL_TEXT_SECONDARY)

        val activeGpsFeatures = mutableListOf<String>()
        if (settings.gpsMasterEnabled) activeGpsFeatures.add("GPS Master")
        if (autoStartEnabled) activeGpsFeatures.add("Auto-Start")
        if (settings.edgePillEnabled) activeGpsFeatures.add("Edge Pill")
        if (settings.smoothnessEnabled) activeGpsFeatures.add("Skor Kehalusan")

        when {
            !cachedOverlayGranted -> {
                permissionBanner.visibility = View.VISIBLE
                setTextIfChanged(permissionBannerText, "Izin 'Tampil di atas aplikasi' wajib aktif buat mulai.")
                setTextIfChanged(permissionBannerBtn, "Aktifkan")
                permissionBannerBtn.setOnClickListener { openOverlayPermissionSettings() }
            }
            activeGpsFeatures.isNotEmpty() && !locOk -> {
                permissionBanner.visibility = View.VISIBLE
                setTextIfChanged(
                    permissionBannerText,
                    "${activeGpsFeatures.joinToString(", ")} aktif — kasih izin lokasi biar pembacaan akurat."
                )
                setTextIfChanged(permissionBannerBtn, "Izinkan")
                permissionBannerBtn.setOnClickListener { requestLocationPermission() }
            }
            else -> {
                permissionBanner.visibility = View.GONE
            }
        }

        refreshSummaries()
    }

    private fun hasLocationPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            this, Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(
                this, Manifest.permission.ACCESS_COARSE_LOCATION
            ) == PackageManager.PERMISSION_GRANTED
    }

    private fun hasNotificationPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                this, Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    private fun openOverlayPermissionSettings() {
        try {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            startActivity(intent)
        } catch (_: Throwable) {
            Toast.makeText(this, "Buka Pengaturan > Aplikasi > Izin overlay", Toast.LENGTH_LONG).show()
        }
    }

    private fun openAppDetailsSettings() {
        try {
            val intent = Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:$packageName")
            )
            startActivity(intent)
        } catch (_: Throwable) {
            Toast.makeText(this, "Buka Pengaturan > Aplikasi > TenangdiJalan > Izin", Toast.LENGTH_LONG).show()
        }
    }

    private fun promptLocationPermissionIfNeeded() {
        if (hasLocationPermission()) return
        val alreadyAsked = prefs.getBoolean(UI_LOC_PERM_REQUESTED, false)
        val shouldShowRationale =
            ActivityCompat.shouldShowRequestPermissionRationale(this, Manifest.permission.ACCESS_FINE_LOCATION) ||
                ActivityCompat.shouldShowRequestPermissionRationale(this, Manifest.permission.ACCESS_COARSE_LOCATION)
        if (!alreadyAsked || shouldShowRationale) {
            prefs.edit().putBoolean(UI_LOC_PERM_REQUESTED, true).apply()
            ActivityCompat.requestPermissions(
                this,
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
                REQ_LOCATION
            )
        }
    }

    private fun requestLocationPermission() {
        if (hasLocationPermission()) {
            Toast.makeText(this, "Izin lokasi sudah aktif", Toast.LENGTH_SHORT).show()
            return
        }
        val alreadyAsked = prefs.getBoolean(UI_LOC_PERM_REQUESTED, false)
        val shouldShowRationale =
            ActivityCompat.shouldShowRequestPermissionRationale(this, Manifest.permission.ACCESS_FINE_LOCATION) ||
                ActivityCompat.shouldShowRequestPermissionRationale(this, Manifest.permission.ACCESS_COARSE_LOCATION)
        if (!alreadyAsked || shouldShowRationale) {
            prefs.edit().putBoolean(UI_LOC_PERM_REQUESTED, true).apply()
            ActivityCompat.requestPermissions(
                this,
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
                REQ_LOCATION
            )
        } else {
            Toast.makeText(this, "Aktifkan izin Lokasi lewat Pengaturan Aplikasi", Toast.LENGTH_SHORT).show()
            openAppDetailsSettings()
        }
    }

    private fun requestNotificationPermissionOrSettings() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !hasNotificationPermission()) {
            val alreadyAsked = prefs.getBoolean(UI_NOTIF_PERM_REQUESTED, false)
            if (!alreadyAsked || ActivityCompat.shouldShowRequestPermissionRationale(this, Manifest.permission.POST_NOTIFICATIONS)) {
                prefs.edit().putBoolean(UI_NOTIF_PERM_REQUESTED, true).apply()
                ActivityCompat.requestPermissions(
                    this,
                    arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                    REQ_NOTIFICATION
                )
                return
            }
        }
        try {
            val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
            }
            startActivity(intent)
        } catch (_: Throwable) {}
    }

    // --- Defensive Trip History Viewer ---
    private data class TripPreviewItem(
        val startMs: Long,
        val durationMs: Long,
        val distanceM: Double,
        val avgSpeedKmh: Double,
        val score: Int,
        val harshBrakeCount: Int
    )

    private fun readTripHistoryDefensively(): List<TripPreviewItem> {
        val file = File(filesDir, TRIP_HISTORY_FILENAME)
        if (!file.exists()) return emptyList()
        return try {
            val raw = file.readText().trim()
            if (raw.isEmpty()) return emptyList()
            val arr = if (raw.startsWith("[")) {
                JSONArray(raw)
            } else {
                val obj = JSONObject(raw)
                obj.optJSONArray("trips") ?: obj.optJSONArray("records") ?: JSONArray()
            }
            val list = ArrayList<TripPreviewItem>(arr.length())
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val score = when {
                    item.has("score") -> item.optInt("score", -1)
                    item.has("smoothnessScore") -> item.optInt("smoothnessScore", -1)
                    else -> -1
                }
                val rawDist = item.optDouble("distanceM", 0.0)
                val rawAvg = item.optDouble("avgSpeedKmh", 0.0)
                list.add(
                    TripPreviewItem(
                        startMs = item.optLong("startTimeMs", item.optLong("timestampMs", 0L)),
                        durationMs = item.optLong("durationMs", 0L).coerceAtLeast(0L),
                        distanceM = if (rawDist.isFinite() && rawDist >= 0.0) rawDist else 0.0,
                        avgSpeedKmh = if (rawAvg.isFinite() && rawAvg >= 0.0) rawAvg else 0.0,
                        score = score,
                        harshBrakeCount = item.optInt("harshBrakeCount", 0).coerceAtLeast(0)
                    )
                )
            }
            list.sortedByDescending { it.startMs }
        } catch (_: Throwable) {
            emptyList()
        }
    }

    private fun clearTripHistoryPreservingFormat() {
        val file = File(filesDir, TRIP_HISTORY_FILENAME)
        if (!file.exists()) return
        val raw = file.readText().trim()
        if (raw.startsWith("{")) {
            val obj = JSONObject(raw)
            when {
                obj.has("trips") -> obj.put("trips", JSONArray())
                obj.has("records") -> obj.put("records", JSONArray())
                else -> {
                    file.writeText("[]")
                    return
                }
            }
            file.writeText(obj.toString())
        } else {
            file.writeText("[]")
        }
    }

    private fun refreshHistorySection() {
        val items = readTripHistoryDefensively()
        historyListContainer.removeAllViews()
        if (items.isEmpty()) {
            historyEmptyText.visibility = View.VISIBLE
            historyMoreText.visibility = View.GONE
            btnClearHistory.visibility = View.GONE
            setTextIfChanged(sumHistory, "Belum ada perjalanan")
            return
        }

        historyEmptyText.visibility = View.GONE
        btnClearHistory.visibility = View.VISIBLE

        val scored = items.filter { it.score >= 0 }
        val avgScoreText = if (scored.isNotEmpty()) {
            "Rata-rata ${scored.map { it.score }.average().roundToInt()}"
        } else {
            "${items.size} tercatat"
        }
        setTextIfChanged(sumHistory, "${items.size} perjalanan · $avgScoreText")

        val sdf = SimpleDateFormat("dd MMM · HH:mm", Locale.getDefault())
        items.take(5).forEachIndexed { idx, trip ->
            if (idx > 0) historyListContainer.addView(spacerV(6))
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10), dp(8), dp(10), dp(8))
                background = roundRect(COL_CARD_SUBTLE, 9f, COL_BORDER, 1)
            }
            val leftCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            val dateStr = if (trip.startMs > 0L) sdf.format(Date(trip.startMs)) else "Perjalanan"
            val distKm = trip.distanceM / 1000.0
            val durMin = (trip.durationMs / 60_000L).coerceAtLeast(0L)
            leftCol.addView(TextView(this).apply {
                text = dateStr
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                setTextColor(COL_TEXT_PRIMARY)
            })
            leftCol.addView(TextView(this).apply {
                text = String.format(
                    Locale.getDefault(),
                    "%.1f km · %d mnt · rem keras %d",
                    distKm,
                    durMin,
                    trip.harshBrakeCount
                )
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setTextColor(COL_TEXT_SECONDARY)
            })
            row.addView(leftCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

            if (trip.score >= 0) {
                val scoreColor = when {
                    trip.score >= 80 -> COL_SUCCESS
                    trip.score >= 60 -> COL_WARNING
                    else -> COL_DANGER
                }
                row.addView(TextView(this).apply {
                    text = "${trip.score}"
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                    setTextColor(scoreColor)
                    setPadding(dp(8), 0, dp(2), 0)
                })
            }
            historyListContainer.addView(row)
        }

        if (items.size > 5) {
            setTextIfChanged(historyMoreText, "Menampilkan 5 terbaru dari ${items.size} perjalanan.")
            historyMoreText.visibility = View.VISIBLE
        } else {
            historyMoreText.visibility = View.GONE
        }
    }

    private fun confirmClearHistory() {
        AlertDialog.Builder(this)
            .setTitle("Hapus riwayat perjalanan?")
            .setMessage("Semua catatan skor kehalusan lokal akan dihapus.")
            .setPositiveButton("Hapus") { _, _ ->
                try {
                    clearTripHistoryPreservingFormat()
                } catch (_: Throwable) {}
                refreshHistorySection()
                Toast.makeText(this, "Riwayat dihapus", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun confirmResetDefaults() {
        AlertDialog.Builder(this)
            .setTitle("Reset ke pengaturan default?")
            .setMessage("Semua setelan tampilan, warna, GPS pill, dan timer daya dikembalikan ke bawaan.")
            .setPositiveButton("Reset") { _, _ ->
                val keepService = prefs.getBoolean(MotionConfig.KEY_SERVICE_ENABLED, false)
                val keepPaused = prefs.getBoolean(MotionConfig.KEY_PAUSED, false)
                val keepNotifAsked = prefs.getBoolean(UI_NOTIF_PERM_REQUESTED, false)
                val keepLocAsked = prefs.getBoolean(UI_LOC_PERM_REQUESTED, false)
                val keepCardStates = CARD_PREF_KEYS.associateWith { key ->
                    prefs.getBoolean(key, key == UI_CARD_PROFILE)
                }

                val editor = prefs.edit().clear()
                    .putBoolean(MotionConfig.KEY_SERVICE_ENABLED, keepService)
                    .putBoolean(MotionConfig.KEY_PAUSED, keepPaused)
                    .putBoolean(UI_NOTIF_PERM_REQUESTED, keepNotifAsked)
                    .putBoolean(UI_LOC_PERM_REQUESTED, keepLocAsked)
                keepCardStates.forEach { (key, expanded) ->
                    editor.putBoolean(key, expanded)
                }
                editor.apply()

                loadAllPrefs()
                bindStateToUi()
                refreshServiceStatusAndPermissions()
                scheduleStyleBroadcast(immediate = true)
                Toast.makeText(this, "Pengaturan direset", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    // --- Leak-Safe GitHub Releases Check ---
    private fun readInstalledVersionName(): String {
        return try {
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                packageManager.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                packageManager.getPackageInfo(packageName, 0)
            }
            info.versionName?.takeIf { it.isNotBlank() } ?: "unknown"
        } catch (_: Throwable) {
            "unknown"
        }
    }

    private fun compareSemver(remoteRaw: String, localRaw: String): Int {
        fun parts(s: String): List<Int> {
            return s.trim()
                .removePrefix("v")
                .removePrefix("V")
                .substringBefore('-')
                .split('.')
                .map { it.toIntOrNull() ?: 0 }
        }
        val r = parts(remoteRaw)
        val l = parts(localRaw)
        val maxLen = maxOf(r.size, l.size)
        for (i in 0 until maxLen) {
            val rv = r.getOrElse(i) { 0 }
            val lv = l.getOrElse(i) { 0 }
            if (rv != lv) return rv.compareTo(lv)
        }
        return 0
    }

    private fun checkLatestGitHubRelease() {
        if (isCheckingUpdate) return
        isCheckingUpdate = true
        setTextIfChanged(btnCheckUpdate, "Mengecek...")
        btnCheckUpdate.alpha = 0.7f

        val activityRef = WeakReference(this)
        val handler = mainHandler
        val currentVersion = readInstalledVersionName()

        Thread {
            var conn: HttpURLConnection? = null
            try {
                conn = (URL(GITHUB_RELEASES_API).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 8000
                    readTimeout = 8000
                    setRequestProperty("Accept", "application/vnd.github+json")
                    setRequestProperty("User-Agent", "TenangdiJalan-Android")
                }
                val code = conn.responseCode
                if (code != HttpURLConnection.HTTP_OK) {
                    throw IllegalStateException("HTTP $code")
                }
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                val json = JSONObject(body)
                val tag = json.optString("tag_name", "").trim()
                val htmlUrl = json.optString(
                    "html_url",
                    "https://github.com/Yourhub-admin/TenangdiJalan/releases"
                )
                val notes = json.optString("body", "").take(500).trim()
                var apkUrl = htmlUrl
                val assets = json.optJSONArray("assets")
                if (assets != null) {
                    for (i in 0 until assets.length()) {
                        val a = assets.optJSONObject(i) ?: continue
                        val name = a.optString("name", "")
                        if (name.endsWith(".apk", ignoreCase = true)) {
                            apkUrl = a.optString("browser_download_url", htmlUrl)
                            break
                        }
                    }
                }
                val safeDownloadUrl = if (apkUrl.startsWith("https://") || apkUrl.startsWith("http://")) {
                    apkUrl
                } else {
                    "https://github.com/Yourhub-admin/TenangdiJalan/releases"
                }

                handler.post {
                    val act = activityRef.get() ?: return@post
                    if (act.isFinishing || act.isDestroyed) return@post
                    act.isCheckingUpdate = false
                    act.setTextIfChanged(act.btnCheckUpdate, "Cek Pembaruan")
                    act.btnCheckUpdate.alpha = 1f

                    val isNewer = tag.isNotEmpty() &&
                        (currentVersion == "unknown" || act.compareSemver(tag, currentVersion) > 0)

                    if (isNewer) {
                        val msg = buildString {
                            append("Versi terbaru: $tag")
                            if (currentVersion != "unknown") append(" (terpasang: v$currentVersion)")
                            if (notes.isNotEmpty()) append("\n\n$notes")
                        }
                        AlertDialog.Builder(act)
                            .setTitle("Pembaruan Tersedia")
                            .setMessage(msg)
                            .setPositiveButton("Unduh") { _, _ ->
                                try {
                                    act.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(safeDownloadUrl)))
                                } catch (_: Throwable) {}
                            }
                            .setNegativeButton("Nanti", null)
                            .show()
                    } else {
                        val label = if (currentVersion != "unknown") "v$currentVersion" else tag.ifEmpty { "terbaru" }
                        Toast.makeText(act, "Sudah paling baru ($label)", Toast.LENGTH_SHORT).show()
                    }
                }
            } catch (t: Throwable) {
                val errMsg = t.message ?: "Cek koneksi"
                handler.post {
                    val act = activityRef.get() ?: return@post
                    if (act.isFinishing || act.isDestroyed) return@post
                    act.isCheckingUpdate = false
                    act.setTextIfChanged(act.btnCheckUpdate, "Cek Pembaruan")
                    act.btnCheckUpdate.alpha = 1f
                    Toast.makeText(act, "Gagal cek pembaruan: $errMsg", Toast.LENGTH_SHORT).show()
                }
            } finally {
                conn?.disconnect()
            }
        }.start()
    }

    // --- Compact Widget Builders ---
    private fun buildSegmentedRow(
        items: List<Pair<String, String>>,
        mapOut: MutableMap<String, TextView>,
        onSelect: (String) -> Unit
    ): LinearLayout {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        items.forEachIndexed { idx, (id, label) ->
            if (idx > 0) row.addView(spacerH(6))
            val chip = makeCompactChip(label) { onSelect(id) }
            mapOut[id] = chip
            row.addView(chip, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        return row
    }

    private fun makeCompactChip(label: String, horizontalPadDp: Int = 8, onClick: () -> Unit): TextView {
        return TextView(this).apply {
            text = label
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setPadding(dp(horizontalPadDp), dp(8), dp(horizontalPadDp), dp(8))
            setTextColor(COL_TEXT_SECONDARY)
            background = roundRect(COL_CARD_SUBTLE, 9f, COL_BORDER, 1)
            setOnClickListener { onClick() }
        }
    }

    private fun styleChip(tv: TextView, selected: Boolean) {
        if (selected) {
            tv.setTextColor(Color.WHITE)
            tv.background = roundRect(COL_ACCENT_BG, 9f, COL_ACCENT, 1)
        } else {
            tv.setTextColor(COL_TEXT_SECONDARY)
            tv.background = roundRect(COL_CARD_SUBTLE, 9f, COL_BORDER, 1)
        }
    }

    private fun buildSliderRow(
        label: String,
        min: Int,
        max: Int,
        unit: String,
        onChange: (value: Int, fromUser: Boolean) -> Unit
    ): Triple<LinearLayout, SeekBar, TextView> {
        val wrapper = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titleTv = TextView(this).apply {
            text = label
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTextColor(COL_TEXT_PRIMARY)
        }
        val valueTv = TextView(this).apply {
            text = "$min$unit"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.MONOSPACE
            setTextColor(COL_ACCENT)
        }
        header.addView(titleTv, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(valueTv)

        val seekBar = SeekBar(this).apply {
            this.max = (max - min).coerceAtLeast(1)
            progressTintList = ColorStateList.valueOf(COL_ACCENT)
            thumbTintList = ColorStateList.valueOf(COL_ACCENT)
            progressBackgroundTintList = ColorStateList.valueOf(COL_BORDER)
            setPadding(dp(4), dp(6), dp(4), dp(2))
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                    val actual = min + progress
                    setTextIfChanged(valueTv, "$actual$unit")
                    onChange(actual, fromUser)
                }
                override fun onStartTrackingTouch(sb: SeekBar?) = Unit
                override fun onStopTrackingTouch(sb: SeekBar?) = Unit
            })
        }

        wrapper.addView(header)
        wrapper.addView(seekBar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        return Triple(wrapper, seekBar, valueTv)
    }

    private fun buildSwitchRow(
        title: String,
        subtitle: String,
        onToggle: (Boolean) -> Unit
    ): Pair<LinearLayout, Switch> {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val textCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        textCol.addView(TextView(this).apply {
            text = title
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(COL_TEXT_PRIMARY)
        })
        textCol.addView(TextView(this).apply {
            text = subtitle
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTextColor(COL_TEXT_SECONDARY)
        })
        val sw = Switch(this).apply {
            thumbTintList = ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(Color.WHITE, 0xFFCBD5E1.toInt())
            )
            trackTintList = ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(COL_ACCENT, 0xFF334155.toInt())
            )
            setOnCheckedChangeListener { _, isChecked -> onToggle(isChecked) }
        }
        row.addView(textCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(spacerH(10))
        row.addView(sw)
        return row to sw
    }

    private fun buildInfoActionRow(label: String, onClick: () -> Unit): Pair<LinearLayout, TextView> {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = roundRect(COL_CARD_SUBTLE, 9f, COL_BORDER, 1)
            setOnClickListener { onClick() }
        }
        val left = TextView(this).apply {
            text = label
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTextColor(COL_TEXT_PRIMARY)
        }
        val right = TextView(this).apply {
            text = ""
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        row.addView(left, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(right)
        return row to right
    }

    private fun setContainerEnabled(
        container: ViewGroup,
        enabled: Boolean,
        applyAlpha: Boolean = true
    ) {
        if (applyAlpha) {
            container.alpha = if (enabled) 1f else 0.42f
        }
        for (i in 0 until container.childCount) {
            val child = container.getChildAt(i)
            child.isEnabled = enabled
            if (child is ViewGroup) setContainerEnabled(child, enabled, applyAlpha = false)
        }
    }

    private fun setTextIfChanged(tv: TextView, value: String) {
        if (tv.text.toString() != value) {
            tv.text = value
        }
    }

    private fun miniLabel(text: String): TextView = TextView(this).apply {
        this.text = text
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        setTextColor(COL_TEXT_SECONDARY)
    }

    private fun spacerV(dpVal: Int): View = View(this).apply {
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(dpVal))
    }

    private fun spacerH(dpVal: Int): View = View(this).apply {
        layoutParams = LinearLayout.LayoutParams(dp(dpVal), ViewGroup.LayoutParams.MATCH_PARENT)
    }

    private fun roundRect(
        fillColor: Int,
        radiusDp: Float,
        strokeColor: Int? = null,
        strokeWidthDp: Int = 0
    ): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = dpF(radiusDp)
        setColor(fillColor)
        if (strokeColor != null && strokeWidthDp > 0) {
            setStroke(dp(strokeWidthDp), strokeColor)
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()
    private fun dpF(value: Float): Float = value * resources.displayMetrics.density

    // --- 2D Hue-Saturation Color Spectrum ---
    private class ColorSpectrumView(
        context: Context,
        private val onHueSatChanged: (hue: Float, sat: Float) -> Unit
    ) : View(context) {
        private val bmW = 120
        private val bmH = 60
        private val hueSatBitmap: Bitmap = Bitmap.createBitmap(bmW, bmH, Bitmap.Config.ARGB_8888)
        private val drawRect = RectF()
        private val clipPath = Path()
        private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val shadePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val cursorOuter = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = 0xCC000000.toInt()
            strokeWidth = 4f
        }
        private val cursorInner = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = Color.WHITE
            strokeWidth = 2.5f
        }
        private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = COL_BORDER
            strokeWidth = 2f
        }

        private var curHue = 0f
        private var curSat = 0f
        private var curVal = 1f
        private val density = resources.displayMetrics.density.coerceAtLeast(1f)

        init {
            val pixels = IntArray(bmW * bmH)
            val hsv = floatArrayOf(0f, 0f, 1f)
            for (y in 0 until bmH) {
                hsv[1] = 1f - (y.toFloat() / (bmH - 1))
                for (x in 0 until bmW) {
                    hsv[0] = (x.toFloat() / (bmW - 1)) * 360f
                    pixels[y * bmW + x] = Color.HSVToColor(hsv)
                }
            }
            hueSatBitmap.setPixels(pixels, 0, bmW, 0, 0, bmW, bmH)
        }

        fun setHsv(h: Float, s: Float, v: Float) {
            curHue = h.coerceIn(0f, 360f)
            curSat = s.coerceIn(0f, 1f)
            curVal = v.coerceIn(0f, 1f)
            invalidate()
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            drawRect.set(1f, 1f, (w - 1).coerceAtLeast(1).toFloat(), (h - 1).coerceAtLeast(1).toFloat())
            clipPath.reset()
            clipPath.addRoundRect(drawRect, 10f * density, 10f * density, Path.Direction.CW)
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            if (width <= 0 || height <= 0) return
            canvas.save()
            canvas.clipPath(clipPath)
            canvas.drawBitmap(hueSatBitmap, null, drawRect, bitmapPaint)

            // Batasi penggelapan visual di 210 agar peta Hue/Sat tetap terlihat saat kecerahan 0%
            val darknessAlpha = ((1f - curVal) * 210f).roundToInt().coerceIn(0, 210)
            if (darknessAlpha > 0) {
                shadePaint.color = Color.argb(darknessAlpha, 0, 0, 0)
                canvas.drawRect(drawRect, shadePaint)
            }
            canvas.restore()

            canvas.drawPath(clipPath, borderPaint)

            val cx = (curHue / 360f) * width
            val cy = (1f - curSat) * height
            val r = 7.5f * density
            canvas.drawCircle(cx, cy, r + 1.2f * density, cursorOuter)
            canvas.drawCircle(cx, cy, r, cursorInner)
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                    parent?.requestDisallowInterceptTouchEvent(true)
                    val w = width.coerceAtLeast(1).toFloat()
                    val h = height.coerceAtLeast(1).toFloat()
                    curHue = (event.x / w).coerceIn(0f, 1f) * 360f
                    curSat = (1f - event.y / h).coerceIn(0f, 1f)
                    invalidate()
                    onHueSatChanged(curHue, curSat)
                    return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    parent?.requestDisallowInterceptTouchEvent(false)
                    return true
                }
            }
            return super.onTouchEvent(event)
        }
    }

    // --- Interactive Live Phone Mockup (reuse RintikEngine & SmoothExtrudeRenderer asli) ---
    private class LiveDotPreviewView(context: Context) : View(context) {
        private val density = resources.displayMetrics.density.coerceAtLeast(1f)
        private val choreographer = Choreographer.getInstance()
        private var loopRunning = false
        private var lastFrameNanos = 0L

        private var activeSettings: MotionConfig.MotionSettings? = null
        private var pillSizePct = MotionOverlayService.DEFAULT_EDGE_PILL_SIZE
        private var pillOpacityPct = MotionOverlayService.DEFAULT_EDGE_PILL_OPACITY

        private val bezelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF192338.toInt()
            style = Paint.Style.FILL
        }
        private val bezelStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF334155.toInt()
            style = Paint.Style.STROKE
            strokeWidth = 1.4f * density
        }
        private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val notchPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x99020617.toInt()
            style = Paint.Style.FILL
        }
        private val sterileGuidePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 0.8f * density
            pathEffect = DashPathEffect(floatArrayOf(4f * density, 4f * density), 0f)
        }
        private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val trailPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val pillBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xCC0F172A.toInt()
            style = Paint.Style.FILL
        }
        private val pillBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
        }
        private val pillTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        private val pillUnitPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
        }

        private val bezelRect = RectF()
        private val screenRect = RectF()
        private val screenClipPath = Path()
        private val sterileRect = RectF()
        private val sterilePath = Path()
        private val shapePath = Path()
        private val shapeRect = RectF()
        private val pillRect = RectF()

        private var cachedThemeKey = ""
        private var cachedDensityMode = ""
        private var lastMetricKey = ""
        private var lastAppliedSizePct = -1
        private var tilePoints: List<RaindropLayout.DropPoint> = emptyList()
        private var tileW = 100f
        private var tileH = 100f
        private var simDensity = 1f
        private var innerGrowBandPx = 8f
        private var sterileCornerRadius = 10f

        private val rintikEngine = RintikEngine(20261224L)
        private val globalExtrude = SmoothExtrudeState()
        private val evalOut = FloatArray(2)
        private val offsetOut = FloatArray(2)

        private var scrollX = 0f
        private var scrollY = 0f
        private var velX = 0f
        private var velY = 0f
        private var rotDeg = 0f
        private var dynamicPhase = 0f
        private var energy = 0f

        private var isDragging = false
        private var lastTouchX = 0f
        private var lastTouchY = 0f
        private var dragImpulseX = 0f
        private var dragImpulseY = 0f
        private var demoRemainingSec = 0f
        private var demoElapsedSec = 0f

        private val frameCallback: Choreographer.FrameCallback =
            object : Choreographer.FrameCallback {
                override fun doFrame(nanos: Long) {
                    if (!loopRunning) return
                    stepSimulation(nanos)
                    choreographer.postFrameCallback(this)
                }
            }

        fun applyState(s: MotionConfig.MotionSettings, pillSize: Int, pillOpacity: Int) {
            activeSettings = s
            pillSizePct = pillSize.coerceIn(
                MotionOverlayService.MIN_EDGE_PILL_SIZE,
                MotionOverlayService.MAX_EDGE_PILL_SIZE
            )
            pillOpacityPct = pillOpacity.coerceIn(
                MotionOverlayService.MIN_EDGE_PILL_OPACITY,
                MotionOverlayService.MAX_EDGE_PILL_OPACITY
            )
            if (cachedDensityMode != s.density) {
                cachedDensityMode = s.density
                tilePoints = RaindropLayout.generateTile(s.density)
            }
            if (!s.extrudeEnabled) {
                globalExtrude.reset()
                rintikEngine.resetExtrudes()
            }
            if (lastAppliedSizePct != s.size) {
                lastAppliedSizePct = s.size
                rintikEngine.updateSizeScale(s.size / 100f)
            }
            rebuildMetricsIfNeeded()
            invalidate()
        }

        fun triggerDemoMotion() {
            demoRemainingSec = 2.4f
            demoElapsedSec = 0f
            startLoop()
        }

        fun startLoop() {
            if (loopRunning || !isAttachedToWindow) return
            loopRunning = true
            lastFrameNanos = 0L
            choreographer.removeFrameCallback(frameCallback)
            choreographer.postFrameCallback(frameCallback)
        }

        fun stopLoop() {
            if (!loopRunning) return
            loopRunning = false
            choreographer.removeFrameCallback(frameCallback)
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            startLoop()
        }

        override fun onDetachedFromWindow() {
            stopLoop()
            super.onDetachedFromWindow()
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            val pad = 1.5f * density
            bezelRect.set(pad, pad, (w - pad).coerceAtLeast(pad + 1f), (h - pad).coerceAtLeast(pad + 1f))
            val bezelInset = 4f * density
            screenRect.set(
                bezelRect.left + bezelInset,
                bezelRect.top + bezelInset,
                (bezelRect.right - bezelInset).coerceAtLeast(bezelRect.left + 2f),
                (bezelRect.bottom - bezelInset).coerceAtLeast(bezelRect.top + 2f)
            )
            screenClipPath.reset()
            screenClipPath.addRoundRect(screenRect, 14f * density, 14f * density, Path.Direction.CW)
            cachedThemeKey = ""
            lastMetricKey = ""
            rebuildMetricsIfNeeded()
        }

        private fun rebuildMetricsIfNeeded() {
            val s = activeSettings ?: return
            val w = screenRect.width()
            val h = screenRect.height()
            if (w <= 4f || h <= 4f) return

            val metricKey = "${w.roundToInt()}_${h.roundToInt()}_${s.areaMode}_${s.density}_${s.spreadPercent}_${s.size}"
            if (metricKey == lastMetricKey) return
            lastMetricKey = metricKey

            simDensity = (w / 360f).coerceAtLeast(0.18f)
            tileW = RaindropLayout.TILE_W_DP * simDensity
            tileH = RaindropLayout.TILE_H_DP * simDensity

            val sizeScale = (s.size / 100f).coerceIn(0.4f, 5.0f)
            val (sidePx, horizPx) = RaindropLayout.computeBandsPx(
                usableW = w,
                usableH = h,
                isLandscape = false,
                spreadPercent = s.spreadPercent,
                sizeScale = sizeScale,
                pxPerDp = simDensity
            )

            val sLeft = screenRect.left + minOf(sidePx, w * 0.42f)
            val sRight = screenRect.right - minOf(sidePx, w * 0.42f)
            val sTop = if (s.areaMode == MotionConfig.AREA_SIDES) {
                screenRect.top - 100f
            } else {
                screenRect.top + minOf(horizPx, h * 0.42f)
            }
            val sBottom = if (s.areaMode == MotionConfig.AREA_SIDES) {
                screenRect.bottom + 100f
            } else {
                screenRect.bottom - minOf(horizPx, h * 0.42f)
            }
            sterileRect.set(sLeft, sTop, sRight, sBottom)
            sterileCornerRadius = minOf(12f * density, minOf(sterileRect.width(), sterileRect.height()) * 0.35f)
            sterilePath.reset()
            sterilePath.addRoundRect(sterileRect, sterileCornerRadius, sterileCornerRadius, Path.Direction.CW)

            val spreadFrac = MotionConfig.spreadFraction(s.spreadPercent)
            innerGrowBandPx = minOf(sidePx, horizPx) * (0.28f + 0.06f * spreadFrac)

            rintikEngine.configure(
                frameLeft = screenRect.left,
                frameTop = screenRect.top,
                frameRight = screenRect.right,
                frameBottom = screenRect.bottom,
                sideBandW = sidePx,
                horizBandH = horizPx,
                sterileLeft = sterileRect.left,
                sterileTop = sterileRect.top,
                sterileRight = sterileRect.right,
                sterileBottom = sterileRect.bottom,
                areaMode = s.areaMode,
                densityMode = s.density,
                spreadPercent = s.spreadPercent,
                sizeScale = sizeScale,
                pxPerDp = simDensity
            )
        }

        private fun stepSimulation(frameTimeNanos: Long) {
            val s = activeSettings ?: return
            val dtSec = if (lastFrameNanos == 0L) 0.016f
            else ((frameTimeNanos - lastFrameNanos) / 1_000_000_000f).coerceIn(0.001f, 0.05f)
            lastFrameNanos = frameTimeNanos

            val targetVx: Float
            val targetVy: Float
            if (isDragging) {
                targetVx = dragImpulseX
                targetVy = dragImpulseY
                dragImpulseX *= exp(-dtSec * 8f)
                dragImpulseY *= exp(-dtSec * 8f)
            } else if (demoRemainingSec > 0f) {
                demoRemainingSec = (demoRemainingSec - dtSec).coerceAtLeast(0f)
                demoElapsedSec += dtSec
                targetVx = sin(demoElapsedSec * 3.8f) * 185f * simDensity
                targetVy = cos(demoElapsedSec * 2.4f) * 125f * simDensity
            } else {
                targetVx = 0f
                targetVy = 0f
            }

            val blend = 1f - exp(-dtSec * (if (isDragging || demoRemainingSec > 0f) 11f else 4.2f))
            velX += (targetVx - velX) * blend
            velY += (targetVy - velY) * blend
            if (abs(velX) < 0.2f * simDensity && abs(targetVx) < 0.1f) velX = 0f
            if (abs(velY) < 0.2f * simDensity && abs(targetVy) < 0.1f) velY = 0f

            val dxPx = velX * dtSec
            val dyPx = velY * dtSec
            scrollX = previewWrapModulo(scrollX + dxPx, tileW)
            scrollY = previewWrapModulo(scrollY + dyPx, tileH)

            val speedMag = hypot(velX, velY) / (150f * simDensity)
            val targetEnergy = speedMag.coerceIn(0f, 1f)
            energy += (targetEnergy - energy) * (1f - exp(-dtSec * 9f))
            rotDeg = (rotDeg + (velX / (240f * simDensity) * 55f) * dtSec) % 360f
            dynamicPhase += dtSec * (1.4f + energy * 2.0f)

            if (s.pattern == MotionConfig.PATTERN_RAINDROP) {
                rintikEngine.step(
                    dtSec = dtSec,
                    dxPx = dxPx,
                    dyPx = dyPx,
                    vxPx = velX,
                    vyPx = velY,
                    timeScale = 1.0f,
                    targetCalmDim = if (energy > 0.05f) 1.0f else 0.90f,
                    settings = s
                )
            } else {
                SmoothExtrudeRenderer.update(
                    state = globalExtrude,
                    dxPx = dxPx,
                    dyPx = dyPx,
                    vxPx = velX,
                    vyPx = velY,
                    dtSec = dtSec,
                    density = simDensity,
                    enabled = s.extrudeEnabled,
                    mode = s.extrudeMode,
                    style = s.extrudeStyle,
                    intensityPercent = s.extrudeIntensity,
                    lengthPercent = s.extrudeLength,
                    thicknessPercent = s.extrudeThickness
                )
            }
            invalidate()
        }

        private fun distanceToSterile(px: Float, py: Float): Float {
            val cx = sterileRect.centerX()
            val cy = sterileRect.centerY()
            val hx = sterileRect.width() * 0.5f
            val hy = sterileRect.height() * 0.5f
            val cr = sterileCornerRadius
            val dx = abs(px - cx) - (hx - cr)
            val dy = abs(py - cy) - (hy - cr)
            val outX = maxOf(dx, 0f)
            val outY = maxOf(dy, 0f)
            return sqrt(outX * outX + outY * outY) + minOf(maxOf(dx, dy), 0f) - cr
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val s = activeSettings ?: return
            if (screenRect.width() <= 2f) return

            canvas.drawRoundRect(bezelRect, 17f * density, 17f * density, bezelPaint)
            canvas.drawRoundRect(bezelRect, 17f * density, 17f * density, bezelStroke)

            val themeKey = "${s.previewDark}_${s.previewTheme}"
            if (cachedThemeKey != themeKey) {
                cachedThemeKey = themeKey
                val (cStart, cEnd) = if (s.previewDark) {
                    val p = MotionConfig.previewThemeById(s.previewTheme)
                    p.startColor to p.endColor
                } else {
                    MotionConfig.PREVIEW_LIGHT_START to MotionConfig.PREVIEW_LIGHT_END
                }
                bgPaint.shader = LinearGradient(
                    screenRect.left, screenRect.top, screenRect.right, screenRect.bottom,
                    cStart, cEnd, Shader.TileMode.CLAMP
                )
            }

            canvas.save()
            canvas.clipPath(screenClipPath)
            canvas.drawRect(screenRect, bgPaint)

            sterileGuidePaint.color = if (s.previewDark) 0x26FFFFFF else 0x220F172A
            canvas.drawPath(sterilePath, sterileGuidePaint)

            canvas.save()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                canvas.clipOutPath(sterilePath)
            } else {
                @Suppress("DEPRECATION")
                canvas.clipPath(sterilePath, Region.Op.DIFFERENCE)
            }

            val baseAlpha = (s.opacity / 100f * 255f).roundToInt().coerceIn(0, 255)
            val r = Color.red(s.dotColor)
            val g = Color.green(s.dotColor)
            val b = Color.blue(s.dotColor)
            val haloRgb = if (ColorUtils.calculateLuminance(s.dotColor) < 0.35) 255 else 0
            val effScale = RaindropLayout.effectiveScale((s.size / 100f).coerceIn(0.4f, 5.0f))
            val basePx = RaindropLayout.BASE_DOT_DP * simDensity * effScale
            val shapeReach = if (s.shape == MotionConfig.SHAPE_CIRCLE) 1.0f else 1.24f

            if (s.pattern == MotionConfig.PATTERN_RAINDROP) {
                val boost = 0.8f * simDensity * energy
                val clusters = rintikEngine.clusters
                for (ci in clusters.indices) {
                    val c = clusters[ci]
                    if (c.resting || c.members.isEmpty()) continue
                    val mainR = basePx * c.members[0].sizeFactor + boost
                    for (mi in c.members.indices) {
                        val m = c.members[mi]
                        if (!RintikEngine.evaluateMember(c.ageSec, m, evalOut)) continue
                        val lifeA = evalOut[0]
                        val lifeS = evalOut[1]
                        val memberR = basePx * m.sizeFactor + boost
                        RintikEngine.computeMemberOffset(m, mainR, memberR, simDensity, offsetOut)
                        val dx = c.xPx + offsetOut[0]
                        val dy = c.yPx + offsetOut[1]
                        val sdf = distanceToSterile(dx, dy)
                        if (sdf <= 0f) continue
                        val radBefore = memberR * lifeS
                        val growDist = maxOf(innerGrowBandPx, radBefore * shapeReach * 1.15f)
                        val t = (sdf / growDist).coerceIn(0f, 1f)
                        val sc = minOf(t * t * (3f - 2f * t), (sdf / (radBefore * shapeReach)).coerceIn(0f, 1f))
                        if (sc <= 0.05f) continue
                        val rad = radBefore * sc
                        val aInt = (baseAlpha * m.alphaWeight * lifeA * rintikEngine.calmDimFactor * sc)
                            .roundToInt().coerceIn(0, 255)
                        if (aInt < 4) continue
                        val localRot = if (s.shape == MotionConfig.SHAPE_CIRCLE) 0f else rotDeg + (m.seed % 360) * 0.25f

                        SmoothExtrudeRenderer.draw(
                            canvas, trailPaint, rintikEngine.extrudeState, s.shape, shapePath, shapeRect,
                            dx, dy, rad, s.dotColor, aInt, lifeA, localRot, simDensity,
                            s.extrudeEnabled, s.extrudeStyle, s.extrudeIntensity, s.extrudeThickness,
                            compactLayers = true
                        )
                        drawPreviewDot(canvas, s.shape, dx, dy, rad, aInt, r, g, b, haloRgb, localRot)
                    }
                }
            } else {
                val baseX = screenRect.left + previewWrapModulo(scrollX, tileW) - tileW
                val baseY = screenRect.top + previewWrapModulo(scrollY, tileH) - tileH
                var ty = 0
                while (baseY + ty * tileH <= screenRect.bottom + tileH) {
                    val tileY = baseY + ty * tileH
                    var tx = 0
                    while (baseX + tx * tileW <= screenRect.right + tileW) {
                        val tileX = baseX + tx * tileW
                        for (i in tilePoints.indices) {
                            val p = tilePoints[i]
                            val dx = tileX + p.u * tileW + 2f * simDensity * sin(dynamicPhase * 0.85f + p.seed)
                            val dy = tileY + p.v * tileH + 2f * simDensity * cos(dynamicPhase * 0.8f + p.seed * 1.3f)
                            if (dx < screenRect.left - 12f || dx > screenRect.right + 12f ||
                                dy < screenRect.top - 12f || dy > screenRect.bottom + 12f
                            ) continue
                            val sdf = distanceToSterile(dx, dy)
                            if (sdf <= 0f) continue
                            val dynScale = 0.90f + 0.20f * sin(dynamicPhase + p.seed * 1.37f)
                            val fullR = basePx * p.sizeFactor * dynScale + energy * simDensity
                            val growDist = maxOf(innerGrowBandPx, fullR * shapeReach * 1.15f)
                            val t = (sdf / growDist).coerceIn(0f, 1f)
                            val sc = minOf(t * t * (3f - 2f * t), (sdf / (fullR * shapeReach)).coerceIn(0f, 1f))
                            if (sc <= 0.05f) continue
                            val rad = fullR * sc
                            val aInt = (baseAlpha * p.alphaFactor * sc).roundToInt().coerceIn(0, 255)
                            if (aInt < 4) continue
                            val localRot = if (s.shape == MotionConfig.SHAPE_CIRCLE) 0f else rotDeg + p.seed * 4f

                            SmoothExtrudeRenderer.draw(
                                canvas, trailPaint, globalExtrude, s.shape, shapePath, shapeRect,
                                dx, dy, rad, s.dotColor, aInt, 1f, localRot, simDensity,
                                s.extrudeEnabled, s.extrudeStyle, s.extrudeIntensity, s.extrudeThickness,
                                compactLayers = true
                            )
                            drawPreviewDot(canvas, s.shape, dx, dy, rad, aInt, r, g, b, haloRgb, localRot)
                        }
                        tx++
                    }
                    ty++
                }
            }
            canvas.restore()

            val islandW = 28f * density
            val islandH = 5.5f * density
            val ix = screenRect.centerX() - islandW * 0.5f
            val iy = screenRect.top + 5f * density
            canvas.drawRoundRect(ix, iy, ix + islandW, iy + islandH, islandH, islandH, notchPaint)

            if (s.edgePillEnabled) {
                val scale = pillSizePct / 100f
                val pw = 44f * simDensity * scale * 1.45f
                val ph = 42f * simDensity * scale * 1.45f
                val marginX = 4f * density
                val px = if (s.edgePillSide == MotionConfig.EDGE_PILL_LEFT) {
                    screenRect.left + marginX
                } else {
                    screenRect.right - marginX - pw
                }
                // Posisi Y mengacu pada tepi atas pill (samakan rumus ini dengan MotionOverlayService)
                val rawPy = screenRect.top + screenRect.height() * (s.edgePillYPercent / 100f)
                val py = rawPy.coerceIn(
                    screenRect.top + 12f * density,
                    (screenRect.bottom - ph - 4f * density).coerceAtLeast(screenRect.top + 12f * density)
                )
                val alphaFactor = (pillOpacityPct / 100f).coerceIn(0.2f, 1f)
                val pillTextColor = if (ColorUtils.calculateLuminance(s.dotColor) < 0.35) Color.WHITE else s.dotColor

                pillRect.set(px, py, px + pw, py + ph)
                val corner = 12f * simDensity * scale * 1.45f

                pillBgPaint.alpha = (204 * alphaFactor).roundToInt().coerceIn(0, 255)
                pillBorderPaint.color = Color.argb(
                    (110 * alphaFactor).roundToInt().coerceIn(0, 255),
                    Color.red(pillTextColor),
                    Color.green(pillTextColor),
                    Color.blue(pillTextColor)
                )
                pillBorderPaint.strokeWidth = 0.8f * density
                canvas.drawRoundRect(pillRect, corner, corner, pillBgPaint)
                canvas.drawRoundRect(pillRect, corner, corner, pillBorderPaint)

                pillTextPaint.textSize = 11f * simDensity * scale * 1.45f
                pillTextPaint.color = Color.argb(
                    (255 * alphaFactor).roundToInt().coerceIn(0, 255),
                    Color.red(pillTextColor),
                    Color.green(pillTextColor),
                    Color.blue(pillTextColor)
                )
                pillUnitPaint.textSize = 7f * simDensity * scale * 1.45f
                pillUnitPaint.color = Color.argb(
                    (180 * alphaFactor).roundToInt().coerceIn(0, 255),
                    255, 255, 255
                )

                val simSpeed = if (demoRemainingSec > 0f || isDragging) {
                    (energy * 64f).roundToInt().coerceAtLeast(12)
                } else {
                    42
                }
                canvas.drawText("$simSpeed", pillRect.centerX(), pillRect.top + ph * 0.52f, pillTextPaint)
                canvas.drawText("km/j", pillRect.centerX(), pillRect.top + ph * 0.80f, pillUnitPaint)
            }

            canvas.restore()
        }

        private fun drawPreviewDot(
            canvas: Canvas,
            shapeMode: String,
            px: Float,
            py: Float,
            radius: Float,
            alphaInt: Int,
            r: Int,
            g: Int,
            b: Int,
            haloRgb: Int,
            rot: Float
        ) {
            haloPaint.color = Color.argb((alphaInt * 0.22f).roundToInt().coerceIn(0, 120), haloRgb, haloRgb, haloRgb)
            dotPaint.color = Color.argb(alphaInt, r, g, b)
            if (shapeMode == MotionConfig.SHAPE_CIRCLE) {
                canvas.drawCircle(px, py, radius + 0.7f * simDensity, haloPaint)
                canvas.drawCircle(px, py, radius, dotPaint)
            } else {
                canvas.save()
                canvas.translate(px, py)
                canvas.rotate(rot)
                ShapeRenderer.buildShapePath(shapeMode, radius + 0.7f * simDensity, shapePath, shapeRect)
                canvas.drawPath(shapePath, haloPaint)
                ShapeRenderer.buildShapePath(shapeMode, radius, shapePath, shapeRect)
                canvas.drawPath(shapePath, dotPaint)
                canvas.restore()
            }
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    parent?.requestDisallowInterceptTouchEvent(true)
                    isDragging = true
                    demoRemainingSec = 0f
                    lastTouchX = event.x
                    lastTouchY = event.y
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.x - lastTouchX
                    val dy = event.y - lastTouchY
                    lastTouchX = event.x
                    lastTouchY = event.y
                    dragImpulseX = (dx * 16f).coerceIn(-340f * simDensity, 340f * simDensity)
                    dragImpulseY = (dy * 16f).coerceIn(-340f * simDensity, 340f * simDensity)
                    return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    parent?.requestDisallowInterceptTouchEvent(false)
                    isDragging = false
                    return true
                }
            }
            return super.onTouchEvent(event)
        }
    }
}
