package com.aaqib.baton

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity

class MainActivity : AppCompatActivity() {

    private lateinit var statusBanner: TextView
    private lateinit var btnAppA: Button
    private lateinit var btnAppB: Button
    private lateinit var btnTogglePill: Button
    private lateinit var logText: TextView

    private val storeListener: () -> Unit = { runOnUiThread { refreshUi() } }
    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppProfiles.load(applicationContext)

        val pkgInfo = packageManager.getPackageInfo(packageName, 0)
        val verName = pkgInfo.versionName ?: "0.1"

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0E1117"))
            setPadding(dp(16), dp(24), dp(16), dp(16))
        }

        val title = TextView(this).apply {
            text = "Baton — Phase 2.1 (Step 1)"
            textSize = 20f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#F5A623"))
        }

        val sub = TextView(this).apply {
            text = "v$verName • Direct Switch & Clipboard Hop Test"
            textSize = 12f
            setTextColor(Color.parseColor("#9CA3AF"))
            setPadding(0, dp(2), 0, dp(12))
        }

        statusBanner = TextView(this).apply {
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }

        // App A & App B Pickers
        val pickRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(10), 0, dp(6))
        }
        btnAppA = makeButton("App A: Gemini", "#1F2937", "#F5A623") {
            val next = AppProfiles.cycleAppA(applicationContext)
            RelayStore.log("Selected App A = ${next.displayName}")
            refreshUi()
        }
        btnAppB = makeButton("App B: Muse", "#1F2937", "#60A5FA") {
            val next = AppProfiles.cycleAppB(applicationContext)
            RelayStore.log("Selected App B = ${next.displayName}")
            refreshUi()
        }
        pickRow.addView(btnAppA, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) })
        pickRow.addView(btnAppB, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        // Settings & Pill
        val row1 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, dp(6))
        }
        val btnSettings = makeButton("Accessibility", "#F5A623", "#0E1117") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        btnTogglePill = makeButton("Hide Pill", "#1F2937", "#F3F4F6") {
            RelayStore.toggleOverlay()
        }
        row1.addView(btnSettings, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) })
        row1.addView(btnTogglePill, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.8f))

        // Copy Log & Clear
        val row2 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, dp(12))
        }
        val btnCopyLog = makeButton("Copy Log", "#1F2937", "#34D399") {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("Baton Step 1 Log", RelayStore.buildLogReport()))
            Toast.makeText(this, "Log copied!", Toast.LENGTH_SHORT).show()
        }
        val btnClear = makeButton("Clear", "#1F2937", "#EF4444") {
            RelayStore.clearLogs()
        }
        row2.addView(btnCopyLog, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) })
        row2.addView(btnClear, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.5f))

        val scroll = ScrollView(this).apply {
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#161B22"))
                cornerRadius = dp(12).toFloat()
            }
            setPadding(dp(12), dp(12), dp(12), dp(12))
        }

        logText = TextView(this).apply {
            textSize = 12f
            typeface = Typeface.MONOSPACE
            setTextColor(Color.parseColor("#E5E7EB"))
            setTextIsSelectable(true)
        }
        scroll.addView(logText)

        root.addView(title)
        root.addView(sub)
        root.addView(statusBanner)
        root.addView(pickRow)
        root.addView(row1)
        root.addView(row2)
        root.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

        setContentView(root)
    }

    private fun makeButton(label: String, bgHex: String, fgHex: String, onClick: () -> Unit): Button {
        return Button(this).apply {
            text = label
            isAllCaps = false
            textSize = 12f
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor(fgHex))
            background = GradientDrawable().apply {
                setColor(Color.parseColor(bgHex))
                cornerRadius = dp(10).toFloat()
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
        RelayStore.removeListener(storeListener)
        super.onPause()
    }

    private fun refreshUi() {
        val active = RelayStore.isServiceConnected
        statusBanner.text = if (active) {
            "● Service ACTIVE — ${RelayStore.lastStatus}"
        } else {
            "○ Service OFF — Enable Baton in Accessibility"
        }
        statusBanner.setTextColor(Color.parseColor(if (active) "#34D399" else "#F87171"))
        statusBanner.background = GradientDrawable().apply {
            setColor(Color.parseColor(if (active) "#0D281E" else "#2A1215"))
            cornerRadius = dp(10).toFloat()
        }
        btnAppA.text = "App A: ${AppProfiles.getAppA().displayName}"
        btnAppB.text = "App B: ${AppProfiles.getAppB().displayName}"
        btnTogglePill.text = if (RelayStore.overlayVisible) "Hide Pill" else "Show Pill"
        logText.text = RelayStore.buildLogReport()
    }
}
