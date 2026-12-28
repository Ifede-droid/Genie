package com.ifede.genie.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GslScreenLanguageTest {
    @Test fun encodesNormalizedGeometryAndEvidence() {
        val snapshot = ScreenSnapshot(
            observationId = 7L,
            packageName = "example.app",
            observedAtMillis = 100L,
            elements = listOf(
                ScreenElement(
                    id = 4, role = "button", label = "Search", clickable = true,
                    editable = false, scrollable = false,
                    sourcePackage = "example.app", sourceWindowId = "w1",
                    bounds = ScreenBounds(100, 200, 300, 260)
                )
            ),
            observedWindows = listOf(ObservedWindow("w1", "APPLICATION", "example.app", 1)),
            screenWidth = 1000,
            screenHeight = 2000
        )
        val encoded = GslScreenLanguage.encode(snapshot, snapshot.elements)
        assertTrue(encoded.contains("GSL/1.0"))
        assertTrue(encoded.contains("bounds=[0.100,0.100,0.300,0.130]"))
        assertTrue(encoded.contains("evidence=accessibility_label+node_state+geometry"))
        assertTrue(encoded.contains("ocr=not_available"))
    }

    @Test fun findsNearestInteractiveObjectForTouchAssistance() {
        val snapshot = ScreenSnapshot(
            observationId = 1L,
            packageName = "example.app",
            observedAtMillis = 1L,
            elements = listOf(
                ScreenElement(1, "button", "Search", true, false, false,
                    sourcePackage = "example.app", sourceWindowId = "w1",
                    bounds = ScreenBounds(100, 100, 200, 200))
            ),
            observedWindows = listOf(ObservedWindow("w1", "APPLICATION", "example.app", 1)),
            screenWidth = 1000,
            screenHeight = 1000
        )
        assertTrue(GslScreenLanguage.nearestObject(snapshot, 0.15f, 0.15f)?.label == "Search")
        assertFalse(GslScreenLanguage.nearestObject(snapshot, 0.9f, 0.9f) != null)
    }
}
