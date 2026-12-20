package com.tenangjalan

import android.Manifest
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
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Space
import android.widget.Switch
import android.widget.TextView
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

internal class SmoothExtrudeState {
    companion object {
        const val MAX_SAMPLES = 48
        const val LAYER_COUNT = 6
    }

    // Indeks 0 adalah titik histori terbaru di belakang posisi dot sekarang (0f, 0f)
    val offX = FloatArray(MAX_SAMPLES)
    val offY = FloatArray(MAX_SAMPLES)
    val ageSec = FloatArray(MAX_SAMPLES)
    var sampleCount: Int = 0
    var timeSincePushSec: Float = 0f

    var lastMoveDirX: Float = 0f
    var lastMoveDirY: Float = 0f

    var smoothVx: Float = 0f
    var smoothVy: Float = 0f
    var velocityInitialized: Boolean = false
    var energy: Float = 0f

    // 6 layer Path dibangun sekali per frame lalu dipakai ulang untuk semua dot di layar
    val layerPaths = Array(LAYER_COUNT) { Path() }
    var hasRenderablePath: Boolean = false
    var effectiveTailLenPx: Float = 0f

    fun reset() {
        sampleCount = 0
        timeSincePushSec = 0f
        lastMoveDirX = 0f
        lastMoveDirY = 0f
        smoothVx = 0f
        smoothVy = 0f
        velocityInitialized = false
        energy = 0f
        hasRenderablePath = false
        effectiveTailLenPx = 0f
        for (i in 0 until LAYER_COUNT) layerPaths[i].reset()
    }
}

