package com.aaqib.baton

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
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
    private var btnAuto: TextView? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    // Auto-loop state
    private var watchingTargetIndex: Int = -1 // 0 = top, 1 = bottom
    private var lastObservedText: String = ""
    private var stableTicks: Int = 0
    private var lastRelayedHash: Int = 0
    private var autoPollRunnable: Runnable? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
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
        // Driven by explicit 1-tap controls or guarded auto-poll timer
    }

    override fun onInterrupt() {}

    override fun onUnbind(intent: Intent?): Boolean {
        stopAutoLoop("Service unbound")
        cleanupOverlay()
        RelayStore.isServiceConnected = false
        RelayStore.onOverlayVisibilityChanged = null
        RelayStore.notifyListeners()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        stopAutoLoop("Service destroyed")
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

        val btnAB = makePillButton("A➔B", "#F5A623", "#0E1117") { performHop(0, 1, fromAuto = false) }
        val btnBA = makePillButton("B➔A", "#2563EB", "#FFFFFF") { performHop(1, 0, fromAuto = false) }
        val autoBtn = makePillButton("AUTO:OFF", "#1F2937", "#9CA3AF") { toggleAutoLoop() }
        btnAuto = autoBtn
        val btnApp = makePillButton("APP", "#1F2937", "#F5A623") { openMainApp() }

        btnRow.addView(dragHandle)
        btnRow.addView(btnAB)
        btnRow.addView(btnBA)
        btnRow.addView(autoBtn)
        btnRow.addView(btnApp)

        val status = TextView(this).apply {
            text = "Split-Screen Relay Ready"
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

    private fun getOrderedAppWindows(): List<AccessibilityWindowInfo> {
        return windows
            .filter {
                it.type == AccessibilityWindowInfo.TYPE_APPLICATION &&
                    it.root != null &&
                    it.root?.packageName?.toString() != packageName
            }
            .sortedBy {
                val r = Rect()
                it.getBoundsInScreen(r)
                r.top
            }
    }

    private fun extractLatestMessage(root: AccessibilityNodeInfo): Pair<String, Boolean> {
        var longest = ""
        var hasStop = false

        fun walk(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || depth > 45) return
            val txt = node.text?.toString()?.trim() ?: ""
            val desc = node.contentDescription?.toString()?.trim() ?: ""
            val id = node.viewIdResourceName?.substringAfterLast('/') ?: ""

            if (!node.isEditable && txt.isNotEmpty()) {
                if (txt.contains("[[TO_PEER]]") || txt.length > longest.length) {
                    if (txt.contains("[[TO_PEER]]") || !longest.contains("[[TO_PEER]]")) {
                        longest = txt
                    }
                }
            }

            if (node.isVisibleToUser && node.isClickable) {
                val lDesc = desc.lowercase()
                val lTxt = txt.lowercase()
                val lId = id.lowercase()
                if ("stop" in lDesc || "stop" in lTxt || "stop" in lId) {
                    hasStop = true
                }
            }

            for (i in 0 until node.childCount) {
                walk(node.getChild(i), depth + 1)
            }
        }
        walk(root, 0)
        return longest to hasStop
    }

    private fun findEditableNode(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var found: AccessibilityNodeInfo? = null
        fun walk(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || depth > 45 || found != null) return
            if (node.isEditable && node.isVisibleToUser) {
                found = node
                return
            }
            for (i in 0 until node.childCount) {
                walk(node.getChild(i), depth + 1)
            }
        }
        walk(root, 0)
        return found
    }

    private fun findSendButton(root: AccessibilityNodeInfo, inputNode: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val inputRect = Rect()
        inputNode.getBoundsInScreen(inputRect)

        var explicitSend: AccessibilityNodeInfo? = null
        var nearRightBtn: AccessibilityNodeInfo? = null

        fun walk(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || depth > 45 || explicitSend != null) return
            if (node.isVisibleToUser && node.isClickable && !node.isEditable) {
                val cls = node.className?.toString()?.lowercase() ?: ""
                val id = node.viewIdResourceName?.substringAfterLast('/')?.lowercase() ?: ""
                val desc = node.contentDescription?.toString()?.lowercase() ?: ""
                val txt = node.text?.toString()?.lowercase() ?: ""

                if ("send" in id || "send" in desc || "send" in txt || "submit" in desc || "submit" in id) {
                    explicitSend = node
                    return
                }

                // Fallback: rightmost clickable button/view on the same vertical band as input
                if ("button" in cls || "image" in cls || "view" in cls) {
                    val r = Rect()
                    node.getBoundsInScreen(r)
                    val sameRow = abs(r.centerY() - inputRect.centerY()) < dp(48)
                    val toRight = r.left >= inputRect.centerX()
                    if (sameRow && toRight && r.width() in dp(20)..dp(80)) {
                        nearRightBtn = node
                    }
                }
            }
            for (i in 0 until node.childCount) {
                walk(node.getChild(i), depth + 1)
            }
        }
        walk(root, 0)
        return explicitSend ?: nearRightBtn
    }

    private fun performHop(srcIdx: Int, dstIdx: Int, fromAuto: Boolean): Boolean {
        val wins = getOrderedAppWindows()
        if (wins.size < 2) {
            val msg = "Need 2 apps in Split-Screen (found ${wins.size})"
            updatePillStatus(msg)
            RelayStore.log(msg)
            if (fromAuto) stopAutoLoop("Paused: split-screen closed")
            return false
        }

        val srcRoot = wins[srcIdx].root
        val dstRoot = wins[dstIdx].root
        if (srcRoot == null || dstRoot == null) {
            updatePillStatus("Window root unavailable")
            if (fromAuto) stopAutoLoop("Paused: window unavailable")
            return false
        }

        val srcPkg = srcRoot.packageName?.toString() ?: "AppA"
        val dstPkg = dstRoot.packageName?.toString() ?: "AppB"
        val srcName = EnvelopeParser.shortAppName(srcPkg)
        val dstName = EnvelopeParser.shortAppName(dstPkg)

        val (rawText, isStreaming) = extractLatestMessage(srcRoot)
        if (isStreaming) {
            updatePillStatus("$srcName still typing...")
            return false
        }
        if (rawText.length < 4) {
            updatePillStatus("No reply found in $srcName")
            if (fromAuto) stopAutoLoop("Paused: empty reply in $srcName")
            return false
        }

        val parsed = EnvelopeParser.parse(rawText)
        if (parsed.isDone) {
            RelayStore.log("$srcName sent [[DONE]] — relay complete.")
            stopAutoLoop("DONE signal from $srcName")
            return false
        }
        if (parsed.needsUser) {
            RelayStore.log("$srcName sent [[ASK_USER]] — your input needed.")
            stopAutoLoop("Paused: $srcName needs you")
            return false
        }

        val payload = parsed.text
        val h = payload.hashCode()
        if (fromAuto && h == lastRelayedHash) {
            RelayStore.log("Duplicate reply detected — stopping loop.")
            stopAutoLoop("Stopped: duplicate reply")
            return false
        }

        val dstInput = findEditableNode(dstRoot)
        if (dstInput == null) {
            val msg = "No input box in $dstName"
            updatePillStatus(msg)
            RelayStore.log(msg)
            if (fromAuto) stopAutoLoop("Paused: $dstName input missing")
            return false
        }

        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, payload)
        }
        val setOk = dstInput.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        if (!setOk) {
            val msg = "Failed to inject into $dstName"
            updatePillStatus(msg)
            RelayStore.log(msg)
            if (fromAuto) stopAutoLoop("Paused: paste failed")
            return false
        }

        lastRelayedHash = h
        RelayStore.currentTurn++
        val tagInfo = if (parsed.usedEnvelope) "[[TO_PEER]]" else "full-reply"
        RelayStore.log("Turn ${RelayStore.currentTurn}: $srcName ➔ $dstName (${payload.length} chars, $tagInfo)")
        updatePillStatus("T${RelayStore.currentTurn}: $srcName ➔ $dstName...")

        // Wait 300ms for Mic->Send button swap, then tap Send
        mainHandler.postDelayed({
            val freshWins = getOrderedAppWindows()
            val freshDstRoot = freshWins.getOrNull(dstIdx)?.root ?: dstRoot
            val freshInput = findEditableNode(freshDstRoot) ?: dstInput
            val sendBtn = findSendButton(freshDstRoot, freshInput)
            val sent = sendBtn?.performAction(AccessibilityNodeInfo.ACTION_CLICK) ?: false
            if (sent) {
                updatePillStatus("Sent T${RelayStore.currentTurn}: $srcName ➔ $dstName")
            } else {
                updatePillStatus("Pasted in $dstName (tap Send)")
                RelayStore.log("Note: Send button not auto-clicked in $dstName")
            }

            if (fromAuto) {
                if (RelayStore.currentTurn >= RelayStore.maxTurns) {
                    stopAutoLoop("Max ${RelayStore.maxTurns} turns reached")
                } else {
                    watchingTargetIndex = dstIdx
                    lastObservedText = ""
                    stableTicks = 0
                }
            }
        }, 320)

        return true
    }

    private fun toggleAutoLoop() {
        if (RelayStore.autoLoopEnabled) {
            stopAutoLoop("Paused by user")
            return
        }
        val wins = getOrderedAppWindows()
        if (wins.size < 2) {
            updatePillStatus("Open 2 apps in Split-Screen first")
            return
        }
        RelayStore.autoLoopEnabled = true
        RelayStore.currentTurn = 0
        lastRelayedHash = 0
        updateAutoButtonUi()
        RelayStore.log("AUTO started (max ${RelayStore.maxTurns} turns) — watching A ➔ B")

        // Kick off immediately from A -> B
        val started = performHop(0, 1, fromAuto = true)
        if (!started && RelayStore.autoLoopEnabled) {
            watchingTargetIndex = 0
        }
        startAutoWatcher()
    }

    private fun startAutoWatcher() {
        autoPollRunnable?.let { mainHandler.removeCallbacks(it) }
        val r = object : Runnable {
            override fun run() {
                if (!RelayStore.autoLoopEnabled) return
                val wins = getOrderedAppWindows()
                if (wins.size < 2 || watchingTargetIndex !in 0..1) {
                    stopAutoLoop("Split-screen lost")
                    return
                }
                val root = wins[watchingTargetIndex].root
                if (root != null) {
                    val (txt, isStreaming) = extractLatestMessage(root)
                    if (!isStreaming && txt.length >= 10 && txt.hashCode() != lastRelayedHash) {
                        if (txt == lastObservedText) {
                            stableTicks++
                            updatePillStatus("AUTO: stabilizing ($stableTicks/3)...")
                            if (stableTicks >= 3) {
                                val nextDst = if (watchingTargetIndex == 0) 1 else 0
                                performHop(watchingTargetIndex, nextDst, fromAuto = true)
                            }
                        } else {
                            lastObservedText = txt
                            stableTicks = 0
                        }
                    } else {
                        stableTicks = 0
                    }
                }
                mainHandler.postDelayed(this, 1000)
            }
        }
        autoPollRunnable = r
        mainHandler.postDelayed(r, 1500)
    }

    private fun stopAutoLoop(reason: String) {
        RelayStore.autoLoopEnabled = false
        autoPollRunnable?.let { mainHandler.removeCallbacks(it) }
        autoPollRunnable = null
        watchingTargetIndex = -1
        updateAutoButtonUi()
        updatePillStatus(reason)
        RelayStore.notifyListeners()
    }

    private fun updateAutoButtonUi() {
        mainHandler.post {
            btnAuto?.apply {
                if (RelayStore.autoLoopEnabled) {
                    text = "STOP"
                    setTextColor(Color.parseColor("#FFFFFF"))
                    background = GradientDrawable().apply {
                        setColor(Color.parseColor("#DC2626"))
                        cornerRadius = dp(8).toFloat()
                    }
                } else {
                    text = "AUTO:OFF"
                    setTextColor(Color.parseColor("#9CA3AF"))
                    background = GradientDrawable().apply {
                        setColor(Color.parseColor("#1F2937"))
                        cornerRadius = dp(8).toFloat()
                    }
                }
            }
        }
    }

    private fun openMainApp() {
        val intent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        startActivity(intent)
    }
}
