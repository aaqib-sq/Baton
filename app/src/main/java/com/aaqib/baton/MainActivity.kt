package com.aaqib.baton

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat

class MainActivity : AppCompatActivity() {

    private lateinit var statusBanner: TextView
    private lateinit var metaBanner: TextView
    private lateinit var btnAppA: Button
    private lateinit var btnAppB: Button
    private lateinit var btnTogglePill: Button
    private lateinit var btnBattery: Button
    private lateinit var logText: TextView

    private val storeListener: () -> Unit = { runOnUiThread { refreshUi() } }
    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppProfiles.load(applicationContext)
        BatonNotifier.ensureChannels(applicationContext)
        RelayStore.loadState(applicationContext)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !BatonNotifier.hasNotificationPermission(applicationContext)
        ) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 101)
        }

        val pkgInfo = packageManager.getPackageInfo(packageName, 0)
        val verName = pkgInfo.versionName ?: "0.1"

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0E1117"))
            setPadding(dp(16), dp(22), dp(16), dp(16))
        }

        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(8))
        }
        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        val title = TextView(this).apply {
            text = "Baton"
            textSize = 22f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#F5A623"))
        }
        val sub = TextView(this).apply {
            text = "v$verName • Deterministic AI Relay"
            textSize = 12f
            setTextColor(Color.parseColor("#9CA3AF"))
        }
        titleCol.addView(title)
        titleCol.addView(sub)

        metaBanner = TextView(this).apply {
            textSize = 11f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#F5A623"))
            setPadding(dp(10), dp(5), dp(10), dp(5))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#161B22"))
                cornerRadius = dp(8).toFloat()
                setStroke(dp(1), Color.parseColor("#2A3342"))
            }
        }
        headerRow.addView(titleCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        headerRow.addView(metaBanner)

        statusBanner = TextView(this).apply {
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }

        val pickRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(10), 0, dp(6))
        }
        btnAppA = makeButton("A (Arch): Gemini", "#161B22", "#F5A623", "#2A3342") {
            val next = AppProfiles.cycleAppA(applicationContext)
            RelayStore.log("Selected App A = ${next.displayName}")
            refreshUi()
        }
        btnAppB = makeButton("B (Build): Muse", "#161B22", "#60A5FA", "#2A3342") {
            val next = AppProfiles.cycleAppB(applicationContext)
            RelayStore.log("Selected App B = ${next.displayName}")
            refreshUi()
        }
        pickRow.addView(btnAppA, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) })
        pickRow.addView(btnAppB, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        val contractRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, dp(6))
        }
        val btnContractA = makeButton("Copy Rule A (Arch)", "#161B22", "#34D399", "#2A3342") {
            copyToClipboard("Baton Contract A", EnvelopeParser.buildPeerContract(true), "Architect contract copied!")
        }
        val btnContractB = makeButton("Copy Rule B (Build)", "#161B22", "#34D399", "#2A3342") {
            copyToClipboard("Baton Contract B", EnvelopeParser.buildPeerContract(false), "Builder contract copied!")
        }
        contractRow.addView(btnContractA, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) })
        contractRow.addView(btnContractB, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        val actionRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, dp(10))
        }
        val btnSettings = makeButton("Access", "#F5A623", "#0E1117") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        btnBattery = makeButton("Battery", "#161B22", "#FBBF24", "#2A3342") {
            openBatterySettings()
        }
        btnTogglePill = makeButton("Hide", "#161B22", "#F3F4F6", "#2A3342") {
            RelayStore.toggleOverlay()
        }
        val btnCopyLog = makeButton("Copy Log", "#161B22", "#F5A623", "#2A3342") {
            copyToClipboard("Baton Log", RelayStore.buildLogReport(), "Log copied!")
        }
        val btnClear = makeButton("Reset", "#2A1215", "#F87171", "#4C1D24") {
            RelayStore.clearLogs(applicationContext)
        }
        actionRow.addView(btnSettings, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.9f).apply { marginEnd = dp(4) })
        actionRow.addView(btnBattery, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.9f).apply { marginEnd = dp(4) })
        actionRow.addView(btnTogglePill, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.7f).apply { marginEnd = dp(4) })
        actionRow.addView(btnCopyLog, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(4) })
        actionRow.addView(btnClear, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.8f))

        val scroll = ScrollView(this).apply {
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#161B22"))
                cornerRadius = dp(12).toFloat()
                setStroke(dp(1), Color.parseColor("#2A3342"))
            }
            setPadding(dp(12), dp(12), dp(12), dp(12))
        }

        logText = TextView(this).apply {
            textSize = 11.5f
            typeface = Typeface.MONOSPACE
            setTextColor(Color.parseColor("#E5E7EB"))
            setTextIsSelectable(true)
        }
        scroll.addView(logText)

        root.addView(headerRow)
        root.addView(statusBanner)
        root.addView(pickRow)
        root.addView(contractRow)
        root.addView(actionRow)
        root.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

        setContentView(root)
    }

    private fun openBatterySettings() {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        if (pm.isIgnoringBatteryOptimizations(packageName)) {
            Toast.makeText(this, "Battery already unrestricted!", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                data = Uri.parse("package:$packageName")
            })
        } catch (_: Exception) {
            startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }
    }

    private fun copyToClipboard(label: String, text: String, toast: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
        Toast.makeText(this, toast, Toast.LENGTH_SHORT).show()
    }

    private fun makeButton(
        label: String,
        bgHex: String,
        fgHex: String,
        strokeHex: String? = null,
        onClick: () -> Unit
    ): Button {
        return Button(this).apply {
            text = label
            isAllCaps = false
            textSize = 11f
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor(fgHex))
            background = GradientDrawable().apply {
                setColor(Color.parseColor(bgHex))
                cornerRadius = dp(10).toFloat()
                if (strokeHex != null) setStroke(dp(1), Color.parseColor(strokeHex))
            }
            setOnClickListener { onClick() }
        }
    }

    override fun onResume() {
        super.onResume()
        RelayStore.addListener(storeListener)
        refreshUi()
    }

    override fun onPause() {
        super.onPause()
        RelayStore.removeListener(storeListener)
    }

    private fun refreshUi() {
        val active = RelayStore.isServiceConnected
        val reasonPart = if (RelayStore.pauseReason != null) "(${RelayStore.pauseReason})" else ""
        statusBanner.text = if (active) {
            "● ACTIVE [${RelayStore.state.name}$reasonPart] — ${RelayStore.lastStatus}"
        } else {
            "○ OFF — Enable Baton in Accessibility"
        }
        statusBanner.setTextColor(Color.parseColor(if (active) "#34D399" else "#F87171"))
        statusBanner.background = GradientDrawable().apply {
            setColor(Color.parseColor(if (active) "#0D281E" else "#2A1215"))
            cornerRadius = dp(10).toFloat()
            setStroke(dp(1), Color.parseColor(if (active) "#14532D" else "#4C1D24"))
        }
        metaBanner.text = "Turn ${RelayStore.turnCounter}/${RelayStore.maxTurns}"
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        btnBattery.text = if (pm.isIgnoringBatteryOptimizations(packageName)) "Bat ✓" else "Battery"
        btnAppA.text = "A (Arch): ${AppProfiles.getAppA().displayName}"
        btnAppB.text = "B (Build): ${AppProfiles.getAppB().displayName}"
        btnTogglePill.text = if (RelayStore.overlayVisible) "Hide" else "Show"
        logText.text = RelayStore.buildLogReport()
    }
}
