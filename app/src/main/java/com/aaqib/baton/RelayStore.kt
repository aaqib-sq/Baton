package com.aaqib.baton

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList

object RelayStore {
    @Volatile var isServiceConnected: Boolean = false
    @Volatile var overlayVisible: Boolean = true
    @Volatile var autoRunning: Boolean = false
    @Volatile var turnCounter: Int = 0
    @Volatile var expectedReplyTurnId: Int = 0
    @Volatile var repairAttemptsForTurn: Int = 0
    @Volatile var maxTurns: Int = 5
    @Volatile var lastStatus: String = "Phase 2.1 Step 3 Ready"

    @Volatile var pendingClipboardCallback: ((String?) -> Unit)? = null

    private val recentHashes = ArrayDeque<Int>(24)
    private val logs = ArrayList<String>()
    private val listeners = CopyOnWriteArrayList<() -> Unit>()
    var onOverlayVisibilityChanged: ((Boolean) -> Unit)? = null
    var onAutoStateChanged: ((Boolean) -> Unit)? = null

    fun nowTime(): String = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())

    @Synchronized
    fun isDuplicate(text: String): Boolean = recentHashes.contains(text.trim().hashCode())

    @Synchronized
    fun rememberSent(text: String) {
        val h = text.trim().hashCode()
        if (!recentHashes.contains(h)) {
            if (recentHashes.size >= 20) recentHashes.removeFirst()
            recentHashes.addLast(h)
        }
    }

    @Synchronized
    fun log(msg: String) {
        val line = "[${nowTime()}] $msg"
        logs.add(line)
        if (logs.size > 200) logs.removeAt(0)
        lastStatus = msg
        notifyListeners()
    }

    @Synchronized
    fun clearLogs() {
        logs.clear()
        recentHashes.clear()
        turnCounter = 0
        expectedReplyTurnId = 0
        repairAttemptsForTurn = 0
        autoRunning = false
        onAutoStateChanged?.invoke(false)
        lastStatus = "Session & logs reset"
        notifyListeners()
    }

    fun setAuto(running: Boolean) {
        autoRunning = running
        onAutoStateChanged?.invoke(running)
        notifyListeners()
    }

    @Synchronized
    fun buildLogReport(): String {
        val sb = StringBuilder()
        sb.appendLine("=== BATON PHASE 2.1 STEP 3 (AUTO) ===")
        sb.appendLine("App A (ARCHITECT): ${AppProfiles.getAppA().displayName} [${AppProfiles.getAppA().launchPackage}]")
        sb.appendLine("App B (BUILDER):   ${AppProfiles.getAppB().displayName} [${AppProfiles.getAppB().launchPackage}]")
        sb.appendLine("Turns: $turnCounter / $maxTurns | Auto: $autoRunning")
        sb.appendLine()
        if (logs.isEmpty()) {
            sb.appendLine("How to test Step 3:")
            sb.appendLine("1. Set App A = Gemini, App B = Muse.")
            sb.appendLine("2. Paste Rule A into Gemini, Rule B into Muse (or start fresh chats).")
            sb.appendLine("3. Open App A with your starting prompt/reply and tap AUTO (or A->B for 1 hop).")
            sb.appendLine("4. Tap STOP anytime to pause. Tap APP -> Copy Log to review.")
        } else {
            logs.forEach { sb.appendLine(it) }
        }
        return sb.toString().trim()
    }

    fun addListener(l: () -> Unit) { listeners.add(l) }
    fun removeListener(l: () -> Unit) { listeners.remove(l) }
    fun notifyListeners() { listeners.forEach { it.invoke() } }

    fun toggleOverlay() {
        overlayVisible = !overlayVisible
        onOverlayVisibilityChanged?.invoke(overlayVisible)
        notifyListeners()
    }
}
