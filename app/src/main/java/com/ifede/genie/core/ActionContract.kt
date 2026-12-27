package com.ifede.genie.core

/**
 * Versioned local action contract. AI providers are not connected in this stage.
 * Targets are temporary IDs from the latest on-device screen observation.
 */
enum class GenieActionType {
    CLICK,
    TYPE_TEXT,
    SCROLL_FORWARD,
    SCROLL_BACKWARD,
    GLOBAL_BACK
}

data class GenieAction(
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val type: GenieActionType,
    val targetId: Int? = null,
    val text: String? = null,
    val observationId: Long,
    val expectedPackage: String? = null
) {
    companion object {
        const val CURRENT_SCHEMA_VERSION = 1
        const val MAX_TEXT_LENGTH = 2000
    }
}

enum class ActionResultCode {
    SUCCESS,
    REJECTED_SCHEMA,
    REJECTED_TARGET,
    REJECTED_PACKAGE,
    REJECTED_INPUT,
    CONFIRMATION_REQUIRED,
    EXECUTION_FAILED,
    STOPPED,
    SERVICE_UNAVAILABLE
}

data class ActionResult(
    val code: ActionResultCode,
    val message: String
)
