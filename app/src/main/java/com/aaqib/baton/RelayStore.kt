package com.aaqib.baton

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList

object RelayStore {
    @Volatile var isServiceConnected: Boolean = false
    @Volatile var overlayVisible: Boolean = true
    @Volatile var turnCounter: Int = 0
    @Volatile var maxTurns: Int = 5
    @Volatile var lastStatus: String = "Phase 2.1 Step 2B Ready"

    @Volatile var pendingClipboardCallback: ((String?) -> Unit)? = null

    private val recentHashes = ArrayDeque<Int>(24)
    private val logs = ArrayList<String>()
    private val listeners = CopyOnWriteArrayList<() -> Unit>()
    var onOverlayVisibilityChanged: ((Boolean) -> Unit)? = null

    fun nowTime(): String = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())

    @Synchronized
    fun isDuplicate(text: String): Boolean = recentHashes.contains(text.hashCode())

    @Synchronized
    fun rememberSent(text: String) {
        val h = text.hashCode()
        if (!recentHashes.contains(h)) {
            if (recentHashes.size >= 20) recentHashes.removeFirst()
            recentHashes.addLast(h)
        }
    }

    @Synchronized
    fun log(msg: String) {
        val line = "[${nowTime()}] $msg"
        logs.add(line)
        if (logs.size > 150) logs.removeAt(0)
        lastStatus = msg
        notifyListeners()
    }

    @Synchronized
    fun clearLogs() {
        logs.clear()
        recentHashes.clear()
        turnCounter = 0
        lastStatus = "Session & logs reset"
        notifyListeners()
    }

    @Synchronized
    fun buildLogReport(): String {
        val sb = StringBuilder()
        sb.appendLine("=== BATON PHASE 2.1 STEP 2B ===")
        sb.appendLine("App A (ARCHITECT): ${AppProfiles.getAppA().displayName} [${AppProfiles.getAppA().launchPackage}]")
        sb.appendLine("App B (BUILDER):   ${AppProfiles.getAppB().displayName} [${AppProfiles.getAppB().launchPackage}]")
        sb.appendLine("Turns: $turnCounter / $maxTurns")
        sb.appendLine()
        if (logs.isEmpty()) {
            sb.appendLine("How to test Step 2B:")
            sb.appendLine("1. Pick App A (Gemini) & App B (Muse).")
            sb.appendLine("2. Open Gemini chat with any reply visible.")
            sb.appendLine("3. Tap A->B on the pill (copies reply, switches to Muse, pastes & sends).")
            sb.appendLine("4. After Muse replies, tap B->A (switches to Gemini, expands input, pastes & clicks Send).")
            sb.appendLine("5. Tap APP -> Copy Log and share.")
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
