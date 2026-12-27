package com.ifede.genie.ai

import com.ifede.genie.core.GenieActionType
import com.ifede.genie.core.ScreenElement
import com.ifede.genie.core.ScreenSnapshot
import java.net.HttpURLConnection
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

data class ConversationTurn(val user: String, val assistant: String)

data class ProposedAction(
    val type: GenieActionType,
    val targetId: Int?,
    val text: String?,
    val x: Float? = null,
    val y: Float? = null,
    val endX: Float? = null,
    val endY: Float? = null,
    val durationMs: Long? = null,
    val appName: String? = null
)

data class ReasoningReply(
    val heard: String,
    val kind: String,
    val say: String,
    val action: ProposedAction?
)

data class ReasoningRequest(
    val audioWav: ByteArray,
    val snapshot: ScreenSnapshot,
    val history: List<ConversationTurn>
)

interface ReasoningProvider {
    @Throws(Exception::class)
    fun reason(apiKey: String, request: ReasoningRequest, cancellation: RequestCancellation): ReasoningReply
}

/** Cancellation is session-scoped and also disconnects an in-flight HTTP request. */
class RequestCancellation {
    @Volatile private var cancelled = false
    @Volatile private var connection: HttpURLConnection? = null
    @Volatile private var deadline: ScheduledFuture<*>? = null

    fun isCancelled(): Boolean = cancelled

    @Synchronized
    fun attach(value: HttpURLConnection?) {
        deadline?.cancel(false)
        deadline = null
        connection = value
        if (value != null && !cancelled) {
            deadline = timer.schedule({ value.disconnect() }, REQUEST_DEADLINE_MS, TimeUnit.MILLISECONDS)
        }
        if (cancelled) value?.disconnect()
    }

    /** Disconnect only the current HTTP request while keeping the voice session alive. */
    @Synchronized
    fun abortCurrentRequest() {
        deadline?.cancel(false)
        deadline = null
        connection?.disconnect()
        connection = null
    }

    @Synchronized
    fun cancel() {
        cancelled = true
        deadline?.cancel(false)
        deadline = null
        connection?.disconnect()
    }

    private companion object {
        const val REQUEST_DEADLINE_MS = 35_000L
        val timer = Executors.newSingleThreadScheduledExecutor { task ->
            Thread(task, "genie-request-deadline").apply { isDaemon = true }
        }
    }

    fun throwIfCancelled() {
        if (cancelled) throw InterruptedException("Request cancelled")
    }
}

internal fun ScreenSnapshot.focusedAppElements(includePasswordMasks: Boolean = false): List<ScreenElement> {
    val focusedPackage = packageName ?: return emptyList()
    if (focusedPackage.contains("systemui", ignoreCase = true) ||
        focusedPackage.contains("permissioncontroller", ignoreCase = true) ||
        focusedPackage.startsWith("com.android.inputmethod") ||
        focusedPackage.startsWith("com.google.android.inputmethod")) return emptyList()
    val focusedWindows = observedWindows
        .filter { it.type == "APPLICATION" && it.packageName == focusedPackage }
        .map { it.windowId }
        .toSet()
    if (focusedWindows.isEmpty()) return emptyList()
    return elements.filter { element ->
        element.sourcePackage == focusedPackage &&
            element.sourceWindowId != null && element.sourceWindowId in focusedWindows &&
            (includePasswordMasks || element.label != "••••••") &&
            (element.label.isNotBlank() || element.clickable || element.editable || element.scrollable)
    }
}


internal fun String.isSensitiveAppPackage(): Boolean {
    val markers = listOf(
        "bank", "wallet", "finance", "payment", "paypal", "paytm", "payoneer",
        "cashapp", "venmo", "wise", "revolut", "monzo", "opay", "kuda",
        "moniepoint", "palmpay", "paga", "gtbank", "zenith", "accessbank",
        "firstbank", "fcmb", "fidelity", "stanbic", "cowrywise", "piggyvest",
        "bamboo", "risevest", "binance", "coinbase", "trustwallet", "metamask",
        "whatsapp", "telegram", "signal", "messenger", "facebook.orca",
        "instagram", "snapchat", "discord", "viber", "kakao", "linecorp",
        "messages", "messaging", "sms", "gmail", "com.google.android.gm",
        "email", "mail", "outlook", "protonmail", "yahoo.mail", "chat",
        "twitter", "tiktok", "com.google.android.apps.nbu.paisa", "googlepay",
        "com.slack", "com.microsoft.teams", "linkedin", "facebook"
    )
    return markers.any { marker -> contains(marker, ignoreCase = true) }
}

internal fun List<ScreenElement>.containsSensitiveField(): Boolean {
    val secretInputMarkers = listOf(
        "password", "passcode", "pin", "one-time code", "one time code",
        "verification code", "authentication code", "security code", "otp"
    )
    val sensitiveDisplayMarkers = listOf(
        "code", "cvv", "cvc", "card number", "account number",
        "routing number", "bank account", "balance"
    )
    val screenText = joinToString(" ") { it.label.lowercase() }
    val hasSensitiveDisplayLabel = sensitiveDisplayMarkers.any(screenText::contains)
    val hasNumericValue = Regex("""\d{3,}""").containsMatchIn(screenText)
    val hasSecretInput = any { element ->
        val label = element.label.lowercase()
        (element.editable || element.role == "input") &&
            (label == "••••••" || secretInputMarkers.any(label::contains))
    }
    return hasSecretInput || (hasSensitiveDisplayLabel && hasNumericValue)
}

