package com.aaqib.baton

import android.accessibilityservice.AccessibilityService
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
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
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs

class BatonAccessibilityService : AccessibilityService() {

    private var windowManager: WindowManager? = null
    private var overlayView: LinearLayout? = null
    private var statusText: TextView? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile private var busy = false

    companion object {
        // Never click these buttons when hunting for Send
        private val BLOCKED_SEND_KEYWORDS = listOf(
            "mic", "voice", "dictat", "speech", "audio", "record", "live",
            "camera", "photo", "image", "attach", "plus", "add", "upload",
            "file", "gallery", "emoji", "keyboard", "close", "cancel",
            "stop", "clear", "menu", "more", "model", "tool", "think", "search"
        )
    }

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
        AppProfiles.recordLearnedActivity(applicationContext, pkg, cls)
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

        val btnAB = makePillButton("A➔B", "#F5A623", "#0E1117") {
            runFullRelay(AppProfiles.getAppA(), AppProfiles.getAppB(), "ARCHITECT", "BUILDER")
        }
        val btnBA = makePillButton("B➔A", "#2563EB", "#FFFFFF") {
            runFullRelay(AppProfiles.getAppB(), AppProfiles.getAppA(), "BUILDER", "ARCHITECT")
        }
        val btnApp = makePillButton("APP", "#1F2937", "#F5A623") { openMainApp() }

        btnRow.addView(dragHandle)
        btnRow.addView(btnAB)
        btnRow.addView(btnBA)
        btnRow.addView(btnApp)

        val status = TextView(this).apply {
            text = "Baton Relay Ready"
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
            private var initX = 0; private var initY = 0
            private var touchX = 0f; private var touchY = 0f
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
            setPadding(dp(10), dp(5), dp(10), dp(5))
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

    private fun updateStatus(msg: String) {
        mainHandler.post { statusText?.text = msg }
    }

    private fun launchProfile(profile: AppProfile): Boolean {
        val flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
        // For Gemini, always launch via com.google.android.apps.bard so Gemini opens (not Google Search)
        if (profile.launchPackage != profile.packageName) {
            val bardIntent = packageManager.getLaunchIntentForPackage(profile.launchPackage)
            if (bardIntent != null) {
                bardIntent.addFlags(flags)
                try {
                    startActivity(bardIntent)
                    RelayStore.log("LAUNCH ${profile.displayName} via ${profile.launchPackage}")
                    return true
                } catch (e: Exception) {
                    RelayStore.log("LAUNCH FAIL (${profile.launchPackage}): ${e.message}")
                }
            }
        }

        val learned = profile.launchActivity
        if (!learned.isNullOrBlank()) {
            try {
                val explicit = Intent().apply {
                    component = ComponentName(profile.packageName, learned)
                    addFlags(flags)
                }
                startActivity(explicit)
                RelayStore.log("LAUNCH ${profile.displayName} via $learned")
                return true
            } catch (_: Exception) {}
        }

        val fallback = packageManager.getLaunchIntentForPackage(profile.packageName)
        if (fallback != null) {
            fallback.addFlags(flags)
            try {
                startActivity(fallback)
                RelayStore.log("LAUNCH ${profile.displayName} via package")
                return true
            } catch (e: Exception) {
                RelayStore.log("LAUNCH FAIL (${profile.displayName}): ${e.message}")
            }
        }
        return false
    }

    private fun runFullRelay(src: AppProfile, dst: AppProfile, fromRole: String, toRole: String) {
        if (busy) {
            updateStatus("Busy...")
            return
        }
        busy = true
        updateStatus("Capturing ${src.displayName}...")
        RelayStore.log("--- HOP: ${src.displayName} ($fromRole) -> ${dst.displayName} ($toRole) ---")

        val currentPkg = rootInActiveWindow?.packageName?.toString()
        val delayBeforeCapture = if (currentPkg == src.packageName) {
            100L
        } else {
            if (!launchProfile(src)) {
                finishBusy("Cannot open ${src.displayName}")
                return
            }
            700L
        }

        mainHandler.postDelayed({
            captureFromActiveApp(src) { rawText, method ->
                if (rawText.isNullOrBlank()) {
                    finishBusy("Capture failed in ${src.displayName}")
                    return@captureFromActiveApp
                }
                RelayStore.log("CAPTURED ${rawText.length} chars via $method")
                val parsed = EnvelopeParser.parse(rawText)
                if (parsed.isDone) {
                    RelayStore.log("STOP: ${src.displayName} signaled [[DONE]]")
                    finishBusy("${src.displayName} sent [[DONE]]")
                    return@captureFromActiveApp
                }
                if (parsed.isAskUser) {
                    RelayStore.log("ASK_USER from ${src.displayName}: ${parsed.payload.take(120)}")
                    finishBusy("${src.displayName} needs YOU")
                    return@captureFromActiveApp
                }
                if (RelayStore.isDuplicate(parsed.payload)) {
                    RelayStore.log("BLOCKED duplicate payload (${parsed.payload.length} chars)")
                    finishBusy("Duplicate blocked")
                    return@captureFromActiveApp
                }

                RelayStore.turnCounter++
                val nextTurn = RelayStore.turnCounter
                val wrapped = EnvelopeParser.wrapOutgoing(nextTurn, fromRole, toRole, RelayStore.maxTurns, parsed.payload)
                val autoClickSend = parsed.holdReason == null
                if (!autoClickSend) {
                    RelayStore.log("HOLD FLAG (${parsed.holdReason}) — will paste WITHOUT auto-send")
                }

                RelayStore.rememberSent(parsed.payload)
                deliverToApp(dst, wrapped, autoClickSend, nextTurn, parsed.usedEnvelope, parsed.holdReason)
            }
        }, delayBeforeCapture)
    }

    private fun captureFromActiveApp(src: AppProfile, onDone: (String?, String) -> Unit) {
        val root = rootInActiveWindow
        if (root == null) {
            RelayStore.log("Capture error: rootInActiveWindow is null")
            onDone(null, "none")
            return
        }

        val copyBtn = findBottomMessageCopyButton(root)
        if (copyBtn != null) {
            val nonce = "__BATON_NONCE_${System.currentTimeMillis()}__"
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("baton_nonce", nonce))

            val clicked = copyBtn.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            RelayStore.log("Clicked Copy btn (ok=$clicked, desc=${copyBtn.contentDescription}, id=${copyBtn.viewIdResourceName?.substringAfterLast('/')})")

            mainHandler.postDelayed({
                readClipboardViaHop { clipText ->
                    if (!clipText.isNullOrBlank() && clipText != nonce) {
                        onDone(clipText, "Copy+ClipHop")
                    } else {
                        RelayStore.log("Copy+ClipHop returned nonce/empty; falling back to node read")
                        val fallback = extractBottomMessageText(rootInActiveWindow ?: root)
                        onDone(fallback, "NodeFallback")
                    }
                }
            }, 300)
        } else {
            RelayStore.log("No Copy button found in ${src.displayName}; reading bottom text node")
            val text = extractBottomMessageText(root)
            onDone(text, "NodeDirect")
        }
    }

