package com.tenangjalan

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputFilter
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import kotlin.math.roundToInt
import kotlin.math.sin

class MainActivity : AppCompatActivity() {

    private val prefs by lazy { getSharedPreferences(MotionConfig.PREFS_NAME, Context.MODE_PRIVATE) }
    private lateinit var settings: MotionConfig.MotionSettings

    private lateinit var previewView: LivePreviewView
    private lateinit var statusText: TextView
    private lateinit var toggleServiceBtn: Button
    private var scrollViewRef: ScrollView? = null
    private var pendingScrollY = 0

    private val expandedSections = mutableSetOf(
        "profil",
        "tampilan",
        "extrude",
        "gps",
        "update"
    )

    private val locationPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        val granted = result[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            result[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        if (granted) {
            saveAndBroadcast(rebuild = true) { putBoolean(MotionConfig.KEY_GPS_MASTER_ENABLED, true) }
        } else {
            Toast.makeText(this, "Izin lokasi diperlukan untuk GPS & Edge Pill", Toast.LENGTH_SHORT).show()
            saveAndBroadcast(rebuild = true) { putBoolean(MotionConfig.KEY_GPS_MASTER_ENABLED, false) }
        }
    }

    private val notifPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ ->
        startOverlayIfPermitted()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        settings = MotionConfig.loadAndMigrate(prefs)
        rebuildUi()
    }

