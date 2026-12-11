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
    private lateinit var logText: TextView
    private lateinit var btnTogglePill: Button

    private val storeListener: () -> Unit = { runOnUiThread { refreshUi() } }
    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pkgInfo = packageManager.getPackageInfo(packageName, 0)
        val verName = pkgInfo.versionName ?: "0.1"

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0E1117"))
            setPadding(dp(16), dp(24), dp(16), dp(16))
        }

        val title = TextView(this).apply {
            text = "Baton — Split-Screen Relay"
            textSize = 20f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#F5A623"))
        }

        val sub = TextView(this).apply {
            text = "v$verName • $packageName"
            textSize = 12f
            setTextColor(Color.parseColor("#9CA3AF"))
            setPadding(0, dp(2), 0, dp(12))
        }

        statusBanner = TextView(this).apply {
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }

        val row1 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(10), 0, dp(6))
        }
        val btnSettings = makeButton("Accessibility", "#F5A623", "#0E1117") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        btnTogglePill = makeButton("Hide Pill", "#1F2937", "#F3F4F6") {
            RelayStore.toggleOverlay()
        }
        row1.addView(btnSettings, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) })
        row1.addView(btnTogglePill, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.8f))

        val row2 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, dp(12))
        }
        val btnCopyRule = makeButton("Copy AI Rule", "#1F2937", "#34D399") {
            val rule = "When replying to pass instructions or code to the other AI, wrap ONLY the handoff content inside [[TO_PEER]] and [[/TO_PEER]]. Write [[DONE]] when the task is complete, or [[ASK_USER]] if you need the human user."
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("Baton Peer Rule", rule))
            Toast.makeText(this, "3-line AI rule copied!", Toast.LENGTH_SHORT).show()
        }
        val btnCopyLog = makeButton("Copy Log", "#1F2937", "#F5A623") {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("Baton Relay Log", RelayStore.buildLogReport()))
            Toast.makeText(this, "Log copied!", Toast.LENGTH_SHORT).show()
        }
        val btnClear = makeButton("Clear", "#1F2937", "#EF4444") {
            RelayStore.clearLogs()
        }
        row2.addView(btnCopyRule, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(5) })
        row2.addView(btnCopyLog, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.9f).apply { marginEnd = dp(5) })
        row2.addView(btnClear, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.6f))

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
            "● Relay ACTIVE — Turn ${RelayStore.currentTurn}/${RelayStore.maxTurns} • ${RelayStore.lastStatus}"
        } else {
            "○ Relay OFF — Enable Baton in Accessibility"
        }
        statusBanner.setTextColor(Color.parseColor(if (active) "#34D399" else "#F87171"))
        statusBanner.background = GradientDrawable().apply {
            setColor(Color.parseColor(if (active) "#0D281E" else "#2A1215"))
            cornerRadius = dp(10).toFloat()
        }
        btnTogglePill.text = if (RelayStore.overlayVisible) "Hide Pill" else "Show Pill"
        logText.text = RelayStore.buildLogReport()
    }
}
