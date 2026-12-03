package com.thorcast.protocol

import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.Test

class RenderPolicyTest {

    @Test
    fun rendersWhenNothingNewer() {
        val policy = RenderPolicy()
        assertTrue(policy.shouldRender(false))
        assertTrue(policy.shouldRender(false))
    }

    @Test
    fun skipsWhenNewerOutputReady() {
        val policy = RenderPolicy()
        assertFalse(policy.shouldRender(true))
    }

    @Test
    fun skipsEveryStaleFrameWithoutCap() {
        val policy = RenderPolicy()
        repeat(10) { assertFalse(policy.shouldRender(true)) }
        assertTrue(policy.shouldRender(false))
    }

    @Test
    fun onlyTheNewestOfABurstRenders() {
        val policy = RenderPolicy()
        val newerReady = listOf(true, true, true, true, true, false)
        val rendered = newerReady.map { policy.shouldRender(it) }
        assertEquals(listOf(false, false, false, false, false, true), rendered)
    }
}