    override fun onResume() {
        super.onResume()
        settings = MotionConfig.loadAndMigrate(prefs)
        updateServiceStatusUi()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()

    private fun isServiceEnabled(): Boolean =
        prefs.getBoolean(MotionConfig.KEY_SERVICE_ENABLED, false)

    private fun saveAndBroadcast(
        rebuild: Boolean = false,
        block: android.content.SharedPreferences.Editor.() -> Unit
    ) {
        pendingScrollY = scrollViewRef?.scrollY ?: pendingScrollY
        prefs.edit().apply(block).apply()
        settings = MotionConfig.loadAndMigrate(prefs)
        if (::previewView.isInitialized) {
            previewView.applySettings(settings)
        }
        if (isServiceEnabled() && Settings.canDrawOverlays(this)) {
            val intent = Intent(this, MotionOverlayService::class.java).apply {
                action = MotionConfig.ACTION_UPDATE_STYLE
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(intent)
            } else {
                startService(intent)
            }
        }
        updateServiceStatusUi()
        if (rebuild) rebuildUi()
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
        startService(intent)
        updateServiceStatusUi()
    }

    private fun updateServiceStatusUi() {
        if (!::statusText.isInitialized || !::toggleServiceBtn.isInitialized) return
        val enabled = isServiceEnabled() && Settings.canDrawOverlays(this)
        statusText.text = if (enabled) {
            "Aktif · Profil ${MotionConfig.profileById(settings.preset)?.label ?: "Kustom"}"
        } else {
            "Nonaktif · Siap digunakan"
        }
        statusText.setTextColor(if (enabled) 0xFF34D399.toInt() else 0xFF94A3B8.toInt())
        toggleServiceBtn.text = if (enabled) "Matikan Overlay" else "Aktifkan Overlay"
        toggleServiceBtn.background = roundedBg(
            if (enabled) 0xFFEF4444.toInt() else 0xFF2F80ED.toInt(),
            dp(14)
        )
    }

    private fun roundedBg(color: Int, radiusPx: Int, strokeColor: Int = 0, strokeW: Int = 0): GradientDrawable {
        return GradientDrawable().apply {
            setColor(color)
            cornerRadius = radiusPx.toFloat()
            if (strokeW > 0) setStroke(strokeW, strokeColor)
        }
    }

    private fun parseHexColorOrNull(raw: String): Int? {
        val cleaned = raw.trim().removePrefix("#")
        if (cleaned.length != 6 && cleaned.length != 8) return null
        return try {
            Color.parseColor("#$cleaned")
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private fun rebuildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF0A0F1C.toInt())
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        // Header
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

        // Scrollable content
        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }
        scrollViewRef = scroll

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(6), dp(16), dp(28))
        }

        // Live Preview Card (tap untuk toggle dark/light preview)
        previewView = LivePreviewView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(168)
            ).apply { bottomMargin = dp(14) }
            applySettings(settings)
            setOnClickListener {
                saveAndBroadcast(rebuild = false) {
                    putBoolean(MotionConfig.KEY_PREVIEW_DARK, !settings.previewDark)
                }
            }
        }
        content.addView(previewView)

        // Section 1: Profil Kendaraan
        content.addView(createCollapsibleCard("profil", "Profil Kendaraan") { card ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            val profiles = listOf(
                MotionConfig.PRESET_STOP_GO to "Stop & Go",
                MotionConfig.PRESET_CAR_MOTO to "Car / Moto",
                MotionConfig.PRESET_RAIL to "Rail"
            )
            profiles.forEach { (id, label) ->
                val selected = settings.preset == id
                val chip = TextView(this).apply {
                    text = label
                    textSize = 13f
                    gravity = Gravity.CENTER
                    setTextColor(if (selected) Color.WHITE else 0xFFCBD5E1.toInt())
                    typeface = Typeface.create(Typeface.DEFAULT, if (selected) Typeface.BOLD else Typeface.NORMAL)
                    background = roundedBg(
                        if (selected) 0xFF2F80ED.toInt() else 0xFF1E293B.toInt(),
                        dp(10)
                    )
                    setPadding(dp(10), dp(10), dp(10), dp(10))
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginEnd = dp(6)
                    }
                    setOnClickListener {
                        MotionConfig.profileById(id)?.let { p ->
                            saveAndBroadcast(rebuild = true) {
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
                row.addView(chip)
            }
            card.addView(row)
        })

        // Section 2: Tampilan Titik
        content.addView(createCollapsibleCard("tampilan", "Tampilan Titik") { card ->
            card.addView(createOptionRow("Pola", listOf(
                MotionConfig.PATTERN_RAINDROP to "Rintik",
                MotionConfig.PATTERN_DYNAMIC to "Dinamis",
                MotionConfig.PATTERN_STANDARD to "Standar"
            ), settings.pattern) { v ->
                saveAndBroadcast(rebuild = true) { putString(MotionConfig.KEY_PATTERN, v) }
            })

            card.addView(createOptionRow("Area", listOf(
                MotionConfig.AREA_SIDES to "Pinggir",
                MotionConfig.AREA_FULL to "Full Sisi"
            ), settings.areaMode) { v ->
                saveAndBroadcast(rebuild = true) {
                    putString(MotionConfig.KEY_AREA_MODE, v)
                    putString(MotionConfig.KEY_PRESET, MotionConfig.PRESET_CUSTOM)
                }
            })

            card.addView(createOptionRow("Kepadatan", listOf(
                MotionConfig.DENSITY_LOW to "Sedikit",
                MotionConfig.DENSITY_NORMAL to "Normal",
                MotionConfig.DENSITY_HIGH to "Banyak"
            ), settings.density) { v ->
                saveAndBroadcast(rebuild = true) {
                    putString(MotionConfig.KEY_DENSITY, v)
                    putString(MotionConfig.KEY_PRESET, MotionConfig.PRESET_CUSTOM)
                }
            })

            card.addView(createOptionRow("Bentuk", listOf(
                MotionConfig.SHAPE_CIRCLE to "Bulat",
                MotionConfig.SHAPE_SQUARE to "Kotak",
                MotionConfig.SHAPE_DIAMOND to "Wajik",
                MotionConfig.SHAPE_TRIANGLE to "Segitiga",
                MotionConfig.SHAPE_STAR to "Bintang"
            ), settings.shape) { v ->
                saveAndBroadcast(rebuild = true) { putString(MotionConfig.KEY_SHAPE, v) }
            })

            // Warna cepat + Manual Hex Input
            val colors = listOf(
                0xFFFFFFFF.toInt(),
                0xFF38BDF8.toInt(),
                0xFF34D399.toInt(),
                0xFFFBBF24.toInt(),
                0xFFF472B6.toInt(),
                0xFFA78BFA.toInt(),
                0xFF1C3D73.toInt()
            )
            val colorScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
            val colorRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(8), 0, dp(6))
            }
            colors.forEach { c ->
                val isSel = settings.dotColor == c
                val swatch = View(this).apply {
                    background = roundedBg(
                        c,
                        dp(16),
                        if (isSel) 0xFF2F80ED.toInt() else 0x33FFFFFF,
                        if (isSel) dp(3) else dp(1)
                    )
                    layoutParams = LinearLayout.LayoutParams(dp(32), dp(32)).apply { marginEnd = dp(10) }
                    setOnClickListener {
                        saveAndBroadcast(rebuild = true) { putInt(MotionConfig.KEY_COLOR, c) }
                    }
                }
                colorRow.addView(swatch)
            }
            colorScroll.addView(colorRow)
            card.addView(colorScroll)

            val hexRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(2), 0, dp(6))
            }
            val hexInput = EditText(this).apply {
                setText(MotionConfig.colorToHex(settings.dotColor))
                hint = "#FFFFFF"
                textSize = 13f
                setTextColor(Color.WHITE)
                setHintTextColor(0xFF64748B.toInt())
                background = roundedBg(0xFF1E293B.toInt(), dp(8), 0x33FFFFFF, dp(1))
                setPadding(dp(12), dp(8), dp(12), dp(8))
                filters = arrayOf(InputFilter.LengthFilter(9))
                imeOptions = EditorInfo.IME_ACTION_DONE
                isSingleLine = true
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(8)
                }
            }
            val applyHexBtn = Button(this).apply {
                text = "Terapkan Hex"
                textSize = 12f
                isAllCaps = false
                setTextColor(Color.WHITE)
                background = roundedBg(0xFF2F80ED.toInt(), dp(8))
                setPadding(dp(12), dp(8), dp(12), dp(8))
                setOnClickListener {
                    val parsed = parseHexColorOrNull(hexInput.text.toString())
                    if (parsed != null) {
                        saveAndBroadcast(rebuild = true) { putInt(MotionConfig.KEY_COLOR, parsed) }
                    } else {
                        Toast.makeText(this@MainActivity, "Format hex tidak valid (contoh: #FFFFFF)", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            hexInput.setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_DONE) {
                    applyHexBtn.performClick()
                    true
                } else false
            }
            hexRow.addView(hexInput)
            hexRow.addView(applyHexBtn)
            card.addView(hexRow)

            card.addView(createSlider(
                "Ukuran Titik", settings.size, MotionConfig.MIN_DOT_SIZE, MotionConfig.MAX_DOT_SIZE, "%"
            ) { v ->
                saveAndBroadcast {
                    putInt(MotionConfig.KEY_SIZE, v)
                    putString(MotionConfig.KEY_PRESET, MotionConfig.PRESET_CUSTOM)
                }
            })

            card.addView(createSlider(
                "Opasitas", settings.opacity, MotionConfig.MIN_OPACITY, MotionConfig.MAX_OPACITY, "%"
            ) { v ->
                saveAndBroadcast {
                    putInt(MotionConfig.KEY_OPACITY, v)
                    putString(MotionConfig.KEY_PRESET, MotionConfig.PRESET_CUSTOM)
                }
            })

            card.addView(createSlider(
                "Sebaran Pinggir", settings.spreadPercent, MotionConfig.MIN_SPREAD, MotionConfig.MAX_SPREAD, "%"
            ) { v ->
                saveAndBroadcast {
                    putInt(MotionConfig.KEY_SPREAD_PERCENT, v)
                    putString(MotionConfig.KEY_PRESET, MotionConfig.PRESET_CUSTOM)
                }
            })

            card.addView(createSlider(
                "Sensitivitas Gerak", settings.sensitivity, MotionConfig.MIN_SENSITIVITY, MotionConfig.MAX_SENSITIVITY, "%"
            ) { v ->
                saveAndBroadcast {
                    putInt(MotionConfig.KEY_SENSITIVITY, v)
                    putString(MotionConfig.KEY_PRESET, MotionConfig.PRESET_CUSTOM)
                }
            })
        })

        // Section 3: Running Extrude
        content.addView(createCollapsibleCard("extrude", "Running Extrude (Ekor Gerak)") { card ->
            card.addView(createSwitchRow("Aktifkan Ekor", settings.extrudeEnabled) { checked ->
                saveAndBroadcast(rebuild = true) {
                    putBoolean(MotionConfig.KEY_EXTRUDE_ENABLED, checked)
                    putString(MotionConfig.KEY_PRESET, MotionConfig.PRESET_CUSTOM)
                }
            })

            if (settings.extrudeEnabled) {
                card.addView(createOptionRow("Mode", listOf(
                    MotionConfig.EXTRUDE_MODE_IMPULSE to "Impulse",
                    MotionConfig.EXTRUDE_MODE_SPEED to "Speed"
                ), settings.extrudeMode) { v ->
                    saveAndBroadcast(rebuild = true) { putString(MotionConfig.KEY_EXTRUDE_MODE, v) }
                })

                card.addView(createOptionRow("Gaya", listOf(
                    MotionConfig.EXTRUDE_STYLE_SOLID to "Solid",
                    MotionConfig.EXTRUDE_STYLE_DASHED to "Putus"
                ), settings.extrudeStyle) { v ->
                    saveAndBroadcast(rebuild = true) { putString(MotionConfig.KEY_EXTRUDE_STYLE, v) }
                })

                card.addView(createSlider(
                    "Panjang Ekor", settings.extrudeLength, MotionConfig.MIN_EXTRUDE_LENGTH, MotionConfig.MAX_EXTRUDE_LENGTH, "%"
                ) { v ->
                    saveAndBroadcast { putInt(MotionConfig.KEY_EXTRUDE_LENGTH, v) }
                })

                card.addView(createSlider(
                    "Ketebalan", settings.extrudeThickness, MotionConfig.MIN_EXTRUDE_THICKNESS, MotionConfig.MAX_EXTRUDE_THICKNESS, "%"
                ) { v ->
                    saveAndBroadcast { putInt(MotionConfig.KEY_EXTRUDE_THICKNESS, v) }
                })

                card.addView(createSlider(
                    "Intensitas", settings.extrudeIntensity, MotionConfig.MIN_EXTRUDE_INTENSITY, MotionConfig.MAX_EXTRUDE_INTENSITY, "%"
                ) { v ->
                    saveAndBroadcast { putInt(MotionConfig.KEY_EXTRUDE_INTENSITY, v) }
                })
            }
        })

        // Section 4: GPS & Stealth Edge Pill
        content.addView(createCollapsibleCard("gps", "GPS & Stealth Speed Pill") { card ->
            card.addView(createSwitchRow("Auto-Pause saat Diam", settings.smartPauseEnabled) { checked ->
                saveAndBroadcast(rebuild = true) { putBoolean(MotionConfig.KEY_SMART_PAUSE, checked) }
            })

            card.addView(createSwitchRow("Aktifkan GPS Master", settings.gpsMasterEnabled) { checked ->
                if (checked && ContextCompat.checkSelfPermission(
                        this, Manifest.permission.ACCESS_FINE_LOCATION
                    ) != PackageManager.PERMISSION_GRANTED
                ) {
                    locationPermLauncher.launch(
                        arrayOf(
                            Manifest.permission.ACCESS_FINE_LOCATION,
                            Manifest.permission.ACCESS_COARSE_LOCATION
                        )
                    )
                } else {
                    saveAndBroadcast(rebuild = true) { putBoolean(MotionConfig.KEY_GPS_MASTER_ENABLED, checked) }
                }
            })

            if (settings.gpsMasterEnabled) {
                card.addView(createSwitchRow("Tampilkan Edge Pill", settings.edgePillEnabled) { checked ->
                    saveAndBroadcast(rebuild = true) { putBoolean(MotionConfig.KEY_EDGE_PILL_ENABLED, checked) }
                })

                card.addView(createOptionRow("Sisi Pill", listOf(
                    MotionConfig.EDGE_PILL_LEFT to "Kiri",
                    MotionConfig.EDGE_PILL_RIGHT to "Kanan"
                ), settings.edgePillSide) { v ->
                    saveAndBroadcast(rebuild = true) { putString(MotionConfig.KEY_EDGE_PILL_SIDE, v) }
                })

                card.addView(createSlider(
                    "Posisi Vertikal Pill",
                    settings.edgePillYPercent,
                    MotionConfig.MIN_EDGE_PILL_Y,
                    MotionConfig.MAX_EDGE_PILL_Y,
                    "%"
                ) { v ->
                    saveAndBroadcast { putInt(MotionConfig.KEY_EDGE_PILL_Y_PERCENT, v) }
                })
            }
        })

        // Section 5: Pembaruan Aplikasi
        content.addView(createCollapsibleCard("update", "Pembaruan Aplikasi") { card ->
            val currentVersion = try {
                packageManager.getPackageInfo(packageName, 0).versionName ?: "1.0.0"
            } catch (_: Exception) {
                "1.0.0"
            }

            card.addView(TextView(this).apply {
                text = "Versi saat ini: v$currentVersion"
                textSize = 12f
                setTextColor(0xFF94A3B8.toInt())
                setPadding(0, 0, 0, dp(10))
            })

            card.addView(Button(this).apply {
                text = "Cek Update Sekarang"
                textSize = 13f
                isAllCaps = false
                setTextColor(Color.WHITE)
                background = roundedBg(0xFF1E293B.toInt(), dp(10), 0x33FFFFFF, dp(1))
                setPadding(dp(12), dp(10), dp(12), dp(10))
                setOnClickListener {
                    Toast.makeText(this@MainActivity, "Mengecek versi terbaru...", Toast.LENGTH_SHORT).show()
                    UpdateChecker.checkForUpdate(this@MainActivity, currentVersion)
                }
            })
        })

        scroll.addView(content)
        root.addView(scroll)
        setContentView(root)
        updateServiceStatusUi()

        scroll.post {
            scroll.scrollTo(0, pendingScrollY)
        }
    }

    private fun createCollapsibleCard(
        key: String,
        title: String,
        builder: (LinearLayout) -> Unit
    ): LinearLayout {
        val isExpanded = expandedSections.contains(key)
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBg(0xFF111827.toInt(), dp(16), 0x1AFFFFFF, dp(1))
            setPadding(dp(16), dp(14), dp(16), dp(14))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
        }

        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, if (isExpanded) dp(10) else 0)
        }
        headerRow.addView(TextView(this).apply {
            text = title
            textSize = 14f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(0xFFE2E8F0.toInt())
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        headerRow.addView(TextView(this).apply {
            text = if (isExpanded) "−" else "+"
            textSize = 18f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(0xFF94A3B8.toInt())
        })
        headerRow.setOnClickListener {
            pendingScrollY = scrollViewRef?.scrollY ?: 0
            if (expandedSections.contains(key)) expandedSections.remove(key) else expandedSections.add(key)
            rebuildUi()
        }
        card.addView(headerRow)

        if (isExpanded) {
            val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            builder(body)
            card.addView(body)
        }
        return card
    }

    private fun createOptionRow(
        label: String,
        options: List<Pair<String, String>>,
        selectedValue: String,
        onSelect: (String) -> Unit
    ): View {
        val wrapper = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(4), 0, dp(8))
        }
        wrapper.addView(TextView(this).apply {
            text = label
            textSize = 12f
            setTextColor(0xFF94A3B8.toInt())
            setPadding(0, 0, 0, dp(6))
        })
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        options.forEach { (id, textLabel) ->
            val sel = id == selectedValue
            val btn = TextView(this).apply {
                text = textLabel
                textSize = 12f
                gravity = Gravity.CENTER
                setTextColor(if (sel) Color.WHITE else 0xFFCBD5E1.toInt())
                typeface = Typeface.create(Typeface.DEFAULT, if (sel) Typeface.BOLD else Typeface.NORMAL)
                background = roundedBg(if (sel) 0xFF2F80ED.toInt() else 0xFF1E293B.toInt(), dp(8))
                setPadding(dp(6), dp(8), dp(6), dp(8))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(4)
                }
                setOnClickListener { onSelect(id) }
            }
            row.addView(btn)
        }
        wrapper.addView(row)
        return wrapper
    }

    private fun createSwitchRow(label: String, checked: Boolean, onChanged: (Boolean) -> Unit): View {
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, dp(6))
            addView(TextView(this@MainActivity).apply {
                text = label
                textSize = 13f
                setTextColor(0xFFE2E8F0.toInt())
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            addView(Switch(this@MainActivity).apply {
                isChecked = checked
                setOnCheckedChangeListener { _, isChecked -> onChanged(isChecked) }
            })
        }
    }

    private fun createSlider(
        label: String,
        value: Int,
        min: Int,
        max: Int,
        suffix: String,
        onChanged: (Int) -> Unit
    ): View {
        val wrapper = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(6), 0, dp(4))
        }
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val valueTv = TextView(this).apply {
            text = "$value$suffix"
            textSize = 12f
            setTextColor(0xFF38BDF8.toInt())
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
            this.max = max - min
            progress = (value - min).coerceIn(0, max - min)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    val v = min + progress
                    valueTv.text = "$v$suffix"
                    if (fromUser) onChanged(v)
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
                override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
            })
        }
        wrapper.addView(seek)
        return wrapper
    }

    // --- Live Preview Widget ---
    private class LivePreviewView(context: Context) : View(context) {
        private var activeSettings: MotionConfig.MotionSettings? = null
        private var cachedDensity: String = ""
        private var points: List<RaindropLayout.DropPoint> = emptyList()
        private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val shapePath = Path()
        private val shapeRect = RectF()
        private val clipPath = Path()
        private val rect = RectF()
        private val pxPerDp = context.resources.displayMetrics.density
        private var animTime = 0f

        private val ticker = object : Runnable {
            override fun run() {
                animTime += 0.032f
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

        fun applySettings(s: MotionConfig.MotionSettings) {
            activeSettings = s
            if (cachedDensity != s.density) {
                cachedDensity = s.density
                points = RaindropLayout.generateTile(s.density)
            }
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val s = activeSettings ?: return
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0 || h <= 0) return

            rect.set(0f, 0f, w, h)
            clipPath.reset()
            clipPath.addRoundRect(rect, 18f * pxPerDp, 18f * pxPerDp, Path.Direction.CW)
            canvas.save()
            canvas.clipPath(clipPath)

            val palette = MotionConfig.previewThemeById(s.previewTheme)
            val c1 = if (s.previewDark) palette.startColor else MotionConfig.PREVIEW_LIGHT_START
            val c2 = if (s.previewDark) palette.endColor else MotionConfig.PREVIEW_LIGHT_END
            bgPaint.shader = LinearGradient(0f, 0f, w, h, c1, c2, Shader.TileMode.CLAMP)
            canvas.drawRect(rect, bgPaint)

            val r = Color.red(s.dotColor)
            val g = Color.green(s.dotColor)
            val b = Color.blue(s.dotColor)
            val baseAlpha = (s.opacity / 100f) * 255f
            val baseRadius = (RaindropLayout.BASE_DOT_DP * 0.72f * pxPerDp *
                RaindropLayout.effectiveScale(s.size / 100f))

            val driftX = sin(animTime * 0.7f) * 24f * pxPerDp
            val (sideBand, horizBand) = RaindropLayout.computeBandsPx(
                usableW = w,
                usableH = h,
                isLandscape = true,
                spreadPercent = s.spreadPercent,
                sizeScale = s.size / 100f,
                pxPerDp = pxPerDp * 0.65f
            )

            for (pt in points) {
                val px = ((pt.u * w + driftX) % w + w) % w
                val py = pt.v * h
                val inSide = px <= sideBand || px >= w - sideBand
                val inHoriz = s.areaMode == MotionConfig.AREA_FULL &&
                    (py <= horizBand || py >= h - horizBand)
                if (!inSide && !inHoriz) continue

                val life = if (s.pattern == MotionConfig.PATTERN_RAINDROP) {
                    (0.45f + 0.55f * sin(animTime * 1.1f + (pt.seed % 67) * 0.2f)).coerceIn(0.15f, 1f)
                } else 1f
                val alphaInt = (baseAlpha * pt.alphaFactor * life).roundToInt().coerceIn(0, 255)
                val rad = baseRadius * pt.sizeFactor
                dotPaint.color = Color.argb(alphaInt, r, g, b)

                if (s.shape == MotionConfig.SHAPE_CIRCLE) {
                    canvas.drawCircle(px, py, rad, dotPaint)
                } else {
                    canvas.save()
                    canvas.translate(px, py)
                    ShapeRenderer.buildShapePath(s.shape, rad, shapePath, shapeRect)
                    canvas.drawPath(shapePath, dotPaint)
                    canvas.restore()
                }
            }

            canvas.restore()
        }
    }
}
