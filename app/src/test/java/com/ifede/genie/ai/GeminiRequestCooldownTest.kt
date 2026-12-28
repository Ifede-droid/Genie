package com.ifede.genie.ai

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class GeminiRequestCooldownTest {
    @Before
    fun resetBefore() {
        GeminiRequestCooldown.resetForTests()
    }

    @After
    fun resetAfter() {
        GeminiRequestCooldown.resetForTests()
    }

    @Test
    fun usesGoogleRetryDelayWhenProvided() {
        val duration = GeminiRequestCooldown.block(90_000L, nowMs = 1_000L)
        assertEquals(90_000L, duration)
        assertEquals(90_000L, GeminiRequestCooldown.remainingMs(nowMs = 1_000L))
        assertEquals(45_000L, GeminiRequestCooldown.remainingMs(nowMs = 46_000L))
    }

    @Test
    fun usesLocalAntiRepeatPauseWhenGoogleProvidesNoDelay() {
        val duration = GeminiRequestCooldown.block(null, nowMs = 5_000L)
        assertEquals(60_000L, duration)
        assertEquals(60_000L, GeminiRequestCooldown.remainingMs(nowMs = 5_000L))
    }

    @Test
    fun neverShortensAnExistingCooldown() {
        GeminiRequestCooldown.block(120_000L, nowMs = 10_000L)
        val remaining = GeminiRequestCooldown.block(5_000L, nowMs = 20_000L)
        assertEquals(110_000L, remaining)
        assertTrue(GeminiRequestCooldown.remainingMs(nowMs = 20_000L) >= 110_000L)
    }

    @Test
    fun cooldownExpiresAtItsDeadline() {
        GeminiRequestCooldown.block(10_000L, nowMs = 1_000L)
        assertEquals(0L, GeminiRequestCooldown.remainingMs(nowMs = 11_000L))
    }
}
