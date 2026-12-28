package com.ifede.genie.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GeminiModelFallbackPolicyTest {
    @Test fun fallsBackForTransientServerErrors() {
        listOf(500, 502, 503, 504).forEach {
            assertTrue("Expected fallback for HTTP " + it, GeminiModelFallbackPolicy.isTransientServerError(it))
        }
    }

    @Test fun doesNotFanOutForQuotaOrRequestErrors() {
        listOf(400, 401, 403, 404, 429).forEach {
            assertFalse("Unexpected fallback for HTTP " + it, GeminiModelFallbackPolicy.isTransientServerError(it))
        }
    }

    @Test fun keepsFallbackAttemptsBounded() {
        assertEquals(3, GeminiModelFallbackPolicy.MAX_ATTEMPTS)
    }
}
