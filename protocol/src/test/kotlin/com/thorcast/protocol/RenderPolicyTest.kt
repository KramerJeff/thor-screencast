package com.thorcast.protocol

import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.Test

class RenderPolicyTest {

    @Test
    fun rendersWhenNoBacklog() {
        val policy = RenderPolicy()
        assertTrue(policy.shouldRender(0, false))
        assertTrue(policy.shouldRender(1, false))
        assertEquals(0, policy.skipped)
    }

    @Test
    fun skipsWhenNewerOutputReady() {
        val policy = RenderPolicy()
        assertFalse(policy.shouldRender(0, true))
        assertEquals(1, policy.skipped)
    }

    @Test
    fun skipsWhenPendingAboveMax() {
        val policy = RenderPolicy()
        assertFalse(policy.shouldRender(3, false))
        assertEquals(1, policy.skipped)
    }

    @Test
    fun rendersAfterConsecutiveSkipCapThenRestarts() {
        val policy = RenderPolicy()
        assertFalse(policy.shouldRender(5, true))
        assertFalse(policy.shouldRender(5, true))
        assertFalse(policy.shouldRender(5, true))
        assertTrue(policy.shouldRender(5, true))
        assertFalse(policy.shouldRender(5, true))
        assertFalse(policy.shouldRender(5, true))
        assertFalse(policy.shouldRender(5, true))
        assertTrue(policy.shouldRender(5, true))
        assertEquals(6, policy.skipped)
    }

    @Test
    fun renderingResetsConsecutiveCount() {
        val policy = RenderPolicy()
        assertFalse(policy.shouldRender(5, true))
        assertFalse(policy.shouldRender(5, true))
        assertTrue(policy.shouldRender(0, false))
        assertFalse(policy.shouldRender(5, true))
        assertFalse(policy.shouldRender(5, true))
        assertFalse(policy.shouldRender(5, true))
        assertTrue(policy.shouldRender(5, true))
    }

    @Test
    fun customMaxPendingIsRespected() {
        val policy = RenderPolicy(maxPending = 3)
        assertTrue(policy.shouldRender(3, false))
        assertFalse(policy.shouldRender(4, false))
    }
}
