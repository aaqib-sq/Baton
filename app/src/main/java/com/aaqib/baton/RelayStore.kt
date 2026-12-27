package com.aaqib.baton

import android.content.Context
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

enum class BatonState {
    IDLE,
    SENT,
    ANCHORED,
    GENERATING,
    CANDIDATE,
    CAPTURED,
    VALIDATED,
    DELIVERED,
    PAUSED,
    STOPPED;

    fun isActiveMidRun(): Boolean = when (this) {
        SENT, ANCHORED, GENERATING, CANDIDATE, CAPTURED, VALIDATED, DELIVERED -> true
        IDLE, PAUSED, STOPPED -> false
    }
}

object RelayStore {
    private const val PREFS_STATE = "baton_relay_state"
    private const val KEY_SESSION_ID = "session_id"
    private const val KEY_STATE = "state"
    private const val KEY_PAUSE_REASON = "pause_reason"
    private const val KEY_TURN_COUNTER = "turn_counter"
    private const val KEY_EXPECTED_RE = "expected_re"
    private const val KEY_REPAIR_COUNT = "repair_count"
    private const val KEY_SESSION_START_MS = "session_start_ms"
    private const val KEY_RECENT_HASHES = "recent_hashes"
    private const val KEY_RECENT_ERR_HASHES = "recent_err_hashes"
    private const val KEY_LAST_PAYLOAD = "last_payload"
    private const val KEY_MAX_TURNS = "max_turns"

    const val MAX_SESSION_WALL_MS = 15 * 60 * 1000L

    @Volatile var isServiceConnected: Boolean = false
    @Volatile var overlayVisible: Boolean = true
    @Volatile var autoRunning: Boolean = false

    @Volatile var sessionId: String = newSessionId()
    @Volatile var state: BatonState = BatonState.IDLE
    @Volatile var pauseReason: String? = null
    @Volatile var turnCounter: Int = 0
    @Volatile var expectedReplyTurnId: Int = 0
    @Volatile var repairAttemptsForTurn: Int = 0
    @Volatile var sessionStartedAtMs: Long = 0L
    @Volatile var maxTurns: Int = 15
    @Volatile var lastPayload: String? = null
    @Volatile var lastStatus: String = "Ready"

    @Volatile var pendingClipboardCallback: ((String?) -> Unit)? = null

    private val recentHashes = ArrayDeque<String>(24)
    private val recentErrorHashes = ArrayDeque<String>(24)
    private val logs = ArrayList<String>()
    private val listeners = CopyOnWriteArrayList<() -> Unit>()
    private var stateLoaded = false

    var onOverlayVisibilityChanged: ((Boolean) -> Unit)? = null
    var onAutoStateChanged: ((Boolean) -> Unit)? = null
    var onNotificationStopRequested: (() -> Unit)? = null
    var onAutoActionRequested: ((Boolean) -> Unit)? = null
    var onManualHopRequested: ((Boolean) -> Unit)? = null

    private fun newSessionId(): String = UUID.randomUUID().toString().take(6)

