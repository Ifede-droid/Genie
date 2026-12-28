package com.ifede.genie.core

object ActionPolicy {
    private val highImpactTerms = listOf(
        "send", "submit", "purchase", "buy", "pay", "delete", "remove",
        "transfer", "confirm", "place order", "publish"
    )

    fun requiresConfirmation(action: GenieAction, targetLabel: String?): Boolean {
        val label = targetLabel.orEmpty().lowercase()
        if (action.type == GenieActionType.TYPE_TEXT) {
            val sensitiveTerms = listOf(
                "password", "passcode", "pin", "otp", "verification code",
                "authentication", "security code", "card number", "cvv", "cvc",
                "account number", "bank", "payment"
            )
            return label.isBlank() || sensitiveTerms.any { term -> label.contains(term) }
        }
        if (action.type == GenieActionType.TAP_AT || action.type == GenieActionType.LONG_PRESS ||
            action.type == GenieActionType.DRAG || action.type == GenieActionType.SWIPE) {
            // Clear, nearby controls can be used directly. Unknown regions and high-impact
            // controls still require the user's explicit approval.
            return label.isBlank() || highImpactTerms.any { term -> label.contains(term) }
        }
        if (action.type == GenieActionType.LAUNCH_APP) return false
        if (action.type != GenieActionType.CLICK) return false
        return label.isBlank() || highImpactTerms.any { term -> label.contains(term) }
    }

    private fun validCoordinate(value: Float?): Boolean = value != null && value.isFinite() && value in 0f..1f

    fun validate(action: GenieAction): ActionResult? {
        if (action.schemaVersion != GenieAction.CURRENT_SCHEMA_VERSION)
            return ActionResult(ActionResultCode.REJECTED_SCHEMA, "Unsupported action schema.")
        if (action.observationId <= 0L)
            return ActionResult(ActionResultCode.REJECTED_SCHEMA, "Missing screen observation ID.")
        when (action.type) {
            GenieActionType.CLICK, GenieActionType.SCROLL_FORWARD,
            GenieActionType.SCROLL_BACKWARD, GenieActionType.TYPE_TEXT -> {
                if (action.targetId == null || action.targetId <= 0)
                    return ActionResult(ActionResultCode.REJECTED_TARGET, "A valid current-screen target is required.")
            }
            GenieActionType.TAP_AT, GenieActionType.LONG_PRESS -> {
                if (!validCoordinate(action.x) || !validCoordinate(action.y))
                    return ActionResult(ActionResultCode.REJECTED_INPUT, "Gesture coordinates must be normalized screen coordinates.")
            }
            GenieActionType.SWIPE, GenieActionType.DRAG -> {
                if (!validCoordinate(action.x) || !validCoordinate(action.y) ||
                    !validCoordinate(action.endX) || !validCoordinate(action.endY))
                    return ActionResult(ActionResultCode.REJECTED_INPUT, "Gesture start and end coordinates must be normalized screen coordinates.")
            }
            GenieActionType.GLOBAL_BACK -> Unit
            GenieActionType.LAUNCH_APP -> {
                if (action.appName.isNullOrBlank() || action.appName.length > 100)
                    return ActionResult(ActionResultCode.REJECTED_INPUT, "A valid installed app name is required.")
            }
        }
        if (action.durationMs != null &&
            (action.durationMs < 80L || action.durationMs > GenieAction.MAX_GESTURE_DURATION_MS))
            return ActionResult(ActionResultCode.REJECTED_INPUT, "Gesture duration is outside the allowed range.")
        if (action.type == GenieActionType.TYPE_TEXT) {
            val value = action.text ?: ""
            if (value.isEmpty() || value.length > GenieAction.MAX_TEXT_LENGTH)
                return ActionResult(ActionResultCode.REJECTED_INPUT, "Text is empty or exceeds the allowed length.")
        } else if (action.text != null) {
            return ActionResult(ActionResultCode.REJECTED_INPUT, "This action does not accept text.")
        }
        return null
    }
}