// Engine path-tracing ribbon tipis (shared internal untuk MainActivity & MotionOverlayService)
internal object SmoothExtrudeRenderer {
    private val LEN_FRACS = floatArrayOf(1.00f, 0.82f, 0.64f, 0.46f, 0.30f, 0.16f)
    private val WIDTH_FRACS = floatArrayOf(0.22f, 0.36f, 0.50f, 0.66f, 0.82f, 1.00f)
    private val TARGET_CUM_ALPHA = floatArrayOf(0.12f, 0.26f, 0.42f, 0.60f, 0.80f, 1.00f)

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
        intensityPercent: Int
    ) {
        if (!enabled) {
            state.reset()
            return
        }

        val dt = dtSec.coerceIn(0.001f, 0.05f)
        val safeDensity = density.coerceAtLeast(0.08f)
        val intensity = intensityPercent.coerceIn(
            MotionOverlayService.MIN_EXTRUDE_INTENSITY,
            MotionOverlayService.MAX_EXTRUDE_INTENSITY
        ) / 100f

        // Jangka histori sedikit lebih panjang di intensitas tinggi agar gerak pelan tetap terbaca
        val maxAgeSec = 0.34f + 0.20f * intensity

        val speed = hypot(vxPx, vyPx)
        if (!state.velocityInitialized) {
            state.smoothVx = vxPx
            state.smoothVy = vyPx
            state.velocityInitialized = true
        }

        val dvx = vxPx - state.smoothVx
        val dvy = vyPx - state.smoothVy
        val impulseMag = hypot(dvx, dvy)

        // Memori baseline ~385 ms agar akselerasi/rem lembut tetap tertangkap
        val baselineAlpha = 1f - exp(-dt * 2.6f)
        state.smoothVx += dvx * baselineAlpha
        state.smoothVy += dvy * baselineAlpha

        val rawEnergy = if (mode == MotionOverlayService.EXTRUDE_MODE_SPEED) {
            val thresholdPx = 8f * safeDensity
            val maxSpeedPx = 170f * safeDensity
            ((speed - thresholdPx) / (maxSpeedPx - thresholdPx)).coerceIn(0f, 1f)
        } else {
            val impulseThresholdPx = 9f * safeDensity
            val impulseMaxPx = 110f * safeDensity
            ((impulseMag - impulseThresholdPx) / (impulseMaxPx - impulseThresholdPx)).coerceIn(0f, 1f)
        }

        val targetEnergy = if (rawEnergy > 0f) rawEnergy.pow(0.68f) else 0f
        val attackRate = if (mode == MotionOverlayService.EXTRUDE_MODE_IMPULSE) 14f else 11f
        val releaseRate = if (mode == MotionOverlayService.EXTRUDE_MODE_IMPULSE) 5.8f else 5.0f
        val rate = if (targetEnergy > state.energy) attackRate else releaseRate

        val smooth = 1f - exp(-dt * rate)
        state.energy += (targetEnergy - state.energy) * smooth
        if (state.energy < 0.008f) state.energy = 0f

        // 1. Geser semua titik histori mengikuti kebalikan gerak dot frame ini (tanpa snap/flip)
        for (i in 0 until state.sampleCount) {
            state.offX[i] -= dxPx
            state.offY[i] -= dyPx
            state.ageSec[i] += dt
        }
        state.timeSincePushSec += dt

        // 2. Rekam titik baru berbasis jarak/waktu/tikungan (>35 derajat langsung kunci apex)
        val frameDist = hypot(dxPx, dyPx)
        if (frameDist > 0.05f * safeDensity) {
            val nx = dxPx / frameDist
            val ny = dyPx / frameDist
            val turned = (state.lastMoveDirX != 0f || state.lastMoveDirY != 0f) &&
                (state.lastMoveDirX * nx + state.lastMoveDirY * ny < 0.82f)
            state.lastMoveDirX = nx
            state.lastMoveDirY = ny

            val distToPrev = if (state.sampleCount > 0) {
                hypot(-dxPx - state.offX[0], -dyPx - state.offY[0])
            } else {
                Float.MAX_VALUE
            }
            val shouldPush = state.sampleCount == 0 ||
                turned ||
                distToPrev >= 1.6f * safeDensity ||
                state.timeSincePushSec >= 0.016f

            if (shouldPush) {
                val upper = minOf(state.sampleCount, SmoothExtrudeState.MAX_SAMPLES - 1)
                for (i in upper downTo 1) {
                    state.offX[i] = state.offX[i - 1]
                    state.offY[i] = state.offY[i - 1]
                    state.ageSec[i] = state.ageSec[i - 1]
                }
                state.offX[0] = -dxPx
                state.offY[0] = -dyPx
                state.ageSec[0] = dt
                if (state.sampleCount < SmoothExtrudeState.MAX_SAMPLES) {
                    state.sampleCount++
                }
                state.timeSincePushSec = 0f
            }
        }

        // 3. Pangkas histori kadaluarsa (sisakan 1 node melewati maxAgeSec agar interpolasi halus)
        while (state.sampleCount > 0 && state.ageSec[state.sampleCount - 1] > maxAgeSec) {
            if (state.sampleCount >= 2 && state.ageSec[state.sampleCount - 2] <= maxAgeSec) break
            state.sampleCount--
        }
        if (state.sampleCount == 1 && state.ageSec[0] > maxAgeSec) {
            state.sampleCount = 0
        }

        if (state.sampleCount == 0 || state.energy <= 0.008f) {
            state.hasRenderablePath = false
            state.effectiveTailLenPx = 0f
            return
        }

        // 4. Hitung total panjang lintasan valid sampai maxAgeSec
        var totalArcLen = 0f
        var px = 0f
        var py = 0f
        var pa = 0f
        for (i in 0 until state.sampleCount) {
            val rawX = state.offX[i]
            val rawY = state.offY[i]
            val rawA = state.ageSec[i]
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

        val maxTailPx = (48f * safeDensity) * (0.36f + 0.64f * intensity)
        val effectiveLen = minOf(totalArcLen, maxTailPx) * state.energy.pow(0.40f)
        if (effectiveLen <= 0.5f * safeDensity) {
            state.hasRenderablePath = false
            state.effectiveTailLenPx = 0f
            return
        }

        // 5. Bangun 6 layer Path sekali per frame (dari ujung terpanjang ke pangkal terdekat)
        for (k in 0 until SmoothExtrudeState.LAYER_COUNT) {
            buildTrimmedPath(
                path = state.layerPaths[k],
                state = state,
                maxAgeSec = maxAgeSec,
                targetLenPx = effectiveLen * LEN_FRACS[k]
            )
        }
        state.effectiveTailLenPx = effectiveLen
        state.hasRenderablePath = true
    }

    private fun buildTrimmedPath(
        path: Path,
        state: SmoothExtrudeState,
        maxAgeSec: Float,
        targetLenPx: Float
    ) {
        path.reset()
        if (targetLenPx <= 0.05f || state.sampleCount == 0) return

        path.moveTo(0f, 0f)
        var px = 0f
        var py = 0f
        var pa = 0f
        var accLen = 0f

        for (i in 0 until state.sampleCount) {
            val rawX = state.offX[i]
            val rawY = state.offY[i]
            val rawA = state.ageSec[i]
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
            if (segLen > 0.0001f) {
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

    fun draw(
        canvas: Canvas,
        paint: Paint,
        state: SmoothExtrudeState,
        dotX: Float,
        dotY: Float,
        dotRadiusPx: Float,
        dotColorRgb: Int,
        dotAlphaInt: Int,
        dotLifeAlpha: Float,
        density: Float,
        enabled: Boolean,
        intensityPercent: Int
    ) {
        if (!enabled || !state.hasRenderablePath || state.energy <= 0.008f || dotAlphaInt < 3) return

        val safeDensity = density.coerceAtLeast(0.08f)
        val intensity = intensityPercent.coerceIn(
            MotionOverlayService.MIN_EXTRUDE_INTENSITY,
            MotionOverlayService.MAX_EXTRUDE_INTENSITY
        ) / 100f

        val life = dotLifeAlpha.coerceIn(0f, 1f)
        val fasterFade = life * life

        val dotAlphaNorm = (dotAlphaInt / 255f).coerceIn(0f, 1f)
        val maxBaseRatio = 0.24f + 0.54f * intensity
        val targetHeadAlpha = (dotAlphaNorm * maxBaseRatio * state.energy.pow(0.85f) * fasterFade)
            .coerceIn(0f, dotAlphaNorm * 0.80f)
        if (targetHeadAlpha < 0.01f) return

        // Ramping & presisi: total lebar stroke 42%-64% radius (~21%-32% diameter dot)
        val headWidthPx = minOf(
            dotRadiusPx * 0.72f,
            maxOf(dotRadiusPx * (0.42f + 0.22f * intensity), 0.45f * safeDensity)
        )

        val r = Color.red(dotColorRgb)
        val g = Color.green(dotColorRgb)
        val b = Color.blue(dotColorRgb)

        paint.shader = null
        paint.style = Paint.Style.STROKE
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeJoin = Paint.Join.ROUND

        canvas.save()
        canvas.translate(dotX, dotY)

        var cumAlpha = 0f
        for (k in 0 until SmoothExtrudeState.LAYER_COUNT) {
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
        MotionPreset(MotionOverlayService.PRESET_SMOOTH, "Halus", opacity = 45, size = 80, sensitivity = 70),
        MotionPreset(MotionOverlayService.PRESET_BALANCED, "Seimbang", opacity = 68, size = 100, sensitivity = 100),
        MotionPreset(MotionOverlayService.PRESET_RESPONSIVE, "Responsif", opacity = 85, size = 130, sensitivity = 140)
    )

    private val patternOptions = listOf(
        MotionOverlayService.PATTERN_REGULAR to "Regular",
        MotionOverlayService.PATTERN_DYNAMIC to "Dynamic",
        MotionOverlayService.PATTERN_RAINDROP to "Rintik"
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

    private val spreadOptions = listOf(
        MotionOverlayService.SIDE_COUNT_ONE to "Tipis",
        MotionOverlayService.SIDE_COUNT_TWO to "Sedang",
        MotionOverlayService.SIDE_COUNT_AUTO to "Lebar"
    )

    private val shapeOptions = listOf(
        MotionOverlayService.SHAPE_CIRCLE to "Bulat",
        MotionOverlayService.SHAPE_SQUARE to "Kotak",
        MotionOverlayService.SHAPE_TRIANGLE to "Segitiga",
        MotionOverlayService.SHAPE_DIAMOND to "Wajik",
        MotionOverlayService.SHAPE_STAR to "Bintang"
    )

    private val extrudeModeOptions = listOf(
        MotionOverlayService.EXTRUDE_MODE_IMPULSE to "Impuls (Gas/Rem)",
        MotionOverlayService.EXTRUDE_MODE_SPEED to "Kecepatan"
    )

    private val swatchOptions = listOf(
        "Putih" to Color.WHITE,
        "Biru" to Color.parseColor("#2F80ED"),
        "Emas" to Color.parseColor("#F2C94C"),
        "Hijau" to Color.parseColor("#34C759"),
        "Gelap" to Color.parseColor("#111318")
    )

    private var selectedColor = Color.WHITE
    private var dotOpacity = 68
    private var dotSize = 100
    private var dotSensitivity = 100
    private var selectedPreset = MotionOverlayService.PRESET_BALANCED
    private var selectedPattern = MotionOverlayService.PATTERN_RAINDROP
    private var selectedAreaMode = MotionOverlayService.AREA_NO_TOP
    private var selectedDensity = MotionOverlayService.DENSITY_NORMAL
    private var selectedSpreadMode = MotionOverlayService.SIDE_COUNT_TWO
    private var selectedShape = MotionOverlayService.SHAPE_CIRCLE
    private var extrudeEnabled = false
    private var extrudeMode = MotionOverlayService.EXTRUDE_MODE_IMPULSE
    private var extrudeIntensity = 60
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
    private lateinit var extrudeSwitch: Switch
    private lateinit var extrudeControls: LinearLayout
    private lateinit var extrudeIntensitySeekBar: SeekBar

    private val swatchRings = mutableListOf<Pair<Int, View>>()
    private val presetButtons = mutableListOf<Pair<String, TextView>>()
    private val patternButtons = mutableListOf<Pair<String, TextView>>()
    private val areaButtons = mutableListOf<Pair<String, TextView>>()
    private val densityButtons = mutableListOf<Pair<String, TextView>>()
    private val spreadButtons = mutableListOf<Pair<String, TextView>>()
    private val shapeButtons = mutableListOf<Pair<String, TextView>>()
    private val extrudeModeButtons = mutableListOf<Pair<String, TextView>>()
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

        content.addView(Space(this), LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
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
        updateSpreadHighlights()
        updateShapeHighlights()
        updateExtrudeHighlights()
        updateExtrudeControlsEnabled()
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
        previewView.setHostActive(true)
    }

    override fun onPause() {
        super.onPause()
        stopSpeedUpdates()
        previewView.setHostActive(false)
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
            val top: Int; val bottom: Int; val left: Int; val right: Int
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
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
        header.addView(TDotLogoView(this), LinearLayout.LayoutParams(dp(44f), dp(44f)))

        val textCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14f), 0, 0, 0)
        }
        textCol.addView(TextView(this).apply {
            text = "TenangdiJalan"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f)
            setTextColor(Color.WHITE)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            letterSpacing = -0.02f
        })
        textCol.addView(TextView(this).apply {
            text = "Motion cues adaptif untuk perjalanan"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(Color.argb(150, 226, 234, 246))
        })
        header.addView(textCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        return header
    }

    private fun buildStatusCard(): LinearLayout {
        val card = glassCard(18f)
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
        val card = glassCard(16f)
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val leftCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        leftCol.addView(TextView(this).apply {
            text = "KECEPATAN SAAT INI"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTextColor(Color.argb(135, 220, 230, 245))
            letterSpacing = 0.09f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        })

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
        valueRow.addView(speedValueText)
        valueRow.addView(TextView(this).apply {
            text = " km/h"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTextColor(Color.argb(165, 220, 228, 242))
            setPadding(0, 0, 0, dp(4f))
        })
        leftCol.addView(valueRow)

        speedHintText = TextView(this).apply {
            text = "Estimasi GPS saat layar aplikasi aktif"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTextColor(Color.argb(130, 210, 220, 238))
        }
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
        val card = glassCard(18f)

        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        topRow.addView(TextView(this).apply {
            text = "TAMPILAN & GERAK"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTextColor(Color.argb(135, 220, 230, 245))
            letterSpacing = 0.09f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        topRow.addView(TextView(this).apply {
            text = "Reset"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTextColor(Color.parseColor("#64A8FF"))
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setPadding(dp(8f), dp(4f), 0, dp(4f))
            isClickable = true
            isFocusable = true
            setOnClickListener { resetPreferences() }
        })
        card.addView(topRow, matchWrap())
        card.addView(spacer(10f))

        previewView = DotPreviewView(this).apply {
            isClickable = true
            isFocusable = true
            setOnClickListener { triggerTurnPreview() }
        }
        card.addView(previewView, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(176f)))
        card.addView(spacer(16f))

        val colorHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        colorHeader.addView(TextView(this).apply {
            text = "Warna titik"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            setTextColor(Color.WHITE)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        colorLabel = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(Color.argb(175, 225, 234, 248))
        }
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
            ring.addView(View(this).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(colorValue)
                    setStroke(dp(1f), Color.argb(65, 255, 255, 255))
                }
            }, FrameLayout.LayoutParams(dp(26f), dp(26f), Gravity.CENTER))
            swatchRings.add(colorValue to ring)
            val lp = LinearLayout.LayoutParams(dp(38f), dp(38f)).apply {
                if (index < swatchOptions.lastIndex) rightMargin = dp(10f)
            }
            swatchRow.addView(ring, lp)
        }
        card.addView(swatchRow, matchWrap())
        card.addView(divider())

        addSegmentedRow(card, "Bentuk titik", shapeOptions, shapeButtons, 11.5f) { id ->
            selectedShape = id
            saveStringPref(MotionOverlayService.KEY_SHAPE, id)
            updateShapeHighlights()
            updatePreview()
            notifyStyleUpdated()
        }
        card.addView(divider())

        addSegmentedRow(card, "Pola gerak", patternOptions, patternButtons, 12.5f) { id ->
            selectedPattern = id
            saveStringPref(MotionOverlayService.KEY_PATTERN, id)
            updatePatternHighlights()
            updatePreview()
            notifyStyleUpdated()
        }
        card.addView(divider())

        addSegmentedRow(card, "Area dot", areaOptions, areaButtons, 12.5f) { id ->
            selectedAreaMode = id
            saveStringPref(MotionOverlayService.KEY_AREA_MODE, id)
            updateAreaHighlights()
            updatePreview()
            notifyStyleUpdated()
        }
        card.addView(divider())

        addSegmentedRow(card, "Jumlah rintik", densityOptions, densityButtons, 13f) { id ->
            selectedDensity = id
            saveStringPref(MotionOverlayService.KEY_DENSITY, id)
            updateDensityHighlights()
            updatePreview()
            notifyStyleUpdated()
        }
        card.addView(divider())

        addSegmentedRow(card, "Sebaran tepi", spreadOptions, spreadButtons, 13f) { id ->
            selectedSpreadMode = id
            saveStringPref(MotionOverlayService.KEY_SIDE_COUNT, id)
            updateSpreadHighlights()
            updatePreview()
            notifyStyleUpdated()
        }
        card.addView(divider())

        val presetHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        presetHeader.addView(TextView(this).apply {
            text = "Profil kendaraan"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            setTextColor(Color.WHITE)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        presetStatusLabel = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTextColor(Color.argb(175, 225, 234, 248))
        }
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

        opacitySeekBar = addSliderRow(
            card, "Transparansi",
            MotionOverlayService.MIN_OPACITY, MotionOverlayService.MAX_OPACITY, dotOpacity,
            { v -> if (v == 100) "100% Solid" else "$v%" }
        ) { v ->
            dotOpacity = v
            onManualSliderChanged(MotionOverlayService.KEY_OPACITY, v, true)
        }
        card.addView(divider())

        sizeSeekBar = addSliderRow(
            card, "Ukuran titik",
            MotionOverlayService.MIN_DOT_SIZE, MotionOverlayService.MAX_DOT_SIZE, dotSize,
            { v -> "$v%" }
        ) { v ->
            dotSize = v
            onManualSliderChanged(MotionOverlayService.KEY_SIZE, v, true)
        }
        card.addView(divider())

        sensitivitySeekBar = addSliderRow(
            card, "Sensitivitas gerak", 40, 180, dotSensitivity, { v -> "$v%" }
        ) { v ->
            dotSensitivity = v
            onManualSliderChanged(MotionOverlayService.KEY_SENSITIVITY, v, false)
        }
        card.addView(divider())

        val extrudeHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val extrudeCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        extrudeCol.addView(TextView(this).apply {
            text = "Running extrude"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            setTextColor(Color.WHITE)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        })
        extrudeCol.addView(TextView(this).apply {
            text = "Jejak tipis mengikuti alur gerak titik"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(Color.argb(150, 220, 228, 242))
        })
        extrudeSwitch = Switch(this).apply {
            isChecked = extrudeEnabled
            setOnCheckedChangeListener { _, isChecked ->
                if (isUpdatingProgrammatically) return@setOnCheckedChangeListener
                extrudeEnabled = isChecked
                getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putBoolean(MotionOverlayService.KEY_EXTRUDE_ENABLED, isChecked)
                    .apply()
                updateExtrudeControlsEnabled()
                updatePreview()
                notifyStyleUpdated()
            }
        }
        extrudeHeader.addView(extrudeCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        extrudeHeader.addView(extrudeSwitch)
        card.addView(extrudeHeader, matchWrap())

        extrudeControls = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        extrudeControls.addView(spacer(12f))
        addSegmentedRow(extrudeControls, "Mode pemicu", extrudeModeOptions, extrudeModeButtons, 12.5f) { id ->
            if (!extrudeEnabled) return@addSegmentedRow
            extrudeMode = id
            saveStringPref(MotionOverlayService.KEY_EXTRUDE_MODE, id)
            updateExtrudeHighlights()
            updatePreview()
            notifyStyleUpdated()
        }
        extrudeControls.addView(spacer(12f))
        extrudeIntensitySeekBar = addSliderRow(
            extrudeControls, "Intensitas extrude",
            MotionOverlayService.MIN_EXTRUDE_INTENSITY,
            MotionOverlayService.MAX_EXTRUDE_INTENSITY,
            extrudeIntensity,
            { v -> "$v%" }
        ) { v ->
            extrudeIntensity = v
            getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putInt(MotionOverlayService.KEY_EXTRUDE_INTENSITY, v)
                .apply()
            updatePreview()
            notifyStyleUpdated()
        }
        card.addView(extrudeControls, matchWrap())

        return card
    }

    private fun buildStabilityCard(): LinearLayout {
        val card = glassCard(18f)
        card.addView(TextView(this).apply {
            text = "DAYA & STABILITAS"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTextColor(Color.argb(135, 220, 230, 245))
            letterSpacing = 0.09f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }, matchWrap())
        card.addView(spacer(12f))

        val pauseRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val pauseCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        pauseCol.addView(TextView(this).apply {
            text = "Smart Pause"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            setTextColor(Color.WHITE)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        })
        pauseCol.addView(TextView(this).apply {
            text = "Jeda setelah 3 mnt diam, berhenti di 15 mnt"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(Color.argb(150, 220, 228, 242))
        })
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

        val autoRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val autoCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        autoCol.addView(TextView(this).apply {
            text = "Auto-Start di kendaraan"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            setTextColor(Color.WHITE)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        })
        autoCol.addView(TextView(this).apply {
            text = "Pantau gerak GPS saat standby (lebih boros baterai)"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(Color.argb(150, 220, 228, 242))
        })
        autoStartSwitch = Switch(this).apply {
            isChecked = autoStartEnabled
            setOnCheckedChangeListener { _, isChecked ->
                if (isUpdatingProgrammatically) return@setOnCheckedChangeListener
                if (isChecked) showAutoStartConfirmDialog() else setAutoStartEnabled(false)
            }
        }
        autoRow.addView(autoCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        autoRow.addView(autoStartSwitch)
        card.addView(autoRow, matchWrap())
        card.addView(divider())

        val batteryRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val batteryCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        batteryCol.addView(TextView(this).apply {
            text = "Baterai latar belakang"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            setTextColor(Color.WHITE)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        })
        batteryStatusText = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(Color.argb(150, 220, 228, 242))
        }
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

    private fun saveStringPref(key: String, value: String) {
        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putString(key, value).apply()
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
                if (hasLocationPermission()) setAutoStartEnabled(true)
                else {
                    setAutoStartCheckedSilently(false)
                    requestLocationPermission(REQ_LOCATION_AUTO_START)
                }
            }
            .setNegativeButton("Batal") { _, _ -> setAutoStartCheckedSilently(false) }
            .setOnCancelListener { setAutoStartCheckedSilently(false) }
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
        parent.addView(TextView(this).apply {
            text = title
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            setTextColor(Color.WHITE)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }, matchWrap())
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

    private fun segmentedContainer(): LinearLayout = LinearLayout(this).apply {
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

    private fun segmentedItem(label: String, textSizeSp: Float, onClick: () -> Unit): TextView = TextView(this).apply {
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
        header.addView(TextView(this).apply {
            text = title
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            setTextColor(Color.WHITE)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val valueView = TextView(this).apply {
            text = formatValue(initialValue)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(Color.argb(190, 225, 234, 248))
            fontFeatureSettings = "tnum"
        }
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
                    if (fromUser && !isUpdatingProgrammatically) onValueChanged(value)
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        parent.addView(seekBar, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(34f)))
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
            arrayOf(bgTrack, ClipDrawable(activeTrack, Gravity.START, ClipDrawable.HORIZONTAL))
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
                startForegroundService(Intent(this, MotionOverlayService::class.java).apply {
                    action = MotionOverlayService.ACTION_TOGGLE_PAUSE
                })
            } else {
                getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putBoolean(MotionOverlayService.KEY_SERVICE_ENABLED, false)
                    .putBoolean(MotionOverlayService.KEY_PAUSED, false)
                    .apply()
                try {
                    startService(Intent(this, MotionOverlayService::class.java).apply {
                        action = MotionOverlayService.ACTION_STOP_SERVICE
                    })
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
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            }
            .setNegativeButton("Nanti", null)
            .show()
    }

    private fun hasLocationPermission(): Boolean =
        checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun requestLocationPermission(requestCode: Int) {
        if (hasLocationPermission()) {
            if (requestCode == REQ_LOCATION_AUTO_START) setAutoStartEnabled(true) else startSpeedUpdatesIfPermitted()
            return
        }
        requestPermissions(
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
            requestCode
        )
    }

    @SuppressLint("MissingPermission")
    private fun startSpeedUpdatesIfPermitted() {
        if (!hasLocationPermission()) { refreshSpeedUI(); return }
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
        try { locationManager?.removeUpdates(this) } catch (_: Throwable) {}
        isLocationListening = false
    }

    override fun onLocationChanged(location: Location) {
        if (!location.hasSpeed()) return
        if (location.hasAccuracy() && location.accuracy > 25f) return
        val rawKmh = (location.speed * 3.6f).coerceAtLeast(0f)
        val filtered = if (rawKmh < 2.5f) 0f else rawKmh
        smoothedSpeedKmh = if (filtered == 0f) 0f else smoothedSpeedKmh * 0.65f + filtered * 0.35f
        speedValueText.text = smoothedSpeedKmh.roundToInt().toString()
        speedHintText.text = "Estimasi GPS (±${location.accuracy.roundToInt()} m)"
    }

    @Deprecated("Deprecated in Java")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
    override fun onProviderEnabled(provider: String) { startSpeedUpdatesIfPermitted() }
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

    private fun isIgnoringBatteryOptimizations(): Boolean = try {
        (getSystemService(Context.POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(packageName)
    } catch (_: Throwable) {
        false
    }

    private fun refreshBatteryUI() {
        if (isIgnoringBatteryOptimizations()) {
            batteryStatusText.text = "Tanpa batasan — stabil di latar belakang"
            batteryActionBtn.text = "Aman"
            batteryActionBtn.setTextColor(Color.parseColor("#30D158"))
            batteryActionBtn.background = pillBg(Color.argb(34, 48, 209, 88), Color.argb(90, 48, 209, 88))
        } else {
            batteryStatusText.text = "Disarankan: atur ke Tanpa batasan (HyperOS)"
            batteryActionBtn.text = "Atur"
            batteryActionBtn.setTextColor(Color.parseColor("#64A8FF"))
            batteryActionBtn.background = pillBg(Color.argb(30, 47, 128, 237), Color.argb(90, 100, 168, 255))
        }
    }

    private fun openBatteryOptimizationSettings() {
        try {
            startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                data = Uri.parse("package:$packageName")
            })
        } catch (_: Throwable) {
            try {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            } catch (_: Throwable) {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                    data = Uri.parse("package:$packageName")
                })
            }
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        when (requestCode) {
            REQ_NOTIF_PERMISSION -> if (Settings.canDrawOverlays(this)) startOverlayService()
            REQ_LOCATION_PERMISSION -> startSpeedUpdatesIfPermitted()
            REQ_LOCATION_AUTO_START -> {
                if (hasLocationPermission()) { setAutoStartEnabled(true); startSpeedUpdatesIfPermitted() }
                else setAutoStartEnabled(false)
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
            statusHint.text = if (autoStartEnabled) "Auto-start memantau gerak kendaraan" else "Ketuk Lanjutkan untuk menampilkan titik lagi"
            toggleButton.text = "Lanjutkan Overlay"
            toggleButton.setTextColor(Color.WHITE)
            toggleButton.background = pillBg(Color.parseColor("#2F80ED"), Color.argb(85, 255, 255, 255))
        } else if (isRunning) {
            dotColor = Color.parseColor("#30D158")
            statusTitle.text = "Aktif"
            statusHint.text = if (selectedPattern == MotionOverlayService.PATTERN_RAINDROP) {
                "Rintik berirama berjalan di tepi layar"
            } else {
                "Rintik gerak berjalan di tepi layar"
            }
            toggleButton.text = "Hentikan Overlay"
            toggleButton.setTextColor(Color.parseColor("#FF6961"))
            toggleButton.background = pillBg(Color.argb(46, 255, 69, 58), Color.argb(100, 255, 105, 97))
        } else if (!hasOverlay) {
            dotColor = Color.parseColor("#F2C94C")
            statusTitle.text = "Perlu izin overlay"
            statusHint.text = "Ketuk tombol di bawah untuk mengaktifkan"
            toggleButton.text = "Izinkan & Aktifkan"
            toggleButton.setTextColor(Color.WHITE)
            toggleButton.background = pillBg(Color.parseColor("#2F80ED"), Color.argb(85, 255, 255, 255))
        } else {
            dotColor = Color.argb(120, 255, 255, 255)
            statusTitle.text = "Siap digunakan"
            statusHint.text = "Ketuk saat mulai perjalanan"
            toggleButton.text = "Aktifkan Overlay"
            toggleButton.setTextColor(Color.WHITE)
            toggleButton.background = pillBg(Color.parseColor("#2F80ED"), Color.argb(85, 255, 255, 255))
        }
        statusDot.background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(dotColor) }
    }

    private fun loadPreferences() {
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val legacy = prefs.getInt(KEY_INTENSITY, 100)
        selectedColor = prefs.getInt(KEY_COLOR, Color.WHITE)
        dotOpacity = prefs.getInt(MotionOverlayService.KEY_OPACITY, 68)
            .coerceIn(MotionOverlayService.MIN_OPACITY, MotionOverlayService.MAX_OPACITY)
        dotSize = prefs.getInt(MotionOverlayService.KEY_SIZE, legacy)
            .coerceIn(MotionOverlayService.MIN_DOT_SIZE, MotionOverlayService.MAX_DOT_SIZE)
        dotSensitivity = prefs.getInt(MotionOverlayService.KEY_SENSITIVITY, legacy).coerceIn(40, 180)
        selectedPreset = prefs.getString(MotionOverlayService.KEY_PRESET, MotionOverlayService.PRESET_BALANCED)
            ?: MotionOverlayService.PRESET_BALANCED
        selectedPattern = prefs.getString(MotionOverlayService.KEY_PATTERN, MotionOverlayService.PATTERN_RAINDROP)
            ?: MotionOverlayService.PATTERN_RAINDROP
        selectedAreaMode = prefs.getString(MotionOverlayService.KEY_AREA_MODE, MotionOverlayService.AREA_NO_TOP)
            ?: MotionOverlayService.AREA_NO_TOP
        selectedDensity = prefs.getString(MotionOverlayService.KEY_DENSITY, MotionOverlayService.DENSITY_NORMAL)
            ?: MotionOverlayService.DENSITY_NORMAL
        selectedSpreadMode = prefs.getString(MotionOverlayService.KEY_SIDE_COUNT, MotionOverlayService.SIDE_COUNT_TWO)
            ?: MotionOverlayService.SIDE_COUNT_TWO
        selectedShape = prefs.getString(MotionOverlayService.KEY_SHAPE, MotionOverlayService.SHAPE_CIRCLE)
            ?: MotionOverlayService.SHAPE_CIRCLE
        extrudeEnabled = prefs.getBoolean(MotionOverlayService.KEY_EXTRUDE_ENABLED, false)
        extrudeMode = prefs.getString(MotionOverlayService.KEY_EXTRUDE_MODE, MotionOverlayService.EXTRUDE_MODE_IMPULSE)
            ?: MotionOverlayService.EXTRUDE_MODE_IMPULSE
        extrudeIntensity = prefs.getInt(MotionOverlayService.KEY_EXTRUDE_INTENSITY, 60)
            .coerceIn(MotionOverlayService.MIN_EXTRUDE_INTENSITY, MotionOverlayService.MAX_EXTRUDE_INTENSITY)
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
        opacitySeekBar.progress = dotOpacity - MotionOverlayService.MIN_OPACITY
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
        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putInt(KEY_COLOR, selectedColor).apply()
        updateSwatchHighlights()
        updatePreview()
        notifyStyleUpdated()
    }

    private fun resetPreferences() {
        selectedColor = Color.WHITE
        selectedPattern = MotionOverlayService.PATTERN_RAINDROP
        selectedAreaMode = MotionOverlayService.AREA_NO_TOP
        selectedDensity = MotionOverlayService.DENSITY_NORMAL
        selectedSpreadMode = MotionOverlayService.SIDE_COUNT_TWO
        selectedShape = MotionOverlayService.SHAPE_CIRCLE
        extrudeEnabled = false
        extrudeMode = MotionOverlayService.EXTRUDE_MODE_IMPULSE
        extrudeIntensity = 60
        val defaultPreset = presetOptions.first { it.id == MotionOverlayService.PRESET_BALANCED }
        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_COLOR, selectedColor)
            .putInt(KEY_INTENSITY, 100)
            .putString(MotionOverlayService.KEY_PATTERN, selectedPattern)
            .putString(MotionOverlayService.KEY_AREA_MODE, selectedAreaMode)
            .putString(MotionOverlayService.KEY_DENSITY, selectedDensity)
            .putString(MotionOverlayService.KEY_SIDE_COUNT, selectedSpreadMode)
            .putString(MotionOverlayService.KEY_SHAPE, selectedShape)
            .putBoolean(MotionOverlayService.KEY_EXTRUDE_ENABLED, extrudeEnabled)
            .putString(MotionOverlayService.KEY_EXTRUDE_MODE, extrudeMode)
            .putInt(MotionOverlayService.KEY_EXTRUDE_INTENSITY, extrudeIntensity)
            .apply()
        isUpdatingProgrammatically = true
        extrudeSwitch.isChecked = extrudeEnabled
        extrudeIntensitySeekBar.progress = extrudeIntensity - MotionOverlayService.MIN_EXTRUDE_INTENSITY
        isUpdatingProgrammatically = false
        applyPreset(defaultPreset)
        updatePatternHighlights()
        updateAreaHighlights()
        updateDensityHighlights()
        updateSpreadHighlights()
        updateShapeHighlights()
        updateExtrudeHighlights()
        updateExtrudeControlsEnabled()
        updateSwatchHighlights()
    }

    private fun notifyStyleUpdated() {
        sendBroadcast(Intent(ACTION_UPDATE_STYLE).apply { setPackage(packageName) })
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
        presetStatusLabel.text = presetOptions.firstOrNull { it.id == selectedPreset }?.label ?: "Kustom"
        highlightSegment(presetButtons, selectedPreset)
    }

    private fun updatePatternHighlights() {
        highlightSegment(patternButtons, selectedPattern)
        refreshStatusUI()
    }

    private fun updateAreaHighlights() = highlightSegment(areaButtons, selectedAreaMode)
    private fun updateDensityHighlights() = highlightSegment(densityButtons, selectedDensity)
    private fun updateSpreadHighlights() = highlightSegment(spreadButtons, selectedSpreadMode)
    private fun updateShapeHighlights() = highlightSegment(shapeButtons, selectedShape)
    private fun updateExtrudeHighlights() = highlightSegment(extrudeModeButtons, extrudeMode)

    private fun updateExtrudeControlsEnabled() {
        extrudeControls.alpha = if (extrudeEnabled) 1f else 0.4f
        extrudeIntensitySeekBar.isEnabled = extrudeEnabled
        for ((_, btn) in extrudeModeButtons) {
            btn.isEnabled = extrudeEnabled
            btn.isClickable = extrudeEnabled
        }
    }

    private fun updateSwatchHighlights() {
        colorLabel.text = swatchOptions.firstOrNull { it.second == selectedColor }?.first ?: "Kustom"
        for ((colorValue, ring) in swatchRings) {
            ring.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.TRANSPARENT)
                setStroke(
                    dp(if (colorValue == selectedColor) 2f else 1f),
                    if (colorValue == selectedColor) Color.WHITE else Color.argb(30, 255, 255, 255)
                )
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
            spreadMode = selectedSpreadMode,
            patternMode = selectedPattern,
            extrudeEnabled = extrudeEnabled,
            extrudeMode = extrudeMode,
            extrudeIntensity = extrudeIntensity
        )
    }

    private fun glassCard(paddingDp: Float): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        val pad = dp(paddingDp)
        setPadding(pad, pad, pad, pad)
        background = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(Color.argb(28, 255, 255, 255), Color.argb(14, 210, 224, 255))
        ).apply {
            cornerRadius = dpF(24f)
            setStroke(dp(1f), Color.argb(46, 255, 255, 255))
        }
    }

    private fun pillBg(fillColor: Int, strokeColor: Int): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = dpF(999f)
        setColor(fillColor)
        setStroke(dp(1f), strokeColor)
    }

    private fun divider(): View = View(this).apply {
        setBackgroundColor(Color.argb(24, 255, 255, 255))
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1f)).apply {
            topMargin = dp(12f)
            bottomMargin = dp(12f)
        }
    }

    private fun spacer(heightDp: Float): View = View(this).apply {
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(heightDp))
    }

    private fun matchWrap(): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)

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
            topGlow = RadialGradient(w * 0.18f, h * 0.08f, w * 0.85f, Color.argb(58, 47, 128, 237), Color.TRANSPARENT, Shader.TileMode.CLAMP)
            bottomGlow = RadialGradient(w * 0.90f, h * 0.88f, w * 0.78f, Color.argb(38, 120, 155, 220), Color.TRANSPARENT, Shader.TileMode.CLAMP)
        }

        override fun onDraw(canvas: Canvas) {
            bgPaint.color = Color.parseColor("#0B0E14")
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)
            topGlow?.let { glowPaint.shader = it; canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), glowPaint) }
            bottomGlow?.let { glowPaint.shader = it; canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), glowPaint) }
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
        private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = Color.WHITE }
        private var glowShader: RadialGradient? = null

        private val logoDots = arrayOf(
            floatArrayOf(0.18f, 0.25f, 0.042f), floatArrayOf(0.34f, 0.25f, 0.055f),
            floatArrayOf(0.50f, 0.25f, 0.063f), floatArrayOf(0.66f, 0.25f, 0.055f),
            floatArrayOf(0.82f, 0.25f, 0.042f), floatArrayOf(0.30f, 0.40f, 0.040f),
            floatArrayOf(0.50f, 0.40f, 0.049f), floatArrayOf(0.70f, 0.40f, 0.040f),
            floatArrayOf(0.41f, 0.55f, 0.040f), floatArrayOf(0.59f, 0.55f, 0.040f),
            floatArrayOf(0.50f, 0.69f, 0.039f), floatArrayOf(0.50f, 0.81f, 0.026f)
        )

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            if (w <= 0 || h <= 0) return
            glowShader = RadialGradient(w * 0.5f, h * 0.40f, w * 0.55f, Color.argb(66, 47, 128, 237), Color.TRANSPARENT, Shader.TileMode.CLAMP)
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat(); val h = height.toFloat()
            val half = strokePaint.strokeWidth / 2f; val corner = 12f * density
            rect.set(half, half, w - half, h - half)
            bgPaint.shader = null; bgPaint.color = Color.parseColor("#0B0E14")
            canvas.drawRoundRect(rect, corner, corner, bgPaint)
            glowShader?.let { bgPaint.shader = it; canvas.drawRoundRect(rect, corner, corner, bgPaint) }
            bgPaint.shader = null
            canvas.drawRoundRect(rect, corner, corner, strokePaint)
            val s = minOf(w, h)
            for (d in logoDots) canvas.drawCircle(d[0] * w, d[1] * h, d[2] * s, dotPaint)
        }
    }

    private class DotPreviewView(context: Context) : View(context) {
        private val DEMO_DURATION_SEC = 3.8f

        private val density = resources.displayMetrics.density
        private val scaledDensity = resources.displayMetrics.scaledDensity

        private val cardRect = RectF()
        private val bezelRect = RectF()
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
        private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1f * density }
        private val sterileBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = 0.85f * density; color = Color.argb(72, 255, 255, 255)
        }
        private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val shadowInnerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val shadowOuterPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val extrudePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL) }
        private val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.create("sans-serif-medium", Typeface.BOLD) }
        private val descPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.create("sans-serif", Typeface.NORMAL) }

        private var frameLeft = 0f; private var frameTop = 0f; private var frameRight = 0f; private var frameBottom = 0f
        private var miniStatusBarH = 0f
        private var usableW = 0f; private var usableH = 0f
        private var pxPerMiniDp = 0.22f
        private var sideBandW = 0f; private var horizBandH = 0f
        private var innerGrowBandPx = 0f; private var sterileCornerRadius = 0f
        private var tileW = 1f; private var tileH = 1f
        private var lastDensityBuilt = ""
        private var drops: List<RaindropLayout.DropPoint> = emptyList()
        private val rintikEngine = RintikEngine(20261220L)
        private val previewExtrude = SmoothExtrudeState()
        private val evalOut = FloatArray(2)
        private val offsetOut = FloatArray(2)

        private var dotColor = Color.WHITE
        private var opacityPercent = 68
        private var sizeScale = 1f
        private var shapeMode = MotionOverlayService.SHAPE_CIRCLE
        private var areaMode = MotionOverlayService.AREA_NO_TOP
        private var densityMode = MotionOverlayService.DENSITY_NORMAL
        private var spreadMode = MotionOverlayService.SIDE_COUNT_TWO
        private var patternMode = MotionOverlayService.PATTERN_RAINDROP
        private var extrudeEnabled = false
        private var extrudeMode = MotionOverlayService.EXTRUDE_MODE_IMPULSE
        private var extrudeIntensity = 60

        private var isDemoRunning = false
        private var demoStartNs = 0L
        private var worldOffsetX = 0f
        private var worldOffsetY = 0f
        private var smoothedPreviewVx = 0f
        private var smoothedPreviewVy = 0f
        private var shapeAngle = 0f
        private var dynamicPhase = 0f
        private var prevShiftTilesX = 0f
        private var prevShiftTilesY = 0f

        private var isHostActive = true
        private var frameTickActive = false
        private var lastFrameNs = 0L

        private val frameTicker = object : Runnable {
            override fun run() {
                if (!frameTickActive) return
                val nowNs = System.nanoTime()
                val dt = if (lastFrameNs == 0L) {
                    1f / 60f
                } else {
                    ((nowNs - lastFrameNs) / 1_000_000_000.0).toFloat().coerceIn(0.002f, 0.05f)
                }
                lastFrameNs = nowNs

                var dx = 0f
                var dy = 0f
                if (isDemoRunning) {
                    val elapsedSec = ((nowNs - demoStartNs) / 1_000_000_000.0).toFloat()
                    val t = (elapsedSec / DEMO_DURATION_SEC).coerceIn(0f, 1f)
                    val shiftTilesX = when {
                        t < 0.36f -> {
                            // Fase 1: geser pelan ke kiri
                            val u = t / 0.36f
                            -0.22f * (u * u * (3f - 2f * u))
                        }
                        t < 0.70f -> {
                            // Fase 2: balik kanan lebih cepat sambil melengkung halus
                            val u = (t - 0.36f) / 0.34f
                            -0.22f + 0.58f * (u * u * (3f - 2f * u))
                        }
                        else -> {
                            // Fase 3: balik halus ke posisi awal
                            val u = (t - 0.70f) / 0.30f
                            0.36f - 0.36f * (u * u * (3f - 2f * u))
                        }
                    }
                    // Kurva S vertikal ringan agar trace 2D dan reversal terlihat jelas
                    val shiftTilesY = (0.08f * sin(t * 2.0 * PI) * sin(t * PI)).toFloat()

                    val deltaX = shiftTilesX - prevShiftTilesX
                    val deltaY = shiftTilesY - prevShiftTilesY
                    prevShiftTilesX = shiftTilesX
                    prevShiftTilesY = shiftTilesY
                    dx = deltaX * tileW
                    dy = deltaY * tileH
                    worldOffsetX = wrapMod(shiftTilesX * tileW, tileW)
                    worldOffsetY = wrapMod(shiftTilesY * tileH, tileH)
                    shapeAngle = (shapeAngle + deltaX * 95f) % 360f
                    if (patternMode == MotionOverlayService.PATTERN_DYNAMIC) {
                        dynamicPhase = 0.9f + t * 10f
                    }
                    if (t >= 1f) {
                        isDemoRunning = false
                        worldOffsetX = 0f
                        worldOffsetY = 0f
                        prevShiftTilesX = 0f
                        prevShiftTilesY = 0f
                        shapeAngle = 0f
                        if (patternMode == MotionOverlayService.PATTERN_DYNAMIC) dynamicPhase = 0.9f
                    }
                }

                val rawVx = if (isDemoRunning && dt > 0.001f) dx / dt else 0f
                val rawVy = if (isDemoRunning && dt > 0.001f) dy / dt else 0f
                val vSmooth = 1f - exp(-dt * 28f)
                smoothedPreviewVx += (rawVx - smoothedPreviewVx) * vSmooth
                smoothedPreviewVy += (rawVy - smoothedPreviewVy) * vSmooth

                SmoothExtrudeRenderer.update(
                    state = previewExtrude,
                    dxPx = dx,
                    dyPx = dy,
                    vxPx = smoothedPreviewVx,
                    vyPx = smoothedPreviewVy,
                    dtSec = dt,
                    density = pxPerMiniDp,
                    enabled = extrudeEnabled,
                    mode = extrudeMode,
                    intensityPercent = extrudeIntensity
                )

                if (patternMode == MotionOverlayService.PATTERN_RAINDROP) {
                    rintikEngine.step(
                        dtSec = dt,
                        dxPx = dx,
                        dyPx = dy,
                        vxPx = 0f,
                        vyPx = 0f,
                        timeScale = if (isDemoRunning) 0.88f else 1.0f,
                        targetCalmDim = 1.0f,
                        extrudeEnabled = false,
                        extrudeMode = extrudeMode
                    )
                }

                invalidate()

                val keepGoing = isHostActive &&
                    isAttachedToWindow &&
                    windowVisibility == View.VISIBLE &&
                    (patternMode == MotionOverlayService.PATTERN_RAINDROP ||
                        isDemoRunning ||
                        previewExtrude.energy > 0.008f ||
                        previewExtrude.hasRenderablePath ||
                        abs(smoothedPreviewVx) > 0.5f ||
                        abs(smoothedPreviewVy) > 0.5f)
                if (keepGoing) {
                    postOnAnimation(this)
                } else {
                    frameTickActive = false
                    lastFrameNs = 0L
                }
            }
        }

        private val swatchBgColors = intArrayOf(
            Color.parseColor("#10141E"),
            Color.parseColor("#2F69B0"),
            Color.parseColor("#E6ECF4")
        )

        private fun dp(v: Float): Float = v * density
        private fun sp(v: Float): Float = v * scaledDensity
        private fun wrapMod(v: Float, m: Float): Float = if (m <= 0f) 0f else ((v % m) + m) % m

        fun setHostActive(active: Boolean) {
            isHostActive = active
            updateFrameTicker()
        }

        private fun updateFrameTicker() {
            val shouldRun = isHostActive &&
                isAttachedToWindow &&
                windowVisibility == View.VISIBLE &&
                (patternMode == MotionOverlayService.PATTERN_RAINDROP ||
                    isDemoRunning ||
                    previewExtrude.energy > 0.008f ||
                    previewExtrude.hasRenderablePath)
            if (shouldRun && !frameTickActive) {
                frameTickActive = true
                lastFrameNs = 0L
                removeCallbacks(frameTicker)
                postOnAnimation(frameTicker)
            } else if (!shouldRun && frameTickActive) {
                frameTickActive = false
                lastFrameNs = 0L
                removeCallbacks(frameTicker)
            }
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            updateFrameTicker()
        }

        override fun onDetachedFromWindow() {
            super.onDetachedFromWindow()
            isDemoRunning = false
            frameTickActive = false
            lastFrameNs = 0L
            removeCallbacks(frameTicker)
        }

        override fun onWindowVisibilityChanged(visibility: Int) {
            super.onWindowVisibilityChanged(visibility)
            if (visibility != View.VISIBLE) {
                isDemoRunning = false
                smoothedPreviewVx = 0f
                smoothedPreviewVy = 0f
                previewExtrude.reset()
            }
            updateFrameTicker()
        }

        fun setStyle(
            color: Int,
            opacity: Int,
            size: Float,
            shape: String,
            areaMode: String,
            densityMode: String,
            spreadMode: String,
            patternMode: String,
            extrudeEnabled: Boolean,
            extrudeMode: String,
            extrudeIntensity: Int
        ) {
            this.dotColor = color
            this.opacityPercent = opacity.coerceIn(MotionOverlayService.MIN_OPACITY, MotionOverlayService.MAX_OPACITY)
            this.sizeScale = size.coerceIn(MotionOverlayService.MIN_DOT_SIZE / 100f, MotionOverlayService.MAX_DOT_SIZE / 100f)
            this.shapeMode = shape
            this.areaMode = areaMode
            this.densityMode = densityMode
            this.spreadMode = spreadMode
            this.patternMode = patternMode
            this.extrudeEnabled = extrudeEnabled
            this.extrudeMode = extrudeMode
            this.extrudeIntensity = extrudeIntensity.coerceIn(
                MotionOverlayService.MIN_EXTRUDE_INTENSITY,
                MotionOverlayService.MAX_EXTRUDE_INTENSITY
            )
            if (!extrudeEnabled) {
                previewExtrude.reset()
                rintikEngine.resetExtrudes()
            }
            if (!isDemoRunning) {
                worldOffsetX = 0f
                worldOffsetY = 0f
                shapeAngle = 0f
                dynamicPhase = if (patternMode == MotionOverlayService.PATTERN_DYNAMIC) 0.9f else 0f
            }
            rintikEngine.updateSizeScale(this.sizeScale)
            updateMiniMetrics(width, height)
            updateFrameTicker()
            invalidate()
        }

        fun triggerTurnPreview() {
            isDemoRunning = true
            demoStartNs = System.nanoTime()
            prevShiftTilesX = 0f
            prevShiftTilesY = 0f
            worldOffsetX = 0f
            worldOffsetY = 0f
            smoothedPreviewVx = 0f
            smoothedPreviewVy = 0f
            shapeAngle = 0f
            previewExtrude.reset()
            rintikEngine.resetExtrudes()
            updateFrameTicker()
            invalidate()
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            updateMiniMetrics(w, h)
        }

        private fun updateMiniMetrics(w: Int, h: Int) {
            if (w <= 0 || h <= 0) return

            val padV = dp(11f); val padL = dp(14f)
            val phoneH = (h - padV * 2f).coerceAtLeast(dp(80f))
            val phoneW = minOf(w * 0.34f, phoneH * 0.63f).coerceAtLeast(dp(64f))
            bezelRect.set(padL, padV, padL + phoneW, padV + phoneH)

            val bezelBorder = dp(2.5f)
            frameLeft = bezelRect.left + bezelBorder
            frameRight = bezelRect.right - bezelBorder
            frameTop = bezelRect.top + bezelBorder
            frameBottom = bezelRect.bottom - bezelBorder
            miniStatusBarH = dp(10.5f)

            val islandW = phoneW * 0.24f; val islandH = dp(4.2f)
            val islandTop = frameTop + dp(3.0f)
            islandRect.set(bezelRect.centerX() - islandW * 0.5f, islandTop, bezelRect.centerX() + islandW * 0.5f, islandTop + islandH)

            usableW = (frameRight - frameLeft).coerceAtLeast(dp(40f))
            usableH = (frameBottom - frameTop).coerceAtLeast(dp(60f))

            pxPerMiniDp = (usableW / 400f).coerceAtLeast(0.1f)
            tileW = RaindropLayout.TILE_W_DP * pxPerMiniDp
            tileH = RaindropLayout.TILE_H_DP * pxPerMiniDp

            val (sidePx, horizPx) = RaindropLayout.computeBandsPx(
                usableW, usableH, false, spreadMode, sizeScale, pxPerMiniDp
            )
            sideBandW = sidePx
            horizBandH = horizPx

            val offscreenPad = dp(120f)
            val sTop = when (areaMode) {
                MotionOverlayService.AREA_SIDES, MotionOverlayService.AREA_NO_TOP -> frameTop - offscreenPad
                else -> frameTop + horizBandH
            }
            val sBottom = when (areaMode) {
                MotionOverlayService.AREA_SIDES -> frameBottom + offscreenPad
                else -> frameBottom - horizBandH
            }
            sterileRect.set(frameLeft + sideBandW, sTop, frameRight - sideBandW, sBottom)
            sterileCornerRadius = minOf(28f * pxPerMiniDp, minOf(sterileRect.width(), sterileRect.height()) * 0.4f)
            sterilePath.reset()
            sterilePath.addRoundRect(sterileRect, sterileCornerRadius, sterileCornerRadius, Path.Direction.CW)
            innerGrowBandPx = minOf(sideBandW, horizBandH) *
                if (spreadMode == MotionOverlayService.SIDE_COUNT_AUTO) 0.34f else 0.28f

            if (lastDensityBuilt != densityMode) {
                drops = RaindropLayout.generateTile(densityMode)
                lastDensityBuilt = densityMode
            }
            rintikEngine.configure(
                frameLeft = frameLeft,
                frameTop = frameTop,
                frameRight = frameRight,
                frameBottom = frameBottom,
                sideBandW = sideBandW,
                horizBandH = horizBandH,
                sterileLeft = sterileRect.left,
                sterileTop = sterileRect.top,
                sterileRight = sterileRect.right,
                sterileBottom = sterileRect.bottom,
                areaMode = areaMode,
                densityMode = densityMode,
                spreadMode = spreadMode,
                sizeScale = sizeScale,
                pxPerDp = pxPerMiniDp
            )
        }

        private fun distanceToSterile(px: Float, py: Float): Float {
            val dx = abs(px - sterileRect.centerX()) - (sterileRect.width() * 0.5f - sterileCornerRadius)
            val dy = abs(py - sterileRect.centerY()) - (sterileRect.height() * 0.5f - sterileCornerRadius)
            val ox = maxOf(dx, 0f); val oy = maxOf(dy, 0f)
            return sqrt(ox * ox + oy * oy) + minOf(maxOf(dx, dy), 0f) - sterileCornerRadius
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
                    shapePath.moveTo(0f, -radius * 1.18f); shapePath.lineTo(radius * 0.92f, 0f)
                    shapePath.lineTo(0f, radius * 1.18f); shapePath.lineTo(-radius * 0.92f, 0f)
                    shapePath.close()
                }
                MotionOverlayService.SHAPE_STAR -> {
                    val outer = radius * 1.24f; val inner = radius * 0.54f
                    for (i in 0 until 10) {
                        val r = if (i % 2 == 0) outer else inner
                        val a = Math.toRadians((i * 36 - 90).toDouble())
                        val px = (cos(a) * r).toFloat(); val py = (sin(a) * r).toFloat()
                        if (i == 0) shapePath.moveTo(px, py) else shapePath.lineTo(px, py)
                    }
                    shapePath.close()
                }
            }
        }

        private fun drawSingleShape(canvas: Canvas, x: Float, y: Float, r: Float, rot: Float, shY: Float, pIn: Float, pOut: Float) {
            if (shapeMode == MotionOverlayService.SHAPE_CIRCLE) {
                canvas.drawCircle(x, y + shY, r + pOut, shadowOuterPaint)
                canvas.drawCircle(x, y + shY, r + pIn, shadowInnerPaint)
                canvas.drawCircle(x, y, r, dotPaint)
                return
            }
            canvas.save()
            canvas.translate(x, y); canvas.rotate(rot)
            canvas.save(); canvas.translate(0f, shY)
            buildShapePath(r + pOut); canvas.drawPath(shapePath, shadowOuterPaint)
            buildShapePath(r + pIn); canvas.drawPath(shapePath, shadowInnerPaint)
            canvas.restore()
            buildShapePath(r); canvas.drawPath(shapePath, dotPaint)
            canvas.restore()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat(); val h = height.toFloat()
            if (w <= 0f || h <= 0f) return

            val cardCorner = dp(18f)
            cardRect.set(0f, 0f, w, h)
            bgPaint.color = Color.argb(115, 10, 14, 22)
            canvas.drawRoundRect(cardRect, cardCorner, cardCorner, bgPaint)

            val bezelCorner = dp(14f)
            bgPaint.color = Color.parseColor("#0A0D13")
            canvas.drawRoundRect(bezelRect, bezelCorner, bezelCorner, bgPaint)

            screenClipPath.reset()
            screenClipPath.addRoundRect(
                bezelRect.left + dp(2.5f), bezelRect.top + dp(2.5f),
                bezelRect.right - dp(2.5f), bezelRect.bottom - dp(2.5f),
                dp(11f), dp(11f), Path.Direction.CW
            )
            canvas.save()
            canvas.clipPath(screenClipPath)

            val bandH = usableH / 3f
            for (i in 0 until 3) {
                bgPaint.color = swatchBgColors[i]
                val bTop = frameTop + i * bandH
                canvas.drawRect(bezelRect.left, bTop, bezelRect.right, if (i == 2) bezelRect.bottom else bTop + bandH, bgPaint)
            }

            val userAlpha = (opacityPercent / 100f * 255f).roundToInt().coerceIn(64, 255)
            val shadowRgb = if (Color.luminance(dotColor) < 0.35f) 255 else 0
            val rCol = Color.red(dotColor); val gCol = Color.green(dotColor); val bCol = Color.blue(dotColor)

            val effScale = RaindropLayout.effectiveScale(sizeScale)
            val baseMiniPx = RaindropLayout.BASE_DOT_DP * pxPerMiniDp * effScale
            val padScale = effScale.coerceAtMost(1.6f)
            val shapeReach = if (shapeMode == MotionOverlayService.SHAPE_CIRCLE) 1.0f else 1.24f

            val innerL = sterileRect.left + sterileCornerRadius; val innerR = sterileRect.right - sterileCornerRadius
            val innerT = sterileRect.top + sterileCornerRadius; val innerB = sterileRect.bottom - sterileCornerRadius
            val hasInner = innerL < innerR && innerT < innerB

            canvas.save()
            canvas.clipRect(frameLeft, frameTop, frameRight, frameBottom)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) canvas.clipOutPath(sterilePath)
            else {
                @Suppress("DEPRECATION")
                canvas.clipPath(sterilePath, Region.Op.DIFFERENCE)
            }

            if (patternMode == MotionOverlayService.PATTERN_RAINDROP) {
                val clusters = rintikEngine.clusters
                for (ci in clusters.indices) {
                    val c = clusters[ci]
                    if (c.resting || c.members.isEmpty()) continue
                    val mainFullR = baseMiniPx * c.members[0].sizeFactor

                    for (mi in c.members.indices) {
                        val m = c.members[mi]
                        if (!RintikEngine.evaluateMember(c.ageSec, m, evalOut)) continue
                        val lifeA = evalOut[0]
                        val lifeS = evalOut[1]

                        val memberFullR = baseMiniPx * m.sizeFactor
                        RintikEngine.computeMemberOffset(m, mainFullR, memberFullR, pxPerMiniDp, offsetOut)
                        val dx = c.xPx + offsetOut[0]
                        val dy = c.yPx + offsetOut[1]

                        if (hasInner && dx > innerL && dx < innerR && dy > innerT && dy < innerB) continue
                        val sdf = distanceToSterile(dx, dy)
                        if (sdf <= 0f) continue

                        val rBeforeEdge = memberFullR * lifeS
                        val growDist = maxOf(innerGrowBandPx, rBeforeEdge * shapeReach * 1.15f)
                        val tN = (sdf / growDist).coerceIn(0f, 1f)
                        val smoothS = tN * tN * (3f - 2f * tN)
                        val sterileS = minOf(smoothS, (sdf / (rBeforeEdge * shapeReach)).coerceIn(0f, 1f))
                        if (sterileS <= 0.04f) continue

                        val r = (rBeforeEdge * sterileS).coerceAtLeast(0.45f)
                        val edgeA = if (spreadMode == MotionOverlayService.SIDE_COUNT_AUTO) {
                            smoothS
                        } else if (sterileS < 0.35f) {
                            sterileS / 0.35f
                        } else {
                            1f
                        }
                        val barDim = if (dy < frameTop + miniStatusBarH) 0.72f else 1.0f
                        val dotA = (userAlpha * m.alphaWeight * lifeA * edgeA * barDim).roundToInt().coerceIn(0, 255)
                        if (dotA < 4) continue

                        SmoothExtrudeRenderer.draw(
                            canvas = canvas,
                            paint = extrudePaint,
                            state = previewExtrude,
                            dotX = dx,
                            dotY = dy,
                            dotRadiusPx = r,
                            dotColorRgb = dotColor,
                            dotAlphaInt = dotA,
                            dotLifeAlpha = lifeA,
                            density = pxPerMiniDp,
                            enabled = extrudeEnabled,
                            intensityPercent = extrudeIntensity
                        )

                        val shS = (sterileS * lifeS).coerceIn(0.2f, 1f)
                        shadowOuterPaint.color = Color.argb((dotA * 0.16f).toInt(), shadowRgb, shadowRgb, shadowRgb)
                        shadowInnerPaint.color = Color.argb((dotA * 0.30f).toInt(), shadowRgb, shadowRgb, shadowRgb)
                        dotPaint.color = Color.argb(dotA, rCol, gCol, bCol)
                        val rot = shapeAngle + (m.seed % 360) * 0.25f
                        drawSingleShape(
                            canvas, dx, dy, r, rot,
                            0.5f * pxPerMiniDp * padScale * shS,
                            0.7f * pxPerMiniDp * padScale * shS,
                            1.5f * pxPerMiniDp * padScale * shS
                        )
                    }
                }
            } else {
                val isDynamic = patternMode == MotionOverlayService.PATTERN_DYNAMIC
                val bleed = 12f * pxPerMiniDp * effScale.coerceAtMost(2.5f)
                val baseOriginX = frameLeft - bleed + wrapMod(worldOffsetX, tileW) - tileW
                val baseOriginY = frameTop - bleed + wrapMod(worldOffsetY, tileH) - tileH
                val txCount = ceil((usableW + bleed * 2f) / tileW).toInt() + 2
                val tyCount = ceil((usableH + bleed * 2f) / tileH).toInt() + 2

                for (ty in 0 until tyCount) {
                    val tileY = baseOriginY + ty * tileH
                    for (tx in 0 until txCount) {
                        val tileX = baseOriginX + tx * tileW
                        for (i in drops.indices) {
                            val p = drops[i]
                            var dx = tileX + p.u * tileW
                            var dy = tileY + p.v * tileH
                            if (isDynamic) {
                                dx += 2.4f * pxPerMiniDp * sin(dynamicPhase * 0.85f + p.seed * 1.13f)
                                dy += 2.4f * pxPerMiniDp * cos(dynamicPhase * 0.8f + p.seed * 1.47f)
                            }
                            if (dx < frameLeft - bleed || dx > frameRight + bleed || dy < frameTop - bleed || dy > frameBottom + bleed) continue
                            if (hasInner && dx > innerL && dx < innerR && dy > innerT && dy < innerB) continue

                            val sdf = distanceToSterile(dx, dy)
                            if (sdf <= 0f) continue

                            val dynS = if (isDynamic) (0.90f + 0.20f * sin(dynamicPhase + p.seed * 1.37f)) else 1f
                            val fullR = baseMiniPx * p.sizeFactor * dynS
                            val growDist = maxOf(innerGrowBandPx, fullR * shapeReach * 1.15f)
                            val tN = (sdf / growDist).coerceIn(0f, 1f)
                            val smoothS = tN * tN * (3f - 2f * tN)
                            val sterileS = minOf(smoothS, (sdf / (fullR * shapeReach)).coerceIn(0f, 1f))
                            if (sterileS <= 0.04f) continue

                            val r = (fullR * sterileS).coerceAtLeast(0.5f)
                            val edgeA = if (spreadMode == MotionOverlayService.SIDE_COUNT_AUTO) {
                                smoothS
                            } else if (sterileS < 0.35f) {
                                sterileS / 0.35f
                            } else {
                                1f
                            }
                            val barDim = if (dy < frameTop + miniStatusBarH) 0.72f else 1.0f
                            val dotA = (userAlpha * p.alphaFactor * edgeA * barDim).roundToInt().coerceIn(0, 255)
                            if (dotA < 4) continue

                            SmoothExtrudeRenderer.draw(
                                canvas = canvas,
                                paint = extrudePaint,
                                state = previewExtrude,
                                dotX = dx,
                                dotY = dy,
                                dotRadiusPx = r,
                                dotColorRgb = dotColor,
                                dotAlphaInt = dotA,
                                dotLifeAlpha = 1f,
                                density = pxPerMiniDp,
                                enabled = extrudeEnabled,
                                intensityPercent = extrudeIntensity
                            )

                            val shS = sterileS.coerceIn(0.2f, 1f)
                            shadowOuterPaint.color = Color.argb((dotA * 0.16f).toInt(), shadowRgb, shadowRgb, shadowRgb)
                            shadowInnerPaint.color = Color.argb((dotA * 0.30f).toInt(), shadowRgb, shadowRgb, shadowRgb)
                            dotPaint.color = Color.argb(dotA, rCol, gCol, bCol)
                            val rot = shapeAngle + (p.seed % 360) * 0.25f + if (isDynamic) p.seed * 6f else 0f
                            drawSingleShape(canvas, dx, dy, r, rot, 0.5f * pxPerMiniDp * padScale * shS, 0.7f * pxPerMiniDp * padScale * shS, 1.5f * pxPerMiniDp * padScale * shS)
                        }
                    }
                }
            }
            canvas.restore()

            canvas.save()
            canvas.clipRect(frameLeft, frameTop, frameRight, frameBottom)
            canvas.drawPath(sterilePath, sterileBorderPaint)
            canvas.restore()

            labelPaint.color = Color.argb(145, 255, 255, 255)
            labelPaint.textSize = if (sterileRect.width() < dp(42f)) sp(5.8f) else sp(7.2f)
            labelPaint.letterSpacing = if (sterileRect.width() < dp(42f)) 0.08f else 0.14f
            labelPaint.textAlign = Paint.Align.CENTER
            canvas.drawText("STERIL", bezelRect.centerX(), frameTop + usableH * 0.5f - (labelPaint.descent() + labelPaint.ascent()) * 0.5f, labelPaint)

            bgPaint.color = Color.argb(235, 8, 11, 16)
            canvas.drawRoundRect(islandRect, islandRect.height() * 0.5f, islandRect.height() * 0.5f, bgPaint)
            canvas.restore()

            borderPaint.color = Color.argb(85, 255, 255, 255)
            canvas.drawRoundRect(bezelRect, bezelCorner, bezelCorner, borderPaint)

            val infoLeft = bezelRect.right + dp(16f)
            val infoRight = w - dp(14f)
            val infoW = infoRight - infoLeft
            if (infoW > dp(60f)) {
                val (areaName, line1, line2) = when {
                    patternMode == MotionOverlayService.PATTERN_RAINDROP -> Triple(
                        when (areaMode) {
                            MotionOverlayService.AREA_SIDES -> "Rintik · Pinggir"
                            MotionOverlayService.AREA_NO_TOP -> "Rintik · Tanpa Atas"
                            else -> "Rintik · Full"
                        },
                        "Muncul-hilang 3–6 dtk",
                        "cluster 1–3 pindah posisi"
                    )
                    areaMode == MotionOverlayService.AREA_SIDES -> Triple("Pinggir", "Rintik kiri & kanan", "atas–bawah tengah bersih")
                    areaMode == MotionOverlayService.AREA_NO_TOP -> Triple("Tanpa Atas", "Rintik kiri, kanan & bawah", "area atas dikosongkan")
                    else -> Triple("Full Sisi", "Rintik halus 4 sisi", "mengelilingi layar steril")
                }
                var cy = bezelRect.top + dp(12f)
                labelPaint.textAlign = Paint.Align.LEFT; labelPaint.letterSpacing = 0.09f
                labelPaint.textSize = sp(9.5f); labelPaint.color = Color.argb(135, 210, 224, 245)
                canvas.drawText("PREVIEW LIVE", infoLeft, cy, labelPaint)

                cy += dp(20f)
                titlePaint.textAlign = Paint.Align.LEFT; titlePaint.textSize = sp(14.5f); titlePaint.color = Color.WHITE
                canvas.drawText(areaName, infoLeft, cy, titlePaint)

                cy += dp(16f)
                descPaint.textAlign = Paint.Align.LEFT; descPaint.textSize = sp(10.5f); descPaint.color = Color.argb(165, 220, 230, 245)
                canvas.drawText(line1, infoLeft, cy, descPaint)
                cy += dp(13.5f)
                canvas.drawText(line2, infoLeft, cy, descPaint)

                val pillGap = dp(6f); val pillW = (infoW - pillGap * 2f) / 3f; val pillH = dp(34f)
                val pillTop = cy + dp(14f); val pillCorner = dp(9f)
                val pillRadius = (dp(2.4f) * effScale).coerceIn(dp(1.7f), pillH * 0.27f)

                shadowOuterPaint.color = Color.argb((userAlpha * 0.16f).toInt(), shadowRgb, shadowRgb, shadowRgb)
                shadowInnerPaint.color = Color.argb((userAlpha * 0.30f).toInt(), shadowRgb, shadowRgb, shadowRgb)
                dotPaint.color = Color.argb(userAlpha, rCol, gCol, bCol)

                for (i in 0 until 3) {
                    val pl = infoLeft + i * (pillW + pillGap)
                    pillRect.set(pl, pillTop, pl + pillW, pillTop + pillH)
                    pillClipPath.reset()
                    pillClipPath.addRoundRect(pillRect, pillCorner, pillCorner, Path.Direction.CW)
                    canvas.save()
                    canvas.clipPath(pillClipPath)
                    bgPaint.color = swatchBgColors[i]
                    canvas.drawRect(pillRect, bgPaint)
                    drawSingleShape(canvas, pillRect.centerX(), pillRect.centerY(), pillRadius, shapeAngle, dp(0.5f) * padScale, dp(0.7f) * padScale, dp(1.5f) * padScale)
                    canvas.restore()
                    borderPaint.color = Color.argb(46, 255, 255, 255)
                    canvas.drawRoundRect(pillRect, pillCorner, pillCorner, borderPaint)
                }

                val ctaH = dp(24f); val ctaBottom = bezelRect.bottom - dp(2f)
                ctaRect.set(infoLeft, ctaBottom - ctaH, infoRight, ctaBottom)
                bgPaint.color = if (isDemoRunning) Color.parseColor("#2F80ED") else Color.argb(30, 47, 128, 237)
                borderPaint.color = if (isDemoRunning) Color.argb(120, 255, 255, 255) else Color.argb(95, 100, 168, 255)
                canvas.drawRoundRect(ctaRect, ctaH * 0.5f, ctaH * 0.5f, bgPaint)
                canvas.drawRoundRect(ctaRect, ctaH * 0.5f, ctaH * 0.5f, borderPaint)

                labelPaint.textAlign = Paint.Align.CENTER; labelPaint.letterSpacing = 0.01f
                labelPaint.textSize = sp(10f)
                labelPaint.color = if (isDemoRunning) Color.WHITE else Color.parseColor("#8BC0FF")
                canvas.drawText(
                    if (isDemoRunning) "Simulasi gerak aktif…" else "Ketuk untuk tes gerak",
                    ctaRect.centerX(), ctaRect.centerY() - (labelPaint.descent() + labelPaint.ascent()) * 0.5f, labelPaint
                )
            }

            val half = borderPaint.strokeWidth / 2f
            cardRect.set(half, half, w - half, h - half)
            borderPaint.color = Color.argb(46, 255, 255, 255)
            canvas.drawRoundRect(cardRect, cardCorner, cardCorner, borderPaint)
        }
    }
}