    fun nowTime(): String = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())

    @Synchronized
    fun loadState(context: Context) {
        if (stateLoaded) return
        stateLoaded = true
        val sp = context.getSharedPreferences(PREFS_STATE, Context.MODE_PRIVATE)
        sessionId = sp.getString(KEY_SESSION_ID, null) ?: newSessionId()
        val savedStateName = sp.getString(KEY_STATE, BatonState.IDLE.name) ?: BatonState.IDLE.name
        val loadedState = runCatching { BatonState.valueOf(savedStateName) }.getOrDefault(BatonState.IDLE)
        pauseReason = sp.getString(KEY_PAUSE_REASON, null)
        turnCounter = sp.getInt(KEY_TURN_COUNTER, 0)
        expectedReplyTurnId = sp.getInt(KEY_EXPECTED_RE, 0)
        repairAttemptsForTurn = sp.getInt(KEY_REPAIR_COUNT, 0)
        sessionStartedAtMs = sp.getLong(KEY_SESSION_START_MS, 0L)
        maxTurns = sp.getInt(KEY_MAX_TURNS, 15).coerceIn(1, 100)
        lastPayload = sp.getString(KEY_LAST_PAYLOAD, null)

        recentHashes.clear()
        sp.getString(KEY_RECENT_HASHES, "")?.lines()?.filter { it.isNotBlank() }?.forEach {
            if (recentHashes.size < 20) recentHashes.addLast(it)
        }
        recentErrorHashes.clear()
        sp.getString(KEY_RECENT_ERR_HASHES, "")?.lines()?.filter { it.isNotBlank() }?.forEach {
            if (recentErrorHashes.size < 20) recentErrorHashes.addLast(it)
        }

        if (loadedState.isActiveMidRun()) {
            state = BatonState.PAUSED
            pauseReason = "APP_RESTARTED"
            autoRunning = false
            saveState(context)
            log("STATE RESTORED -> PAUSED(APP_RESTARTED) [session=$sessionId, turn=$turnCounter/$maxTurns]")
            BatonNotifier.alert(context, "Baton Paused", "App restarted mid-run (Turn $turnCounter/$maxTurns). Review before resuming.")
        } else {
            state = loadedState
            autoRunning = false
        }
        notifyListeners()
    }

    @Synchronized
    fun saveState(context: Context) {
        context.getSharedPreferences(PREFS_STATE, Context.MODE_PRIVATE).edit()
            .putString(KEY_SESSION_ID, sessionId)
            .putString(KEY_STATE, state.name)
            .putString(KEY_PAUSE_REASON, pauseReason)
            .putInt(KEY_TURN_COUNTER, turnCounter)
            .putInt(KEY_EXPECTED_RE, expectedReplyTurnId)
            .putInt(KEY_REPAIR_COUNT, repairAttemptsForTurn)
            .putLong(KEY_SESSION_START_MS, sessionStartedAtMs)
            .putInt(KEY_MAX_TURNS, maxTurns)
            .putString(KEY_RECENT_HASHES, recentHashes.joinToString("\n"))
            .putString(KEY_RECENT_ERR_HASHES, recentErrorHashes.joinToString("\n"))
            .putString(KEY_LAST_PAYLOAD, lastPayload)
            .apply()
    }

    @Synchronized
    fun cycleMaxTurns(context: Context): Int {
        val options = listOf(5, 10, 15, 30)
        val idx = options.indexOf(maxTurns)
        maxTurns = options[(idx + 1) % options.size]
        saveState(context)
        notifyListeners()
        return maxTurns
    }

    @Synchronized
    fun transition(context: Context, newState: BatonState, reason: String? = null) {
        state = newState
        pauseReason = reason
        saveState(context)
        val suffix = if (!reason.isNullOrBlank()) "($reason)" else ""
        lastStatus = "${newState.name}$suffix"
        notifyListeners()
    }

    @Synchronized
    fun ensureSessionStarted(context: Context) {
        if (sessionStartedAtMs == 0L) {
            sessionStartedAtMs = System.currentTimeMillis()
            saveState(context)
        }
    }

    fun isSessionTimedOut(): Boolean {
        val start = sessionStartedAtMs
        return start > 0L && (System.currentTimeMillis() - start) > MAX_SESSION_WALL_MS
    }

    @Synchronized
    fun validationContext(): ValidationContext {
        return ValidationContext(
            expectedRe = expectedReplyTurnId,
            recentHashes = recentHashes.toSet(),
            recentErrorHashes = recentErrorHashes.toSet(),
            lastPayload = lastPayload
        )
    }

    @Synchronized
    fun recordForwarded(context: Context, payload: String, payloadHash: String, errorHash: String?) {
        if (!recentHashes.contains(payloadHash)) {
            if (recentHashes.size >= 20) recentHashes.removeFirst()
            recentHashes.addLast(payloadHash)
        }
        if (!errorHash.isNullOrBlank() && !recentErrorHashes.contains(errorHash)) {
            if (recentErrorHashes.size >= 20) recentErrorHashes.removeFirst()
            recentErrorHashes.addLast(errorHash)
        }
        lastPayload = payload
        saveState(context)
    }

    @Synchronized
    fun log(msg: String) {
        val line = "[${nowTime()}] $msg"
        logs.add(line)
        if (logs.size > 500) logs.removeAt(0)
        lastStatus = msg
        notifyListeners()
    }

    @Synchronized
    fun clearLogs(context: Context? = null) {
        logs.clear()
        recentHashes.clear()
        recentErrorHashes.clear()
        sessionId = newSessionId()
        state = BatonState.IDLE
        pauseReason = null
        turnCounter = 0
        expectedReplyTurnId = 0
        repairAttemptsForTurn = 0
        sessionStartedAtMs = 0L
        lastPayload = null
        autoRunning = false
        onAutoStateChanged?.invoke(false)
        lastStatus = "Session & logs reset"
        context?.let { saveState(it) }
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
        sb.appendLine("=== BATON RELAY LOG ===")
        sb.appendLine("Session: $sessionId | State: ${state.name}${if (pauseReason != null) "($pauseReason)" else ""}")
        sb.appendLine("App A (ARCHITECT): ${AppProfiles.getAppA().displayName} [${AppProfiles.getAppA().launchPackage}]")
        sb.appendLine("App B (BUILDER):   ${AppProfiles.getAppB().displayName} [${AppProfiles.getAppB().launchPackage}]")
        sb.appendLine("Turns: $turnCounter / $maxTurns | Expected RE: $expectedReplyTurnId | Auto: $autoRunning")
        sb.appendLine()
        if (logs.isEmpty()) {
            sb.appendLine("Ready. No relay activity yet.")
            sb.appendLine("1. Enable Accessibility Service & Battery Unrestricted.")
            sb.appendLine("2. Pick App A & App B, open both chats.")
            sb.appendLine("3. Tap AUTO (or A➔B / B➔A) and check Copy Log if needed.")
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
