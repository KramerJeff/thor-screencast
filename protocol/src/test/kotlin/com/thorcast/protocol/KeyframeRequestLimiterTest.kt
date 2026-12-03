package com.thorcast.protocol

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class KeyframeRequestLimiterTest {
    @Test
    fun firstRequestAllowed() {
        assertTrue(KeyframeRequestLimiter().tryRequest(0))
    }

    @Test
    fun requestsInsideIntervalBlocked() {
        val limiter = KeyframeRequestLimiter(500)
        assertTrue(limiter.tryRequest(1_000))
        assertFalse(limiter.tryRequest(1_499))
    }

    @Test
    fun requestAllowedAtInterval() {
        val limiter = KeyframeRequestLimiter(500)
        assertTrue(limiter.tryRequest(1_000))
        assertTrue(limiter.tryRequest(1_500))
    }

    @Test
    fun blockedRequestDoesNotResetWindow() {
        val limiter = KeyframeRequestLimiter(500)
        assertTrue(limiter.tryRequest(1_000))
        assertFalse(limiter.tryRequest(1_300))
        assertTrue(limiter.tryRequest(1_500))
    }
}
