package com.ifede.genie.ai

import com.ifede.genie.core.ScreenElement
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
}
