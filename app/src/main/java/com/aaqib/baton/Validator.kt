package com.aaqib.baton

import java.security.MessageDigest

enum class MessageType {
    SPEC, PATCH, RESULT, ERROR, REVIEW, QUESTION
}

sealed class ValidationResult {
    data class Forward(
        val payload: String,
        val type: MessageType,
        val payloadHash: String,
        val normalizedErrorHash: String?
    ) : ValidationResult()

    object Done : ValidationResult()
    data class AskUser(val text: String) : ValidationResult()
    data class FormatError(val reason: String) : ValidationResult()
    data class Hold(val reason: String, val payload: String) : ValidationResult()
    data class Stop(val reason: String) : ValidationResult()
}

data class ValidationContext(
    val expectedRe: Int,
    val recentHashes: Set<String> = emptySet(),
    val recentErrorHashes: Set<String> = emptySet(),
    val lastPayload: String? = null,
    val maxPayloadChars: Int = 24000
)

object Validator {
    private const val OPEN_PEER = "[[TO_PEER]]"
    private const val CLOSE_PEER = "[[/TO_PEER]]"
    private const val OPEN_ASK = "[[ASK_USER]]"
    private const val CLOSE_ASK = "[[/ASK_USER]]"
    private const val DONE_MARKER = "[[DONE]]"

    private val RE_LINE = Regex("^RE:\\s*(\\d+)$", RegexOption.IGNORE_CASE)
    private val TYPE_LINE = Regex("^TYPE:\\s*(SPEC|PATCH|RESULT|ERROR|REVIEW|QUESTION)$", RegexOption.IGNORE_CASE)

    private val LABEL_ONLY_LINES = setOf(
        "copy", "copy code", "thinking...", "thinking…",
        "kotlin", "java", "python", "json", "bash", "xml", "text", "plaintext"
    )

    private val APP_ERROR_PATTERNS = listOf(
        "i can't help with that",
        "i cannot help with that",
        "i'm unable to help",
        "something went wrong",
        "too many requests",
        "rate limit",
        "try again later",
        "unable to reach",
        "network error"
    )

    private val SECRET_PATTERNS = listOf(
        Regex("sk-[A-Za-z0-9]{20,}"),
        Regex("ghp_[A-Za-z0-9]{20,}"),
        Regex("AIza[0-9A-Za-z_\\-]{20,}"),
        Regex("-----BEGIN [A-Z ]*PRIVATE KEY-----")
    )

    private val FLAG_PATTERNS = listOf(
        Regex("\\brm\\s+-rf\\b", RegexOption.IGNORE_CASE),
        Regex("git\\s+push", RegexOption.IGNORE_CASE),
        Regex("force-push|--force", RegexOption.IGNORE_CASE),
        Regex("\\bkeystore\\b", RegexOption.IGNORE_CASE),
        Regex("\\bpassword\\b", RegexOption.IGNORE_CASE)
    )

    private val CURLY_QUOTES = charArrayOf('\u201C', '\u201D', '\u2018', '\u2019')

    fun normalize(raw: String): String {
        return raw
            .replace("\r\n", "\n")
            .replace("\r", "\n")
            .replace("\u200B", "")
            .replace("\u200C", "")
            .replace("\u200D", "")
            .replace("\uFEFF", "")
            .lines()
            .map { it.trimEnd() }
            .filterNot { it.trim().lowercase() in LABEL_ONLY_LINES }
            .joinToString("\n")
            .trim()
    }

