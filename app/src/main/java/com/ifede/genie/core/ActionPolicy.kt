package com.ifede.genie.core

object ActionPolicy {
    private val highImpactTerms = listOf(
        "send", "submit", "purchase", "buy", "pay", "delete", "remove",
        "transfer", "confirm", "place order", "publish"
    )

    fun requiresConfirmation(action: GenieAction, targetLabel: String?): Boolean {
        if (action.type != GenieActionType.CLICK) return false
        val label = targetLabel.orEmpty().lowercase()
        // Unknown/unlabelled clickable controls are treated cautiously.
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
            GenieActionType.GLOBAL_BACK -> Unit
        }
        if (action.type == GenieActionType.TYPE_TEXT) {
            val value = action.text ?: ""
            if (value.isEmpty() || value.length > GenieAction.MAX_TEXT_LENGTH) {
                return ActionResult(ActionResultCode.REJECTED_INPUT, "Text is empty or exceeds the allowed length.")
            }
        } else if (action.text != null) {
            return ActionResult(ActionResultCode.REJECTED_INPUT, "This action does not accept text.")
        }
        return null
    }
}
