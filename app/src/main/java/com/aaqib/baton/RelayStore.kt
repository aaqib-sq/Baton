package com.aaqib.baton

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList

object RelayStore {
    @Volatile var isServiceConnected: Boolean = false
    @Volatile var overlayVisible: Boolean = true
    @Volatile var autoLoopEnabled: Boolean = false
    @Volatile var currentTurn: Int = 0
    @Volatile var maxTurns: Int = 4
    @Volatile var lastStatus: String = "Ready — open 2 apps in split-screen"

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
        currentTurn = 0
        lastStatus = "Logs cleared"
        notifyListeners()
    }

    @Synchronized
    fun buildLogReport(): String {
        if (logs.isEmpty()) {
            return "No relay activity yet.\n\nHow to use:\n1. Open 2 AI apps in Split-Screen (e.g. Gemini + Muse).\n2. Tap A->B to relay top app's reply to bottom app & send.\n3. Tap B->A to relay bottom app's reply to top app & send.\n4. Toggle AUTO for guarded auto-loop (max $maxTurns turns, stops on [[DONE]] or [[ASK_USER]])."
        }
        return logs.joinToString("\n")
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