    fun validate(raw: String, ctx: ValidationContext): ValidationResult {
        val text = normalize(raw)
        if (text.isBlank()) return ValidationResult.FormatError("EMPTY")

        val lines = text.lines()
        val nonEmptyLines = lines.filter { it.isNotBlank() }

        // 2. Pattern: [[DONE]] alone on last non-empty line, or [[ASK_USER]] ... [[/ASK_USER]]
        if (nonEmptyLines.lastOrNull()?.trim() == DONE_MARKER) {
            return ValidationResult.Done
        }

        val askOpen = lines.indexOfFirst { it.trim() == OPEN_ASK }
        val askClose = lines.indexOfLast { it.trim() == CLOSE_ASK }
        if (askOpen >= 0 && askClose > askOpen) {
            val askBody = lines.subList(askOpen + 1, askClose).joinToString("\n").trim()
            return ValidationResult.AskUser(askBody)
        }
        if (askOpen >= 0 && askClose < 0 && lines.none { it.trim() == OPEN_PEER }) {
            val askBody = lines.subList(askOpen + 1, lines.size).joinToString("\n").trim()
            return ValidationResult.AskUser(askBody)
        }

        // 3. Envelope: scan marker lines outside triple-backtick code fences
        val openIndices = mutableListOf<Int>()
        val closeIndices = mutableListOf<Int>()
        var inFence = false
        for (i in lines.indices) {
            val t = lines[i].trim()
            if (t.startsWith("```")) {
                inFence = !inFence
                continue
            }
            if (!inFence) {
                if (t == OPEN_PEER) openIndices.add(i)
                else if (t == CLOSE_PEER) closeIndices.add(i)
            }
        }

        if (openIndices.isEmpty() && closeIndices.isEmpty()) {
            // 5. App error / refusal check when no envelope is present
            if (matchesAppError(text)) {
                return ValidationResult.Stop("APP_ERROR")
            }
            return ValidationResult.FormatError("NO_ENVELOPE")
        }

        if (openIndices.isEmpty() && closeIndices.isNotEmpty()) {
            return ValidationResult.FormatError("MISSING_OPEN_MARKER")
        }
        if (openIndices.isNotEmpty() && closeIndices.isEmpty()) {
            return ValidationResult.FormatError("TRUNCATED_ENVELOPE")
        }
        if (openIndices.size > 1 || closeIndices.size > 1) {
            return ValidationResult.FormatError("MULTI_MARKER")
        }

        val openIdx = openIndices.first()
        val closeIdx = closeIndices.last()
        if (closeIdx <= openIdx) {
            return ValidationResult.FormatError("MALFORMED_ENVELOPE")
        }

        // 4. Header: RE: <n> and TYPE: <type>
        val innerLines = lines.subList(openIdx + 1, closeIdx)
            .dropWhile { it.isBlank() }
        if (innerLines.size < 2) {
            return ValidationResult.FormatError("MISSING_HEADER")
        }

        val reMatch = RE_LINE.find(innerLines[0].trim())
            ?: return ValidationResult.FormatError("MISSING_RE")
        val echoedRe = reMatch.groupValues[1].toIntOrNull()
            ?: return ValidationResult.FormatError("INVALID_RE")
        val reOk = if (ctx.expectedRe == 0) (echoedRe == 0 || echoedRe == 1) else (echoedRe == ctx.expectedRe)
        if (!reOk) {
            return ValidationResult.Stop("STALE_OR_WRONG_BUBBLE")
        }

        val typeMatch = TYPE_LINE.find(innerLines[1].trim())
            ?: return ValidationResult.FormatError("INVALID_TYPE")
        val msgType = MessageType.valueOf(typeMatch.groupValues[1].uppercase())

        val payload = innerLines.drop(2).joinToString("\n").trim()
        if (payload.isBlank()) {
            return ValidationResult.FormatError("EMPTY_PAYLOAD")
        }

        // 6. Safety
        if (SECRET_PATTERNS.any { it.containsMatchIn(payload) }) {
            return ValidationResult.Hold("SECRET", payload)
        }
        if (FLAG_PATTERNS.any { it.containsMatchIn(payload) }) {
            return ValidationResult.Hold("FLAG", payload)
        }
        if (hasCurlyQuotesInCodeFence(payload)) {
            return ValidationResult.Hold("CURLY_QUOTES", payload)
        }

        // 7. Loop guards
        val payloadHash = sha256(normalizeWhitespace(payload))
        if (payloadHash in ctx.recentHashes) {
            return ValidationResult.Stop("DUPLICATE")
        }

        var errorHash: String? = null
        if (msgType == MessageType.ERROR) {
            errorHash = sha256(normalizeErrorText(payload))
            if (errorHash in ctx.recentErrorHashes) {
                return ValidationResult.Stop("REPEAT_ERROR")
            }
        }

        val hasCode = payload.contains("```")
        val hasQuestion = payload.contains("?")
        if (payload.length < 60 && !hasCode && msgType != MessageType.ERROR && !hasQuestion) {
            return ValidationResult.Hold("PING_PONG", payload)
        }
        if (!ctx.lastPayload.isNullOrBlank() && jaccardOverlap(payload, ctx.lastPayload) > 0.80) {
            return ValidationResult.Hold("PING_PONG", payload)
        }

        if (payload.length > ctx.maxPayloadChars) {
            return ValidationResult.Hold("TOO_LARGE", payload)
        }

        // 8. Forward
        return ValidationResult.Forward(
            payload = payload,
            type = msgType,
            payloadHash = payloadHash,
            normalizedErrorHash = errorHash
        )
    }

    private fun matchesAppError(text: String): Boolean {
        val lower = text.lowercase()
        return APP_ERROR_PATTERNS.any { lower.contains(it) }
    }

    private fun hasCurlyQuotesInCodeFence(payload: String): Boolean {
        var inFence = false
        for (line in payload.lines()) {
            if (line.trim().startsWith("```")) {
                inFence = !inFence
                continue
            }
            if (inFence && line.any { it in CURLY_QUOTES }) {
                return true
            }
        }
        return false
    }

    private fun normalizeWhitespace(text: String): String {
        return text.trim().replace(Regex("\\s+"), " ")
    }

    internal fun normalizeErrorText(text: String): String {
        return text.lowercase()
            .replace(Regex("\\b\\d{2}:\\d{2}:\\d{2}(\\.\\d+)?\\b"), " ")
            .replace(Regex("\\bline\\s+\\d+\\b"), "line N")
            .replace(Regex(":\\d+(:\\d+)?\\b"), ":N")
            .replace(Regex("(/[\\w.\\-]+)+"), "<PATH>")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun jaccardOverlap(a: String, b: String): Double {
        val setA = a.lowercase().split(Regex("\\W+")).filter { it.isNotBlank() }.toSet()
        val setB = b.lowercase().split(Regex("\\W+")).filter { it.isNotBlank() }.toSet()
        if (setA.isEmpty() || setB.isEmpty()) return 0.0
        val inter = setA.intersect(setB).size.toDouble()
        val union = setA.union(setB).size.toDouble()
        return if (union == 0.0) 0.0 else inter / union
    }

    private fun sha256(input: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }
}
