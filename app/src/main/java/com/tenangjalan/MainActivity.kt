package com.tenangjalan

import android.Manifest
import android.annotation.SuppressLint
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
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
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
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import org.json.JSONObject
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
        private const val STATE_PENDING_NOTIF_START = "state_pending_notif_start"
        private const val GITHUB_RELEASES_API =
            "https://api.github.com/repos/Yourhub-admin/TenangdiJalan/releases/latest"
        private const val LEGACY_KEY_SOFT_PAUSE_MINUTES = "soft_pause_minutes"

        private const val SERVICE_SYNC_INTERVAL_MS = 120L
        private const val SERVICE_SYNC_MAX_POLLS = 6

        // UI-only persistence keys (tidak menyentuh skema MotionConfig)
        private const val UI_CARD_PROFILE = "ui_card_profile_expanded"
        private const val UI_CARD_APPEARANCE = "ui_card_appearance_expanded"
        private const val UI_CARD_EXTRUDE = "ui_card_extrude_expanded"
        private const val UI_CARD_GPS = "ui_card_gps_expanded"
        private const val UI_CARD_POWER = "ui_card_power_expanded"
        private const val UI_CARD_HISTORY = "ui_card_history_expanded"
        private const val UI_CARD_SYSTEM = "ui_card_system_expanded"
        private const val UI_NOTIF_PERM_REQUESTED = "ui_notif_perm_requested"
        private const val UI_LOC_PERM_REQUESTED = "ui_loc_perm_requested"

        private val CARD_PREF_KEYS: List<String> = listOf(
            UI_CARD_PROFILE,
            UI_CARD_APPEARANCE,
            UI_CARD_EXTRUDE,
            UI_CARD_GPS,
            UI_CARD_POWER,
            UI_CARD_HISTORY,
            UI_CARD_SYSTEM
        )

        // Palette matte obsidian navy (modern minimalist, serasi dengan ikon baru)
        private const val COL_BG = 0xFF070B12.toInt()
        private const val COL_CARD = 0xFF101621.toInt()
        private const val COL_CARD_SUBTLE = 0xFF0B1019.toInt()
        private const val COL_BORDER = 0xFF1E293B.toInt()
        private const val COL_TEXT_PRIMARY = 0xFFF8FAFC.toInt()
        private const val COL_TEXT_SECONDARY = 0xFFA1B0C5.toInt()
        private const val COL_TEXT_MUTED = 0xFF6B7B93.toInt()
        private const val COL_ACCENT = 0xFF3B82F6.toInt()
        private const val COL_ACCENT_BG = 0xFF132544.toInt()
        private const val COL_SUCCESS = 0xFF22C55E.toInt()
        private const val COL_WARNING = 0xFFF59E0B.toInt()
        private const val COL_DANGER = 0xFFEF4444.toInt()
        private const val COL_DANGER_BG = 0xFF33151B.toInt()
    }

    private data class SliderWidgets(
        val row: LinearLayout,
        val seekBar: SeekBar,
        val valueText: TextView,
        val labelText: TextView
    )

    private lateinit var prefs: SharedPreferences
    private lateinit var settings: MotionConfig.MotionSettings
    private val mainHandler = Handler(Looper.getMainLooper())

    private var isBindingUi = false
    private var historyReceiverRegistered = false
    private var prefsListenerRegistered = false
    private var styleBroadcastScheduled = false
    private var isCheckingUpdate = false
    private var cachedOverlayGranted = false
    private var lastHexBorderColor = 0
    private var pendingStartAfterNotifPerm = false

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

    // Root & System Bar Inset Containers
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
    private lateinit var profileContextChipRow: LinearLayout
    private lateinit var sbSensitivity: SeekBar
    private lateinit var valSensitivity: TextView

    // Card 2: Appearance & Color Picker
    private lateinit var spectrumView: ColorSpectrumView
    private lateinit var sbColorValue: SeekBar
    private lateinit var valColorValue: TextView
    private lateinit var colorSwatchView: View
    private lateinit var colorSwatchDrawable: GradientDrawable
    private lateinit var hexInput: EditText
    private lateinit var hexInputDrawable: GradientDrawable
    private lateinit var hexErrorText: TextView
    private lateinit var btnApplyHex: TextView
    private val patternChipMap = LinkedHashMap<String, TextView>()
    private lateinit var patternDescText: TextView
    private val areaChipMap = LinkedHashMap<String, TextView>()
    private val densityChipMap = LinkedHashMap<String, TextView>()
    private val shapeChipMap = LinkedHashMap<String, TextView>()
    private lateinit var sbOpacity: SeekBar
    private lateinit var valOpacity: TextView
    private lateinit var sbSize: SeekBar
    private lateinit var valSize: TextView
    private lateinit var lblSpread: TextView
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

    // Card 4: GPS Adaptif & Edge Speed Pill (Opsi A: GPS Master Gate)
    private lateinit var swGpsMaster: Switch
    private lateinit var gpsGateHintText: TextView
    private lateinit var gpsSubControlsContainer: LinearLayout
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
    private lateinit var swAutoThemeColor: Switch
    private lateinit var swDualContrastHalo: Switch
    private lateinit var sbSmartPauseMin: SeekBar
    private lateinit var valSmartPauseMin: TextView
    private lateinit var smartPauseRowContainer: LinearLayout
    private lateinit var swAutoStop: Switch
    private lateinit var sbAutoStopMin: SeekBar
    private lateinit var valAutoStopMin: TextView
    private lateinit var autoStopRowContainer: LinearLayout
    private lateinit var powerHintText: TextView

    // Card 6: Smoothness & History (TripHistoryStore)
    private lateinit var swSmoothness: Switch
    private lateinit var smoothnessStandbyHint: TextView
    private lateinit var historyListContainer: LinearLayout
    private lateinit var historyEmptyText: TextView
    private lateinit var historyMoreText: TextView
    private lateinit var btnClearHistory: TextView

    // Card 7: System & Update
    private lateinit var permOverlayStatus: TextView
    private lateinit var permLocationStatus: TextView
    private lateinit var permNotifStatus: TextView
    private lateinit var permBatteryStatus: TextView
    private lateinit var btnCheckUpdate: TextView
    private lateinit var btnResetDefaults: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = getSharedPreferences(MotionConfig.PREFS_NAME, Context.MODE_PRIVATE)
        cachedOverlayGranted = Settings.canDrawOverlays(this)
        pendingStartAfterNotifPerm = savedInstanceState?.getBoolean(STATE_PENDING_NOTIF_START, false) ?: false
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
        flushPendingStyleBroadcast()
        cancelServiceSync()
        if (prefsListenerRegistered) {
            prefs.unregisterOnSharedPreferenceChangeListener(prefsListener)
            prefsListenerRegistered = false
        }
        livePreview.stopLoop()
        super.onPause()
    }

    override fun onDestroy() {
        flushPendingStyleBroadcast()
        cancelServiceSync()
        mainHandler.removeCallbacksAndMessages(null)
        styleBroadcastScheduled = false
        livePreview.stopLoop()
        if (prefsListenerRegistered) {
            prefs.unregisterOnSharedPreferenceChangeListener(prefsListener)
            prefsListenerRegistered = false
        }
        if (historyReceiverRegistered) {
            try {
                unregisterReceiver(historyReceiver)
            } catch (_: Exception) {
            }
            historyReceiverRegistered = false
        }
        super.onDestroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (::mainScrollView.isInitialized) {
            outState.putInt(STATE_SCROLL_Y, mainScrollView.scrollY)
        }
        outState.putBoolean(STATE_PENDING_NOTIF_START, pendingStartAfterNotifPerm)
    }

    override fun onRestoreInstanceState(savedInstanceState: Bundle) {
        super.onRestoreInstanceState(savedInstanceState)
        pendingStartAfterNotifPerm = savedInstanceState.getBoolean(STATE_PENDING_NOTIF_START, false)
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
                bindGpsEnabledState()
                if (hasLocationPermission()) {
                    scheduleStyleBroadcast(immediate = true)
                    val msg = if (isGpsProviderEnabled()) {
                        "Izin lokasi aktif"
                    } else {
                        "Izin lokasi aktif · nyalain Lokasi (GPS) HP biar terbaca"
                    }
                    Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(
                        this,
                        "Izin lokasi dibutuhkan agar fitur GPS berjalan akurat",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
            REQ_NOTIFICATION -> {
                val shouldStart = pendingStartAfterNotifPerm
                pendingStartAfterNotifPerm = false
                refreshServiceStatusAndPermissions()
                if (shouldStart && Settings.canDrawOverlays(this) && !MotionOverlayService.isRunning) {
                    startOverlayServiceInternal()
                }
            }
        }
    }

    private fun loadAllPrefs() {
        // Migrasi aman key lama soft_pause_minutes bila key baru belum ada
        if (!prefs.contains(MotionConfig.KEY_SMART_PAUSE_MINUTES) &&
            prefs.contains(LEGACY_KEY_SOFT_PAUSE_MINUTES)
        ) {
            val legacyMin = MotionConfig.safeGetInt(
                prefs,
                LEGACY_KEY_SOFT_PAUSE_MINUTES,
                MotionConfig.DEFAULT_SMART_PAUSE_MINUTES
            ).coerceIn(MotionConfig.MIN_SMART_PAUSE_MINUTES, MotionConfig.MAX_SMART_PAUSE_MINUTES)
            prefs.edit()
                .putInt(MotionConfig.KEY_SMART_PAUSE_MINUTES, legacyMin)
                .remove(LEGACY_KEY_SOFT_PAUSE_MINUTES)
                .apply()
        }
        settings = MotionConfig.loadAndMigrate(prefs)
    }

    private fun updatePrefsAndReload(block: SharedPreferences.Editor.() -> Unit) {
        val editor = prefs.edit()
        editor.block()
        editor.apply()
        loadAllPrefs()
        livePreview.applyState(settings)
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

    private fun flushPendingStyleBroadcast() {
        if (!styleBroadcastScheduled) return
        mainHandler.removeCallbacks(styleBroadcastRunnable)
        styleBroadcastScheduled = false
        try {
            val intent = Intent(MotionConfig.ACTION_UPDATE_STYLE).apply {
                setPackage(packageName)
            }
            sendBroadcast(intent)
        } catch (_: Throwable) {
        }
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

    // --- UI Construction (full programmatic Kotlin + WindowInsets aman) ---
    private fun buildRootUi() {
        val config = resources.configuration
        val isCompactLayout =
            config.orientation == Configuration.ORIENTATION_LANDSCAPE || config.screenHeightDp < 640
        val previewWidthDp = when {
            isCompactLayout -> 92
            config.screenHeightDp < 740 -> 98
            else -> 110
        }
        val previewHeightDp = when {
            isCompactLayout -> 152
            config.screenHeightDp < 740 -> 162
            else -> 180
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(COL_BG)
        }

        val heroSection = buildHeroPreviewSection(previewWidthDp, previewHeightDp)
        val actionStrip = buildActionStrip()
        permissionBanner = buildPermissionBanner()

        val baseSidePad = dp(16)
        val baseTopPad = dp(10)
        val baseBottomPad = dp(24)

        val topContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(baseSidePad, baseTopPad, baseSidePad, dp(8))
            setBackgroundColor(COL_BG)
        }
        topContainer.addView(buildHeaderRow())
        if (!isCompactLayout) {
            topContainer.addView(spacerV(8))
            topContainer.addView(heroSection)
            topContainer.addView(spacerV(8))
            topContainer.addView(actionStrip)
            topContainer.addView(permissionBanner)
        }
        root.addView(
            topContainer,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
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
            setPadding(baseSidePad, dp(10), baseSidePad, baseBottomPad)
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
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )
        root.addView(
            mainScrollView,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        )

        setContentView(root)

        WindowCompat.getInsetsController(window, root).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            topContainer.setPadding(
                baseSidePad + bars.left,
                baseTopPad + bars.top,
                baseSidePad + bars.right,
                dp(8)
            )
            listContainer.setPadding(
                baseSidePad + bars.left,
                dp(10),
                baseSidePad + bars.right,
                baseBottomPad + bars.bottom
            )
            insets
        }
        ViewCompat.requestApplyInsets(root)
    }

    private fun buildHeaderRow(): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titleCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val title = TextView(this).apply {
            text = "Tenang di Jalan"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 23f)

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
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(COL_TEXT_SECONDARY)
        }
        titleCol.addView(title)
        titleCol.addView(spacerV(2))
        titleCol.addView(versionText)
        row.addView(titleCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val statusPill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(7), dp(12), dp(7))
            background = roundRect(COL_CARD, 22f, COL_BORDER, 1)
        }
        statusDotView = View(this).apply {
            background = roundRect(COL_TEXT_MUTED, 8f)
        }
        statusPill.addView(statusDotView, LinearLayout.LayoutParams(dp(8), dp(8)))
        statusPill.addView(spacerH(7))
        statusTextView = TextView(this).apply {
            text = "Nonaktif"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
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
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = roundRect(COL_CARD, 20f, COL_BORDER, 1)
        }

        livePreview = LiveDotPreviewView(this)
        heroCard.addView(
            livePreview,
            LinearLayout.LayoutParams(dp(previewWidthDp), dp(previewHeightDp))
        )
        heroCard.addView(spacerH(14))

        val controlsCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        val previewTitle = TextView(this).apply {
            text = "Preview Langsung"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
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
        controlsCol.addView(spacerV(9))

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
        controlsCol.addView(spacerV(6))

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
        controlsCol.addView(spacerV(9))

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
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        heroCard.addView(
            controlsCol,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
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
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = roundRect(COL_ACCENT, 12f)
            setOnClickListener { onPrimaryToggleClicked() }
        }

        btnPauseToggle = TextView(this).apply {
            text = "Jeda"
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(COL_TEXT_PRIMARY)
            setPadding(dp(16), dp(10), dp(16), dp(10))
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

    // --- Accordion Builder (ImageView ic_chevron_down, tanpa scroll jump) ---
    private fun makeSectionIconBadge(prefKey: String): View {
        val strokeColor = COL_TEXT_PRIMARY
        return object : View(this) {
            private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = strokeColor
                style = Paint.Style.STROKE
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
                strokeWidth = dp(2).toFloat()
            }
            private val fillP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = strokeColor
                style = Paint.Style.FILL
            }
            private val rect = RectF()
            private val path = Path()

            override fun onDraw(canvas: Canvas) {
                super.onDraw(canvas)
                val cx = width * 0.5f
                val cy = height * 0.5f
                val s = minOf(width, height) * 0.28f
                when (prefKey) {
                    UI_CARD_PROFILE -> {
                        // Simple minimalist car front outline
                        rect.set(cx - s * 1.1f, cy - s * 0.1f, cx + s * 1.1f, cy + s * 0.72f)
                        canvas.drawRoundRect(rect, s * 0.35f, s * 0.35f, p)
                        path.reset()
                        path.moveTo(cx - s * 0.75f, cy - s * 0.1f)
                        path.lineTo(cx - s * 0.48f, cy - s * 0.72f)
                        path.lineTo(cx + s * 0.48f, cy - s * 0.72f)
                        path.lineTo(cx + s * 0.75f, cy - s * 0.1f)
                        canvas.drawPath(path, p)
                        canvas.drawCircle(cx - s * 0.55f, cy + s * 0.32f, s * 0.14f, fillP)
                        canvas.drawCircle(cx + s * 0.55f, cy + s * 0.32f, s * 0.14f, fillP)
                    }
                    UI_CARD_APPEARANCE -> {
                        // Cluster of motion cue dots
                        canvas.drawCircle(cx, cy, s * 0.30f, fillP)
                        canvas.drawCircle(cx - s * 0.85f, cy - s * 0.55f, s * 0.18f, fillP)
                        canvas.drawCircle(cx + s * 0.85f, cy - s * 0.55f, s * 0.18f, fillP)
                        canvas.drawCircle(cx - s * 0.85f, cy + s * 0.55f, s * 0.18f, fillP)
                        canvas.drawCircle(cx + s * 0.85f, cy + s * 0.55f, s * 0.18f, fillP)
                    }
                    UI_CARD_EXTRUDE -> {
                        // Motion trail streak + leading dot
                        canvas.drawCircle(cx + s * 0.55f, cy, s * 0.32f, fillP)
                        canvas.drawLine(cx - s * 1.0f, cy - s * 0.42f, cx + s * 0.05f, cy - s * 0.42f, p)
                        canvas.drawLine(cx - s * 1.1f, cy, cx + s * 0.10f, cy, p)
                        canvas.drawLine(cx - s * 0.8f, cy + s * 0.42f, cx + s * 0.05f, cy + s * 0.42f, p)
                    }
                    UI_CARD_GPS -> {
                        // Location pin outline
                        rect.set(cx - s * 0.68f, cy - s * 0.92f, cx + s * 0.68f, cy + s * 0.44f)
                        canvas.drawCircle(cx, cy - s * 0.25f, s * 0.62f, p)
                        canvas.drawCircle(cx, cy - s * 0.25f, s * 0.20f, fillP)
                        path.reset()
                        path.moveTo(cx - s * 0.42f, cy + s * 0.22f)
                        path.lineTo(cx, cy + s * 0.92f)
                        path.lineTo(cx + s * 0.42f, cy + s * 0.22f)
                        canvas.drawPath(path, p)
                    }
                    UI_CARD_POWER -> {
                        // Minimal battery + terminal
                        rect.set(cx - s * 0.95f, cy - s * 0.55f, cx + s * 0.72f, cy + s * 0.55f)
                        canvas.drawRoundRect(rect, s * 0.25f, s * 0.25f, p)
                        canvas.drawLine(cx + s * 1.0f, cy - s * 0.24f, cx + s * 1.0f, cy + s * 0.24f, p)
                        rect.set(cx - s * 0.62f, cy - s * 0.22f, cx + s * 0.22f, cy + s * 0.22f)
                        canvas.drawRoundRect(rect, s * 0.12f, s * 0.12f, fillP)
                    }
                    UI_CARD_HISTORY -> {
                        // Clock outline
                        canvas.drawCircle(cx, cy, s * 0.88f, p)
                        canvas.drawLine(cx, cy, cx, cy - s * 0.46f, p)
                        canvas.drawLine(cx, cy, cx + s * 0.36f, cy + s * 0.20f, p)
                    }
                    else -> {
                        // Minimal sliders/settings lines
                        canvas.drawLine(cx - s * 0.9f, cy - s * 0.5f, cx + s * 0.9f, cy - s * 0.5f, p)
                        canvas.drawLine(cx - s * 0.9f, cy, cx + s * 0.9f, cy, p)
                        canvas.drawLine(cx - s * 0.9f, cy + s * 0.5f, cx + s * 0.9f, cy + s * 0.5f, p)
                        canvas.drawCircle(cx - s * 0.35f, cy - s * 0.5f, s * 0.20f, fillP)
                        canvas.drawCircle(cx + s * 0.35f, cy, s * 0.20f, fillP)
                        canvas.drawCircle(cx - s * 0.15f, cy + s * 0.5f, s * 0.20f, fillP)
                    }
                }
            }
        }.apply {
            background = roundRect(COL_CARD_SUBTLE, 12f, COL_BORDER, 1)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
    }

    private fun buildAccordionCard(
        prefKey: String,
        defaultExpanded: Boolean,
        title: String,
        summarySetter: (TextView) -> Unit,
        contentBuilder: (LinearLayout) -> Unit
    ): LinearLayout {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundRect(COL_CARD, 18f, COL_BORDER, 1)
        }

        val initiallyExpanded = prefs.getBoolean(prefKey, defaultExpanded)

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
            isClickable = true
            isFocusable = false
        }

        val iconBadge = makeSectionIconBadge(prefKey)
        header.addView(iconBadge, LinearLayout.LayoutParams(dp(40), dp(40)).apply {
            marginEnd = dp(14)
        })

        val titleCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val titleTv = TextView(this).apply {
            text = title
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16.5f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(COL_TEXT_PRIMARY)
        }
        val summaryTv = TextView(this).apply {
            text = ""
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(COL_TEXT_SECONDARY)
        }
        summarySetter(summaryTv)
        titleCol.addView(titleTv)
        titleCol.addView(spacerV(3))
        titleCol.addView(summaryTv)

        val chevron = ImageView(this).apply {
            setImageResource(R.drawable.ic_chevron_down)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            imageTintList = ColorStateList.valueOf(COL_TEXT_SECONDARY)
            rotation = if (initiallyExpanded) 180f else 0f
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            layoutParams = LinearLayout.LayoutParams(dp(26), dp(26)).apply {
                gravity = Gravity.CENTER_VERTICAL
                marginStart = dp(10)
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
            setPadding(dp(16), dp(14), dp(16), dp(16))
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
            val labels: List<Pair<String, String>> = listOf(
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
            body.addView(spacerV(6))

            profileContextChipRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            body.addView(profileContextChipRow)
            body.addView(spacerV(10))

            val sens = buildSliderRow(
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
            sbSensitivity = sens.seekBar
            valSensitivity = sens.valueText
            body.addView(sens.row)
        }
    }

    // --- Card 2: Tampilan & Warna Titik (Standar / Rintik / Dinamis) ---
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

            val colorVal = buildSliderRow(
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
            sbColorValue = colorVal.seekBar
            valColorValue = colorVal.valueText
            body.addView(colorVal.row)
            body.addView(spacerV(10))

            body.addView(miniLabel("Kode Warna HEX Manual"))
            body.addView(spacerV(5))

            val hexRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            colorSwatchDrawable = roundRect(settings.dotColor, 8f, COL_BORDER, 1)
            colorSwatchView = View(this).apply { background = colorSwatchDrawable }
            hexRow.addView(colorSwatchView, LinearLayout.LayoutParams(dp(36), dp(36)))
            hexRow.addView(spacerH(8))

            hexInputDrawable = roundRect(COL_CARD_SUBTLE, 9f, COL_BORDER, 1)
            lastHexBorderColor = COL_BORDER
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
                background = hexInputDrawable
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
                            setHexBorderColor(COL_ACCENT)
                        }
                    }
                    override fun afterTextChanged(s: Editable?) = Unit
                })
                setOnFocusChangeListener { _, hasFocus ->
                    if (hexErrorText.visibility != View.VISIBLE) {
                        setHexBorderColor(if (hasFocus) COL_ACCENT else COL_BORDER)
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
            body.addView(spacerV(12))

            val (autoThemeRow, autoThemeSw) = buildSwitchRow(
                title = "Auto Ikut Tema Sistem",
                subtitle = "Dark mode → dot putih, Light mode → dot gelap (hemat baterai)"
            ) { checked ->
                if (!isBindingUi) {
                    updatePrefsAndReload { putBoolean(MotionConfig.KEY_AUTO_THEME_COLOR, checked) }
                }
            }
            swAutoThemeColor = autoThemeSw
            body.addView(autoThemeRow)
            body.addView(spacerV(8))

            val (dualHaloRow, dualHaloSw) = buildSwitchRow(
                title = "Dual-Contrast Halo",
                subtitle = "Cincin kontras tipis agar dot tetap kebaca di background terang & gelap"
            ) { checked ->
                if (!isBindingUi) {
                    updatePrefsAndReload { putBoolean(MotionConfig.KEY_DUAL_CONTRAST_HALO, checked) }
                }
            }
            swDualContrastHalo = dualHaloSw
            body.addView(dualHaloRow)
            body.addView(spacerV(14))

            body.addView(miniLabel("Pola Gerak"))
            body.addView(spacerV(5))
            body.addView(
                buildSegmentedRow(
                    items = listOf(
                        MotionConfig.PATTERN_STANDARD to "Standar",
                        MotionConfig.PATTERN_RAINDROP to "Rintik",
                        MotionConfig.PATTERN_DYNAMIC to "Dinamis"
                    ),
                    mapOut = patternChipMap
                ) { id ->
                    updatePrefsAndReload { putString(MotionConfig.KEY_PATTERN, id) }
                    bindAppearanceChipHighlights()
                    bindPatternDescription()
                    bindSpreadLabel()
                }
            )
            patternDescText = TextView(this).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setTextColor(COL_TEXT_MUTED)
                setPadding(0, dp(5), 0, 0)
            }
            body.addView(patternDescText)
            body.addView(spacerV(10))

            body.addView(miniLabel("Area Titik"))
            body.addView(spacerV(5))
            body.addView(
                buildSegmentedRow(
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
                }
            )
            body.addView(spacerV(10))

            body.addView(miniLabel("Kepadatan"))
            body.addView(spacerV(5))
            body.addView(
                buildSegmentedRow(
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
                }
            )
            body.addView(spacerV(10))

            body.addView(miniLabel("Bentuk Titik"))
            body.addView(spacerV(5))
            val shapeScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
            val shapeRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            val shapes: List<Pair<String, String>> = listOf(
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

            val op = buildSliderRow(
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
            sbOpacity = op.seekBar
            valOpacity = op.valueText
            body.addView(op.row)
            body.addView(spacerV(8))

            val sz = buildSliderRow(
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
            sbSize = sz.seekBar
            valSize = sz.valueText
            body.addView(sz.row)
            body.addView(spacerV(8))

            val sp = buildSliderRow(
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
            lblSpread = sp.labelText
            sbSpread = sp.seekBar
            valSpread = sp.valueText
            body.addView(sp.row)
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
            extrudeControlsContainer.addView(
                buildSegmentedRow(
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
                }
            )
            extrudeControlsContainer.addView(spacerV(10))

            extrudeControlsContainer.addView(miniLabel("Gaya Jejak"))
            extrudeControlsContainer.addView(spacerV(5))
            extrudeControlsContainer.addView(
                buildSegmentedRow(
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
                }
            )
            extrudeControlsContainer.addView(spacerV(12))

            val len = buildSliderRow(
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
            sbExtrudeLength = len.seekBar
            valExtrudeLength = len.valueText
            extrudeControlsContainer.addView(len.row)
            extrudeControlsContainer.addView(spacerV(8))

            val th = buildSliderRow(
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
            sbExtrudeThickness = th.seekBar
            valExtrudeThickness = th.valueText
            extrudeControlsContainer.addView(th.row)
            extrudeControlsContainer.addView(spacerV(8))

            val inten = buildSliderRow(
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
            sbExtrudeIntensity = inten.seekBar
            valExtrudeIntensity = inten.valueText
            extrudeControlsContainer.addView(inten.row)

            body.addView(extrudeControlsContainer)
        }
    }

    // --- Card 4: GPS Adaptif & Edge Speed Pill (Opsi A: Master Gate) ---
    private fun buildGpsCard(): View {
        return buildAccordionCard(
            prefKey = UI_CARD_GPS,
            defaultExpanded = false,
            title = "GPS Adaptif & Edge Speed Pill",
            summarySetter = { sumGps = it }
        ) { body ->
            val (masterRow, masterSw) = buildSwitchRow(
                title = "GPS Master",
                subtitle = "Sakelar utama hardware GPS untuk Auto-Start, Edge Pill & Skor Kehalusan"
            ) { checked ->
                if (!isBindingUi) {
                    updatePrefsAndReload {
                        putBoolean(MotionConfig.KEY_GPS_MASTER_ENABLED, checked)
                    }
                    if (checked) {
                        promptLocationPermissionIfNeeded()
                    }
                    bindGpsEnabledState()
                    updatePowerHint()
                    refreshServiceStatusAndPermissions()
                }
            }
            swGpsMaster = masterSw
            body.addView(masterRow)

            gpsGateHintText = TextView(this).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setTextColor(COL_WARNING)
                setPadding(0, dp(6), 0, 0)
            }
            body.addView(gpsGateHintText)
            body.addView(spacerV(10))
            body.addView(
                View(this).apply { setBackgroundColor(COL_BORDER) },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1))
            )
            body.addView(spacerV(10))

            gpsSubControlsContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

            val (autoRow, autoSw) = buildSwitchRow(
                title = "Bangun Otomatis (Auto-Start)",
                subtitle = "Bangunkan overlay dari Smart Pause saat GPS mendeteksi kendaraan jalan"
            ) { checked ->
                if (!isBindingUi) {
                    updatePrefsAndReload { putBoolean(MotionConfig.KEY_AUTO_START, checked) }
                    updatePowerHint()
                    refreshServiceStatusAndPermissions()
                }
            }
            swAutoStart = autoSw
            gpsSubControlsContainer.addView(autoRow)
            gpsSubControlsContainer.addView(spacerV(10))
            gpsSubControlsContainer.addView(
                View(this).apply { setBackgroundColor(COL_BORDER) },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1))
            )
            gpsSubControlsContainer.addView(spacerV(10))

            val (pillRow, pillSw) = buildSwitchRow(
                title = "Tampilkan Edge Speed Pill",
                subtitle = "Indikator km/j ringkas di tepi layar"
            ) { checked ->
                if (!isBindingUi) {
                    updatePrefsAndReload { putBoolean(MotionConfig.KEY_EDGE_PILL_ENABLED, checked) }
                    bindGpsEnabledState()
                    refreshServiceStatusAndPermissions()
                }
            }
            swEdgePill = pillSw
            gpsSubControlsContainer.addView(pillRow)
            gpsSubControlsContainer.addView(spacerV(10))

            pillControlsContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

            pillControlsContainer.addView(miniLabel("Sisi Layar"))
            pillControlsContainer.addView(spacerV(5))
            pillControlsContainer.addView(
                buildSegmentedRow(
                    items = listOf(
                        MotionConfig.EDGE_PILL_LEFT to "Kiri",
                        MotionConfig.EDGE_PILL_RIGHT to "Kanan"
                    ),
                    mapOut = pillSideChipMap
                ) { id ->
                    updatePrefsAndReload { putString(MotionConfig.KEY_EDGE_PILL_SIDE, id) }
                    bindPillChipHighlights()
                }
            )
            pillControlsContainer.addView(spacerV(12))

            val py = buildSliderRow(
                label = "Posisi Vertikal Pill",
                min = MotionConfig.MIN_EDGE_PILL_Y,
                max = MotionConfig.MAX_EDGE_PILL_Y,
                unit = "%"
            ) { newVal, fromUser ->
                if (fromUser && !isBindingUi) {
                    updatePrefsAndReload { putInt(MotionConfig.KEY_EDGE_PILL_Y_PERCENT, newVal) }
                }
            }
            sbPillY = py.seekBar
            valPillY = py.valueText
            pillControlsContainer.addView(py.row)
            pillControlsContainer.addView(spacerV(8))

            val ps = buildSliderRow(
                label = "Ukuran Pill",
                min = MotionConfig.MIN_EDGE_PILL_SIZE,
                max = MotionConfig.MAX_EDGE_PILL_SIZE,
                unit = "%"
            ) { newVal, fromUser ->
                if (fromUser && !isBindingUi) {
                    updatePrefsAndReload { putInt(MotionConfig.KEY_EDGE_PILL_SIZE, newVal) }
                }
            }
            sbPillSize = ps.seekBar
            valPillSize = ps.valueText
            pillControlsContainer.addView(ps.row)
            pillControlsContainer.addView(spacerV(8))

            val po = buildSliderRow(
                label = "Opasitas Pill",
                min = MotionConfig.MIN_EDGE_PILL_OPACITY,
                max = MotionConfig.MAX_EDGE_PILL_OPACITY,
                unit = "%"
            ) { newVal, fromUser ->
                if (fromUser && !isBindingUi) {
                    updatePrefsAndReload { putInt(MotionConfig.KEY_EDGE_PILL_OPACITY, newVal) }
                }
            }
            sbPillOpacity = po.seekBar
            valPillOpacity = po.valueText
            pillControlsContainer.addView(po.row)
            pillControlsContainer.addView(spacerV(6))

            pillControlsContainer.addView(TextView(this).apply {
                text = "Saat overlay jalan, pill juga bisa langsung ditarik kiri-kanan & naik-turun di layar."
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setTextColor(COL_TEXT_MUTED)
            })

            gpsSubControlsContainer.addView(pillControlsContainer)
            body.addView(gpsSubControlsContainer)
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
                    setContainerEnabled(smartPauseRowContainer, checked)
                    updatePowerHint()
                }
            }
            swSmartPause = spSw
            body.addView(spRow)
            body.addView(spacerV(8))

            smartPauseRowContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            val spm = buildSliderRow(
                label = "Waktu Jeda Otomatis",
                min = MotionConfig.MIN_SMART_PAUSE_MINUTES,
                max = MotionConfig.MAX_SMART_PAUSE_MINUTES,
                unit = " mnt"
            ) { newVal, fromUser ->
                if (fromUser && !isBindingUi) {
                    updatePrefsAndReload { putInt(MotionConfig.KEY_SMART_PAUSE_MINUTES, newVal) }
                    updatePowerHint()
                }
            }
            sbSmartPauseMin = spm.seekBar
            valSmartPauseMin = spm.valueText
            smartPauseRowContainer.addView(spm.row)
            body.addView(smartPauseRowContainer)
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
                    updatePrefsAndReload { putBoolean(MotionConfig.KEY_AUTO_STOP_ENABLED, checked) }
                    setContainerEnabled(autoStopRowContainer, checked)
                    updatePowerHint()
                }
            }
            swAutoStop = asSw
            body.addView(asRow)
            body.addView(spacerV(8))

            autoStopRowContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            val asm = buildSliderRow(
                label = "Waktu Matikan Otomatis",
                min = MotionConfig.MIN_AUTO_STOP_MINUTES,
                max = MotionConfig.MAX_AUTO_STOP_MINUTES,
                unit = " mnt"
            ) { newVal, fromUser ->
                if (fromUser && !isBindingUi) {
                    updatePrefsAndReload { putInt(MotionConfig.KEY_AUTO_STOP_MINUTES, newVal) }
                    updatePowerHint()
                }
            }
            sbAutoStopMin = asm.seekBar
            valAutoStopMin = asm.valueText
            autoStopRowContainer.addView(asm.row)
            body.addView(autoStopRowContainer)
            body.addView(spacerV(8))

            powerHintText = TextView(this).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setTextColor(COL_TEXT_MUTED)
            }
            body.addView(powerHintText)
            body.addView(spacerV(10))

            body.addView(
                View(this).apply { setBackgroundColor(COL_BORDER) },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1))
            )
            body.addView(spacerV(8))

            body.addView(TextView(this).apply {
                text = "Estimasi Pemakaian Baterai"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                setTextColor(COL_TEXT_PRIMARY)
            })
            body.addView(spacerV(4))
            body.addView(TextView(this).apply {
                text = listOf(
                    "• ${MotionConfig.BATTERY_DRAIN_STANDARD_GPS}",
                    "• ${MotionConfig.BATTERY_DRAIN_STANDARD_NO_GPS}",
                    "• ${MotionConfig.BATTERY_DRAIN_RINTIK_EXTRUDE}",
                    "• ${MotionConfig.BATTERY_DRAIN_PAUSED_STANDBY}"
                ).joinToString("\n")
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setTextColor(COL_TEXT_SECONDARY)
                setLineSpacing(dp(2).toFloat(), 1f)
            })
        }
    }

    // --- Card 6: Skor Kehalusan & Riwayat Perjalanan (TripHistoryStore) ---
    private fun buildHistoryCard(): View {
        return buildAccordionCard(
            prefKey = UI_CARD_HISTORY,
            defaultExpanded = false,
            title = "Skor Kehalusan & Riwayat",
            summarySetter = { sumHistory = it }
        ) { body ->
            val (smRow, smSw) = buildSwitchRow(
                title = "Catat Skor Kehalusan",
                subtitle = "Simpan riwayat perjalanan lokal (100% offline)"
            ) { checked ->
                if (!isBindingUi) {
                    updatePrefsAndReload { putBoolean(MotionConfig.KEY_SMOOTHNESS_ENABLED, checked) }
                    if (checked && settings.gpsMasterEnabled) {
                        promptLocationPermissionIfNeeded()
                    }
                    bindGpsEnabledState()
                    refreshServiceStatusAndPermissions()
                }
            }
            swSmoothness = smSw
            body.addView(smRow)

            smoothnessStandbyHint = TextView(this).apply {
                text = "GPS Master nonaktif — perekaman standby sampai GPS Master dinyalakan."
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setTextColor(COL_WARNING)
                setPadding(0, dp(5), 0, 0)
                visibility = View.GONE
            }
            body.addView(smoothnessStandbyHint)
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
                text = "Hapus Semua Riwayat"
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

    // --- Card 7: Izin & Pembaruan ---
    private fun buildSystemCard(): View {
        return buildAccordionCard(
            prefKey = UI_CARD_SYSTEM,
            defaultExpanded = false,
            title = "Izin & Pembaruan",
            summarySetter = { sumSystem = it }
        ) { body ->
            val (ovRow, ovStatus) = buildInfoActionRow("Tampil di Atas Aplikasi") {
                openOverlayPermissionSettings()
            }
            permOverlayStatus = ovStatus
            body.addView(ovRow)
            body.addView(spacerV(6))

            val (locRow, locStatus) = buildInfoActionRow("Lokasi (GPS)") {
                requestLocationPermission()
            }
            permLocationStatus = locStatus
            body.addView(locRow)
            body.addView(spacerV(6))

            val (ntRow, ntStatus) = buildInfoActionRow("Notifikasi") {
                requestNotificationPermissionOrSettings()
            }
            permNotifStatus = ntStatus
            body.addView(ntRow)
            body.addView(spacerV(6))

            val (batRow, batStatus) = buildInfoActionRow("Optimasi Baterai") {
                openBatteryOptimizationSettings()
            }
            permBatteryStatus = batStatus
            body.addView(batRow)
            body.addView(spacerV(8))

            body.addView(TextView(this).apply {
                text = "Tips: Tambahkan ubin Tenang di Jalan di Quick Settings buat nyalain/matiin cepat."
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setTextColor(COL_TEXT_MUTED)
            })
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
            livePreview.applyState(settings)
            bindThemeControls()
            bindProfileControls()
            syncColorUi(updateHexText = !hexInput.hasFocus())
            bindAppearanceChipHighlights()
            bindPatternDescription()
            bindSpreadLabel()

            sbOpacity.progress = (settings.opacity - MotionConfig.MIN_OPACITY).coerceIn(0, sbOpacity.max)
            setTextIfChanged(valOpacity, "${settings.opacity}%")
            sbSize.progress = (settings.size - MotionConfig.MIN_DOT_SIZE).coerceIn(0, sbSize.max)
            setTextIfChanged(valSize, "${settings.size}%")
            sbSpread.progress = (settings.spreadPercent - MotionConfig.MIN_SPREAD).coerceIn(0, sbSpread.max)
            setTextIfChanged(valSpread, "${settings.spreadPercent}%")

            swExtrude.isChecked = settings.extrudeEnabled
            setContainerEnabled(extrudeControlsContainer, settings.extrudeEnabled)
            bindExtrudeChipHighlights()
            sbExtrudeLength.progress =
                (settings.extrudeLength - MotionConfig.MIN_EXTRUDE_LENGTH).coerceIn(0, sbExtrudeLength.max)
            setTextIfChanged(valExtrudeLength, "${settings.extrudeLength}%")
            sbExtrudeThickness.progress =
                (settings.extrudeThickness - MotionConfig.MIN_EXTRUDE_THICKNESS).coerceIn(0, sbExtrudeThickness.max)
            setTextIfChanged(valExtrudeThickness, "${settings.extrudeThickness}%")
            sbExtrudeIntensity.progress =
                (settings.extrudeIntensity - MotionConfig.MIN_EXTRUDE_INTENSITY).coerceIn(0, sbExtrudeIntensity.max)
            setTextIfChanged(valExtrudeIntensity, "${settings.extrudeIntensity}%")

            swGpsMaster.isChecked = settings.gpsMasterEnabled
            swAutoStart.isChecked = settings.autoStartEnabled
            swEdgePill.isChecked = settings.edgePillEnabled
            bindPillChipHighlights()
            sbPillY.progress =
                (settings.edgePillYPercent - MotionConfig.MIN_EDGE_PILL_Y).coerceIn(0, sbPillY.max)
            setTextIfChanged(valPillY, "${settings.edgePillYPercent}%")
            sbPillSize.progress =
                (settings.edgePillSize - MotionConfig.MIN_EDGE_PILL_SIZE).coerceIn(0, sbPillSize.max)
            setTextIfChanged(valPillSize, "${settings.edgePillSize}%")
            sbPillOpacity.progress =
                (settings.edgePillOpacity - MotionConfig.MIN_EDGE_PILL_OPACITY).coerceIn(0, sbPillOpacity.max)
            setTextIfChanged(valPillOpacity, "${settings.edgePillOpacity}%")

            swSmartPause.isChecked = settings.smartPauseEnabled
            swAutoThemeColor.isChecked = settings.autoThemeColor
            swDualContrastHalo.isChecked = settings.dualContrastHalo
            sbSmartPauseMin.progress =
                (settings.smartPauseMinutes - MotionConfig.MIN_SMART_PAUSE_MINUTES).coerceIn(0, sbSmartPauseMin.max)
            setTextIfChanged(valSmartPauseMin, "${settings.smartPauseMinutes} mnt")
            setContainerEnabled(smartPauseRowContainer, settings.smartPauseEnabled)

            swAutoStop.isChecked = settings.autoStopEnabled
            sbAutoStopMin.progress =
                (settings.autoStopMinutes - MotionConfig.MIN_AUTO_STOP_MINUTES).coerceIn(0, sbAutoStopMin.max)
            setTextIfChanged(valAutoStopMin, "${settings.autoStopMinutes} mnt")
            setContainerEnabled(autoStopRowContainer, settings.autoStopEnabled)

            swSmoothness.isChecked = settings.smoothnessEnabled
            bindGpsEnabledState()
            updatePowerHint()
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
        sbSensitivity.progress =
            (settings.sensitivity - MotionConfig.MIN_SENSITIVITY).coerceIn(0, sbSensitivity.max)
        setTextIfChanged(valSensitivity, "${settings.sensitivity}%")
    }

    private fun bindProfileChipHighlights() {
        presetChipMap.forEach { (id, tv) -> styleChip(tv, settings.preset == id) }
        val desc = MotionConfig.profileById(settings.preset)?.description
            ?: "Pengaturan kustom · disesuaikan manual"
        setTextIfChanged(profileDescText, desc)
        if (::profileContextChipRow.isInitialized) {
            profileContextChipRow.removeAllViews()
            val chips = mutableListOf(MotionConfig.patternLabel(settings.pattern))
            val gpsOn = settings.gpsMasterEnabled && hasLocationPermission() && isGpsProviderEnabled()
            if (!gpsOn) chips.add("GPS Off")
            if (MotionOverlayService.isRunning && MotionOverlayService.currentRuntimeStatus == MotionConfig.RuntimeStatus.PAUSED) {
                chips.add(if (settings.smartPauseEnabled && !MotionOverlayService.isPaused) "Auto-Pause" else "Paused")
            }
            chips.forEachIndexed { idx, label ->
                if (idx > 0) profileContextChipRow.addView(spacerH(5))
                val pillColor = when (label) {
                    "Auto-Pause", "Paused" -> 0xFF2B210E.toInt()
                    "GPS Off" -> 0xFF1E293B.toInt()
                    else -> COL_ACCENT_BG
                }
                val txtColor = when (label) {
                    "Auto-Pause", "Paused" -> 0xFFFDE68A.toInt()
                    "GPS Off" -> COL_TEXT_SECONDARY
                    else -> COL_ACCENT
                }
                profileContextChipRow.addView(TextView(this).apply {
                    text = label
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                    setTextColor(txtColor)
                    setPadding(dp(7), dp(2), dp(7), dp(2))
                    background = roundRect(pillColor, 6f)
                })
            }
        }
    }

    private fun bindPatternDescription() {
        val desc = when (settings.pattern) {
            MotionConfig.PATTERN_STANDARD -> "Titik jangkar & satelit lokal mengalir bebas satu layar penuh."
            MotionConfig.PATTERN_RAINDROP -> "Klaster 1–3 titik muncul bergantian tiap 3–6 detik."
            else -> "Mengalir terus mengikuti arah & inersia kendaraan."
        }
        setTextIfChanged(patternDescText, desc)
    }

    private fun bindSpreadLabel() {
        val label = if (settings.pattern == MotionConfig.PATTERN_STANDARD) {
            "Sebaran Pinggir"
        } else {
            "Sebaran Area"
        }
        setTextIfChanged(lblSpread, label)
    }

    private fun setHexBorderColor(strokeColor: Int) {
        if (lastHexBorderColor == strokeColor) return
        lastHexBorderColor = strokeColor
        hexInputDrawable.setStroke(dp(1), strokeColor)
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
        colorSwatchDrawable.setColor(settings.dotColor)
        if (updateHexText) {
            val hexStr = MotionConfig.colorToHex(settings.dotColor)
            if (hexInput.text.toString() != hexStr) {
                hexInput.setText(hexStr)
                hexInput.setSelection(hexInput.text.length)
            }
            hexErrorText.visibility = View.GONE
            setHexBorderColor(if (hexInput.hasFocus()) COL_ACCENT else COL_BORDER)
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
        // Opsi A (Master Gate): sub-toggle tetap menyimpan preferensi tanpa di-override,
        // namun dibekukan secara visual & hardware saat GPS Master nonaktif.
        val masterOn = settings.gpsMasterEnabled
        val gpsHwOff = masterOn && hasLocationPermission() && !isGpsProviderEnabled()
        gpsGateHintText.visibility = if (!masterOn || gpsHwOff) View.VISIBLE else View.GONE
        if (!masterOn) {
            setTextIfChanged(
                gpsGateHintText,
                "GPS Master nonaktif — sub-fitur di bawah standby, setelan lo tetap tersimpan."
            )
        } else if (gpsHwOff) {
            setTextIfChanged(
                gpsGateHintText,
                "Lokasi (GPS) perangkat lagi mati — nyalain dulu biar kecepatan & Auto-Start kebaca."
            )
        }
        setContainerEnabled(gpsSubControlsContainer, masterOn, applyAlpha = true)
        if (masterOn) {
            setContainerEnabled(pillControlsContainer, settings.edgePillEnabled, applyAlpha = true)
        } else {
            // Hindari double-dimming pada container bersarang
            pillControlsContainer.alpha = 1f
        }
        smoothnessStandbyHint.visibility =
            if (!masterOn && settings.smoothnessEnabled) View.VISIBLE else View.GONE
    }

    private fun updatePowerHint() {
        val effAutoStart = settings.effectiveAutoStart
        val isConflict = settings.autoStopEnabled && settings.smartPauseEnabled &&
            !effAutoStart && settings.autoStopMinutes <= settings.smartPauseMinutes
        val msg = when {
            settings.autoStopEnabled && effAutoStart ->
                "Catatan: Auto-Start aktif — Auto-Stop mengikuti status standby kendaraan."
            settings.autoStopEnabled && settings.autoStartEnabled && !settings.gpsMasterEnabled ->
                "Auto-Start tersimpan tapi GPS Master nonaktif — Auto-Stop berjalan normal."
            isConflict ->
                "Perhatian: Waktu Auto-Stop (${settings.autoStopMinutes} mnt) lebih cepat atau sama dengan Jeda Otomatis (${settings.smartPauseMinutes} mnt)."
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
        val patName = MotionConfig.patternLabel(settings.pattern)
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

        if (!settings.gpsMasterEnabled) {
            val saved = mutableListOf<String>()
            if (settings.autoStartEnabled) saved.add("Auto")
            if (settings.edgePillEnabled) saved.add("Pill")
            if (settings.smoothnessEnabled) saved.add("Skor")
            val suffix = if (saved.isNotEmpty()) " (${saved.joinToString("/")} standby)" else ""
            setTextIfChanged(sumGps, "GPS off$suffix")
        } else {
            val gpsParts = mutableListOf("GPS on")
            gpsParts.add(if (settings.effectiveAutoStart) "Auto on" else "Auto off")
            if (settings.effectiveEdgePill) {
                val side = if (settings.edgePillSide == MotionConfig.EDGE_PILL_LEFT) "Kiri" else "Kanan"
                gpsParts.add("Pill $side (${settings.edgePillSize}% · ${settings.edgePillOpacity}%)")
            } else {
                gpsParts.add("Pill off")
            }
            if (!hasLocationPermission()) {
                gpsParts.add("Butuh izin")
            } else if (!isGpsProviderEnabled()) {
                gpsParts.add("GPS HP mati")
            }
            setTextIfChanged(sumGps, gpsParts.joinToString(" · "))
        }

        val pauseTxt = if (settings.smartPauseEnabled) "Jeda ${settings.smartPauseMinutes}m" else "Jeda off"
        val stopTxt = if (settings.autoStopEnabled) "Stop ${settings.autoStopMinutes}m" else "Stop off"
        setTextIfChanged(sumPower, "$pauseTxt · $stopTxt")

        val installedVer = readInstalledVersionName()
        val verLabel = if (installedVer != "unknown") "v$installedVer" else "App"
        setTextIfChanged(
            sumSystem,
            "$verLabel · ${if (cachedOverlayGranted) "Overlay siap" else "Butuh izin overlay"}"
        )
    }

    // --- Manual HEX Parsing & Apply (termasuk paste #AARRGGBB & spasi) ---
    private fun applyHexFromInput() {
        val raw = hexInput.text?.toString().orEmpty()
        val parsed = parseHexColor(raw)
        if (parsed == null) {
            hexErrorText.visibility = View.VISIBLE
            setHexBorderColor(COL_DANGER)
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
        val clean = input.replace(Regex("\\s+"), "").removePrefix("#")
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
                pendingStartAfterNotifPerm = true
                ActivityCompat.requestPermissions(
                    this,
                    arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                    REQ_NOTIFICATION
                )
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
            val runtimeStatus = MotionOverlayService.currentRuntimeStatus
            when {
                !cachedOverlayGranted -> {
                    statusDotView.background = roundRect(COL_DANGER, 8f)
                    setTextIfChanged(statusTextView, MotionConfig.runtimeStatusLabel(MotionConfig.RuntimeStatus.BLOCKED))
                    statusTextView.setTextColor(COL_DANGER)
                    setTextIfChanged(btnPrimaryToggle, "Mulai Overlay")
                    btnPrimaryToggle.background = roundRect(COL_ACCENT, 12f)
                    setTextIfChanged(btnPauseToggle, "Jeda")
                    btnPauseToggle.isEnabled = false
                    btnPauseToggle.alpha = 0.45f
                }
                running && (paused || runtimeStatus == MotionConfig.RuntimeStatus.PAUSED) -> {
                    statusDotView.background = roundRect(COL_WARNING, 8f)
                    setTextIfChanged(statusTextView, MotionConfig.runtimeStatusLabel(MotionConfig.RuntimeStatus.PAUSED))
                    statusTextView.setTextColor(COL_WARNING)
                    setTextIfChanged(btnPrimaryToggle, "Berhenti")
                    btnPrimaryToggle.background = roundRect(COL_DANGER, 12f)
                    setTextIfChanged(btnPauseToggle, if (paused) "Lanjutkan" else "Jeda")
                    btnPauseToggle.isEnabled = true
                    btnPauseToggle.alpha = 1f
                }
                running && runtimeStatus == MotionConfig.RuntimeStatus.STANDBY -> {
                    statusDotView.background = roundRect(COL_ACCENT, 8f)
                    setTextIfChanged(statusTextView, MotionConfig.runtimeStatusLabel(MotionConfig.RuntimeStatus.STANDBY))
                    statusTextView.setTextColor(COL_ACCENT)
                    setTextIfChanged(btnPrimaryToggle, "Berhenti")
                    btnPrimaryToggle.background = roundRect(COL_DANGER, 12f)
                    setTextIfChanged(btnPauseToggle, "Jeda")
                    btnPauseToggle.isEnabled = true
                    btnPauseToggle.alpha = 1f
                }
                running -> {
                    statusDotView.background = roundRect(COL_SUCCESS, 8f)
                    setTextIfChanged(statusTextView, MotionConfig.runtimeStatusLabel(MotionConfig.RuntimeStatus.ACTIVE))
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
        val batteryOk = isIgnoringBatteryOptimizations()
        val gpsHwOn = isGpsProviderEnabled()

        setTextIfChanged(permOverlayStatus, if (cachedOverlayGranted) "Diizinkan" else "Belum Aktif")
        permOverlayStatus.setTextColor(if (cachedOverlayGranted) COL_SUCCESS else COL_WARNING)

        setTextIfChanged(permLocationStatus, if (locOk) "Diizinkan" else "Belum Aktif")
        permLocationStatus.setTextColor(if (locOk) COL_SUCCESS else COL_TEXT_SECONDARY)

        setTextIfChanged(permNotifStatus, if (notifOk) "Diizinkan" else "Belum Aktif")
        permNotifStatus.setTextColor(if (notifOk) COL_SUCCESS else COL_TEXT_SECONDARY)

        setTextIfChanged(permBatteryStatus, if (batteryOk) "Bebas" else "Dibatasi")
        permBatteryStatus.setTextColor(if (batteryOk) COL_SUCCESS else COL_WARNING)

        val activeGpsFeatures = mutableListOf<String>()
        if (settings.gpsMasterEnabled) {
            activeGpsFeatures.add("GPS Master")
            if (settings.effectiveAutoStart) activeGpsFeatures.add("Auto-Start")
            if (settings.effectiveEdgePill) activeGpsFeatures.add("Edge Pill")
            if (settings.effectiveSmoothness) activeGpsFeatures.add("Skor Kehalusan")
        }

        when {
            !cachedOverlayGranted -> {
                permissionBanner.visibility = View.VISIBLE
                setTextIfChanged(permissionBannerText, MotionConfig.ONBOARDING_OVERLAY_TEXT)
                setTextIfChanged(permissionBannerBtn, "Aktifkan")
                permissionBannerBtn.setOnClickListener { openOverlayPermissionSettings() }
            }
            activeGpsFeatures.isNotEmpty() && !locOk -> {
                permissionBanner.visibility = View.VISIBLE
                setTextIfChanged(
                    permissionBannerText,
                    MotionConfig.ONBOARDING_GPS_TEXT
                )
                setTextIfChanged(permissionBannerBtn, "Izinkan")
                permissionBannerBtn.setOnClickListener { requestLocationPermission() }
            }
            activeGpsFeatures.isNotEmpty() && !gpsHwOn -> {
                permissionBanner.visibility = View.VISIBLE
                setTextIfChanged(
                    permissionBannerText,
                    "Lokasi (GPS) HP lagi mati — nyalain biar kecepatan & Auto-Start kebaca."
                )
                setTextIfChanged(permissionBannerBtn, "Buka")
                permissionBannerBtn.setOnClickListener { openLocationSourceSettings() }
            }
            else -> {
                permissionBanner.visibility = View.GONE
            }
        }

        bindGpsEnabledState()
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

    private fun isGpsProviderEnabled(): Boolean {
        return try {
            val lm = getSystemService(Context.LOCATION_SERVICE) as? LocationManager
            lm?.isProviderEnabled(LocationManager.GPS_PROVIDER) == true
        } catch (_: Throwable) {
            false
        }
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

    private fun isIgnoringBatteryOptimizations(): Boolean {
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return true
        return try {
            pm.isIgnoringBatteryOptimizations(packageName)
        } catch (_: Throwable) {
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

    private fun openLocationSourceSettings() {
        try {
            startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
        } catch (_: Throwable) {
            Toast.makeText(this, "Nyalain Lokasi (GPS) dari Pengaturan HP", Toast.LENGTH_SHORT).show()
        }
    }

    @SuppressLint("BatteryLife")
    private fun openBatteryOptimizationSettings() {
        if (isIgnoringBatteryOptimizations()) {
            try {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            } catch (_: Throwable) {
                openAppDetailsSettings()
            }
            return
        }
        try {
            val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                data = Uri.parse("package:$packageName")
            }
            startActivity(intent)
        } catch (_: Throwable) {
            try {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            } catch (_: Throwable) {
                openAppDetailsSettings()
            }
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
            Toast.makeText(this, "Buka Pengaturan > Aplikasi > Tenang di Jalan > Izin", Toast.LENGTH_LONG).show()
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
            if (isGpsProviderEnabled()) {
                Toast.makeText(this, "Izin lokasi sudah aktif", Toast.LENGTH_SHORT).show()
            } else {
                openLocationSourceSettings()
            }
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
            if (!alreadyAsked ||
                ActivityCompat.shouldShowRequestPermissionRationale(this, Manifest.permission.POST_NOTIFICATIONS)
            ) {
                prefs.edit().putBoolean(UI_NOTIF_PERM_REQUESTED, true).apply()
                pendingStartAfterNotifPerm = false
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
        } catch (_: Throwable) {
        }
    }

    // --- Trip History Viewer (Single Source of Truth: TripHistoryStore) ---
    private fun refreshHistorySection() {
        val items = TripHistoryStore.loadAll(this)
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

        val avgScore = items.map { it.score }.average().roundToInt()
        setTextIfChanged(sumHistory, "${items.size} perjalanan · Rata-rata $avgScore")

        val sdf = SimpleDateFormat("dd MMM · HH:mm", Locale.getDefault())
        items.take(5).forEachIndexed { idx, trip ->
            if (idx > 0) historyListContainer.addView(spacerV(6))
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10), dp(8), dp(10), dp(8))
                background = roundRect(COL_CARD_SUBTLE, 9f, COL_BORDER, 1)
                setOnClickListener { showTripDetailDialog(trip, sdf) }
            }
            val leftCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            val dateStr = if (trip.startTimeMs > 0L) sdf.format(Date(trip.startTimeMs)) else "Perjalanan"
            val distStr = TripHistoryStore.formatDistance(trip.distanceM)
            val durStr = TripHistoryStore.formatDuration(trip.durationMs)
            leftCol.addView(TextView(this).apply {
                text = dateStr
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                setTextColor(COL_TEXT_PRIMARY)
            })
            leftCol.addView(TextView(this).apply {
                text = "$distStr · $durStr · ${trip.comfortLabel} · rem ${trip.harshBrakeCount}"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setTextColor(COL_TEXT_SECONDARY)
            })
            val chipLabels = trip.contextChips()
            if (chipLabels.isNotEmpty()) {
                val chipScroll = HorizontalScrollView(this).apply {
                    isHorizontalScrollBarEnabled = false
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(4) }
                }
                val chipRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                chipLabels.forEachIndexed { idx, label ->
                    if (idx > 0) chipRow.addView(spacerH(4))
                    val pillColor = when (label) {
                        "Tunnel Hold", "Auto-Pause" -> 0xFF2B210E.toInt()
                        "GPS Off" -> 0xFF1E293B.toInt()
                        else -> COL_ACCENT_BG
                    }
                    val txtColor = when (label) {
                        "Tunnel Hold", "Auto-Pause" -> 0xFFFDE68A.toInt()
                        "GPS Off" -> COL_TEXT_SECONDARY
                        else -> COL_ACCENT
                    }
                    chipRow.addView(TextView(this).apply {
                        text = label
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                        setTextColor(txtColor)
                        setPadding(dp(7), dp(2), dp(7), dp(2))
                        background = roundRect(pillColor, 6f)
                    })
                }
                chipScroll.addView(chipRow)
                leftCol.addView(chipScroll)
            }
            row.addView(leftCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

            val scoreColor = when {
                trip.score >= MotionConfig.SMOOTH_SCORE_EXCELLENT -> COL_SUCCESS
                trip.score >= MotionConfig.SMOOTH_SCORE_GOOD -> 0xFF4ADE80.toInt()
                trip.score >= MotionConfig.SMOOTH_SCORE_FAIR -> COL_WARNING
                else -> COL_DANGER
            }
            row.addView(TextView(this).apply {
                text = "${trip.score}"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                setTextColor(scoreColor)
                setPadding(dp(8), 0, dp(2), 0)
            })
            historyListContainer.addView(row)
        }

        if (items.size > 5) {
            setTextIfChanged(historyMoreText, "Menampilkan 5 terbaru dari ${items.size} perjalanan.")
            historyMoreText.visibility = View.VISIBLE
        } else {
            historyMoreText.visibility = View.GONE
        }
    }

    private fun showTripDetailDialog(trip: TripRecord, sdf: SimpleDateFormat) {
        val dateStr = if (trip.startTimeMs > 0L) sdf.format(Date(trip.startTimeMs)) else "Perjalanan"
        val presetName = MotionConfig.profileById(trip.presetUsed)?.label ?: "Kustom"
        val detail = String.format(
            Locale.getDefault(),
            "Skor: %d (%s)\nProfil: %s\nMode/Konteks: %s\nJarak: %s\nDurasi: %s\nKecepatan rata-rata: %.0f km/j (maks %.0f km/j)\n\nKejadian tercatat (%d):\n• Rem keras: %d\n• Akselerasi keras: %d\n• Belok tajam: %d",
            trip.score,
            trip.comfortLabel,
            presetName,
            trip.contextChips().joinToString(" · "),
            TripHistoryStore.formatDistance(trip.distanceM),
            TripHistoryStore.formatDuration(trip.durationMs),
            trip.avgSpeedKmh,
            trip.maxSpeedKmh,
            trip.totalEvents,
            trip.harshBrakeCount,
            trip.harshAccelCount,
            trip.sharpTurnCount
        )
        AlertDialog.Builder(this)
            .setTitle(dateStr)
            .setMessage(detail)
            .setPositiveButton("Tutup", null)
            .setNegativeButton("Hapus") { _, _ ->
                TripHistoryStore.deleteRecord(this, trip.id)
                refreshHistorySection()
                Toast.makeText(this, "Catatan perjalanan dihapus", Toast.LENGTH_SHORT).show()
            }
            .show()
    }

    private fun confirmClearHistory() {
        AlertDialog.Builder(this)
            .setTitle("Hapus semua riwayat perjalanan?")
            .setMessage("Semua catatan skor kehalusan lokal akan dihapus permanen.")
            .setPositiveButton("Hapus") { _, _ ->
                TripHistoryStore.clearAll(this)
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

    private fun optNonNullString(json: JSONObject, key: String, fallback: String = ""): String {
        return if (json.isNull(key)) fallback else json.optString(key, fallback)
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
                val tag = optNonNullString(json, "tag_name").trim()
                val htmlUrl = optNonNullString(
                    json,
                    "html_url",
                    "https://github.com/Yourhub-admin/TenangdiJalan/releases"
                )
                val notes = optNonNullString(json, "body").take(500).trim()
                var apkUrl = htmlUrl
                val assets = json.optJSONArray("assets")
                if (assets != null) {
                    for (i in 0 until assets.length()) {
                        val a = assets.optJSONObject(i) ?: continue
                        val name = optNonNullString(a, "name")
                        if (name.endsWith(".apk", ignoreCase = true)) {
                            apkUrl = optNonNullString(a, "browser_download_url", htmlUrl)
                            break
                        }
                    }
                }
                val safeDownloadUrl =
                    if (apkUrl.startsWith("https://") || apkUrl.startsWith("http://")) {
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
                                } catch (_: Throwable) {
                                }
                            }
                            .setNegativeButton("Nanti", null)
                            .show()
                    } else {
                        val label =
                            if (currentVersion != "unknown") "v$currentVersion" else tag.ifEmpty { "terbaru" }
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

    private fun makeCompactChip(
        label: String,
        horizontalPadDp: Int = 8,
        onClick: () -> Unit
    ): TextView {
        return TextView(this).apply {
            text = label
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setPadding(dp(horizontalPadDp), dp(10), dp(horizontalPadDp), dp(10))
            setTextColor(COL_TEXT_SECONDARY)
            background = roundRect(COL_CARD_SUBTLE, 11f, COL_BORDER, 1)
            tag = false
            setOnClickListener { onClick() }
        }
    }

    private fun styleChip(tv: TextView, selected: Boolean) {
        if (tv.tag == selected) return
        tv.tag = selected
        val bg = tv.background as? GradientDrawable
        if (selected) {
            tv.setTextColor(Color.WHITE)
            if (bg != null) {
                bg.setColor(COL_ACCENT_BG)
                bg.setStroke(dp(1), COL_ACCENT)
            } else {
                tv.background = roundRect(COL_ACCENT_BG, 9f, COL_ACCENT, 1)
            }
        } else {
            tv.setTextColor(COL_TEXT_SECONDARY)
            if (bg != null) {
                bg.setColor(COL_CARD_SUBTLE)
                bg.setStroke(dp(1), COL_BORDER)
            } else {
                tv.background = roundRect(COL_CARD_SUBTLE, 9f, COL_BORDER, 1)
            }
        }
    }

    private fun buildSliderRow(
        label: String,
        min: Int,
        max: Int,
        unit: String,
        onChange: (value: Int, fromUser: Boolean) -> Unit
    ): SliderWidgets {
        val wrapper = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titleTv = TextView(this).apply {
            text = label
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTextColor(COL_TEXT_PRIMARY)
        }
        val valueTv = TextView(this).apply {
            text = "$min$unit"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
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
        wrapper.addView(
            seekBar,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )
        return SliderWidgets(wrapper, seekBar, valueTv, titleTv)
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
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(COL_TEXT_PRIMARY)
        })
        textCol.addView(spacerV(2))
        textCol.addView(TextView(this).apply {
            text = subtitle
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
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
            setPadding(dp(14), dp(13), dp(14), dp(13))
            background = roundRect(COL_CARD_SUBTLE, 12f, COL_BORDER, 1)
            setOnClickListener { onClick() }
        }
        val left = TextView(this).apply {
            text = label
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            setTextColor(COL_TEXT_PRIMARY)
        }
        val right = TextView(this).apply {
            text = ""
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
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
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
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
            drawRect.set(
                1f,
                1f,
                (w - 1).coerceAtLeast(1).toFloat(),
                (h - 1).coerceAtLeast(1).toFloat()
            )
            clipPath.reset()
            clipPath.addRoundRect(drawRect, 10f * density, 10f * density, Path.Direction.CW)
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            if (width <= 0 || height <= 0) return
            canvas.save()
            canvas.clipPath(clipPath)
            canvas.drawBitmap(hueSatBitmap, null, drawRect, bitmapPaint)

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

    // --- Interactive Live Phone Mockup (paritas penuh Standar, Rintik, Dinamis & Edge Pill) ---
    private class LiveDotPreviewView(context: Context) : View(context) {
        private val density = resources.displayMetrics.density.coerceAtLeast(1f)
        private val choreographer = Choreographer.getInstance()
        private var loopRunning = false
        private var lastFrameNanos = 0L

        private var activeSettings: MotionConfig.MotionSettings? = null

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
        private var lastPattern = ""
        private var lastMetricKey = ""
        private var lastAppliedSizePct = -1
        private var tilePoints: List<RaindropLayout.DropPoint> = emptyList()
        private var standardAnchors: List<StandardLayout.AnchorDot> = emptyList()
        private var tileW = 100f
        private var tileH = 100f
        private var simDensity = 1f
        private var innerGrowBandPx = 8f
        private var sterileCornerRadius = 10f

        private val standardState = StandardSpringState()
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
        private var lastSimSpeed = -1
        private var lastSimSpeedText = "42"

        private val frameCallback: Choreographer.FrameCallback =
            object : Choreographer.FrameCallback {
                override fun doFrame(nanos: Long) {
                    if (!loopRunning) return
                    stepSimulation(nanos)
                    if (loopRunning) {
                        choreographer.postFrameCallback(this)
                    }
                }
            }

        fun applyState(s: MotionConfig.MotionSettings) {
            activeSettings = s
            if (lastPattern != s.pattern) {
                lastPattern = s.pattern
                globalExtrude.reset()
                rintikEngine.resetExtrudes()
                standardState.reset()
            }
            if (cachedDensityMode != s.density) {
                cachedDensityMode = s.density
                tilePoints = RaindropLayout.generateTile(s.density)
            }
            if (!s.extrudeEnabled) {
                globalExtrude.reset()
                rintikEngine.resetExtrudes()
                standardState.resetExtrude()
            }
            if (lastAppliedSizePct != s.size) {
                lastAppliedSizePct = s.size
                rintikEngine.updateSizeScale(s.size / 100f)
            }
            rebuildMetricsIfNeeded()
            startLoop()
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
            bezelRect.set(
                pad,
                pad,
                (w - pad).coerceAtLeast(pad + 1f),
                (h - pad).coerceAtLeast(pad + 1f)
            )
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

            val metricKey =
                "${w.roundToInt()}_${h.roundToInt()}_${s.pattern}_${s.areaMode}_${s.density}_${s.spreadPercent}_${s.size}"
            if (metricKey == lastMetricKey) return
            lastMetricKey = metricKey

            simDensity = (w / 360f).coerceAtLeast(0.18f)
            tileW = RaindropLayout.TILE_W_DP * simDensity
            tileH = RaindropLayout.TILE_H_DP * simDensity

            val sizeScale = (s.size / 100f).coerceIn(0.4f, MotionConfig.maxSizeScale())

            if (s.pattern == MotionConfig.PATTERN_STANDARD) {
                standardAnchors = StandardLayout.buildAnchors(
                    frameLeft = screenRect.left,
                    frameTop = screenRect.top,
                    frameRight = screenRect.right,
                    frameBottom = screenRect.bottom,
                    isLandscape = false,
                    areaMode = s.areaMode,
                    densityMode = s.density,
                    spreadPercent = s.spreadPercent,
                    sizeScale = sizeScale,
                    pxPerDp = simDensity,
                    topExtraInsetPx = 10f * density,
                    bottomExtraInsetPx = 2f * density
                )
            }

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
            sterileCornerRadius =
                minOf(12f * density, minOf(sterileRect.width(), sterileRect.height()) * 0.35f)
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

            when (s.pattern) {
                MotionConfig.PATTERN_STANDARD -> {
                    val targetCalm = if (energy > 0.05f || isDragging || demoRemainingSec > 0f) {
                        1.0f
                    } else {
                        0.90f
                    }
                    val safeDt = dtSec.coerceIn(0.001f, 0.05f)
                    standardState.velX = velX
                    standardState.velY = velY
                    standardState.energy = energy.coerceIn(0f, 1f)
                    standardState.timeSec += safeDt
                    if (!standardState.timeSec.isFinite() || standardState.timeSec > 86_400f) {
                        standardState.timeSec %= 86_400f
                    }
                    standardState.pulsePhase += safeDt * 2.15f
                    if (standardState.pulsePhase > 628.3185f) {
                        standardState.pulsePhase %= 6.283185f
                    }
                    val calmBlend = (1f - kotlin.math.exp(-safeDt * 4.5f)).coerceIn(0f, 1f)
                    standardState.calmDimFactor += (targetCalm - standardState.calmDimFactor) * calmBlend
                    standardState.wrapFadeAlpha = 1f
                    standardState.isWrapping = false

                    SmoothExtrudeRenderer.update(
                        state = standardState.extrudeState,
                        dxPx = dxPx,
                        dyPx = dyPx,
                        vxPx = velX,
                        vyPx = velY,
                        dtSec = safeDt,
                        density = simDensity,
                        enabled = s.extrudeEnabled,
                        mode = s.extrudeMode,
                        style = s.extrudeStyle,
                        intensityPercent = s.extrudeIntensity,
                        lengthPercent = s.extrudeLength,
                        thicknessPercent = s.extrudeThickness
                    )
                    val settled = !isDragging &&
                        demoRemainingSec <= 0f &&
                        abs(velX) < 1f && abs(velY) < 1f &&
                        energy < 0.01f &&
                        !standardState.extrudeState.hasRenderablePath &&
                        abs(standardState.calmDimFactor - targetCalm) < 0.01f
                    if (settled) {
                        standardState.calmDimFactor = targetCalm
                        stopLoop()
                    }
                }
                MotionConfig.PATTERN_RAINDROP -> {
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
                }
                else -> {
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

            val baseAlpha = (s.opacity / 100f * 255f).roundToInt().coerceIn(0, 255)
            val effectiveDotColor = MotionConfig.resolveEffectiveDotColor(context, s)
            val r = Color.red(effectiveDotColor)
            val g = Color.green(effectiveDotColor)
            val b = Color.blue(effectiveDotColor)
            val isDarkDot = Color.luminance(effectiveDotColor) < 0.35f
            val haloRgb = if (isDarkDot) 255 else 0
            val dualContrast = s.dualContrastHalo
            val sizeScale = (s.size / 100f).coerceIn(0.4f, MotionConfig.maxSizeScale())
            val effScale = MotionConfig.effectiveScale(sizeScale)

            if (s.pattern == MotionConfig.PATTERN_STANDARD) {
                sterileGuidePaint.color = if (s.previewDark) 0x26FFFFFF else 0x220F172A
                canvas.drawPath(sterilePath, sterileGuidePaint)

                canvas.save()
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    canvas.clipOutPath(sterilePath)
                } else {
                    @Suppress("DEPRECATION")
                    canvas.clipPath(sterilePath, Region.Op.DIFFERENCE)
                }

                val basePx = StandardLayout.BASE_DOT_DP * simDensity * effScale
                val shapeReach = if (s.shape == MotionConfig.SHAPE_CIRCLE) 1.0f else 1.24f
                val wideBlend = ((s.spreadPercent - 65f) / 30f).coerceIn(0f, 1f)
                val innerLeft = sterileRect.left + sterileCornerRadius
                val innerRight = sterileRect.right - sterileCornerRadius
                val innerTop = sterileRect.top + sterileCornerRadius
                val innerBottom = sterileRect.bottom - sterileCornerRadius
                val hasInnerReject = innerLeft < innerRight && innerTop < innerBottom

                val wrapPad = maxOf(basePx * 2.2f, 10f * simDensity)
                val spanW = (screenRect.width() + wrapPad * 2f).coerceAtLeast(1f)
                val spanH = (screenRect.height() + wrapPad * 2f).coerceAtLeast(1f)
                val anchorBaseRadius = basePx + 0.55f * simDensity * standardState.energy
                val dampedThickPct = MotionConfig.dampedExtrudeThickness(
                    s.extrudeThickness.toFloat(),
                    sizeScale
                ).roundToInt().coerceIn(MotionConfig.MIN_EXTRUDE_THICKNESS, MotionConfig.MAX_EXTRUDE_THICKNESS)

                for (i in standardAnchors.indices) {
                    val a = standardAnchors[i]
                    val relX = (a.homeX - screenRect.left) + scrollX * a.depthScale + wrapPad
                    val relY = (a.homeY - screenRect.top) + scrollY * a.depthScale + wrapPad
                    val anchorDx = screenRect.left - wrapPad + previewWrapModulo(relX, spanW)
                    val anchorDy = screenRect.top - wrapPad + previewWrapModulo(relY, spanH)

                    val dx: Float
                    val dy: Float
                    val baseRad: Float
                    val alphaMult: Float
                    val extrudeRatio: Float

                    if (a.isPrimary) {
                        dx = anchorDx
                        dy = anchorDy
                        baseRad = (basePx * a.sizeFactor + 0.55f * simDensity * standardState.energy) *
                            standardState.pulseScale()
                        alphaMult = 1f
                        extrudeRatio = StandardLayout.ANCHOR_EXTRUDE_THICKNESS_RATIO
                    } else {
                        val satFrame = StandardLayout.computeLocalSatelliteFrame(
                            anchorRadiusPx = anchorBaseRadius,
                            timeSec = standardState.timeSec,
                            seed = a.seed
                        )
                        dx = anchorDx + satFrame.offsetX
                        dy = anchorDy + satFrame.offsetY
                        baseRad = (basePx * a.sizeFactor * satFrame.radiusScale)
                            .coerceAtMost(anchorBaseRadius * StandardLayout.SATELLITE_MAX_RADIUS_RATIO)
                        alphaMult = satFrame.alpha
                        extrudeRatio = StandardLayout.SATELLITE_MICRO_EXTRUDE_RATIO
                    }

                    if (hasInnerReject &&
                        dx > innerLeft && dx < innerRight &&
                        dy > innerTop && dy < innerBottom
                    ) {
                        continue
                    }

                    val sdf = distanceToSterile(dx, dy)
                    if (sdf <= 0f) continue
                    val growDist = maxOf(innerGrowBandPx, baseRad * shapeReach * 1.15f)
                    val tInner = (sdf / growDist).coerceIn(0f, 1f)
                    val innerSmooth = tInner * tInner * (3f - 2f * tInner)
                    val innerFit = (sdf / (baseRad * shapeReach)).coerceIn(0f, 1f)

                    val outerDist = minOf(dx - screenRect.left, screenRect.right - dx, dy - screenRect.top, screenRect.bottom - dy)
                    if (outerDist <= 0f) continue
                    val outerGrow = maxOf(8f * simDensity, baseRad * shapeReach * 1.45f)
                    val tOuter = (outerDist / outerGrow).coerceIn(0f, 1f)
                    val outerSmooth = tOuter * tOuter * (3f - 2f * tOuter)

                    val sc = minOf(innerSmooth, innerFit, outerSmooth)
                    if (sc <= 0.04f) continue
                    val rad = baseRad * sc
                    if (rad < 0.35f * simDensity) continue

                    val narrowAlpha = if (sc < 0.35f) sc / 0.35f else 1f
                    val edgeSmooth = minOf(innerSmooth, outerSmooth)
                    val edgeAlpha = narrowAlpha + (edgeSmooth - narrowAlpha) * wideBlend
                    val aInt = (baseAlpha * a.alphaFactor * standardState.calmDimFactor * alphaMult * edgeAlpha)
                        .roundToInt()
                        .coerceIn(0, 255)
                    if (aInt < 4) continue
                    val localRot = if (s.shape == MotionConfig.SHAPE_CIRCLE) 0f else {
                        rotDeg + (a.seed % 360) * 0.25f
                    }

                    if (s.extrudeEnabled && standardState.extrudeState.hasRenderablePath) {
                        val dScale = a.depthScale.coerceAtLeast(0.2f)
                        val modeThickPct = (dampedThickPct * extrudeRatio)
                            .roundToInt()
                            .coerceIn(10, MotionConfig.MAX_EXTRUDE_THICKNESS)
                        canvas.save()
                        canvas.translate(dx, dy)
                        if (dScale != 1f) canvas.scale(dScale, dScale)
                        SmoothExtrudeRenderer.draw(
                            canvas, trailPaint, standardState.extrudeState, s.shape, shapePath, shapeRect,
                            0f, 0f, rad / dScale, effectiveDotColor, aInt, alphaMult, localRot, simDensity,
                            true, s.extrudeStyle, s.extrudeIntensity, modeThickPct,
                            compactLayers = true
                        )
                        canvas.restore()
                    }
                    drawPreviewDot(canvas, s.shape, dx, dy, rad, aInt, r, g, b, haloRgb, localRot, dualContrast)
                }
                canvas.restore()
            } else {
                sterileGuidePaint.color = if (s.previewDark) 0x26FFFFFF else 0x220F172A
                canvas.drawPath(sterilePath, sterileGuidePaint)

                canvas.save()
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    canvas.clipOutPath(sterilePath)
                } else {
                    @Suppress("DEPRECATION")
                    canvas.clipPath(sterilePath, Region.Op.DIFFERENCE)
                }

                val basePx = RaindropLayout.BASE_DOT_DP * simDensity * effScale
                val shapeReach = if (s.shape == MotionConfig.SHAPE_CIRCLE) 1.0f else 1.24f
                val wideBlend = ((s.spreadPercent - 65f) / 30f).coerceIn(0f, 1f)

                val innerLeft = sterileRect.left + sterileCornerRadius
                val innerRight = sterileRect.right - sterileCornerRadius
                val innerTop = sterileRect.top + sterileCornerRadius
                val innerBottom = sterileRect.bottom - sterileCornerRadius
                val hasInnerReject = innerLeft < innerRight && innerTop < innerBottom

                if (s.pattern == MotionConfig.PATTERN_RAINDROP) {
                    val boost = 1.1f * simDensity * energy * effScale.coerceAtMost(1.6f)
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
                            if (hasInnerReject &&
                                dx > innerLeft && dx < innerRight &&
                                dy > innerTop && dy < innerBottom
                            ) {
                                continue
                            }
                            val sdf = distanceToSterile(dx, dy)
                            if (sdf <= 0f) continue
                            val radBefore = memberR * lifeS
                            val growDist = maxOf(innerGrowBandPx, radBefore * shapeReach * 1.15f)
                            val t = (sdf / growDist).coerceIn(0f, 1f)
                            val smoothScale = t * t * (3f - 2f * t)
                            val sc = minOf(
                                smoothScale,
                                (sdf / (radBefore * shapeReach)).coerceIn(0f, 1f)
                            )
                            if (sc <= 0.04f) continue
                            val rad = radBefore * sc
                            if (rad < 0.35f * simDensity) continue
                            val narrowAlpha = if (sc < 0.35f) sc / 0.35f else 1f
                            val edgeAlpha = narrowAlpha + (smoothScale - narrowAlpha) * wideBlend
                            val aInt = (baseAlpha * m.alphaWeight * lifeA * rintikEngine.calmDimFactor * edgeAlpha)
                                .roundToInt()
                                .coerceIn(0, 255)
                            if (aInt < 4) continue
                            val localRot = if (s.shape == MotionConfig.SHAPE_CIRCLE) 0f else {
                                rotDeg + (m.seed % 360) * 0.25f
                            }

                            SmoothExtrudeRenderer.draw(
                                canvas, trailPaint, rintikEngine.extrudeState, s.shape, shapePath, shapeRect,
                                dx, dy, rad, effectiveDotColor, aInt, lifeA, localRot, simDensity,
                                s.extrudeEnabled, s.extrudeStyle, s.extrudeIntensity, s.extrudeThickness,
                                compactLayers = true
                            )
                            drawPreviewDot(canvas, s.shape, dx, dy, rad, aInt, r, g, b, haloRgb, localRot, dualContrast)
                        }
                    }
                } else {
                    val bleedMargin = 20f * simDensity * effScale.coerceAtMost(2.5f)
                    val baseX = screenRect.left - bleedMargin + previewWrapModulo(scrollX, tileW) - tileW
                    val baseY = screenRect.top - bleedMargin + previewWrapModulo(scrollY, tileH) - tileH
                    val boost = 1.4f * simDensity * energy * effScale.coerceAtMost(1.8f)
                    var ty = 0
                    while (baseY + ty * tileH <= screenRect.bottom + bleedMargin + tileH) {
                        val tileY = baseY + ty * tileH
                        var tx = 0
                        while (baseX + tx * tileW <= screenRect.right + bleedMargin + tileW) {
                            val tileX = baseX + tx * tileW
                            for (i in tilePoints.indices) {
                                val p = tilePoints[i]
                                val dx = tileX + p.u * tileW + 2.4f * simDensity * sin(dynamicPhase * 0.85f + p.seed * 1.13f)
                                val dy = tileY + p.v * tileH + 2.4f * simDensity * cos(dynamicPhase * 0.8f + p.seed * 1.47f)
                                if (dx < screenRect.left - bleedMargin || dx > screenRect.right + bleedMargin ||
                                    dy < screenRect.top - bleedMargin || dy > screenRect.bottom + bleedMargin
                                ) {
                                    continue
                                }
                                if (hasInnerReject &&
                                    dx > innerLeft && dx < innerRight &&
                                    dy > innerTop && dy < innerBottom
                                ) {
                                    continue
                                }
                                val sdf = distanceToSterile(dx, dy)
                                if (sdf <= 0f) continue
                                val dynScale = 0.90f + 0.20f * sin(dynamicPhase + p.seed * 1.37f)
                                val fullR = basePx * p.sizeFactor * dynScale + boost
                                val growDist = maxOf(innerGrowBandPx, fullR * shapeReach * 1.15f)
                                val t = (sdf / growDist).coerceIn(0f, 1f)
                                val smoothScale = t * t * (3f - 2f * t)

                                val outerDist = minOf(dx - screenRect.left, screenRect.right - dx, dy - screenRect.top, screenRect.bottom - dy)
                                if (outerDist <= 0f) continue
                                val outerGrow = maxOf(8f * simDensity, fullR * shapeReach * 1.45f)
                                val tOuter = (outerDist / outerGrow).coerceIn(0f, 1f)
                                val outerSmooth = tOuter * tOuter * (3f - 2f * tOuter)

                                val sc = minOf(
                                    smoothScale,
                                    (sdf / (fullR * shapeReach)).coerceIn(0f, 1f),
                                    outerSmooth
                                )
                                if (sc <= 0.04f) continue
                                val rad = fullR * sc
                                if (rad < 0.35f * simDensity) continue
                                val narrowAlpha = if (sc < 0.35f) sc / 0.35f else 1f
                                val edgeSmooth = minOf(smoothScale, outerSmooth)
                                val edgeAlpha = narrowAlpha + (edgeSmooth - narrowAlpha) * wideBlend
                                val aInt = (baseAlpha * p.alphaFactor * edgeAlpha).roundToInt().coerceIn(0, 255)
                                if (aInt < 4) continue
                                val localRot = if (s.shape == MotionConfig.SHAPE_CIRCLE) 0f else {
                                    rotDeg + (p.seed % 360) * 0.25f + p.seed * 6f
                                }

                                SmoothExtrudeRenderer.draw(
                                    canvas, trailPaint, globalExtrude, s.shape, shapePath, shapeRect,
                                    dx, dy, rad, effectiveDotColor, aInt, 1f, localRot, simDensity,
                                    s.extrudeEnabled, s.extrudeStyle, s.extrudeIntensity, s.extrudeThickness,
                                    compactLayers = true
                                )
                                drawPreviewDot(canvas, s.shape, dx, dy, rad, aInt, r, g, b, haloRgb, localRot, dualContrast)
                            }
                            tx++
                        }
                        ty++
                    }
                }
                canvas.restore()
            }

            val islandW = 28f * density
            val islandH = 5.5f * density
            val ix = screenRect.centerX() - islandW * 0.5f
            val iy = screenRect.top + 5f * density
            canvas.drawRoundRect(ix, iy, ix + islandW, iy + islandH, islandH, islandH, notchPaint)

            // Selaras Opsi A: tampilkan Edge Speed Pill di preview saat GPS Master & Edge Pill aktif
            if (s.effectiveEdgePill) {
                val scale = s.edgePillSize / 100f
                val pw = 44f * simDensity * scale * 1.45f
                val ph = 42f * simDensity * scale * 1.45f
                val marginX = 4f * density
                val px = if (s.edgePillSide == MotionConfig.EDGE_PILL_LEFT) {
                    screenRect.left + marginX
                } else {
                    screenRect.right - marginX - pw
                }
                val rawPy = screenRect.top + screenRect.height() * (s.edgePillYPercent / 100f)
                val py = rawPy.coerceIn(
                    screenRect.top + 12f * density,
                    (screenRect.bottom - ph - 4f * density).coerceAtLeast(screenRect.top + 12f * density)
                )
                val alphaFactor = (s.edgePillOpacity / 100f).coerceIn(0.2f, 1f)
                val pillTextColor = if (isDarkDot) Color.WHITE else s.dotColor

                pillRect.set(px, py, px + pw, py + ph)
                val corner = 14f * simDensity * scale * 1.45f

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
                if (simSpeed != lastSimSpeed) {
                    lastSimSpeed = simSpeed
                    lastSimSpeedText = simSpeed.toString()
                }
                canvas.drawText(lastSimSpeedText, pillRect.centerX(), pillRect.top + ph * 0.50f, pillTextPaint)
                canvas.drawText("km/j", pillRect.centerX(), pillRect.top + ph * 0.78f, pillUnitPaint)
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
            rot: Float,
            dualContrast: Boolean = false
        ) {
            val haloAlphaFactor = if (dualContrast) 0.44f else 0.22f
            val haloAlphaCap = if (dualContrast) 190 else 120
            val haloPad = (if (dualContrast) 1.25f else 0.7f) * simDensity
            haloPaint.color = Color.argb(
                (alphaInt * haloAlphaFactor).roundToInt().coerceIn(0, haloAlphaCap),
                haloRgb,
                haloRgb,
                haloRgb
            )
            dotPaint.color = Color.argb(alphaInt, r, g, b)
            if (shapeMode == MotionConfig.SHAPE_CIRCLE) {
                canvas.drawCircle(px, py, radius + haloPad, haloPaint)
                canvas.drawCircle(px, py, radius, dotPaint)
            } else {
                canvas.save()
                canvas.translate(px, py)
                canvas.rotate(rot)
                ShapeRenderer.buildShapePath(shapeMode, radius + haloPad, shapePath, shapeRect)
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
                    startLoop()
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
