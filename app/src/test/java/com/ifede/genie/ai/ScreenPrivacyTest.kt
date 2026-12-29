package com.ifede.genie.ai

import com.ifede.genie.core.ScreenElement
import com.ifede.genie.core.ScreenSnapshot
import com.ifede.genie.core.ObservedWindow
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenPrivacyTest {
    @Test fun passwordFlagBlocksRemoteScreenContext() {
        val elements = listOf(
            ScreenElement(
                id = 4, role = "input", label = "••••••",
                clickable = false, editable = true, scrollable = false,
                sensitive = true
            )
        )
        assertTrue(elements.containsSensitiveField())
    }

    @Test fun onlyFocusedApplicationWindowElementsEnterGsdContext() {
        val app = ScreenElement(1, "button", "Continue", true, false, false, "com.example.app", "app-window")
        val system = ScreenElement(2, "text", "Notification preview", false, false, false, "com.android.systemui", "system-window")
        val snapshot = ScreenSnapshot(
            observationId = 10,
            packageName = "com.example.app",
            observedAtMillis = 100,
            elements = listOf(app, system),
            observedWindows = listOf(
                ObservedWindow("app-window", "APPLICATION", "com.example.app", 1),
                ObservedWindow("system-window", "SYSTEM", "com.android.systemui", 1)
            )
        )
        assertTrue(snapshot.focusedAppElements().contains(app))
        assertTrue(snapshot.focusedAppElements().none { it.label == "Notification preview" })
    }

    @Test fun sensitiveLabelMarkersAreDetectedEvenWithoutPasswordFlag() {
        val elements = listOf(
            ScreenElement(7, "input", "Verification code", false, true, false)
        )
        assertTrue(elements.containsSensitiveField())
    }
}
