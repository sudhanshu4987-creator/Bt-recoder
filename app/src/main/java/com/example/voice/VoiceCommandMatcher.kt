package com.example.voice

import org.json.JSONObject
import java.util.Locale

enum class VoiceCommand {
    UNLOCK_SCREEN,
    OPEN_DATA,
}

/**
 * Parses Vosk JSON output and matches the two supported Connect Session commands
 * in English, Hinglish, and Hindi (Devanagari).
 */
object VoiceCommandMatcher {

    private val unlockExactPhrases = listOf(
        "open lock screen",
        "lock screen kholo",
        "lock screen open",
        "unlock screen",
        "unlock phone",
        "open lock",
        "screen kholo",
        "ओपन लॉक स्क्रीन",
        "लॉक स्क्रीन खोलो",
        "लॉक स्क्रीन ओपन",
        "लॉक स्क्रीन",
        "स्क्रीन खोलो",
        "अनलॉक स्क्रीन",
    )

    private val dataExactPhrases = listOf(
        "open data",
        "data on karo",
        "data on",
        "turn on data",
        "mobile data",
        "enable data",
        "data chalu karo",
        "net on karo",
        "ओपन डेटा",
        "ओपन डाटा",
        "डेटा ऑन करो",
        "डाटा ऑन करो",
        "डेटा चालू करो",
        "डाटा चालू करो",
        "मोबाइल डेटा",
        "मोबाइल डाटा",
        "डेटा ओपन",
        "डाटा ओपन",
    )

    fun extractVoskText(json: String?, fieldName: String): String {
        if (json.isNullOrBlank()) return ""
        return runCatching {
            JSONObject(json).optString(fieldName, "").trim()
        }.getOrDefault("")
    }

    fun matchCommand(
        rawTranscript: String,
        allowUnlockCommand: Boolean,
        allowDataCommand: Boolean,
    ): VoiceCommand? {
        val normalized = normalize(rawTranscript)
        if (normalized.isBlank()) return null

        if (allowUnlockCommand && matchesUnlock(normalized)) {
            return VoiceCommand.UNLOCK_SCREEN
        }
        if (allowDataCommand && matchesData(normalized)) {
            return VoiceCommand.OPEN_DATA
        }
        return null
    }

    private fun matchesUnlock(text: String): Boolean {
        if (unlockExactPhrases.any { text.contains(it) }) return true

        val hasLockWord = text.contains("lock") ||
            text.contains("unlock") ||
            text.contains("लॉक") ||
            text.contains("अनलॉक")
        val hasOpenOrScreen = text.contains("open") ||
            text.contains("screen") ||
            text.contains("kholo") ||
            text.contains("khol") ||
            text.contains("ओपन") ||
            text.contains("स्क्रीन") ||
            text.contains("खोलो") ||
            text.contains("खोल")

        return hasLockWord && hasOpenOrScreen
    }

    private fun matchesData(text: String): Boolean {
        if (dataExactPhrases.any { text.contains(it) }) return true

        val hasDataWord = text.contains("data") ||
            text.contains("डेटा") ||
            text.contains("डाटा")
        val hasActionWord = text.contains("open") ||
            text.contains("on") ||
            text.contains("karo") ||
            text.contains("chalu") ||
            text.contains("mobile") ||
            text.contains("ओपन") ||
            text.contains("ऑन") ||
            text.contains("करो") ||
            text.contains("चालू") ||
            text.contains("मोबाइल")

        return hasDataWord && hasActionWord
    }

    private fun normalize(input: String): String {
        return input
            .lowercase(Locale.ROOT)
            .replace(Regex("[^\\p{L}\\p{N}\\s]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }
}
