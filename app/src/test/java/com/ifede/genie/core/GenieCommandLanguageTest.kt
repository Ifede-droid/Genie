package com.ifede.genie.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GenieCommandLanguageTest {
    @Test fun parsesSupportedCommandsAndPreservesText() {
        assertEquals(GenieCommand.Tap(12), GenieCommandLanguage.parse("TAP|12"))
        assertEquals(GenieCommand.TapAt(500, 300, "search icon"), GenieCommandLanguage.parse("TAP_AT|500|300|search icon"))
        assertNull(GenieCommandLanguage.parse("TAP_AT|1200|300|search icon"))
        assertEquals(GenieCommand.TypeText(3, "hello|world"), GenieCommandLanguage.parse("TYPE|3|hello|world"))
        assertEquals(GenieCommand.Swipe(500, 800, 500, 200, 350), GenieCommandLanguage.parse("SWIPE|500|800|500|200|350"))
        assertEquals(GenieCommand.Wait(500), GenieCommandLanguage.parse("WAIT|500"))
        assertEquals(GenieCommand.Back, GenieCommandLanguage.parse("BACK"))
        assertEquals(GenieCommand.Home, GenieCommandLanguage.parse("HOME"))
        assertNull(GenieCommandLanguage.parse("SWIPE|500|800|500|200|9999"))
        assertNull(GenieCommandLanguage.parse("TAP|-1"))
    }
    @Test fun rejectsMalformedPlansAndCommandsAfterEnd() {
        assertNull(GenieCommandLanguage.parsePlan(listOf("TAP|1", "UNKNOWN")))
        assertNull(GenieCommandLanguage.parsePlan(listOf("END", "BACK")))
        assertNull(GenieCommandLanguage.parsePlan(listOf("OBSERVE", "END")))
        assertNull(GenieCommandLanguage.parsePlan(listOf("OBSERVE", "TAP|2")))
        assertTrue(GenieCommandLanguage.parsePlan(listOf("TAP|1", "WAIT|200", "OBSERVE")) != null)
        assertTrue(GenieCommandLanguage.parsePlan(listOf("TAP|1", "WAIT|200", "END")) != null)
    }
}