package com.thorcast.protocol

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AudioBacklogTest {
    @Test
    fun dropsOnlyAboveLimit() {
        val backlog = AudioBacklog()
        assertFalse(backlog.shouldDrop(19_200))
        assertTrue(backlog.shouldDrop(19_201))
    }

    @Test
    fun keepsDroppingUntilLowWater() {
        val backlog = AudioBacklog()
        assertTrue(backlog.shouldDrop(19_201))
        assertTrue(backlog.shouldDrop(10_000))
        assertTrue(backlog.shouldDrop(7_681))
        assertFalse(backlog.shouldDrop(7_680))
    }

    @Test
    fun staysOffBetweenWaterMarks() {
        val backlog = AudioBacklog()
        assertFalse(backlog.shouldDrop(10_000))
        assertFalse(backlog.shouldDrop(19_200))
    }

    @Test
    fun reentersDroppingAfterLeaving() {
        val backlog = AudioBacklog()
        assertTrue(backlog.shouldDrop(20_000))
        assertFalse(backlog.shouldDrop(5_000))
        assertFalse(backlog.shouldDrop(10_000))
        assertTrue(backlog.shouldDrop(20_000))
    }
}
