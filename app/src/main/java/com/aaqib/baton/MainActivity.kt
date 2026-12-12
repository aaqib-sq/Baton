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
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat

class MainActivity : AppCompatActivity() {

    private lateinit var statusDot: TextView
    private lateinit var statusLabel: TextView
    private lateinit var turnBadge: TextView
    private lateinit var appAName: TextView
    private lateinit var appBName: TextView
    private lateinit var btnAccess: TextView
    private lateinit var btnBattery: TextView
    private lateinit var btnTogglePill: TextView
    private lateinit var logText: TextView

    private val storeListener: () -> Unit = { runOnUiThread { refreshUi() } }
    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, true)
        window.statusBarColor = Color.parseColor("#0B0E14")
        window.navigationBarColor = Color.parseColor("#0B0E14")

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
            setBackgroundColor(Color.parseColor("#0B0E14"))
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }

        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(dp(16), bars.top + dp(14), dp(16), bars.bottom + dp(14))
            insets
        }

        // 1. Top Header
        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(12))
        }
        val titleCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val title = TextView(this).apply {
            text = "Baton"
            textSize = 24f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#F5A623"))
        }
        val sub = TextView(this).apply {
            text = "v$verName • AI-to-AI Relay"
            textSize = 12f
            setTextColor(Color.parseColor("#8B95A5"))
        }
        titleCol.addView(title)
        titleCol.addView(sub)

        turnBadge = TextView(this).apply {
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#F5A623"))
            setPadding(dp(12), dp(6), dp(12), dp(6))
            background = roundRect("#161C26", 20, "#2A3444")
        }
        headerRow.addView(titleCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        headerRow.addView(turnBadge)

        // 2. Live Status Card
        val statusCard = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = roundRect("#121721", 14, "#222B3A")
        }
        statusDot = TextView(this).apply {
            text = "●"
            textSize = 14f
            setPadding(0, 0, dp(8), 0)
        }
        statusLabel = TextView(this).apply {
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
        }
        statusCard.addView(statusDot)
        statusCard.addView(statusLabel, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        // 3. App A & App B Dual Cards
        val appsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(12), 0, dp(10))
        }

        val cardA = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(12))
            background = roundRect("#121721", 14, "#2B2418")
            setOnClickListener {
                val next = AppProfiles.cycleAppA(applicationContext)
                RelayStore.log("Selected App A = ${next.displayName}")
                refreshUi()
            }
        }
        cardA.addView(TextView(this).apply {
            text = "APP A • ARCHITECT"
            textSize = 10f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#F5A623"))
        })
        appAName = TextView(this).apply {
            textSize = 16f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#F3F4F6"))
            setPadding(0, dp(2), 0, dp(8))
        }
        val ruleABtn = makeChipButton("Copy Rule A", "#1F2633", "#34D399") {
            copyToClipboard("Baton Contract A", EnvelopeParser.buildPeerContract(true), "Rule A copied!")
        }
        cardA.addView(appAName)
        cardA.addView(ruleABtn)

        val cardB = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(12))
            background = roundRect("#121721", 14, "#1C283B")
            setOnClickListener {
                val next = AppProfiles.cycleAppB(applicationContext)
                RelayStore.log("Selected App B = ${next.displayName}")
                refreshUi()
            }
        }
        cardB.addView(TextView(this).apply {
            text = "APP B • BUILDER"
            textSize = 10f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#60A5FA"))
        })
        appBName = TextView(this).apply {
            textSize = 16f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#F3F4F6"))
            setPadding(0, dp(2), 0, dp(8))
        }
        val ruleBBtn = makeChipButton("Copy Rule B", "#1F2633", "#34D399") {
            copyToClipboard("Baton Contract B", EnvelopeParser.buildPeerContract(false), "Rule B copied!")
        }
        cardB.addView(appBName)
        cardB.addView(ruleBBtn)

        appsRow.addView(cardA, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) })
        appsRow.addView(cardB, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        // 4. Two Clean Control Rows (comfortable touch height)
        val ctrlRow1 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, dp(8))
        }
        btnAccess = makeActionTile("Accessibility", "#F5A623", "#0B0E14") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        btnBattery = makeActionTile("Battery", "#161C26", "#FBBF24", "#263040") {
            openBatterySettings()
        }
        val btnTestAlert = makeActionTile("Test Alert", "#161C26", "#60A5FA", "#263040") {
            BatonNotifier.alert(applicationContext, "Baton Test Alert", "Voice notification check")
            Toast.makeText(this, "Alert notification sent!", Toast.LENGTH_SHORT).show()
        }
        ctrlRow1.addView(btnAccess, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) })
        ctrlRow1.addView(btnBattery, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) })
        ctrlRow1.addView(btnTestAlert, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        val ctrlRow2 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, dp(12))
        }
        btnTogglePill = makeActionTile("Hide Bubble", "#161C26", "#E5E7EB", "#263040") {
            RelayStore.toggleOverlay()
        }
        val btnCopyLog = makeActionTile("Copy Log", "#161C26", "#F5A623", "#263040") {
            copyToClipboard("Baton Log", RelayStore.buildLogReport(), "Log copied!")
        }
        val btnReset = makeActionTile("Reset", "#261317", "#F87171", "#4C1D24") {
            RelayStore.clearLogs(applicationContext)
        }
        ctrlRow2.addView(btnTogglePill, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) })
        ctrlRow2.addView(btnCopyLog, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) })
        ctrlRow2.addView(btnReset, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        // 5. Activity Log Card
        val logHeader = TextView(this).apply {
            text = "ACTIVITY LOG"
            textSize = 11f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#8B95A5"))
            setPadding(dp(2), 0, 0, dp(6))
        }

        val scroll = ScrollView(this).apply {
            background = roundRect("#121721", 14, "#222B3A")
            setPadding(dp(12), dp(12), dp(12), dp(12))
        }
        logText = TextView(this).apply {
            textSize = 11.5f
            typeface = Typeface.MONOSPACE
            setTextColor(Color.parseColor("#D1D5DB"))
            setTextIsSelectable(true)
        }
        scroll.addView(logText)

        root.addView(headerRow)
        root.addView(statusCard)
        root.addView(appsRow)
        root.addView(ctrlRow1)
        root.addView(ctrlRow2)
        root.addView(logHeader)
        root.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

        setContentView(root)
    }

    private fun roundRect(bgHex: String, radiusDp: Int, strokeHex: String? = null): GradientDrawable {
        return GradientDrawable().apply {
            setColor(Color.parseColor(bgHex))
            cornerRadius = dp(radiusDp).toFloat()
            if (strokeHex != null) setStroke(dp(1), Color.parseColor(strokeHex))
        }
    }

    private fun makeChipButton(label: String, bgHex: String, fgHex: String, onClick: () -> Unit): TextView {
        return TextView(this).apply {
            text = label
            textSize = 11f
            gravity = Gravity.CENTER
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor(fgHex))
            setPadding(dp(10), dp(7), dp(10), dp(7))
            background = roundRect(bgHex, 8, "#2A3444")
            setOnClickListener { onClick() }
        }
    }

    private fun makeActionTile(
        label: String,
        bgHex: String,
        fgHex: String,
        strokeHex: String? = null,
        onClick: () -> Unit
    ): TextView {
        return TextView(this).apply {
            text = label
            textSize = 12f
            gravity = Gravity.CENTER
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor(fgHex))
            setPadding(dp(8), dp(12), dp(8), dp(12))
            background = roundRect(bgHex, 12, strokeHex)
            setOnClickListener { onClick() }
        }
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
        val reasonPart = if (RelayStore.pauseReason != null) " (${RelayStore.pauseReason})" else ""
        statusDot.setTextColor(Color.parseColor(if (active) "#34D399" else "#F87171"))
        statusLabel.setTextColor(Color.parseColor(if (active) "#E5E7EB" else "#FCA5A5"))
        statusLabel.text = if (active) {
            "ACTIVE • ${RelayStore.state.name}$reasonPart"
        } else {
            "OFF • Enable Baton in Accessibility"
        }

        if (active) {
            btnAccess.text = "Access ✓"
            btnAccess.setTextColor(Color.parseColor("#34D399"))
            btnAccess.background = roundRect("#102920", 12, "#1D4D3B")
        } else {
            btnAccess.text = "Enable Access"
            btnAccess.setTextColor(Color.parseColor("#0B0E14"))
            btnAccess.background = roundRect("#F5A623", 12)
        }

        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        if (pm.isIgnoringBatteryOptimizations(packageName)) {
            btnBattery.text = "Battery ✓"
            btnBattery.setTextColor(Color.parseColor("#34D399"))
            btnBattery.background = roundRect("#102920", 12, "#1D4D3B")
        } else {
            btnBattery.text = "Battery"
            btnBattery.setTextColor(Color.parseColor("#FBBF24"))
            btnBattery.background = roundRect("#161C26", 12, "#263040")
        }

        turnBadge.text = "Turn ${RelayStore.turnCounter}/${RelayStore.maxTurns}"
        appAName.text = "${AppProfiles.getAppA().displayName} ▾"
        appBName.text = "${AppProfiles.getAppB().displayName} ▾"
        btnTogglePill.text = if (RelayStore.overlayVisible) "Hide Bubble" else "Show Bubble"
        logText.text = RelayStore.buildLogReport()
    }
}