    private fun findBottomMessageCopyButton(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        data class Cand(val node: AccessibilityNodeInfo, val bottomY: Int, val isMessageLevel: Boolean)
        val cands = mutableListOf<Cand>()

        fun walk(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || depth > 45) return
            if (node.isVisibleToUser && node.isClickable) {
                val id = node.viewIdResourceName?.substringAfterLast('/')?.lowercase() ?: ""
                val desc = node.contentDescription?.toString()?.lowercase() ?: ""
                val txt = node.text?.toString()?.lowercase() ?: ""
                val isCopy = "copy" in desc || "copy" in txt || "copy" in id
                if (isCopy) {
                    val isCodeCopy = "code" in desc || "code" in txt || "code" in id
                    val isMsgAction = !isCodeCopy && ("message" in desc || "response" in desc || "content_actions" in id || desc == "copy")
                    val r = Rect()
                    node.getBoundsInScreen(r)
                    cands.add(Cand(node, r.bottom, isMsgAction))
                }
            }
            for (i in 0 until node.childCount) walk(node.getChild(i), depth + 1)
        }
        walk(root, 0)

        val msgCands = cands.filter { it.isMessageLevel }
        val pool = if (msgCands.isNotEmpty()) msgCands else cands
        return pool.maxByOrNull { it.bottomY }?.node
    }

    private fun extractBottomMessageText(root: AccessibilityNodeInfo): String? {
        val inputNode = findEditableNode(root)
        val inputRect = Rect()
        val hasInputBounds = if (inputNode != null) {
            inputNode.getBoundsInScreen(inputRect)
            inputRect.top > 0
        } else false
        val inputHint = inputNode?.hintText?.toString()?.trim()?.lowercase() ?: ""

        data class TxtCand(val text: String, val bottomY: Int)
        val cands = mutableListOf<TxtCand>()

        fun walk(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || depth > 45) return
            if (node.isVisibleToUser && !node.isEditable) {
                val t = node.text?.toString()?.trim() ?: ""
                if (t.length >= 12) {
                    val r = Rect()
                    node.getBoundsInScreen(r)
                    val belowInput = hasInputBounds && r.bottom > (inputRect.top - dp(4))
                    val lower = t.lowercase()
                    val isPlaceholder = (inputHint.isNotEmpty() && lower == inputHint) ||
                        (t.length < 80 && (lower.startsWith("message in ") || lower.startsWith("ask gemini") || lower == "message" || lower.startsWith("type a message")))
                    if (!belowInput && !isPlaceholder) {
                        cands.add(TxtCand(t, r.bottom))
                    }
                }
            }
            for (i in 0 until node.childCount) walk(node.getChild(i), depth + 1)
        }
        walk(root, 0)

        val sorted = cands.sortedByDescending { it.bottomY }
        if (sorted.isEmpty()) {
            RelayStore.log("NodeRead: 0 valid message candidates above composer")
            return null
        }

        val preview = sorted.take(3).joinToString(" | ") {
            "y=${it.bottomY}: \"${it.text.replace('\n', ' ').take(40)}\""
        }
        RelayStore.log("NodeRead top: $preview")

        // Prefer bottom-most text containing [[TO_PEER]], otherwise bottom-most substantial block
        val envCand = sorted.firstOrNull { it.text.contains("[[TO_PEER]]") }
        if (envCand != null) return envCand.text
        return sorted.first().text
    }

    private fun readClipboardViaHop(onResult: (String?) -> Unit) {
        RelayStore.pendingClipboardCallback = { text ->
            mainHandler.post { onResult(text) }
        }
        try {
            val intent = Intent(this, ClipboardHopActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
            }
            startActivity(intent)
        } catch (e: Exception) {
            RelayStore.pendingClipboardCallback = null
            RelayStore.log("ClipboardHop launch error: ${e.message}")
            onResult(null)
        }
    }

    private fun deliverToApp(
        dst: AppProfile,
        text: String,
        autoClickSend: Boolean,
        turnId: Int,
        usedEnvelope: Boolean,
        holdReason: String?
    ) {
        updateStatus("Switching -> ${dst.displayName}...")
        if (!launchProfile(dst)) {
            finishBusy("Cannot open ${dst.displayName}")
            return
        }

        mainHandler.postDelayed({
            val root1 = rootInActiveWindow
            val input1 = root1?.let { findEditableNode(it) }
            if (input1 == null) {
                RelayStore.log("DELIVER FAIL: No editable input in ${dst.displayName}")
                finishBusy("No input box in ${dst.displayName}")
                return@postDelayed
            }

            // Step A: Click input to expand collapsed composers (Gemini)
            input1.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            input1.performAction(AccessibilityNodeInfo.ACTION_FOCUS)

            mainHandler.postDelayed({
                val root2 = rootInActiveWindow ?: root1
                val freshInput = findEditableNode(root2) ?: input1
                val args = Bundle().apply {
                    putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
                }
                var filled = freshInput.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
                if (!filled) {
                    val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("baton_payload", text))
                    filled = freshInput.performAction(AccessibilityNodeInfo.ACTION_PASTE)
                    RelayStore.log("SET_TEXT returned false; ACTION_PASTE fallback=$filled")
                }
                if (!filled) {
                    RelayStore.log("DELIVER FAIL: Could not inject text in ${dst.displayName}")
                    finishBusy("Paste failed in ${dst.displayName}")
                    return@postDelayed
                }

                if (!autoClickSend) {
                    finishBusy("HOLD ($holdReason) — Tap Send manually")
                    return@postDelayed
                }

                // Step B: Poll every 120ms up to ~2.4s for enabled Send button
                // First 5 polls (0..4) ONLY accept explicit Send/Submit (never Voice/Mic)
                pollAndClickSend(dst, turnId, usedEnvelope, attempt = 0)
            }, 350)
        }, 700)
    }

    private fun pollAndClickSend(dst: AppProfile, turnId: Int, usedEnvelope: Boolean, attempt: Int) {
        val root = rootInActiveWindow
        val input = root?.let { findEditableNode(it) }
        val allowPosFallback = attempt >= 5
        val sendBtn = if (root != null) findSendButton(root, input, allowPosFallback) else null

        if (sendBtn != null) {
            val desc = sendBtn.contentDescription?.toString() ?: ""
            val id = sendBtn.viewIdResourceName?.substringAfterLast('/') ?: ""
            var clicked = sendBtn.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            if (!clicked) {
                val parent = sendBtn.parent
                if (parent != null && parent.isClickable && parent.isEnabled) {
                    clicked = parent.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                }
            }
            if (clicked) {
                val envTag = if (usedEnvelope) "envelope" else "full"
                RelayStore.log("DELIVER PASS #$turnId -> ${dst.displayName} (ok=true, $envTag, poll=${attempt + 1}, desc=$desc, id=$id)")
                finishBusy("Sent #$turnId -> ${dst.displayName}")
                return
            } else {
                RelayStore.log("Send click returned false on poll=${attempt + 1} (desc=$desc, id=$id); retrying...")
            }
        }

        if (attempt >= 18) {
            RelayStore.log("DELIVER PARTIAL #$turnId -> ${dst.displayName}: Pasted OK, Send button not clicked (tap Send)")
            finishBusy("Pasted in ${dst.displayName} (tap Send)")
            return
        }

        mainHandler.postDelayed({
            pollAndClickSend(dst, turnId, usedEnvelope, attempt + 1)
        }, 120)
    }

    private fun findEditableNode(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var found: AccessibilityNodeInfo? = null
        fun walk(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || depth > 45 || found != null) return
            if (node.isEditable && node.isVisibleToUser) {
                found = node
                return
            }
            for (i in 0 until node.childCount) walk(node.getChild(i), depth + 1)
        }
        walk(root, 0)
        return found
    }

    private fun isBlockedSendCandidate(desc: String, id: String, txt: String): Boolean {
        val combined = "$desc $id $txt"
        return BLOCKED_SEND_KEYWORDS.any { combined.contains(it) }
    }

    private fun findSendButton(
        root: AccessibilityNodeInfo,
        inputNode: AccessibilityNodeInfo?,
        allowPositionalFallback: Boolean
    ): AccessibilityNodeInfo? {
        val inputRect = Rect()
        val hasInput = if (inputNode != null) {
            inputNode.getBoundsInScreen(inputRect)
            inputRect.width() > 0
        } else false

        var explicitSend: AccessibilityNodeInfo? = null
        data class PosCand(val node: AccessibilityNodeInfo, val rightX: Int, val bottomY: Int)
        val posCands = mutableListOf<PosCand>()

        fun walk(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || depth > 45 || explicitSend != null) return
            if (node.isVisibleToUser && node.isClickable && node.isEnabled && !node.isEditable) {
                val id = node.viewIdResourceName?.substringAfterLast('/')?.lowercase() ?: ""
                val desc = node.contentDescription?.toString()?.lowercase() ?: ""
                val txt = node.text?.toString()?.lowercase() ?: ""

                if (!isBlockedSendCandidate(desc, id, txt)) {
                    val isExplicit = "send" in desc || "send" in id || "send" in txt ||
                        "submit" in desc || "submit" in id || desc == "go"
                    if (isExplicit) {
                        explicitSend = node
                        return
                    }

                    if (allowPositionalFallback && hasInput) {
                        val r = Rect()
                        node.getBoundsInScreen(r)
                        // Align with full vertical span of multi-line composer (including bottom-right action bar)
                        val vertAligned = r.centerY() in (inputRect.top - dp(24))..(inputRect.bottom + dp(68))
                        val toRight = r.left >= inputRect.centerX()
                        val validSize = r.width() in dp(20)..dp(88) && r.height() in dp(20)..dp(88)
                        if (vertAligned && toRight && validSize) {
                            posCands.add(PosCand(node, r.right, r.bottom))
                        }
                    }
                }
            }
            for (i in 0 until node.childCount) walk(node.getChild(i), depth + 1)
        }
        walk(root, 0)

        if (explicitSend != null) return explicitSend
        // Pick the bottom-rightmost non-blocked enabled button near the composer
        return posCands.maxWithOrNull(compareBy<PosCand> { it.rightX }.thenBy { it.bottomY })?.node
    }

    private fun finishBusy(msg: String) {
        busy = false
        updateStatus(msg)
    }

    private fun openMainApp() {
        val intent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        startActivity(intent)
    }
}
