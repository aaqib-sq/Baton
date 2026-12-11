package com.aaqib.baton

data class ParsedPayload(
    val text: String,
    val usedEnvelope: Boolean,
    val isDone: Boolean,
    val needsUser: Boolean
)

object EnvelopeParser {
    private val ENVELOPE_REGEX = Regex("\\[\\[TO_PEER\\]\\]([\\s\\S]*?)\\[\\[/TO_PEER\\]\\]")

    fun parse(rawText: String): ParsedPayload {
        val isDone = rawText.contains("[[DONE]]")
        val needsUser = rawText.contains("[[ASK_USER]]")
        val matches = ENVELOPE_REGEX.findAll(rawText).toList()
        if (matches.isNotEmpty()) {
            val extracted = matches.last().groupValues[1].trim()
            return ParsedPayload(
                text = extracted,
                usedEnvelope = true,
                isDone = isDone,
                needsUser = needsUser
            )
        }
        return ParsedPayload(
            text = rawText.trim(),
            usedEnvelope = false,
            isDone = isDone,
            needsUser = needsUser
        )
    }

    fun shortAppName(pkg: String): String {
        return when {
            pkg.contains("googlequicksearchbox") -> "Gemini"
            pkg.contains("facebook.aura") -> "Muse"
            pkg.contains("anthropic.claude") -> "Claude"
            pkg.contains("sarvam") -> "Sarvam"
            pkg.contains("facebook.stella") -> "MetaAI"
            else -> pkg.substringAfterLast('.')
        }
    }
}
