package com.aaqib.baton

import android.accessibilityservice.AccessibilityService
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs

class BatonAccessibilityService : AccessibilityService() {

    private var windowManager: WindowManager? = null
    private var overlayView: LinearLayout? = null
    private var statusText: TextView? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onServiceConnected() {
        super.onServiceConnected()
        AppProfiles.load(applicationContext)
        RelayStore.isServiceConnected = true
        RelayStore.onOverlayVisibilityChanged = { visible ->
            mainHandler.post { overlayView?.visibility = if (visible) View.VISIBLE else View.GONE }
        }
        mainHandler.post {
            attachFloatingPill()
            RelayStore.notifyListeners()
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString() ?: return
        val cls = event.className?.toString() ?: return
        if (AppProfiles.recordLearnedActivity(applicationContext, pkg, cls)) {
            val name = AppProfiles.all.firstOrNull { it.packageName == pkg }?.displayName ?: pkg
            RelayStore.log("CAPTURED $name Activity: $cls")
            updatePillStatus("Learned $name activity")
        }
    }

    override fun onInterrupt() {}

    override fun onUnbind(intent: Intent?): Boolean {
        cleanupOverlay()
        RelayStore.isServiceConnected = false
        RelayStore.onOverlayVisibilityChanged = null
        RelayStore.notifyListeners()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        cleanupOverlay()
        RelayStore.isServiceConnected = false
        RelayStore.onOverlayVisibilityChanged = null
        RelayStore.notifyListeners()
        super.onDestroy()
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun attachFloatingPill() {
        if (overlayView != null) return
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        windowManager = wm

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(6), dp(8), dp(6))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#EE0E1117"))
                cornerRadius = dp(14).toFloat()
                setStroke(dp(1), Color.parseColor("#F5A623"))
            }
        }

        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val dragHandle = TextView(this).apply {
            text = "≡"
            setTextColor(Color.parseColor("#F5A623"))
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
            setPadding(dp(4), dp(2), dp(8), dp(2))
        }

        val btnGoA = makePillButton("GO A", "#F5A623", "#0E1117") { launchProfile(AppProfiles.getAppA()) }
        val btnGoB = makePillButton("GO B", "#2563EB", "#FFFFFF") { launchProfile(AppProfiles.getAppB()) }
        val btnClip = makePillButton("CLIP", "#10B981", "#0E1117") { testClipboardHop() }
        val btnApp = makePillButton("APP", "#1F2937", "#F5A623") { openMainApp() }

        btnRow.addView(dragHandle)
        btnRow.addView(btnGoA)
        btnRow.addView(btnGoB)
        btnRow.addView(btnClip)
        btnRow.addView(btnApp)

        val status = TextView(this).apply {
            text = "Step 1: Test GO A / GO B / CLIP"
            setTextColor(Color.parseColor("#9CA3AF"))
            textSize = 10f
            setPadding(dp(4), dp(4), dp(4), 0)
        }
        statusText = status

        root.addView(btnRow)
        root.addView(status)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(12)
            y = dp(100)
        }

        val dragListener = object : View.OnTouchListener {
            private var initX = 0
            private var initY = 0
            private var touchX = 0f
            private var touchY = 0f
            override fun onTouch(v: View, event: MotionEvent): Boolean {
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> {
                        initX = params.x; initY = params.y
                        touchX = event.rawX; touchY = event.rawY
                        return true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = (event.rawX - touchX).toInt()
                        val dy = (event.rawY - touchY).toInt()
                        if (abs(dx) > 2 || abs(dy) > 2) {
                            params.x = initX + dx
                            params.y = initY + dy
                            try { wm.updateViewLayout(root, params) } catch (_: Exception) {}
                        }
                        return true
                    }
                }
                return false
            }
        }
        dragHandle.setOnTouchListener(dragListener)
        status.setOnTouchListener(dragListener)

        try {
            wm.addView(root, params)
            overlayView = root
            root.visibility = if (RelayStore.overlayVisible) View.VISIBLE else View.GONE
        } catch (_: Exception) {
            overlayView = null
        }
    }

    private fun makePillButton(label: String, bgHex: String, fgHex: String, onClick: () -> Unit): TextView {
        return TextView(this).apply {
            text = label
            textSize = 11f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor(fgHex))
            setPadding(dp(8), dp(5), dp(8), dp(5))
            background = GradientDrawable().apply {
                setColor(Color.parseColor(bgHex))
                cornerRadius = dp(8).toFloat()
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(5) }
            setOnClickListener { onClick() }
        }
    }

    private fun cleanupOverlay() {
        mainHandler.post {
            try { overlayView?.let { windowManager?.removeView(it) } } catch (_: Exception) {}
            overlayView = null
        }
    }

    private fun updatePillStatus(msg: String) {
        mainHandler.post { statusText?.text = msg }
    }

    private fun launchProfile(profile: AppProfile) {
        val flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
        // Try explicit learned component first (crucial for Gemini inside Google app)
        val learned = profile.launchActivity
        if (!learned.isNullOrBlank()) {
            try {
                val explicit = Intent().apply {
                    component = ComponentName(profile.packageName, learned)
                    addFlags(flags)
                }
                startActivity(explicit)
                RelayStore.log("SWITCH PASS (${profile.displayName}) via explicit component: $learned")
                updatePillStatus("Switched ➔ ${profile.displayName}")
                return
            } catch (e: Exception) {
                RelayStore.log("Explicit switch failed for ${profile.displayName} (${e.javaClass.simpleName}), trying launcher...")
            }
        }

        val launchIntent = packageManager.getLaunchIntentForPackage(profile.packageName)
        if (launchIntent != null) {
            launchIntent.addFlags(flags)
            try {
                startActivity(launchIntent)
                RelayStore.log("SWITCH PASS (${profile.displayName}) via package launch")
                updatePillStatus("Launched ➔ ${profile.displayName}")
            } catch (e: Exception) {
                RelayStore.log("SWITCH FAIL (${profile.displayName}): ${e.message}")
                updatePillStatus("Switch FAIL: ${profile.displayName}")
            }
        } else {
            RelayStore.log("SWITCH FAIL (${profile.displayName}): getLaunchIntentForPackage returned null")
            updatePillStatus("Not installed / blocked")
        }
    }

    private fun testClipboardHop() {
        RelayStore.pendingClipboardCallback = { text ->
            mainHandler.post {
                if (text != null) {
                    val preview = text.replace("\n", " ").take(60)
                    RelayStore.log("CLIP_HOP PASS (${text.length} chars): \"$preview\"")
                    updatePillStatus("CLIP OK: ${text.length} chars")
                } else {
                    RelayStore.log("CLIP_HOP FAIL: clipboard returned null/empty")
                    updatePillStatus("CLIP FAIL (empty/blocked)")
                }
            }
        }
        try {
            val intent = Intent(this, ClipboardHopActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
            }
            startActivity(intent)
        } catch (e: Exception) {
            RelayStore.pendingClipboardCallback = null
            RelayStore.log("CLIP_HOP LAUNCH FAIL: ${e.message}")
            updatePillStatus("CLIP launch failed")
        }
    }

    private fun openMainApp() {
        val intent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        startActivity(intent)
    }
}
