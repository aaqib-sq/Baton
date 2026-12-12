package com.aaqib.baton

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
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
    private var screenOffReceiverRegistered = false

    private val screenOffReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == Intent.ACTION_SCREEN_OFF && RelayStore.autoRunning) {
                stopAutoMode("SCREEN_OFF", BatonState.PAUSED, notifyTitle = "Baton Paused", notifyBody = "Screen turned off during AUTO relay.")
            }
        }
    }

    companion object {
        private val BLOCKED_SEND_KEYWORDS = listOf(
            "mic", "voice", "dictat", "speech", "audio", "record", "live",
            "camera", "photo", "image", "attach", "plus", "add", "upload",
            "file", "gallery", "emoji", "keyboard", "close", "cancel",
            "stop", "clear", "menu", "more", "model", "tool", "think", "search"
        )
        private const val AUTO_COOLDOWN_MS = 8000L
        private const val GEN_POLL_INTERVAL_MS = 1200L
        private const val GEN_MAX_POLLS = 150
        private const val SEND_VERIFY_POLL_MS = 400L
        private const val SEND_VERIFY_MAX_POLLS = 8
        private const val CLIP_HOP_TIMEOUT_MS = 1000L
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        AppProfiles.load(applicationContext)
        BatonNotifier.ensureChannels(applicationContext)
        RelayStore.loadState(applicationContext)
        RelayStore.isServiceConnected = true
        RelayStore.onOverlayVisibilityChanged = { visible ->
            mainHandler.post { overlayView?.visibility = if (visible) View.VISIBLE else View.GONE }
        }
        RelayStore.onAutoStateChanged = { running ->
            mainHandler.post {
                updateAutoButtonUi(running)
                overlayView?.keepScreenOn = running
                if (running) BatonForegroundService.start(applicationContext)
                else BatonForegroundService.stop(applicationContext)
            }
        }
        RelayStore.onNotificationStopRequested = {
            mainHandler.post {
                if (RelayStore.autoRunning) {
                    stopAutoMode("STOPPED_FROM_NOTIF", BatonState.PAUSED)
                }
            }
        }
        RelayStore.onAutoActionRequested = { start ->
            mainHandler.post {
                if (start) {
                    if (!RelayStore.autoRunning) startAutoLoop()
                } else {
                    if (RelayStore.autoRunning) stopAutoMode("Stopped from app", BatonState.PAUSED)
                }
            }
        }
        if (!screenOffReceiverRegistered) {
            registerReceiver(screenOffReceiver, IntentFilter(Intent.ACTION_SCREEN_OFF))
            screenOffReceiverRegistered = true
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
        unregisterScreenOffReceiver()
        stopAutoMode("Service unbound", BatonState.PAUSED)
        cleanupOverlay()
        RelayStore.isServiceConnected = false
        RelayStore.onOverlayVisibilityChanged = null
        RelayStore.onAutoStateChanged = null
        RelayStore.onNotificationStopRequested = null
        RelayStore.onAutoActionRequested = null
        RelayStore.notifyListeners()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        unregisterScreenOffReceiver()
        stopAutoMode("Service destroyed", BatonState.PAUSED)
        cleanupOverlay()
        RelayStore.isServiceConnected = false
        RelayStore.onOverlayVisibilityChanged = null
        RelayStore.onAutoStateChanged = null
        RelayStore.onNotificationStopRequested = null
        RelayStore.onAutoActionRequested = null
        RelayStore.notifyListeners()
        super.onDestroy()
    }

    private fun unregisterScreenOffReceiver() {
        if (screenOffReceiverRegistered) {
            try { unregisterReceiver(screenOffReceiver) } catch (_: Exception) {}
            screenOffReceiverRegistered = false
        }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun attachFloatingPill() {
        if (overlayView != null) return
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        windowManager = wm

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(48)
            setPadding(dp(7), dp(7), dp(7), dp(7))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#E61E1E20"))
                cornerRadius = dp(999).toFloat()
                setStroke(dp(1).coerceAtLeast(1), Color.parseColor("#26FFFFFF"))
            }
        }

        val dragHandle = TextView(this).apply {
            text = "⋮⋮"
            setTextColor(Color.parseColor("#99EBEBF5"))
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            setPadding(dp(6), dp(4), dp(6), dp(4))
        }

        val btnAB = makePillButton("A➔B", "#F5A623", "#000000") {
            if (RelayStore.autoRunning) stopAutoMode("Manual tap", BatonState.PAUSED)
            runRelayHop(AppProfiles.getAppA(), AppProfiles.getAppB(), "ARCHITECT", "BUILDER", isAuto = false)
        }
        val btnBA = makePillButton("B➔A", "#0974DF", "#FFFFFF") {
            if (RelayStore.autoRunning) stopAutoMode("Manual tap", BatonState.PAUSED)
            runRelayHop(AppProfiles.getAppB(), AppProfiles.getAppA(), "BUILDER", "ARCHITECT", isAuto = false)
        }
        val autoBtn = makePillButton("AUTO", "#30D158", "#000000") {
            if (RelayStore.autoRunning) {
                stopAutoMode("Stopped by user", BatonState.PAUSED)
            } else {
                startAutoLoop()
            }
        }
        btnAuto = autoBtn
        val btnApp = makePillButton("APP", "#5C787880", "#FFFFFF", marginEndDp = 0) { openMainApp() }

        root.addView(dragHandle)
        root.addView(btnAB)
        root.addView(btnBA)
        root.addView(autoBtn)
        root.addView(btnApp)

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

        fun makeUnifiedTouchListener(onTap: (() -> Unit)? = null): View.OnTouchListener {
            val slop = dp(8)
            return object : View.OnTouchListener {
                private var initX = 0
                private var initY = 0
                private var touchX = 0f
                private var touchY = 0f
                private var dragging = false
                override fun onTouch(v: View, event: MotionEvent): Boolean {
                    when (event.actionMasked) {
                        MotionEvent.ACTION_DOWN -> {
                            initX = params.x
                            initY = params.y
                            touchX = event.rawX
                            touchY = event.rawY
                            dragging = false
                            return true
                        }
                        MotionEvent.ACTION_MOVE -> {
                            val dx = (event.rawX - touchX).toInt()
                            val dy = (event.rawY - touchY).toInt()
                            if (!dragging && (abs(dx) > slop || abs(dy) > slop)) {
                                dragging = true
                            }
                            if (dragging) {
                                val dm = resources.displayMetrics
                                val maxX = (dm.widthPixels - root.width).coerceAtLeast(0)
                                val maxY = (dm.heightPixels - root.height).coerceAtLeast(0)
                                params.x = (initX + dx).coerceIn(0, maxX)
                                params.y = (initY + dy).coerceIn(dp(24), maxY)
                                try { wm.updateViewLayout(root, params) } catch (_: Exception) {}
                            }
                            return true
                        }
                        MotionEvent.ACTION_UP -> {
                            if (!dragging) onTap?.invoke()
                            dragging = false
                            return true
                        }
                        MotionEvent.ACTION_CANCEL -> {
                            dragging = false
                            return true
                        }
                    }
                    return false
                }
            }
        }

        root.setOnTouchListener(makeUnifiedTouchListener())
        dragHandle.setOnTouchListener(makeUnifiedTouchListener())
        btnAB.setOnTouchListener(makeUnifiedTouchListener {
            if (RelayStore.autoRunning) stopAutoMode("Manual tap", BatonState.PAUSED)
            runRelayHop(AppProfiles.getAppA(), AppProfiles.getAppB(), "ARCHITECT", "BUILDER", isAuto = false)
        })
        btnBA.setOnTouchListener(makeUnifiedTouchListener {
            if (RelayStore.autoRunning) stopAutoMode("Manual tap", BatonState.PAUSED)
            runRelayHop(AppProfiles.getAppB(), AppProfiles.getAppA(), "BUILDER", "ARCHITECT", isAuto = false)
        })
        autoBtn.setOnTouchListener(makeUnifiedTouchListener {
            if (RelayStore.autoRunning) {
                stopAutoMode("Stopped by user", BatonState.PAUSED)
            } else {
                startAutoLoop()
            }
        })
        btnApp.setOnTouchListener(makeUnifiedTouchListener { openMainApp() })

        try {
            wm.addView(root, params)
            overlayView = root
            root.visibility = if (RelayStore.overlayVisible) View.VISIBLE else View.GONE
            root.keepScreenOn = RelayStore.autoRunning
            updateAutoButtonUi(RelayStore.autoRunning)
        } catch (_: Exception) {
            overlayView = null
        }
    }

    private fun updateAutoButtonUi(running: Boolean) {
        val btn = btnAuto ?: return
        btn.text = if (running) "STOP" else "AUTO"
        btn.setTextColor(Color.parseColor(if (running) "#FFFFFF" else "#000000"))
        btn.background = GradientDrawable().apply {
            setColor(Color.parseColor(if (running) "#FF453A" else "#30D158"))
            cornerRadius = dp(999).toFloat()
        }
    }

    private fun makePillButton(
        label: String,
        bgHex: String,
        fgHex: String,
        marginEndDp: Int = 6,
        onClick: () -> Unit
    ): TextView {
        return TextView(this).apply {
            text = label
            textSize = 12f
            gravity = Gravity.CENTER
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor(fgHex))
            minimumHeight = dp(34)
            setPadding(dp(12), dp(6), dp(12), dp(6))
            background = GradientDrawable().apply {
                setColor(Color.parseColor(bgHex))
                cornerRadius = dp(999).toFloat()
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                dp(34)
            ).apply { if (marginEndDp > 0) marginEnd = dp(marginEndDp) }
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
        RelayStore.lastStatus = msg
        mainHandler.post { RelayStore.notifyListeners() }
    }

    private fun startAutoLoop() {
        if (busy) {
            updateStatus("Busy...")
            return
        }
        if (RelayStore.turnCounter >= RelayStore.maxTurns) {
            RelayStore.log("AUTO: Turn cap (${RelayStore.maxTurns}/${RelayStore.maxTurns}) reached — tap Reset")
            RelayStore.transition(applicationContext, BatonState.STOPPED, "TURN_CAP")
            BatonNotifier.alert(applicationContext, "Baton Stopped", "Turn cap (${RelayStore.maxTurns}/${RelayStore.maxTurns}) reached. Tap Reset for a new run.")
            updateStatus("Max ${RelayStore.maxTurns} turns (Reset)")
            return
        }
        RelayStore.ensureSessionStarted(applicationContext)
        if (RelayStore.isSessionTimedOut()) {
            RelayStore.log("AUTO: 15-min wall-clock cap reached — tap Reset")
            RelayStore.transition(applicationContext, BatonState.STOPPED, "WALL_CLOCK_CAP")
            BatonNotifier.alert(applicationContext, "Baton Stopped", "15-minute session limit reached.")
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

    private fun stopAutoMode(
        reason: String,
        targetState: BatonState = BatonState.STOPPED,
        notifyTitle: String? = null,
        notifyBody: String? = null
    ) {
        autoSessionToken++
        val wasAuto = RelayStore.autoRunning
        if (wasAuto) {
            RelayStore.log("${targetState.name}: $reason")
        }
        RelayStore.setAuto(false)
        RelayStore.transition(applicationContext, targetState, reason)
        busy = false
        updateStatus(reason)
        if (notifyTitle != null && notifyBody != null) {
            BatonNotifier.alert(applicationContext, notifyTitle, notifyBody)
        }
    }

    private fun isExpectedForeground(expected: AppProfile): Boolean {
        val pkg = rootInActiveWindow?.packageName?.toString() ?: return false
        return pkg == expected.packageName || pkg == expected.launchPackage
    }

    private fun checkForeignWindow(expected: AppProfile, stage: String): Boolean {
        val actualPkg = rootInActiveWindow?.packageName?.toString() ?: "null"
        if (actualPkg == expected.packageName || actualPkg == expected.launchPackage) return true
        RelayStore.log("FOREIGN_WINDOW at $stage: expected=${expected.packageName}, got=$actualPkg")
        return false
    }

    private fun findHeaderAnchorBottomY(root: AccessibilityNodeInfo, turnId: Int, customPrefix: String? = null): Int? {
        if (turnId <= 0 && customPrefix == null) return null
        val prefix = customPrefix ?: "[BATON #$turnId"
        val inputNode = findEditableNode(root)
        val inputRect = Rect()
        val hasInput = if (inputNode != null) {
            inputNode.getBoundsInScreen(inputRect)
            inputRect.top > 0
        } else false

        var anchorBottom: Int? = null
        fun walk(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || depth > 45) return
            if (node.isVisibleToUser && !node.isEditable) {
                val t = node.text?.toString()?.trim() ?: ""
                if (t.startsWith(prefix)) {
                    val r = Rect()
                    node.getBoundsInScreen(r)
                    val aboveComposer = !hasInput || r.bottom <= (inputRect.top - dp(4))
                    if (aboveComposer && (anchorBottom == null || r.bottom > anchorBottom!!)) {
                        anchorBottom = r.bottom
                    }
                }
            }
            for (i in 0 until node.childCount) walk(node.getChild(i), depth + 1)
        }
        walk(root, 0)
        return anchorBottom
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
            stopAutoMode("TURN_CAP_${RelayStore.turnCounter}/${RelayStore.maxTurns}", BatonState.STOPPED, "Baton Stopped", "Turn cap (${RelayStore.maxTurns}/${RelayStore.maxTurns}) reached.")
            return
        }
        if (isAuto && RelayStore.isSessionTimedOut()) {
            stopAutoMode("WALL_CLOCK_CAP", BatonState.STOPPED, "Baton Stopped", "15-minute session limit reached.")
            return
        }

        RelayStore.ensureSessionStarted(applicationContext)
        busy = true
        updateStatus("Capturing ${src.displayName}...")
        RelayStore.log("--- HOP: ${src.displayName} ($fromRole) -> ${dst.displayName} ($toRole) ---")

        val delayBeforeCapture = if (isExpectedForeground(src)) {
            120L
        } else {
            if (!launchProfile(src)) {
                if (isAuto) stopAutoMode("CANNOT_OPEN_${src.displayName}", BatonState.PAUSED, "Baton Paused", "Cannot open ${src.displayName}.")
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
            if (!checkForeignWindow(src, "capture")) {
                if (isAuto) stopAutoMode("FOREIGN_WINDOW", BatonState.PAUSED, "Baton Paused", "Unexpected window appeared instead of ${src.displayName}.")
                else {
                    RelayStore.transition(applicationContext, BatonState.PAUSED, "FOREIGN_WINDOW")
                    finishBusy("Paused: wrong window")
                }
                return@postDelayed
            }

            captureFromActiveApp(src, RelayStore.expectedReplyTurnId, isAuto) { rawText, method ->
                if (rawText.isNullOrBlank()) {
                    if (isAuto) stopAutoMode("CAPTURE_FAILED", BatonState.PAUSED, "Baton Paused", "Could not capture reply from ${src.displayName}.")
                    else finishBusy("Capture failed in ${src.displayName}")
                    return@captureFromActiveApp
                }
                RelayStore.log("CAPTURED ${rawText.length} chars via $method")
                RelayStore.transition(applicationContext, BatonState.CAPTURED)

                val ctx = RelayStore.validationContext()
                var result = Validator.validate(rawText, ctx)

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
                        if (isAuto) stopAutoMode("DONE", BatonState.STOPPED, "Baton Done", "${src.displayName} signaled [[DONE]].")
                        else {
                            RelayStore.transition(applicationContext, BatonState.STOPPED, "DONE")
                            BatonNotifier.alert(applicationContext, "Baton Done", "${src.displayName} signaled [[DONE]].")
                            finishBusy("${src.displayName} sent [[DONE]]")
                        }
                    }

                    is ValidationResult.AskUser -> {
                        RelayStore.log("ASK_USER from ${src.displayName}: ${result.text.take(120)}")
                        if (isAuto) stopAutoMode("ASK_USER", BatonState.STOPPED, "${src.displayName} Needs You", result.text.take(160))
                        else {
                            RelayStore.transition(applicationContext, BatonState.STOPPED, "ASK_USER")
                            BatonNotifier.alert(applicationContext, "${src.displayName} Needs You", result.text.take(160))
                            finishBusy("${src.displayName} needs YOU")
                        }
                    }

                    is ValidationResult.Stop -> {
                        RelayStore.log("STOP (${result.reason}) from ${src.displayName}")
                        if (isAuto) stopAutoMode(result.reason, BatonState.STOPPED, "Baton Stopped (${result.reason})", "Stopped on ${src.displayName}: ${result.reason}")
                        else {
                            RelayStore.transition(applicationContext, BatonState.STOPPED, result.reason)
                            BatonNotifier.alert(applicationContext, "Baton Stopped (${result.reason})", "Stopped on ${src.displayName}: ${result.reason}")
                            finishBusy("Stopped: ${result.reason}")
                        }
                    }

                    is ValidationResult.Hold -> {
                        RelayStore.log("HOLD (${result.reason}) — pasting WITHOUT auto-send")
                        RelayStore.turnCounter++
                        val nextTurn = RelayStore.turnCounter
                        RelayStore.expectedReplyTurnId = nextTurn
                        val wrapped = EnvelopeParser.wrapOutgoing(nextTurn, fromRole, toRole, RelayStore.maxTurns, "[HOLD: ${result.reason} — review before sending]")
                        RelayStore.transition(applicationContext, BatonState.PAUSED, "HOLD:${result.reason}")
                        deliverToApp(
                            dst = dst,
                            text = wrapped,
                            autoClickSend = false,
                            turnId = nextTurn,
                            usedEnvelope = true,
                            onDelivered = { _, _ ->
                                if (isAuto) stopAutoMode("HOLD:${result.reason}", BatonState.PAUSED, "Baton Hold (${result.reason})", "Review before tapping Send in ${dst.displayName}.")
                                else {
                                    BatonNotifier.alert(applicationContext, "Baton Hold (${result.reason})", "Review before tapping Send in ${dst.displayName}.")
                                    finishBusy("HOLD (${result.reason}) — Tap Send")
                                }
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
                                onDelivered = { clicked, verified ->
                                    if (!clicked || !verified) {
                                        stopAutoMode(
                                            if (!clicked) "REPAIR_SEND_FAILED" else "SEND_NOT_VERIFIED",
                                            BatonState.PAUSED,
                                            "Baton Paused",
                                            "Format repair could not be verified in ${src.displayName}."
                                        )
                                    } else {
                                        waitForPeerCompletion(src, dst, fromRole, toRole, expected, session)
                                    }
                                }
                            )
                        } else {
                            val stopReason = if (RelayStore.repairAttemptsForTurn >= 1) "FORMAT_TWICE" else "FORMAT:${result.reason}"
                            RelayStore.log("STOP: $stopReason")
                            if (isAuto) stopAutoMode(stopReason, BatonState.STOPPED, "Baton Stopped ($stopReason)", "Format violation in ${src.displayName}.")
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
                            onDelivered = { clicked, verified ->
                                if (!clicked) {
                                    if (isAuto) stopAutoMode("SEND_NOT_CLICKED", BatonState.PAUSED, "Baton Paused", "Send button not clicked in ${dst.displayName}.")
                                    else {
                                        RelayStore.transition(applicationContext, BatonState.PAUSED, "SEND_NOT_CLICKED")
                                        finishBusy("Pasted in ${dst.displayName} (tap Send)")
                                    }
                                    return@deliverToApp
                                }
                                if (!verified) {
                                    if (isAuto) stopAutoMode("SEND_NOT_VERIFIED", BatonState.PAUSED, "Baton Paused", "Message bubble not verified in ${dst.displayName}.")
                                    else {
                                        RelayStore.transition(applicationContext, BatonState.PAUSED, "SEND_NOT_VERIFIED")
                                        finishBusy("Send not verified in ${dst.displayName}")
                                    }
                                    return@deliverToApp
                                }
                                RelayStore.transition(applicationContext, BatonState.DELIVERED, "#$nextTurn")
                                if (!isAuto) {
                                    finishBusy("Verified #$nextTurn -> ${dst.displayName}")
                                    return@deliverToApp
                                }
                                if (nextTurn >= RelayStore.maxTurns) {
                                    stopAutoMode("DONE_${nextTurn}/${RelayStore.maxTurns}", BatonState.STOPPED, "Baton Finished", "Completed ${nextTurn}/${RelayStore.maxTurns} turns.")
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
            stopAutoMode("TIMEOUT", BatonState.PAUSED, "Baton Paused (Timeout)", "${activePeer.displayName} did not finish within 3 minutes.")
            return
        }
        if (!checkForeignWindow(activePeer, "poll")) {
            stopAutoMode("FOREIGN_WINDOW", BatonState.PAUSED, "Baton Paused", "Switched away from ${activePeer.displayName} during AUTO.")
            return
        }

        val root = rootInActiveWindow
        val generating = root != null && isStopGeneratingVisible(root)
        if (generating) {
            if (poll % 2 == 1) scrollChatToBottom(root!!)
            updateStatus("${activePeer.displayName} typing... (${poll + 1})")
            mainHandler.postDelayed({
                pollPeerCompletion(activePeer, nextTarget, fromRole, toRole, turnId, session, poll + 1, null, 0)
            }, GEN_POLL_INTERVAL_MS)
            return
        }

        val anchorY = root?.let { findHeaderAnchorBottomY(it, turnId) }
        val sample = root?.let { extractBottomMessageText(it, anchorY, logDetails = false) }?.trim()
        val isOwnPrompt = sample != null && (sample.startsWith("[BATON #") || sample.startsWith("FORMAT ERROR:"))

        val hasClosingMarker = sample != null && hasClosingMarkerAtEnd(sample)
        var scrolledNow = false
        if (root != null && !hasClosingMarker) {
            // Smart multi-step auto-scroll until closing marker or bottom is reached
            if (scrollChatToBottom(root, maxSteps = 2)) {
                scrolledNow = true
                RelayStore.log("AUTO SCROLL down in ${activePeer.displayName} (poll=${poll + 1})")
            }
        }
        val readyCandidate = !scrolledNow && !sample.isNullOrBlank() && !isOwnPrompt && (hasClosingMarker || sample.length >= 30)

        if (readyCandidate && sample != null) {
            val newStable = if (sample == lastSample) stableCount + 1 else 1
            if (newStable >= 2) {
                RelayStore.transition(applicationContext, BatonState.CANDIDATE, activePeer.displayName)
                updateStatus("Cooldown ${AUTO_COOLDOWN_MS / 1000}s -> ${nextTarget.displayName}")
                RelayStore.log("AUTO READY (#$turnId): ${activePeer.displayName} stabilized (${sample.length} chars, marker=$hasClosingMarker, anchored=${anchorY != null}); cooling down ${AUTO_COOLDOWN_MS / 1000}s")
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

    private fun scrollChatToBottom(root: AccessibilityNodeInfo, maxSteps: Int = 3): Boolean {
        val candidates = mutableListOf<Pair<Int, AccessibilityNodeInfo>>()
        fun walk(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || depth > 35) return
            if (node.isVisibleToUser && node.isScrollable && !node.isEditable) {
                val r = Rect()
                node.getBoundsInScreen(r)
                candidates.add((r.width() * r.height()) to node)
            }
            for (i in 0 until node.childCount) walk(node.getChild(i), depth + 1)
        }
        walk(root, 0)
        candidates.sortByDescending { it.first }
        for ((_, node) in candidates) {
            var moved = false
            for (step in 0 until maxSteps) {
                if (node.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)) {
                    moved = true
                } else {
                    break
                }
            }
            if (moved) return true
        }
        return false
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

    private fun captureFromActiveApp(src: AppProfile, expectedTurnId: Int, isAuto: Boolean, onDone: (String?, String) -> Unit) {
        val root = rootInActiveWindow
        if (root == null) {
            RelayStore.log("Capture error: rootInActiveWindow is null")
            onDone(null, "none")
            return
        }

        if (isAuto) {
            scrollChatToBottom(root, maxSteps = 2)
        }
        val anchorY = findHeaderAnchorBottomY(root, expectedTurnId)
        if (anchorY != null) {
            RelayStore.transition(applicationContext, BatonState.ANCHORED, "#$expectedTurnId")
            RelayStore.log("ANCHOR FOUND for [BATON #$expectedTurnId at y=$anchorY")
        } else if (expectedTurnId > 0 && isAuto) {
            RelayStore.log("ANCHOR MISSING for [BATON #$expectedTurnId in ${src.displayName}")
        }

        val copyBtn = findBottomMessageCopyButton(root, anchorY)
        if (copyBtn != null) {
            attemptCopyWithRetry(src, root, copyBtn, anchorY, attempt = 1, onDone = onDone)
        } else {
            RelayStore.log("No Copy button below anchor in ${src.displayName}; reading anchored nodes")
            val text = extractBottomMessageText(root, anchorY, logDetails = true)
            onDone(text, if (anchorY != null) "AnchoredNodeDirect" else "NodeDirect")
        }
    }

    private fun attemptCopyWithRetry(
        src: AppProfile,
        root: AccessibilityNodeInfo,
        copyBtn: AccessibilityNodeInfo,
        anchorY: Int?,
        attempt: Int,
        onDone: (String?, String) -> Unit
    ) {
        val nonce = "__BATON_NONCE_${System.currentTimeMillis()}__"
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("baton_nonce", nonce))

        val clicked = copyBtn.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        RelayStore.log("Clicked Copy btn (try=$attempt, ok=$clicked, desc=${copyBtn.contentDescription}, id=${copyBtn.viewIdResourceName?.substringAfterLast('/')})")

        mainHandler.postDelayed({
            readClipboardViaHopWithTimeout { clipText ->
                if (!clipText.isNullOrBlank() && clipText != nonce) {
                    onDone(clipText, "Copy+ClipHop")
                } else if (attempt == 1) {
                    RelayStore.log("Copy+ClipHop try=1 returned nonce/empty; retrying once")
                    attemptCopyWithRetry(src, root, copyBtn, anchorY, attempt = 2, onDone = onDone)
                } else {
                    RelayStore.log("Copy+ClipHop failed twice; falling back to node read")
                    val fallback = extractBottomMessageText(rootInActiveWindow ?: root, anchorY, logDetails = true)
                    onDone(fallback, "NodeFallback")
                }
            }
        }, 300)
    }

    private fun findBottomMessageCopyButton(root: AccessibilityNodeInfo, anchorBottomY: Int?): AccessibilityNodeInfo? {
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
                    val r = Rect()
                    node.getBoundsInScreen(r)
                    if (anchorBottomY == null || r.top >= anchorBottomY) {
                        val isCodeCopy = "code" in desc || "code" in txt || "code" in id
                        val isMsgAction = !isCodeCopy && ("message" in desc || "response" in desc || "content_actions" in id || desc == "copy")
                        cands.add(Cand(node, r.bottom, isMsgAction))
                    }
                }
            }
            for (i in 0 until node.childCount) walk(node.getChild(i), depth + 1)
        }
        walk(root, 0)

        val msgCands = cands.filter { it.isMessageLevel }
        val pool = if (msgCands.isNotEmpty()) msgCands else cands
        return pool.maxByOrNull { it.bottomY }?.node
    }

    private fun extractBottomMessageText(root: AccessibilityNodeInfo, anchorBottomY: Int?, logDetails: Boolean): String? {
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
                    val belowAnchor = anchorBottomY == null || r.top >= (anchorBottomY - dp(2))
                    val belowInput = hasInputBounds && r.bottom > (inputRect.top - dp(4))
                    val aboveTopBar = r.top < dp(48)
                    val lower = t.lowercase()
                    val isPlaceholder = (inputHint.isNotEmpty() && lower == inputHint) ||
                        (t.length < 80 && (lower.startsWith("message in ") || lower.startsWith("ask gemini") || lower == "message" || lower.startsWith("type a message")))
                    if (belowAnchor && !belowInput && !aboveTopBar && !isPlaceholder) {
                        cands.add(TxtCand(t, r.top, r.bottom, r.left, r.right))
                    }
                }
            }
            for (i in 0 until node.childCount) walk(node.getChild(i), depth + 1)
        }
        walk(root, 0)

        if (cands.isEmpty()) {
            if (logDetails) RelayStore.log("NodeRead: 0 valid candidates (anchorY=$anchorBottomY)")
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
            RelayStore.log("NodeRead merged ${replyBlocks.size} block(s), ${merged.length} chars (anchored=${anchorBottomY != null}); last=\"${replyBlocks.last().text.replace('\n', ' ').take(40)}\"")
        }
        return merged
    }

    private fun readClipboardViaHopWithTimeout(onResult: (String?) -> Unit) {
        var settled = false
        val timeoutRunnable = Runnable {
            if (!settled) {
                settled = true
                RelayStore.pendingClipboardCallback = null
                RelayStore.log("ClipboardHop timed out (${CLIP_HOP_TIMEOUT_MS}ms)")
                onResult(null)
            }
        }
        RelayStore.pendingClipboardCallback = { text ->
            mainHandler.post {
                if (!settled) {
                    settled = true
                    mainHandler.removeCallbacks(timeoutRunnable)
                    onResult(text)
                }
            }
        }
        mainHandler.postDelayed(timeoutRunnable, CLIP_HOP_TIMEOUT_MS)
        try {
            val intent = Intent(this, ClipboardHopActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
            }
            startActivity(intent)
        } catch (e: Exception) {
            if (!settled) {
                settled = true
                mainHandler.removeCallbacks(timeoutRunnable)
                RelayStore.pendingClipboardCallback = null
                RelayStore.log("ClipboardHop launch error: ${e.message}")
                onResult(null)
            }
        }
    }

    private fun waitForForegroundWindow(expected: AppProfile, attempt: Int, onReady: (Boolean) -> Unit) {
        val actualPkg = rootInActiveWindow?.packageName?.toString()
        if (actualPkg == expected.packageName || actualPkg == expected.launchPackage) {
            onReady(true)
            return
        }
        if (attempt >= 10) { // ~2.5s max wait for app switch transition
            RelayStore.log("FOREIGN_WINDOW at deliver: expected=${expected.packageName}, got=${actualPkg ?: "null"}")
            onReady(false)
            return
        }
        mainHandler.postDelayed({
            waitForForegroundWindow(expected, attempt + 1, onReady)
        }, 250L)
    }

    private fun deliverToApp(
        dst: AppProfile,
        text: String,
        autoClickSend: Boolean,
        turnId: Int,
        usedEnvelope: Boolean,
        onDelivered: (Boolean, Boolean) -> Unit
    ) {
        updateStatus("Switching -> ${dst.displayName}...")
        if (!launchProfile(dst)) {
            onDelivered(false, false)
            return
        }

        waitForForegroundWindow(dst, attempt = 0) { ready ->
            if (!ready) {
                onDelivered(false, false)
                return@waitForForegroundWindow
            }
            val verifyPrefix = if (text.startsWith("FORMAT ERROR:")) "FORMAT ERROR:" else "[BATON #$turnId"
            val root1 = rootInActiveWindow
            if (!text.startsWith("FORMAT ERROR:") && root1 != null && findHeaderAnchorBottomY(root1, turnId) != null) {
                RelayStore.log("DOUBLE-SEND GUARD: [BATON #$turnId already visible in ${dst.displayName}; skipping re-send")
                onDelivered(true, true)
                return@waitForForegroundWindow
            }

            fun proceedWithInput(rootReady: AccessibilityNodeInfo, input1: AccessibilityNodeInfo) {
                input1.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                input1.performAction(AccessibilityNodeInfo.ACTION_FOCUS)

                mainHandler.postDelayed({
                    val root2 = rootInActiveWindow ?: rootReady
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
                        onDelivered(false, false)
                        return@postDelayed
                    }

                    if (!autoClickSend) {
                        onDelivered(false, false)
                        return@postDelayed
                    }

                    pollAndClickSend(dst, turnId, usedEnvelope, verifyPrefix, attempt = 0, onDelivered = onDelivered)
                }, 350)
            }

            fun pollInput(attempt: Int) {
                val r = rootInActiveWindow ?: root1
                val inp = r?.let { findEditableNode(it) }
                if (r != null && inp != null) {
                    proceedWithInput(r, inp)
                    return
                }
                if (attempt >= 6) {
                    RelayStore.log("DELIVER FAIL: No editable input in ${dst.displayName}")
                    onDelivered(false, false)
                    return
                }
                mainHandler.postDelayed({ pollInput(attempt + 1) }, 250)
            }
            pollInput(0)
        }
    }

    private fun pollAndClickSend(
        dst: AppProfile,
        turnId: Int,
        usedEnvelope: Boolean,
        verifyPrefix: String,
        attempt: Int,
        onDelivered: (Boolean, Boolean) -> Unit
    ) {
        val root = rootInActiveWindow
        if (attempt > 0 && !verifyPrefix.startsWith("FORMAT ERROR:") && root != null && findHeaderAnchorBottomY(root, turnId) != null) {
            RelayStore.log("DOUBLE-SEND GUARD: [BATON #$turnId appeared during send poll; treating as verified")
            onDelivered(true, true)
            return
        }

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
                RelayStore.transition(applicationContext, BatonState.SENT, "#$turnId")
                verifySendBubble(dst, turnId, verifyPrefix, attempt = 0, onDelivered = onDelivered)
                return
            } else {
                RelayStore.log("Send click returned false on poll=${attempt + 1} (desc=$desc, id=$id); retrying...")
            }
        }

        if (attempt >= 18) {
            RelayStore.log("DELIVER PARTIAL #$turnId -> ${dst.displayName}: Pasted OK, Send button not clicked")
            onDelivered(false, false)
            return
        }

        mainHandler.postDelayed({
            pollAndClickSend(dst, turnId, usedEnvelope, verifyPrefix, attempt + 1, onDelivered)
        }, 120)
    }

    private fun verifySendBubble(
        dst: AppProfile,
        turnId: Int,
        verifyPrefix: String,
        attempt: Int,
        onDelivered: (Boolean, Boolean) -> Unit
    ) {
        val root = rootInActiveWindow
        if (root != null && findHeaderAnchorBottomY(root, turnId, verifyPrefix) != null) {
            RelayStore.log("SEND VERIFIED: $verifyPrefix bubble visible in ${dst.displayName} (poll=${attempt + 1})")
            onDelivered(true, true)
            return
        }
        if (attempt >= SEND_VERIFY_MAX_POLLS) {
            RelayStore.log("SEND_NOT_VERIFIED: $verifyPrefix not seen within ~3s in ${dst.displayName}")
            onDelivered(true, false)
            return
        }
        mainHandler.postDelayed({
            verifySendBubble(dst, turnId, verifyPrefix, attempt + 1, onDelivered)
        }, SEND_VERIFY_POLL_MS)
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
