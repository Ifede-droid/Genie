package com.ifede.genie.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GenieScreenDescriptionTest {
    private fun snapshot(elements: List<ScreenElement>) = ScreenSnapshot(
        observationId = 1,
        packageName = "com.example.app",
        observedAtMillis = 1000,
        elements = elements,
        observedWindows = listOf(
            ObservedWindow("app", "APPLICATION", "com.example.app", elements.count { it.sourceWindowId == "app" }),
            ObservedWindow("system", "SYSTEM", "com.android.systemui", elements.count { it.sourceWindowId == "system" })
        ),
        screenWidthPx = 1000,
        screenHeightPx = 2000
    )

    @Test fun describesNormalizedBoundsAndAvailableActions() {
        val item = ScreenElement(
            id = 4, role = "button", label = "Install",
            clickable = true, editable = false, scrollable = false,
            sourcePackage = "com.example.app", sourceWindowId = "app",
            bounds = ScreenBounds(100, 200, 500, 1000)
        )
        val result = GenieScreenDescription.describe(snapshot(listOf(item)))
        assertTrue(result.contains("GSDL_VERSION: 2"))
        assertTrue(result.contains("B=100,100,500,500"))
        assertTrue(result.contains("C=300,300"))
        assertTrue(result.contains("TEXT=\"Install\""))
        assertTrue(result.contains("ACTIONS=TAP"))
        assertTrue(result.contains("CONFIDENCE=HIGH"))
    }

    @Test fun excludesSystemWindowTextFromDescription() {
        val app = ScreenElement(1, "text", "App content", false, false, false, "com.example.app", "app")
        val system = ScreenElement(2, "text", "Private system text", false, false, false, "com.android.systemui", "system")
        val result = GenieScreenDescription.describe(snapshot(listOf(app, system)))
        assertTrue(result.contains("App content"))
        assertFalse(result.contains("Private system text"))
    }

    @Test fun ignoresUnrelatedSystemWindowChanges() {
        val app = ScreenElement(1, "button", "Continue", true, false, false, "com.example.app", "app")
        val oldSystem = ScreenElement(2, "text", "Old status", false, false, false, "com.android.systemui", "system")
        val newSystem = ScreenElement(2, "text", "New status", false, false, false, "com.android.systemui", "system")
        val previous = snapshot(listOf(app, oldSystem))
        val current = snapshot(listOf(app, newSystem))
        assertEquals("NO_RELEVANT_ELEMENT_CHANGE", GenieScreenDescription.diff(previous, current))
    }

    @Test fun reportsFocusedAppElementChanges() {
        val before = snapshot(emptyList())
        val after = snapshot(listOf(
            ScreenElement(1, "button", "Install", true, false, false, "com.example.app", "app")
        ))
        assertTrue(GenieScreenDescription.diff(before, after).contains("ADDED BUTTON#1:Install"))
    }
    @Test fun prioritizesVisibleActionableElementsWhenLimited() {
        val text = ScreenElement(1, "text", "Long description", false, false, false, "com.example.app", "app")
        val button = ScreenElement(2, "button", "Continue", true, false, false, "com.example.app", "app")
        val result = GenieScreenDescription.describe(snapshot(listOf(text, button)), limit = 1)
        assertTrue(result.contains("E2 TYPE=BUTTON"))
        assertFalse(result.contains("E1 TYPE=TEXT"))
    }

    @Test fun reportsGsdLVersionAndVisualFrameAvailability() {
        val result = GenieScreenDescription.describe(snapshot(emptyList()).copy(visualFrameAvailable = true))
        assertTrue(result.contains("GSDL_VERSION: 2"))
        assertTrue(result.contains("VISUAL_FRAME: AVAILABLE"))
        assertTrue(result.contains("WINDOWS:"))
    }

    @Test fun includesParentRelationshipWhenParentIsInDescription() {
        val parent = ScreenElement(1, "text", "Toolbar", false, false, false, "com.example.app", "app")
        val child = ScreenElement(2, "button", "Search", true, false, false,
            "com.example.app", "app", parentId = 1)
        val result = GenieScreenDescription.describe(snapshot(listOf(parent, child)))
        assertTrue(result.contains("E2 TYPE=BUTTON"))
        assertTrue(result.contains("PARENT=E1"))
    }

}
