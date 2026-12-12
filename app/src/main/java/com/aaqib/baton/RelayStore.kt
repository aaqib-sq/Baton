package com.aaqib.baton

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList

object RelayStore {
    @Volatile var isServiceConnected: Boolean = false
    @Volatile var overlayVisible: Boolean = true
    @Volatile var lastStatus: String = "Phase 2.1 Step 1 Ready"

    @Volatile var pendingClipboardCallback: ((String?) -> Unit)? = null

    private val logs = ArrayList<String>()
    private val listeners = CopyOnWriteArrayList<() -> Unit>()
    var onOverlayVisibilityChanged: ((Boolean) -> Unit)? = null

    fun nowTime(): String = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())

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
        lastStatus = "Logs cleared"
        notifyListeners()
    }

    @Synchronized
    fun buildLogReport(): String {
        val sb = StringBuilder()
        sb.appendLine("=== BATON PHASE 2.1 STEP 1 ===")
        sb.appendLine("App A: ${AppProfiles.getAppA().displayName} (${AppProfiles.getAppA().packageName})")
        sb.appendLine("  Learned Activity: ${AppProfiles.getAppA().launchActivity ?: "(open app once to capture)"}")
        sb.appendLine("App B: ${AppProfiles.getAppB().displayName} (${AppProfiles.getAppB().packageName})")
        sb.appendLine("  Learned Activity: ${AppProfiles.getAppB().launchActivity ?: "(open app once to capture)"}")
        sb.appendLine()
        if (logs.isEmpty()) {
            sb.appendLine("Test Steps:")
            sb.appendLine("1. Pick App A & App B above (e.g. Gemini + Muse).")
            sb.appendLine("2. Open Gemini once so Baton captures its real Activity class.")
            sb.appendLine("3. On the floating pill, tap GO A, then GO B to verify direct app switching.")
            sb.appendLine("4. Copy any text in an app, then tap CLIP on the pill to verify ClipboardHopActivity.")
            sb.appendLine("5. Tap APP -> Copy Log and send it back.")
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
