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
    private var btnAuto: TextView? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile private var busy = false
    private var autoSessionToken = 0

    companion object {
        private val BLOCKED_SEND_KEYWORDS = listOf(
            "mic", "voice", "dictat", "speech", "audio", "record", "live",
            "camera", "photo", "image", "attach", "plus", "add", "upload",
            "file", "gallery", "emoji", "keyboard", "close", "cancel",
            "stop", "clear", "menu", "more", "model", "tool", "think", "search"
        )
        private const val AUTO_COOLDOWN_MS = 8000L
        private const val GEN_POLL_INTERVAL_MS = 1200L
        private const val GEN_MAX_POLLS = 150 // ~3 min max wait per Claude spec
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        AppProfiles.load(applicationContext)
        RelayStore.loadState(applicationContext)
        RelayStore.isServiceConnected = true
        RelayStore.onOverlayVisibilityChanged = { visible ->
            mainHandler.post { overlayView?.visibility = if (visible) View.VISIBLE else View.GONE }
        }
        RelayStore.onAutoStateChanged = { running ->
            mainHandler.post { updateAutoButtonUi(running) }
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
        stopAutoMode("Service unbound", BatonState.PAUSED)
        cleanupOverlay()
        RelayStore.isServiceConnected = false
        RelayStore.onOverlayVisibilityChanged = null
        RelayStore.onAutoStateChanged = null
        RelayStore.notifyListeners()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        stopAutoMode("Service destroyed", BatonState.PAUSED)
        cleanupOverlay()
        RelayStore.isServiceConnected = false
        RelayStore.onOverlayVisibilityChanged = null
        RelayStore.onAutoStateChanged = null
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
            if (RelayStore.autoRunning) stopAutoMode("Manual tap", BatonState.PAUSED)
            runRelayHop(AppProfiles.getAppA(), AppProfiles.getAppB(), "ARCHITECT", "BUILDER", isAuto = false)
        }
        val btnBA = makePillButton("B➔A", "#2563EB", "#FFFFFF") {
            if (RelayStore.autoRunning) stopAutoMode("Manual tap", BatonState.PAUSED)
            runRelayHop(AppProfiles.getAppB(), AppProfiles.getAppA(), "BUILDER", "ARCHITECT", isAuto = false)
        }
        val autoBtn = makePillButton("AUTO", "#10B981", "#0E1117") {
            if (RelayStore.autoRunning) {
                stopAutoMode("Stopped by user", BatonState.PAUSED)
            } else {
                startAutoLoop()
            }
        }
        btnAuto = autoBtn
        val btnApp = makePillButton("APP", "#1F2937", "#F5A623") { openMainApp() }

        btnRow.addView(dragHandle)
        btnRow.addView(btnAB)
        btnRow.addView(btnBA)
        btnRow.addView(autoBtn)
        btnRow.addView(btnApp)

        val status = TextView(this).apply {
            text = "Baton Step 3B"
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
            updateAutoButtonUi(RelayStore.autoRunning)
        } catch (_: Exception) {
            overlayView = null
        }
    }

    private fun updateAutoButtonUi(running: Boolean) {
        val btn = btnAuto ?: return
        btn.text = if (running) "STOP" else "AUTO"
        btn.setTextColor(Color.parseColor(if (running) "#FFFFFF" else "#0E1117"))
        btn.background = GradientDrawable().apply {
            setColor(Color.parseColor(if (running) "#EF4444" else "#10B981"))
            cornerRadius = dp(8).toFloat()
        }
    }

    private fun makePillButton(label: String, bgHex: String, fgHex: String, onClick: () -> Unit): TextView {
        return TextView(this).apply {
            text = label
            textSize = 11f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor(fgHex))
            setPadding(dp(9), dp(5), dp(9), dp(5))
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

    private fun startAutoLoop() {
        if (busy) {
            updateStatus("Busy...")
            return
        }
        if (RelayStore.turnCounter >= RelayStore.maxTurns) {
            RelayStore.log("AUTO: Turn cap (${RelayStore.maxTurns}/${RelayStore.maxTurns}) reached — tap Reset")
            RelayStore.transition(applicationContext, BatonState.STOPPED, "TURN_CAP")
            updateStatus("Max ${RelayStore.maxTurns} turns (Reset)")
            return
        }
        RelayStore.ensureSessionStarted(applicationContext)
        if (RelayStore.isSessionTimedOut()) {
            RelayStore.log("AUTO: 15-min wall-clock cap reached — tap Reset")
            RelayStore.transition(applicationContext, BatonState.STOPPED, "WALL_CLOCK_CAP")
            updateStatus("15m limit reached (Reset)")
            return
        }
        autoSessionToken++
        RelayStore.setAuto(true)

        val currentPkg = rootInActiveWindow?.packageName?.toString()
        val appA = AppProfiles.getAppA()
        val appB = AppProfiles.getAppB()
        val startFromB = currentPkg == appB.packageName

        if (startFromB) {
            RelayStore.log("AUTO START: ${appB.displayName} (BUILDER) -> ${appA.displayName} (ARCHITECT)")
            runRelayHop(appB, appA, "BUILDER", "ARCHITECT", isAuto = true)
        } else {
            RelayStore.log("AUTO START: ${appA.displayName} (ARCHITECT) -> ${appB.displayName} (BUILDER)")
            runRelayHop(appA, appB, "ARCHITECT", "BUILDER", isAuto = true)
        }
    }

    private fun stopAutoMode(reason: String, targetState: BatonState = BatonState.STOPPED) {
        autoSessionToken++
        if (RelayStore.autoRunning) {
            RelayStore.log("${targetState.name}: $reason")
        }
        RelayStore.setAuto(false)
        RelayStore.transition(applicationContext, targetState, reason)
        busy = false
        updateStatus(reason)
    }

    private fun launchProfile(profile: AppProfile): Boolean {
        val flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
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

    private fun runRelayHop(
        src: AppProfile,
        dst: AppProfile,
        fromRole: String,
        toRole: String,
        isAuto: Boolean
    ) {
        val session = autoSessionToken
        if (busy) {
            updateStatus("Busy...")
            return
        }
        if (isAuto && (!RelayStore.autoRunning || RelayStore.turnCounter >= RelayStore.maxTurns)) {
            stopAutoMode("TURN_CAP_${RelayStore.turnCounter}/${RelayStore.maxTurns}", BatonState.STOPPED)
            return
        }
        if (isAuto && RelayStore.isSessionTimedOut()) {
            stopAutoMode("WALL_CLOCK_CAP", BatonState.STOPPED)
            return
        }

        RelayStore.ensureSessionStarted(applicationContext)
        busy = true
        updateStatus("Capturing ${src.displayName}...")
        RelayStore.log("--- HOP: ${src.displayName} ($fromRole) -> ${dst.displayName} ($toRole) ---")

        val currentPkg = rootInActiveWindow?.packageName?.toString()
        val delayBeforeCapture = if (currentPkg == src.packageName) {
            120L
        } else {
            if (!launchProfile(src)) {
                if (isAuto) stopAutoMode("CANNOT_OPEN_${src.displayName}", BatonState.PAUSED)
                else finishBusy("Cannot open ${src.displayName}")
                return
            }
            750L
        }

        mainHandler.postDelayed({
            if (isAuto && (!RelayStore.autoRunning || session != autoSessionToken)) {
                busy = false
                return@postDelayed
            }
            captureFromActiveApp(src) { rawText, method ->
                if (rawText.isNullOrBlank()) {
                    if (isAuto) stopAutoMode("CAPTURE_FAILED", BatonState.PAUSED)
                    else finishBusy("Capture failed in ${src.displayName}")
                    return@captureFromActiveApp
                }
                RelayStore.log("CAPTURED ${rawText.length} chars via $method")
                RelayStore.transition(applicationContext, BatonState.CAPTURED)

                val ctx = RelayStore.validationContext()
                var result = Validator.validate(rawText, ctx)

                // On Turn 0 (initial manual 1-tap before any RE is expected), allow raw prompt handoff
                if (!isAuto && RelayStore.expectedReplyTurnId == 0 &&
                    result is ValidationResult.FormatError && result.reason == "NO_ENVELOPE"
                ) {
                    val norm = Validator.normalize(rawText)
                    val hash = norm.hashCode().toString()
                    result = ValidationResult.Forward(norm, MessageType.SPEC, hash, null)
                }

                when (result) {
                    is ValidationResult.Done -> {
                        RelayStore.log("STOP: ${src.displayName} signaled [[DONE]]")
                        if (isAuto) stopAutoMode("DONE", BatonState.STOPPED)
                        else {
                            RelayStore.transition(applicationContext, BatonState.STOPPED, "DONE")
                            finishBusy("${src.displayName} sent [[DONE]]")
                        }
                    }

                    is ValidationResult.AskUser -> {
                        RelayStore.log("ASK_USER from ${src.displayName}: ${result.text.take(120)}")
                        if (isAuto) stopAutoMode("ASK_USER", BatonState.STOPPED)
                        else {
                            RelayStore.transition(applicationContext, BatonState.STOPPED, "ASK_USER")
                            finishBusy("${src.displayName} needs YOU")
                        }
                    }

                    is ValidationResult.Stop -> {
                        RelayStore.log("STOP (${result.reason}) from ${src.displayName}")
                        if (isAuto) stopAutoMode(result.reason, BatonState.STOPPED)
                        else {
                            RelayStore.transition(applicationContext, BatonState.STOPPED, result.reason)
                            finishBusy("Stopped: ${result.reason}")
                        }
                    }

                    is ValidationResult.Hold -> {
                        RelayStore.log("HOLD (${result.reason}) — pasting WITHOUT auto-send")
                        RelayStore.turnCounter++
                        val nextTurn = RelayStore.turnCounter
                        RelayStore.expectedReplyTurnId = nextTurn
                        val wrapped = EnvelopeParser.wrapOutgoing(nextTurn, fromRole, toRole, RelayStore.maxTurns, result.payloadOrEmpty())
                        RelayStore.transition(applicationContext, BatonState.PAUSED, "HOLD:${result.reason}")
                        deliverToApp(
                            dst = dst,
                            text = wrapped,
                            autoClickSend = false,
                            turnId = nextTurn,
                            usedEnvelope = true,
                            onDelivered = {
                                if (isAuto) stopAutoMode("HOLD:${result.reason}", BatonState.PAUSED)
                                else finishBusy("HOLD (${result.reason}) — Tap Send")
                            }
                        )
                    }

                    is ValidationResult.FormatError -> {
                        val expected = RelayStore.expectedReplyTurnId
                        if (isAuto && RelayStore.repairAttemptsForTurn < 1) {
                            RelayStore.repairAttemptsForTurn++
                            RelayStore.saveState(applicationContext)
                            RelayStore.log("FORMAT_ERROR (${result.reason}, expected RE: $expected) — sending 1-time repair to ${src.displayName}")
                            val repairMsg = EnvelopeParser.buildRepairPrompt(expected)
                            deliverToApp(
                                dst = src,
                                text = repairMsg,
                                autoClickSend = true,
                                turnId = expected,
                                usedEnvelope = true,
                                onDelivered = { clicked ->
                                    if (!clicked) {
                                        stopAutoMode("REPAIR_SEND_FAILED", BatonState.PAUSED)
                                    } else {
                                        waitForPeerCompletion(src, dst, fromRole, toRole, expected, session)
                                    }
                                }
                            )
                        } else {
                            val stopReason = if (RelayStore.repairAttemptsForTurn >= 1) "FORMAT_TWICE" else "FORMAT:${result.reason}"
                            RelayStore.log("STOP: $stopReason")
                            if (isAuto) stopAutoMode(stopReason, BatonState.STOPPED)
                            else {
                                RelayStore.transition(applicationContext, BatonState.STOPPED, stopReason)
                                finishBusy(stopReason)
                            }
                        }
                    }

                    is ValidationResult.Forward -> {
                        RelayStore.transition(applicationContext, BatonState.VALIDATED)
                        RelayStore.turnCounter++
                        RelayStore.repairAttemptsForTurn = 0
                        val nextTurn = RelayStore.turnCounter
                        RelayStore.expectedReplyTurnId = nextTurn
                        val wrapped = EnvelopeParser.wrapOutgoing(nextTurn, fromRole, toRole, RelayStore.maxTurns, result.payload)
                        RelayStore.recordForwarded(applicationContext, result.payload, result.payloadHash, result.normalizedErrorHash)

                        deliverToApp(
                            dst = dst,
                            text = wrapped,
                            autoClickSend = true,
                            turnId = nextTurn,
                            usedEnvelope = true,
                            onDelivered = { clicked ->
                                if (!clicked) {
                                    if (isAuto) stopAutoMode("SEND_NOT_CLICKED", BatonState.PAUSED)
                                    else {
                                        RelayStore.transition(applicationContext, BatonState.PAUSED, "SEND_NOT_CLICKED")
                                        finishBusy("Pasted in ${dst.displayName} (tap Send)")
                                    }
                                    return@deliverToApp
                                }
                                RelayStore.transition(applicationContext, BatonState.SENT, "#$nextTurn")
                                if (!isAuto) {
                                    RelayStore.transition(applicationContext, BatonState.DELIVERED, "#$nextTurn")
                                    finishBusy("Sent #$nextTurn -> ${dst.displayName}")
                                    return@deliverToApp
                                }
                                if (nextTurn >= RelayStore.maxTurns) {
                                    stopAutoMode("DONE_${nextTurn}/${RelayStore.maxTurns}", BatonState.STOPPED)
                                    return@deliverToApp
                                }
                                waitForPeerCompletion(dst, src, toRole, fromRole, nextTurn, session)
                            }
                        )
                    }
                }
            }
        }, delayBeforeCapture)
    }

    private fun ValidationResult.Hold.payloadOrEmpty(): String = "[HOLD: $reason — review before sending]"

    private fun waitForPeerCompletion(
        activePeer: AppProfile,
        nextTarget: AppProfile,
        fromRole: String,
        toRole: String,
        turnId: Int,
        session: Int
    ) {
        RelayStore.transition(applicationContext, BatonState.GENERATING, activePeer.displayName)
        updateStatus("Waiting ${activePeer.displayName} (#$turnId)...")
        RelayStore.log("AUTO WAIT: Watching ${activePeer.displayName} for reply #$turnId...")
        mainHandler.postDelayed({
            pollPeerCompletion(
                activePeer = activePeer,
                nextTarget = nextTarget,
                fromRole = fromRole,
                toRole = toRole,
                turnId = turnId,
                session = session,
                poll = 0,
                lastSample = null,
                stableCount = 0
            )
        }, 3500L)
    }

    private fun hasClosingMarkerAtEnd(text: String): Boolean {
        val lastLine = text.lines().lastOrNull { it.isNotBlank() }?.trim() ?: return false
        return lastLine == "[[/TO_PEER]]" || lastLine == "[[DONE]]" || lastLine == "[[/ASK_USER]]"
    }

    private fun pollPeerCompletion(
        activePeer: AppProfile,
        nextTarget: AppProfile,
        fromRole: String,
        toRole: String,
        turnId: Int,
        session: Int,
        poll: Int,
        lastSample: String?,
        stableCount: Int
    ) {
        if (!RelayStore.autoRunning || session != autoSessionToken) {
            busy = false
            return
        }
        if (poll >= GEN_MAX_POLLS) {
            stopAutoMode("TIMEOUT", BatonState.PAUSED)
            return
        }

        val root = rootInActiveWindow
        val generating = root != null && isStopGeneratingVisible(root)
        if (generating) {
            updateStatus("${activePeer.displayName} typing... (${poll + 1})")
            mainHandler.postDelayed({
                pollPeerCompletion(activePeer, nextTarget, fromRole, toRole, turnId, session, poll + 1, null, 0)
            }, GEN_POLL_INTERVAL_MS)
            return
        }

        val sample = root?.let { extractBottomMessageText(it, logDetails = false) }?.trim()
        val isOwnPrompt = sample != null && (sample.startsWith("[BATON #") || sample.startsWith("FORMAT ERROR:"))

        // Claude spec: closing marker on last non-empty line is primary gate; >= 30 chars is backstop
        val hasClosingMarker = sample != null && hasClosingMarkerAtEnd(sample)
        val readyCandidate = !sample.isNullOrBlank() && !isOwnPrompt && (hasClosingMarker || sample.length >= 30)

        if (readyCandidate && sample != null) {
            val newStable = if (sample == lastSample) stableCount + 1 else 1
            if (newStable >= 2) {
                RelayStore.transition(applicationContext, BatonState.CANDIDATE, activePeer.displayName)
                updateStatus("Cooldown ${AUTO_COOLDOWN_MS / 1000}s -> ${nextTarget.displayName}")
                RelayStore.log("AUTO READY (#$turnId): ${activePeer.displayName} stabilized (${sample.length} chars, marker=$hasClosingMarker); cooling down ${AUTO_COOLDOWN_MS / 1000}s")
                busy = false
                mainHandler.postDelayed({
                    if (!RelayStore.autoRunning || session != autoSessionToken) return@postDelayed
                    runRelayHop(activePeer, nextTarget, fromRole, toRole, isAuto = true)
                }, AUTO_COOLDOWN_MS)
                return
            } else {
                updateStatus("Checking ${activePeer.displayName} stability...")
                mainHandler.postDelayed({
                    pollPeerCompletion(activePeer, nextTarget, fromRole, toRole, turnId, session, poll + 1, sample, newStable)
                }, GEN_POLL_INTERVAL_MS)
                return
            }
        }

        mainHandler.postDelayed({
            pollPeerCompletion(activePeer, nextTarget, fromRole, toRole, turnId, session, poll + 1, lastSample, 0)
        }, GEN_POLL_INTERVAL_MS)
    }

    private fun isStopGeneratingVisible(root: AccessibilityNodeInfo): Boolean {
        var found = false
        fun walk(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || depth > 45 || found) return
            if (node.isVisibleToUser && node.isClickable) {
                val id = node.viewIdResourceName?.substringAfterLast('/')?.lowercase() ?: ""
                val desc = node.contentDescription?.toString()?.lowercase() ?: ""
                val txt = node.text?.toString()?.lowercase() ?: ""
                if ("stop" in desc || "stop_generating" in id || "stop_button" in id || txt == "stop" || "stop responding" in desc) {
                    found = true
                    return
                }
            }
            for (i in 0 until node.childCount) walk(node.getChild(i), depth + 1)
        }
        walk(root, 0)
        return found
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
                        val fallback = extractBottomMessageText(rootInActiveWindow ?: root, logDetails = true)
                        onDone(fallback, "NodeFallback")
                    }
                }
            }, 300)
        } else {
            RelayStore.log("No Copy button found in ${src.displayName}; reading bottom text node")
            val text = extractBottomMessageText(root, logDetails = true)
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

    private fun extractBottomMessageText(root: AccessibilityNodeInfo, logDetails: Boolean): String? {
        val screenW = resources.displayMetrics.widthPixels
        val inputNode = findEditableNode(root)
        val inputRect = Rect()
        val hasInputBounds = if (inputNode != null) {
            inputNode.getBoundsInScreen(inputRect)
            inputRect.top > 0
        } else false
        val inputHint = inputNode?.hintText?.toString()?.trim()?.lowercase() ?: ""

        data class TxtCand(val text: String, val topY: Int, val bottomY: Int, val leftX: Int, val rightX: Int)
        val cands = mutableListOf<TxtCand>()

        fun walk(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || depth > 45) return
            if (node.isVisibleToUser && !node.isEditable) {
                val t = node.text?.toString()?.trim() ?: ""
                if (t.length >= 4) {
                    val r = Rect()
                    node.getBoundsInScreen(r)
                    val belowInput = hasInputBounds && r.bottom > (inputRect.top - dp(4))
                    val aboveTopBar = r.top < dp(48)
                    val lower = t.lowercase()
                    val isPlaceholder = (inputHint.isNotEmpty() && lower == inputHint) ||
                        (t.length < 80 && (lower.startsWith("message in ") || lower.startsWith("ask gemini") || lower == "message" || lower.startsWith("type a message")))
                    if (!belowInput && !aboveTopBar && !isPlaceholder) {
                        cands.add(TxtCand(t, r.top, r.bottom, r.left, r.right))
                    }
                }
            }
            for (i in 0 until node.childCount) walk(node.getChild(i), depth + 1)
        }
        walk(root, 0)

        if (cands.isEmpty()) {
            if (logDetails) RelayStore.log("NodeRead: 0 valid message candidates above composer")
            return null
        }

        val topDown = cands.sortedWith(compareBy<TxtCand> { it.topY }.thenBy { it.leftX })
        val replyBlocks = mutableListOf<TxtCand>()
        var nextTopY: Int? = null
        for (i in topDown.indices.reversed()) {
            val c = topDown[i]
            val isPromptBoundary = c.text.startsWith("[BATON #") ||
                c.text.contains("Reply with exactly one:") ||
                c.text.startsWith("PEER CONTRACT") ||
                c.text.startsWith("FORMAT ERROR:")
            if (isPromptBoundary) break

            val isRightUserBubble = c.leftX > (screenW * 0.28f).toInt() && c.rightX > (screenW * 0.85f).toInt()
            if (isRightUserBubble) {
                if (replyBlocks.isNotEmpty()) break else continue
            }

            if (nextTopY != null) {
                val gap = nextTopY - c.bottomY
                val hasOpenEnvAbove = replyBlocks.none { it.text.contains("[[TO_PEER]]") } &&
                    replyBlocks.any { it.text.contains("[[/TO_PEER]]") || it.text.startsWith("RE:") }
                if (gap > dp(56) && !hasOpenEnvAbove && replyBlocks.sumOf { it.text.length } >= 25) {
                    break
                }
            }

            replyBlocks.add(0, c)
            nextTopY = c.topY
        }

        if (replyBlocks.isEmpty()) {
            if (logDetails) RelayStore.log("NodeRead: 0 AI reply blocks found")
            return null
        }

        val merged = replyBlocks.joinToString("\n") { it.text }
        if (logDetails) {
            RelayStore.log("NodeRead merged ${replyBlocks.size} block(s), ${merged.length} chars; last=\"${replyBlocks.last().text.replace('\n', ' ').take(40)}\"")
        }
        return merged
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
        onDelivered: (Boolean) -> Unit
    ) {
        updateStatus("Switching -> ${dst.displayName}...")
        if (!launchProfile(dst)) {
            onDelivered(false)
            return
        }

        mainHandler.postDelayed({
            val root1 = rootInActiveWindow
            val input1 = root1?.let { findEditableNode(it) }
            if (input1 == null) {
                RelayStore.log("DELIVER FAIL: No editable input in ${dst.displayName}")
                onDelivered(false)
                return@postDelayed
            }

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
                    onDelivered(false)
                    return@postDelayed
                }

                if (!autoClickSend) {
                    onDelivered(false)
                    return@postDelayed
                }

                pollAndClickSend(dst, turnId, usedEnvelope, attempt = 0, onDelivered = onDelivered)
            }, 350)
        }, 750)
    }

    private fun pollAndClickSend(
        dst: AppProfile,
        turnId: Int,
        usedEnvelope: Boolean,
        attempt: Int,
        onDelivered: (Boolean) -> Unit
    ) {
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
                onDelivered(true)
                return
            } else {
                RelayStore.log("Send click returned false on poll=${attempt + 1} (desc=$desc, id=$id); retrying...")
            }
        }

        if (attempt >= 18) {
            RelayStore.log("DELIVER PARTIAL #$turnId -> ${dst.displayName}: Pasted OK, Send button not clicked")
            onDelivered(false)
            return
        }

        mainHandler.postDelayed({
            pollAndClickSend(dst, turnId, usedEnvelope, attempt + 1, onDelivered)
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
