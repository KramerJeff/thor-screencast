package com.thorcast.protocol

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SettleGateTest {
    private val gate = SettleGate()

    @Test
    fun fullWaitAtStart() {
        assertEquals(1500, gate.remainingMs(1000, 1000))
    }

    @Test
    fun partialWait() {
        assertEquals(900, gate.remainingMs(1000, 1600))
    }

    @Test
    fun zeroAtThreshold() {
        assertEquals(0, gate.remainingMs(1000, 2500))
    }

    @Test
    fun zeroLongAfter() {
        assertEquals(0, gate.remainingMs(1000, 6000))
    }

    @Test
    fun clockGoingBackwardsNeverExceedsSettle() {
        assertTrue(gate.remainingMs(5000, 1000) <= 1500)
        assertEquals(1500, gate.remainingMs(5000, 1000))
    }
}
