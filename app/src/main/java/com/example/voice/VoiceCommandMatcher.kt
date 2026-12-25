package com.example.voice

import org.json.JSONObject
import java.util.Locale

enum class VoiceCommand {
    OPEN_DATA,
}

/**
 * Parses Vosk JSON output and matches the supported offline Connect Session voice command
 * ("open data" / "data on karo" / "ओपन डेटा") in English, Hinglish, and Hindi (Devanagari).
 */
object VoiceCommandMatcher {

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
        allowDataCommand: Boolean,
    ): VoiceCommand? {
        val normalized = normalize(rawTranscript)
        if (normalized.isBlank()) return null

        if (allowDataCommand && matchesData(normalized)) {
            return VoiceCommand.OPEN_DATA
        }
        return null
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
