package com.thorcast.protocol

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HeartbeatTest {
    @Test
    fun deadAtTimeout() {
        val heartbeat = Heartbeat()
        assertFalse(heartbeat.isDead(0))
        assertFalse(heartbeat.isDead(2999))
        assertTrue(heartbeat.isDead(3000))
    }

    @Test
    fun receivedResetsDeadline() {
        val heartbeat = Heartbeat()
        heartbeat.onReceived(2500)
        assertFalse(heartbeat.isDead(5000))
        assertTrue(heartbeat.isDead(5500))
    }

    @Test
    fun pingsAfterInterval() {
        val heartbeat = Heartbeat()
        heartbeat.onSent(500)
        assertFalse(heartbeat.shouldPing(1499))
        assertTrue(heartbeat.shouldPing(1500))
    }

    @Test
    fun pongReturnsRttAndCountsAsReceived() {
        val heartbeat = Heartbeat()
        assertEquals(40, heartbeat.onPong(Packet.Pong(100), 140))
        assertFalse(heartbeat.isDead(3100))
        assertTrue(heartbeat.isDead(3140))
    }
}
