package com.ifede.genie.ai

import com.ifede.genie.core.GenieActionType
import com.ifede.genie.core.GenieCommand
import com.ifede.genie.core.ScreenElement
import com.ifede.genie.core.ScreenSnapshot
import java.net.HttpURLConnection

data class ConversationTurn(val user: String, val assistant: String)

data class ProposedAction(
    val type: GenieActionType,
    val targetId: Int?,
    val text: String?,
    val swipeStartX: Int? = null,
    val swipeStartY: Int? = null,
    val swipeEndX: Int? = null,
    val swipeEndY: Int? = null,
    val swipeDurationMs: Int? = null,
    val tapX: Int? = null,
    val tapY: Int? = null,
    val tapDescription: String? = null
)

data class ReasoningReply(
    val heard: String,
    val kind: String,
    val say: String,
    val action: ProposedAction?,
    val commands: List<GenieCommand> = emptyList()
)

data class ReasoningRequest(
    val audioWav: ByteArray?,
    val snapshot: ScreenSnapshot,
    val history: List<ConversationTurn>,
    val taskContext: String? = null,
    val screenJpeg: ByteArray? = null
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

internal fun ScreenSnapshot.focusedAppElements(): List<ScreenElement> {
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
            element.label != "••••••" &&
            (element.label.isNotBlank() || element.clickable || element.editable || element.scrollable)
    }
}




internal fun List<ScreenElement>.containsSensitiveField(): Boolean {
    val markers = listOf(
        "password", "passcode", "pin code", "one-time code", "one time code",
        "verification code", "authentication code", "security code", "otp",
        "cvv", "cvc", "card number", "account number", "routing number",
        "bank account", "wallet balance"
    )
    return any { element ->
        if (element.sensitive) return@any true
        val label = element.label.lowercase()
        markers.any { marker -> label.contains(marker) }
    }
}
