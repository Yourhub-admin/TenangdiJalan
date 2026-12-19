package com.tenangjalan

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    private lateinit var toggleBtn: Button

    companion object {
        const val PREFS_NAME = "tenangjalan_prefs"
        const val KEY_COLOR = "dot_color"
        const val KEY_INTENSITY = "dot_intensity"
        const val ACTION_UPDATE_STYLE = "com.tenangjalan.UPDATE_STYLE"
        var isRunning = false
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 101)
        }

        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        var selectedColor = prefs.getInt(KEY_COLOR, Color.WHITE)
        var selectedIntensity = prefs.getInt(KEY_INTENSITY, 100)

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(64, 96, 64, 64)
        }

        val title = TextView(this).apply {
            text = "TenangJalan"
            textSize = 26f
            gravity = Gravity.CENTER
        }

        val subtitle = TextView(this).apply {
            text = "Ambient Snow Motion Cues"
            textSize = 14f
            gravity = Gravity.CENTER
            setPadding(0, 8, 0, 48)
        }

        // --- Pilihan Warna Titik ---
        val colorLabel = TextView(this).apply {
            text = "Pilih Warna Titik"
            textSize = 15f
            setPadding(0, 0, 0, 20)
        }

        val colorRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 48)
        }

        val colors = listOf(
            Color.WHITE,
            Color.parseColor("#2F80ED"), // Biru terang
            Color.parseColor("#F2C94C"), // Kuning emas
            Color.parseColor("#22C55E"), // Hijau
            Color.parseColor("#111827")  // Hitam/gelap
        )

        val swatches = mutableListOf<View>()

        fun updateSwatchBorders() {
            swatches.forEachIndexed { idx, view ->
                val bg = view.background as GradientDrawable
                val isSelected = colors[idx] == selectedColor
                bg.setStroke(
                    if (isSelected) 8 else 3,
                    if (isSelected) Color.parseColor("#1C3D73") else Color.LTGRAY
                )
            }
        }

        colors.forEach { color ->
            val swatch = View(this).apply {
                layoutParams = LinearLayout.LayoutParams(96, 96).apply {
                    setMargins(16, 0, 16, 0)
                }
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(color)
                    setStroke(3, Color.LTGRAY)
                }
                setOnClickListener {
                    selectedColor = color
                    prefs.edit().putInt(KEY_COLOR, selectedColor).apply()
                    updateSwatchBorders()
                    if (isRunning) sendStyleUpdate()
                }
            }
            swatches.add(swatch)
            colorRow.addView(swatch)
        }
        updateSwatchBorders()

        // --- Pengaturan Sensitivitas / Ukuran ---
        val sizeLabel = TextView(this).apply {
            text = "Ukuran & Sensitivitas: $selectedIntensity%"
            textSize = 15f
            setPadding(0, 0, 0, 12)
        }

        val sizeSeekBar = SeekBar(this).apply {
            max = 150
            progress = selectedIntensity
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                setMargins(0, 0, 0, 56)
            }
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    val value = progress.coerceAtLeast(40)
                    selectedIntensity = value
                    sizeLabel.text = "Ukuran & Sensitivitas: $value%"
                    prefs.edit().putInt(KEY_INTENSITY, value).apply()
                    if (isRunning) sendStyleUpdate()
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            })
        }

        // --- Tombol ON / OFF ---
        toggleBtn = Button(this).apply {
            text = if (isRunning) "MATIKAN CUES" else "AKTIFKAN CUES"
            setOnClickListener {
                if (!Settings.canDrawOverlays(this@MainActivity)) {
                    Toast.makeText(
                        this@MainActivity,
                        "Aktifkan izin 'Tampilkan di atas aplikasi lain' dulu",
                        Toast.LENGTH_LONG
                    ).show()
                    val intent = Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:$packageName")
                    )
                    startActivity(intent)
                    return@setOnClickListener
                }

                val serviceIntent = Intent(this@MainActivity, MotionOverlayService::class.java)
                if (!isRunning) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        startForegroundService(serviceIntent)
                    } else {
                        startService(serviceIntent)
                    }
                    isRunning = true
                    toggleBtn.text = "MATIKAN CUES"
                } else {
                    stopService(serviceIntent)
                    isRunning = false
                    toggleBtn.text = "AKTIFKAN CUES"
                }
            }
        }

        layout.addView(title)
        layout.addView(subtitle)
        layout.addView(colorLabel)
        layout.addView(colorRow)
        layout.addView(sizeLabel)
        layout.addView(sizeSeekBar)
        layout.addView(toggleBtn)
        setContentView(layout)
    }

    override fun onResume() {
        super.onResume()
        toggleBtn.text = if (isRunning) "MATIKAN CUES" else "AKTIFKAN CUES"
    }

    private fun sendStyleUpdate() {
        val intent = Intent(ACTION_UPDATE_STYLE).apply {
            setPackage(packageName)
        }
        sendBroadcast(intent)
    }
}
