package com.thorcast.protocol

import java.util.Locale
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LatencyStatsTest {
    @Test
    fun emptyDrainIsNull() {
        assertNull(LatencyStats("lat").drain())
    }

    @Test
    fun percentilesOfOneToHundred() {
        val stats = LatencyStats("lat")
        for (i in 1..100) stats.record(i.toDouble())
        assertEquals("lat n=100 p50=50.0 p95=95.0 max=100.0", stats.drain())
    }

    @Test
    fun drainClears() {
        val stats = LatencyStats("lat")
        stats.record(1.0)
        stats.drain()
        assertNull(stats.drain())
    }

    @Test
    fun singleSampleRoundsLikePercentF() {
        val stats = LatencyStats("lat")
        stats.record(7.25)
        val v = String.format(Locale.US, "%.1f", 7.25)
        assertEquals("lat n=1 p50=$v p95=$v max=$v", stats.drain())
    }

    @Test
    fun concurrentRecordsAreAllCounted() {
        val stats = LatencyStats("lat")
        val threads = List(4) { thread { repeat(1000) { stats.record(1.0) } } }
        threads.forEach { it.join() }
        assertEquals("lat n=4000 p50=1.0 p95=1.0 max=1.0", stats.drain())
    }
}
