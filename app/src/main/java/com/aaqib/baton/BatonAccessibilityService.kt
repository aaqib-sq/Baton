package com.aaqib.baton

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs

class BatonAccessibilityService : AccessibilityService() {

    private var windowManager: WindowManager? = null
    private var overlayView: LinearLayout? = null
    private var statusText: TextView? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onServiceConnected() {
        super.onServiceConnected()
        ProbeStore.isServiceConnected = true
        ProbeStore.onOverlayVisibilityChanged = { visible ->
            mainHandler.post {
                overlayView?.visibility = if (visible) View.VISIBLE else View.GONE
            }
        }
        mainHandler.post {
            attachFloatingPill()
            ProbeStore.notifyListeners()
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Phase 1 Probe runs strictly on manual user tap (SCAN / WRITE) — no background polling.
    }

    override fun onInterrupt() {
        // No-op
    }

    override fun onUnbind(intent: Intent?): Boolean {
        cleanupOverlay()
        ProbeStore.isServiceConnected = false
        ProbeStore.onOverlayVisibilityChanged = null
        ProbeStore.notifyListeners()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        cleanupOverlay()
        ProbeStore.isServiceConnected = false
        ProbeStore.onOverlayVisibilityChanged = null
        ProbeStore.notifyListeners()
        super.onDestroy()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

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

        val btnScan = makePillButton("SCAN", "#F5A623", "#0E1117") { runScan() }
        val btnWrite = makePillButton("WRITE", "#1F2937", "#F3F4F6") { runWriteTest() }
        val btnApp = makePillButton("APP", "#1F2937", "#F5A623") { openMainApp() }

        btnRow.addView(dragHandle)
        btnRow.addView(btnScan)
        btnRow.addView(btnWrite)
        btnRow.addView(btnApp)

        val status = TextView(this).apply {
            text = "Baton Probe Ready"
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
            x = dp(16)
            y = dp(120)
        }
        layoutParams = params

        val dragListener = object : View.OnTouchListener {
            private var initX = 0
            private var initY = 0
            private var touchX = 0f
            private var touchY = 0f
            override fun onTouch(v: View, event: MotionEvent): Boolean {
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> {
                        initX = params.x
                        initY = params.y
                        touchX = event.rawX
                        touchY = event.rawY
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
            root.visibility = if (ProbeStore.overlayVisible) View.VISIBLE else View.GONE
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
            setPadding(dp(8), dp(4), dp(8), dp(4))
            background = GradientDrawable().apply {
                setColor(Color.parseColor(bgHex))
                cornerRadius = dp(8).toFloat()
            }
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(5) }
            layoutParams = lp
            setOnClickListener { onClick() }
        }
    }

    private fun cleanupOverlay() {
        mainHandler.post {
            try {
                overlayView?.let { windowManager?.removeView(it) }
            } catch (_: Exception) {}
            overlayView = null
        }
    }

    private fun getActiveTargetRoot(): Pair<String, AccessibilityNodeInfo?> {
        val activeRoot = rootInActiveWindow
        val activePkg = activeRoot?.packageName?.toString()
        if (activeRoot != null && activePkg != null && activePkg != packageName) {
            return activePkg to activeRoot
        }
        val appWin = windows.firstOrNull { win ->
            win.type == AccessibilityWindowInfo.TYPE_APPLICATION &&
                win.root?.packageName?.toString() != packageName
        }
        val root = appWin?.root
        val pkg = root?.packageName?.toString() ?: "unknown"
        return pkg to root
    }

    private fun runScan() {
        val visibleApps = windows
            .filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
            .mapNotNull { it.root?.packageName?.toString() }
            .distinct()

        val (pkg, root) = getActiveTargetRoot()
        if (root == null) {
            statusText?.text = "SCAN FAIL: root=null"
            return
        }

        var totalNodes = 0
        var textNodes = 0
        var sensitiveNodes = 0
        var longestText = ""
        val editableNodes = mutableListOf<String>()
        val copyNodes = mutableListOf<String>()
        val sendNodes = mutableListOf<String>()
        val stopNodes = mutableListOf<String>()

        fun walk(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || depth > 40) return
            totalNodes++

            if (Build.VERSION.SDK_INT >= 34 && node.isAccessibilityDataSensitive) {
                sensitiveNodes++
            }

            val cls = node.className?.toString()?.substringAfterLast('.') ?: "?"
            val id = node.viewIdResourceName?.substringAfterLast('/') ?: ""
            val txt = node.text?.toString()?.trim() ?: ""
            val desc = node.contentDescription?.toString()?.trim() ?: ""
            val label = listOf(id, desc, txt).filter { it.isNotEmpty() }.joinToString("|").take(45)

            if (txt.isNotEmpty()) {
                textNodes++
                if (txt.length > longestText.length) {
                    longestText = txt
                }
            }

            if (node.isEditable) {
                editableNodes.add("$cls($label)")
            }

            val lowerDesc = desc.lowercase()
            val lowerTxt = txt.lowercase()
            val lowerId = id.lowercase()
            if (node.isClickable || cls.contains("Button", true) || cls.contains("Image", true)) {
                if ("copy" in lowerDesc || "copy" in lowerTxt || "copy" in lowerId) {
                    copyNodes.add("$cls($label)")
                }
                if ("send" in lowerDesc || "send" in lowerTxt || "send" in lowerId || "submit" in lowerDesc) {
                    sendNodes.add("$cls($label)")
                }
                if ("stop" in lowerDesc || "stop" in lowerTxt || "stop" in lowerId) {
                    stopNodes.add("$cls($label)")
                }
            }

            for (i in 0 until node.childCount) {
                walk(node.getChild(i), depth + 1)
            }
        }

        walk(root, 0)

        val preview = longestText.replace("\n", " ").take(90)
        val result = AppProbeResult(
            packageName = pkg,
            timestamp = ProbeStore.nowTime(),
            visibleAppWindows = visibleApps,
            totalNodes = totalNodes,
            textNodeCount = textNodes,
            sensitiveNodeCount = sensitiveNodes,
            longestTextPreview = preview,
            longestTextLength = longestText.length,
            editableNodes = editableNodes,
            copyNodes = copyNodes,
            sendNodes = sendNodes,
            stopNodes = stopNodes
        )
        ProbeStore.recordScan(result)

        val rTag = if (textNodes > 0 && longestText.length >= 20) "OK" else "FAIL"
        val iTag = if (editableNodes.isNotEmpty()) "OK" else "FAIL"
        statusText?.text = "READ:$rTag | IN:$iTag | WIN:${visibleApps.size} | ${pkg.substringAfterLast('.')}"
    }

    private fun runWriteTest() {
        val (pkg, root) = getActiveTargetRoot()
        if (root == null) {
            statusText?.text = "WRITE FAIL: root=null"
            return
        }

        var targetInput: AccessibilityNodeInfo? = null
        fun findEditable(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || depth > 40 || targetInput != null) return
            if (node.isEditable && node.isVisibleToUser) {
                targetInput = node
                return
            }
            for (i in 0 until node.childCount) {
                findEditable(node.getChild(i), depth + 1)
            }
        }
        findEditable(root, 0)

        val input = targetInput
        if (input == null) {
            ProbeStore.recordWrite(pkg, "FAIL (no visible editable node)")
            statusText?.text = "WRITE:FAIL (no input)"
            return
        }

        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "[BATON_PROBE_OK]")
        }
        val ok = input.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        val status = if (ok) "PASS (ACTION_SET_TEXT)" else "FAIL (ACTION_SET_TEXT returned false)"
        ProbeStore.recordWrite(pkg, status)
        statusText?.text = if (ok) "WRITE:PASS (${pkg.substringAfterLast('.')})" else "WRITE:FAIL"
    }

    private fun openMainApp() {
        val intent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        startActivity(intent)
    }
}
