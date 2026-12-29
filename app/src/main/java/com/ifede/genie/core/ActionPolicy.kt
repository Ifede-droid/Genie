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
        if (action.type == GenieActionType.TAP_AT) {
            val description = action.tapDescription.orEmpty().lowercase()
            val uncertainTerms = listOf("unknown", "unidentified", "unclear", "uncertain", "maybe", "not sure")
            val genericDescriptions = setOf("button", "icon", "control", "item", "element", "unknown control")
            return description.isBlank() || description in genericDescriptions ||
                highImpactTerms.any { term -> description.contains(term) } ||
                uncertainTerms.any { term -> description.contains(term) }
        }
        if (action.type != GenieActionType.CLICK) return false
        // Unknown/unlabelled clickable controls and high-impact controls require approval.
        return label.isBlank() || highImpactTerms.any { term -> label.contains(term) }
    }

    fun validate(action: GenieAction): ActionResult? {
        if (action.schemaVersion != GenieAction.CURRENT_SCHEMA_VERSION) {
            return ActionResult(ActionResultCode.REJECTED_SCHEMA, "Unsupported action schema.")
        }
        if (action.observationId <= 0L) {
            return ActionResult(ActionResultCode.REJECTED_SCHEMA, "Missing screen observation ID.")
        }
        when (action.type) {
            GenieActionType.CLICK, GenieActionType.SCROLL_FORWARD,
            GenieActionType.SCROLL_BACKWARD, GenieActionType.TYPE_TEXT -> {
                if (action.targetId == null || action.targetId <= 0) {
                    return ActionResult(ActionResultCode.REJECTED_TARGET, "A valid current-screen target is required.")
                }
            }
            GenieActionType.TAP_AT -> {
                if (action.targetId != null || action.tapX == null || action.tapY == null ||
                    action.tapX !in 20..980 ||
                    action.tapY !in 40..960 ||
                    action.tapDescription.isNullOrBlank() || action.tapDescription.length > 80) {
                    return ActionResult(ActionResultCode.REJECTED_INPUT, "Coordinate tap needs valid normalized coordinates and a short target description.")
                }
            }
            GenieActionType.SWIPE, GenieActionType.GLOBAL_BACK, GenieActionType.GLOBAL_HOME -> Unit
        }
        if (action.type != GenieActionType.TAP_AT &&
            (action.tapX != null || action.tapY != null || action.tapDescription != null)) {
            return ActionResult(ActionResultCode.REJECTED_INPUT, "Tap coordinates were supplied for a non-coordinate-tap action.")
        }
        if (action.type == GenieActionType.TYPE_TEXT) {
            val value = action.text ?: ""
            if (value.isEmpty() || value.length > GenieAction.MAX_TEXT_LENGTH) {
                return ActionResult(ActionResultCode.REJECTED_INPUT, "Text is empty or exceeds the allowed length.")
            }
        } else if (action.text != null) {
            return ActionResult(ActionResultCode.REJECTED_INPUT, "This action does not accept text.")
        }
        val swipeValues = listOf(action.swipeStartX, action.swipeStartY, action.swipeEndX, action.swipeEndY, action.swipeDurationMs)
        if (action.type == GenieActionType.SWIPE) {
            if (swipeValues.any { it == null } ||
                listOf(action.swipeStartX, action.swipeStartY, action.swipeEndX, action.swipeEndY)
                    .any { it == null || it !in 0..GenieAction.SWIPE_COORDINATE_MAX } ||
                action.swipeDurationMs == null || action.swipeDurationMs !in GenieAction.MIN_SWIPE_DURATION_MS..GenieAction.MAX_SWIPE_DURATION_MS) {
                return ActionResult(ActionResultCode.REJECTED_INPUT, "Swipe coordinates or duration are outside the supported range.")
            }
        } else if (swipeValues.any { it != null }) {
            return ActionResult(ActionResultCode.REJECTED_INPUT, "Swipe parameters were supplied for a non-swipe action.")
        }
        return null
    }
}
