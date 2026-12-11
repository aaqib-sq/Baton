package com.aaqib.baton

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList

data class AppProbeResult(
    val packageName: String,
    val timestamp: String,
    val visibleAppWindows: List<String>,
    val totalNodes: Int,
    val textNodeCount: Int,
    val sensitiveNodeCount: Int,
    val longestTextPreview: String,
    val longestTextLength: Int,
    val editableNodes: List<String>,
    val copyNodes: List<String>,
    val sendNodes: List<String>,
    val stopNodes: List<String>,
    var writeTestStatus: String = "NOT_RUN"
)

object ProbeStore {
    @Volatile
    var isServiceConnected: Boolean = false

    @Volatile
    var overlayVisible: Boolean = true

    private val results = LinkedHashMap<String, AppProbeResult>()
    private val listeners = CopyOnWriteArrayList<() -> Unit>()

    var onOverlayVisibilityChanged: ((Boolean) -> Unit)? = null

    fun nowTime(): String = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())

    @Synchronized
    fun recordScan(result: AppProbeResult) {
        val prevWrite = results[result.packageName]?.writeTestStatus
        if (prevWrite != null && result.writeTestStatus == "NOT_RUN") {
            result.writeTestStatus = prevWrite
        }
        results[result.packageName] = result
        notifyListeners()
    }

    @Synchronized
    fun recordWrite(packageName: String, status: String) {
        val existing = results[packageName]
        if (existing != null) {
            existing.writeTestStatus = status
        } else {
            results[packageName] = AppProbeResult(
                packageName = packageName,
                timestamp = nowTime(),
                visibleAppWindows = listOf(packageName),
                totalNodes = 0,
                textNodeCount = 0,
                sensitiveNodeCount = 0,
                longestTextPreview = "(run SCAN first)",
                longestTextLength = 0,
                editableNodes = emptyList(),
                copyNodes = emptyList(),
                sendNodes = emptyList(),
                stopNodes = emptyList(),
                writeTestStatus = status
            )
        }
        notifyListeners()
    }

    @Synchronized
    fun clear() {
        results.clear()
        notifyListeners()
    }

    @Synchronized
    fun getAllResults(): List<AppProbeResult> = results.values.toList()

    fun addListener(listener: () -> Unit) {
        listeners.add(listener)
    }

    fun removeListener(listener: () -> Unit) {
        listeners.remove(listener)
    }

    fun notifyListeners() {
        listeners.forEach { it.invoke() }
    }

    fun toggleOverlay() {
        overlayVisible = !overlayVisible
        onOverlayVisibilityChanged?.invoke(overlayVisible)
        notifyListeners()
    }

    @Synchronized
    fun buildFormattedReport(): String {
        if (results.isEmpty()) {
            return "No apps scanned yet.\n\n1. Enable Baton in Accessibility Settings.\n2. Open Gemini / Claude / Muse / Sarvam.\n3. Tap SCAN then WRITE on the floating pill.\n4. Tap APP to return here and copy the report."
        }
        val sb = StringBuilder()
        sb.appendLine("=== BATON PHASE 1 PROBE REPORT ===")
        results.values.forEach { r ->
            val readPass = if (r.textNodeCount > 0 && r.longestTextLength >= 20) "PASS" else "FAIL"
            val inputPass = if (r.editableNodes.isNotEmpty()) "PASS" else "FAIL"
            sb.appendLine()
            sb.appendLine("APP: ${r.packageName} (${r.timestamp})")
            sb.appendLine("  READ: $readPass (nodes=${r.totalNodes}, textNodes=${r.textNodeCount}, maxChars=${r.longestTextLength}, sensitive=${r.sensitiveNodeCount})")
            sb.appendLine("  INPUT_FOUND: $inputPass (${r.editableNodes.size}) -> ${r.editableNodes.take(2)}")
            sb.appendLine("  WRITE_TEST: ${r.writeTestStatus}")
            sb.appendLine("  WINDOWS_VISIBLE (${r.visibleAppWindows.size}): ${r.visibleAppWindows}")
            sb.appendLine("  COPY_BTNS (${r.copyNodes.size}): ${r.copyNodes.take(3)}")
            sb.appendLine("  SEND_BTNS (${r.sendNodes.size}): ${r.sendNodes.take(3)}")
            sb.appendLine("  STOP_BTNS (${r.stopNodes.size}): ${r.stopNodes.take(3)}")
            sb.appendLine("  SAMPLE_TEXT: \"${r.longestTextPreview}\"")
        }
        return sb.toString().trim()
    }
}
