package com.ifede.genie.ai

import com.ifede.genie.core.GenieActionType
import com.ifede.genie.core.ScreenElement
import com.ifede.genie.core.ScreenSnapshot
import java.net.HttpURLConnection

data class ConversationTurn(val user: String, val assistant: String)

data class ProposedAction(
    val type: GenieActionType,
    val targetId: Int?,
    val text: String?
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

    fun isCancelled(): Boolean = cancelled

    fun attach(value: HttpURLConnection?) {
        connection = value
        if (cancelled) value?.disconnect()
    }

    fun cancel() {
        cancelled = true
        connection?.disconnect()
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
        "verification code", "authentication code", "security code", "one-time code",
        "one time code", "otp", "cvv", "cvc", "card number", "account number",
        "routing number", "bank account", "balance"
    )
    return any { element ->
        val label = element.label.lowercase()
        val isSecretInput = (element.editable || element.role == "input") &&
            (label == "••••••" || secretInputMarkers.any(label::contains))
        val showsSensitiveValue = sensitiveDisplayMarkers.any(label::contains) &&
            Regex("""\\d{3,}""").containsMatchIn(label)
        isSecretInput || showsSensitiveValue
    }
}


class ScreenPrivacyException(message: String) : ProviderException(message)
class InvalidApiKeyException : ProviderException("Gemini rejected the API key. Check the saved key.")
