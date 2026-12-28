package com.ifede.genie.ai

import org.json.JSONObject
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

data class GoogleApiError(
    val diagnosticMessage: String,
    val retryAfterMs: Long?,
    val quotaCategory: String,
    val rawResponse: String
)

object GoogleErrorParser {
    private const val MAX_ERROR_BODY_CHARS = 6_000

    fun parse(httpCode: Int, body: String, retryAfterHeader: String?): GoogleApiError {
        var googleMessage = ""
        var googleStatus = ""
        var quotaSignal = ""
        var retryAfterMs = parseRetryAfterHeader(retryAfterHeader)
        val root = runCatching { JSONObject(body) }.getOrNull()
        val error = root?.optJSONObject("error")
        if (error != null) {
            googleMessage = error.optString("message").trim()
            googleStatus = error.optString("status").trim()
            val details = error.optJSONArray("details")
            if (details != null) {
                for (index in 0 until details.length()) {
                    val detail = details.optJSONObject(index) ?: continue
                    val type = detail.optString("@type")
                    if (type.contains("QuotaFailure", ignoreCase = true)) {
                        val violations = detail.optJSONArray("violations")
                        if (violations != null) {
                            for (violationIndex in 0 until violations.length()) {
                                val violation = violations.optJSONObject(violationIndex) ?: continue
                                quotaSignal += " " + violation.optString("quotaMetric") +
                                    " " + violation.optString("quotaId") +
                                    " " + violation.optString("subject")
                            }
                        }
                    }
                    if (type.contains("ErrorInfo", ignoreCase = true)) {
                        quotaSignal += " " + detail.optString("reason")
                        val metadata = detail.optJSONObject("metadata")
                        if (metadata != null) {
                            val keys = metadata.keys()
                            while (keys.hasNext()) {
                                val key = keys.next()
                                quotaSignal += " " + key + "=" + metadata.optString(key)
                            }
                        }
                    }
                    if (type.contains("RetryInfo", ignoreCase = true)) {
                        val parsed = parseDuration(detail.optString("retryDelay"))
                        if (parsed != null) retryAfterMs = maxOf(retryAfterMs ?: 0L, parsed)
                    }
                }
            }
        }
        val category = classifyQuota(quotaSignal)
        val raw = body.trim().take(MAX_ERROR_BODY_CHARS)
        val message = buildString {
            append("Gemini API request failed (HTTP ")
            append(httpCode)
            append(").")
            if (googleStatus.isNotBlank()) append(" Google status: ").append(googleStatus).append(".")
            append(" Quota category: ").append(category).append(".")
            if (googleMessage.isNotBlank()) append(" Google message: ").append(googleMessage)
            if (retryAfterMs != null) append(" Retry information: ").append(formatDelay(retryAfterMs)).append(".")
            if (raw.isNotBlank()) append("\nGoogle error response: ").append(raw)
            if (body.length > MAX_ERROR_BODY_CHARS) append("\n[Google error response truncated for display.]")
            if (raw.isBlank()) append(" Google returned no readable error body.")
        }
        return GoogleApiError(message, retryAfterMs, category, body)
    }

    private fun classifyQuota(signal: String): String {
        val value = signal.lowercase().replace("-", "").replace("_", "").replace(" ", "")
        return when {
            value.contains("perday") || value.contains("daily") || value.contains("day") ->
                "daily quota (inferred from Google's quota identifiers)"
            value.contains("perminute") || value.contains("minute") || value.contains("rpm") ->
                "per-minute request quota (inferred from Google's quota identifiers)"
            value.contains("token") || value.contains("tpm") ->
                "token quota (inferred from Google's quota identifiers)"
            value.isNotBlank() -> "Google quota restriction; exact category not recognized"
            else -> "not specified in Google's response"
        }
    }

    private fun parseRetryAfterHeader(value: String?): Long? {
        val raw = value?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        raw.toLongOrNull()?.let { return (it * 1_000L).coerceAtLeast(0L) }
        return runCatching {
            val date = ZonedDateTime.parse(raw, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli()
            (date - System.currentTimeMillis()).coerceAtLeast(0L)
        }.getOrNull()
    }

    private fun parseDuration(value: String?): Long? {
        val match = Regex("""^\s*(\d+(?:\.\d+)?)s\s*$""").matchEntire(value.orEmpty()) ?: return null
        return (match.groupValues[1].toDoubleOrNull()?.times(1_000.0))?.toLong()?.coerceAtLeast(0L)
    }

    private fun formatDelay(milliseconds: Long): String {
        val seconds = (milliseconds + 999L) / 1_000L
        return if (seconds < 60L) "$seconds seconds" else {
            val minutes = seconds / 60L
            val remainder = seconds % 60L
            if (remainder == 0L) "$minutes minutes" else "$minutes minutes $remainder seconds"
        }
    }
}

/**
 * Process-wide guard shared by voice requests and any direct connection test using the provider.
 * A 60-second local pause is only an anti-repeat guard when Google supplies no retry delay;
 * it does not claim that a daily/project quota will reset after 60 seconds.
 */
object GeminiRequestCooldown {
    private const val DEFAULT_GUARD_MS = 60_000L
    private const val MAX_COOLDOWN_MS = 24L * 60L * 60L * 1_000L
    @Volatile private var blockedUntilMs: Long = 0L

    fun block(retryAfterMs: Long?, nowMs: Long = System.currentTimeMillis()): Long {
        val duration = (retryAfterMs ?: DEFAULT_GUARD_MS).coerceIn(1_000L, MAX_COOLDOWN_MS)
        val deadline = nowMs + duration
        synchronized(this) {
            blockedUntilMs = maxOf(blockedUntilMs, deadline)
            return (blockedUntilMs - nowMs).coerceAtLeast(0L)
        }
    }

    fun remainingMs(nowMs: Long = System.currentTimeMillis()): Long =
        (blockedUntilMs - nowMs).coerceAtLeast(0L)

    fun checkAvailable(nowMs: Long = System.currentTimeMillis()) {
        val remaining = remainingMs(nowMs)
        if (remaining > 0L) {
            val seconds = (remaining + 999L) / 1_000L
            throw ProviderException(
                "Genie is pausing Gemini requests after an HTTP 429 to avoid repeated failures. " +
                    "Try again in " + seconds + " seconds. This pause does not guarantee that a daily or project quota has reset."
            )
        }
    }

    internal fun resetForTests() {
        synchronized(this) { blockedUntilMs = 0L }
    }
}
