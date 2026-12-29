package com.ifede.genie.core

enum class GenieActionType {
    CLICK,
    TAP_AT,
    TYPE_TEXT,
    SCROLL_FORWARD,
    SCROLL_BACKWARD,
    SWIPE,
    GLOBAL_BACK,
    GLOBAL_HOME
}

data class GenieAction(
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val type: GenieActionType,
    val targetId: Int? = null,
    val text: String? = null,
    val tapX: Int? = null,
    val tapY: Int? = null,
    val tapDescription: String? = null,
    val swipeStartX: Int? = null,
    val swipeStartY: Int? = null,
    val swipeEndX: Int? = null,
    val swipeEndY: Int? = null,
    val swipeDurationMs: Int? = null,
    val observationId: Long,
    val expectedPackage: String? = null
) {
    companion object {
        const val CURRENT_SCHEMA_VERSION = 1
        const val MAX_TEXT_LENGTH = 2000
        const val SWIPE_COORDINATE_MAX = 1000
        const val MIN_SWIPE_DURATION_MS = 100
        const val MAX_SWIPE_DURATION_MS = 1500
    }
}

enum class ActionResultCode {
    SUCCESS,
    EXECUTED_PENDING_VERIFICATION,
    VERIFIED,
    VERIFICATION_UNCERTAIN,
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
