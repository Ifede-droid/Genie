package com.ifede.genie.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ActionPolicyTest {
    @Test fun rejectsUnsupportedSchema() {
        val action = GenieAction(schemaVersion = 99, type = GenieActionType.GLOBAL_BACK, observationId = 1)
        assertEquals(ActionResultCode.REJECTED_SCHEMA, ActionPolicy.validate(action)?.code)
    }

    @Test fun rejectsMissingTargetForNodeActions() {
        val action = GenieAction(type = GenieActionType.CLICK, targetId = null, observationId = 1)
        assertEquals(ActionResultCode.REJECTED_TARGET, ActionPolicy.validate(action)?.code)
    }

    @Test fun rejectsEmptyText() {
        val action = GenieAction(type = GenieActionType.TYPE_TEXT, targetId = 2, text = "", observationId = 1)
        assertEquals(ActionResultCode.REJECTED_INPUT, ActionPolicy.validate(action)?.code)
    }

    @Test fun acceptsWellFormedBackAction() {
        val action = GenieAction(type = GenieActionType.GLOBAL_BACK, observationId = 1)
        assertNull(ActionPolicy.validate(action))
    }

    @Test fun acceptsDirectionalSwipeWithNormalizedCoordinates() {
        val action = GenieAction(
            type = GenieActionType.SWIPE,
            swipeStartX = 500,
            swipeStartY = 850,
            swipeEndX = 500,
            swipeEndY = 150,
            swipeDurationMs = 350,
            observationId = 1
        )
        assertNull(ActionPolicy.validate(action))
    }

    @Test fun rejectsOutOfRangeSwipeCoordinates() {
        val action = GenieAction(
            type = GenieActionType.SWIPE,
            swipeStartX = 1200,
            swipeStartY = 850,
            swipeEndX = 500,
            swipeEndY = 150,
            swipeDurationMs = 350,
            observationId = 1
        )
        assertEquals(ActionResultCode.REJECTED_INPUT, ActionPolicy.validate(action)?.code)
    }

    @Test fun highImpactButtonsRequireApproval() {
        val action = GenieAction(type = GenieActionType.CLICK, targetId = 2, observationId = 1)
        assertTrue(ActionPolicy.requiresConfirmation(action, "Send message"))
        assertTrue(ActionPolicy.requiresConfirmation(action, "Delete"))
        assertFalse(ActionPolicy.requiresConfirmation(action, "Open settings"))
    }

    @Test fun unlabeledButtonsRequireApproval() {
        val action = GenieAction(type = GenieActionType.CLICK, targetId = 2, observationId = 1)
        assertTrue(ActionPolicy.requiresConfirmation(action, null))
    }
    @Test fun acceptsDescribedVisualCoordinateTap() {
        val action = GenieAction(type = GenieActionType.TAP_AT, tapX = 520, tapY = 430,
            tapDescription = "search icon", observationId = 1)
        assertNull(ActionPolicy.validate(action))
        assertFalse(ActionPolicy.requiresConfirmation(action, null))
    }

    @Test fun rejectsInvalidVisualCoordinateTap() {
        val action = GenieAction(type = GenieActionType.TAP_AT, tapX = 1200, tapY = 430,
            tapDescription = "search icon", observationId = 1)
        assertEquals(ActionResultCode.REJECTED_INPUT, ActionPolicy.validate(action)?.code)
    }

    @Test fun highImpactVisualCoordinateTapRequiresApproval() {
        val action = GenieAction(type = GenieActionType.TAP_AT, tapX = 520, tapY = 430,
            tapDescription = "delete account button", observationId = 1)
        assertTrue(ActionPolicy.requiresConfirmation(action, null))
    }

    @Test fun genericVisualTargetDescriptionsRequireApproval() {
        val action = GenieAction(type = GenieActionType.TAP_AT, tapX = 500, tapY = 500,
            tapDescription = "button", observationId = 1)
        assertTrue(ActionPolicy.requiresConfirmation(action, null))
    }

    @Test fun acceptsGlobalHomeAction() {
        val action = GenieAction(type = GenieActionType.GLOBAL_HOME, observationId = 1)
        assertNull(ActionPolicy.validate(action))
    }

}
