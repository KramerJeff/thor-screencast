package com.thorcast.protocol

import kotlin.test.Test
import kotlin.test.assertEquals

class SenderSessionTest {
    private val endpoint = Endpoint("192.168.1.20")

    private fun streaming(): SenderSession {
        val session = SenderSession()
        session.connect(endpoint)
        session.onAck(Packet.HelloAck(true, ""))
        return session
    }

    @Test
    fun startsIdle() {
        assertEquals(SenderState.Idle, SenderSession().state)
    }

    @Test
    fun connectMovesToConnecting() {
        val session = SenderSession()
        session.connect(endpoint)
        assertEquals(SenderState.Connecting(endpoint), session.state)
    }

    @Test
    fun acceptedAckStreamsWithZeroRtt() {
        assertEquals(SenderState.Streaming(endpoint, 0), streaming().state)
    }

    @Test
    fun rttUpdatesWhileStreaming() {
        val session = streaming()
        session.onRtt(35)
        assertEquals(SenderState.Streaming(endpoint, 35), session.state)
    }

    @Test
    fun busyAckStops() {
        val session = SenderSession()
        session.connect(endpoint)
        session.onAck(Packet.HelloAck(false, "busy"))
        assertEquals(SenderState.Stopped(StopReason.REJECTED_BUSY), session.state)
    }

    @Test
    fun versionAckStops() {
        val session = SenderSession()
        session.connect(endpoint)
        session.onAck(Packet.HelloAck(false, "version"))
        assertEquals(SenderState.Stopped(StopReason.REJECTED_VERSION), session.state)
    }

    @Test
    fun sizeAckIsCodecError() {
        val session = SenderSession()
        session.connect(endpoint)
        session.onAck(Packet.HelloAck(false, "size"))
        assertEquals(SenderState.Stopped(StopReason.CODEC_ERROR), session.state)
    }

    @Test
    fun ackWhenNotConnectingIsIgnored() {
        val session = streaming()
        session.onAck(Packet.HelloAck(false, "busy"))
        assertEquals(SenderState.Streaming(endpoint, 0), session.state)
    }

    @Test
    fun captureStoppedFromStreaming() {
        val session = streaming()
        session.stop(StopReason.CAPTURE_STOPPED)
        assertEquals(SenderState.Stopped(StopReason.CAPTURE_STOPPED), session.state)
    }

    @Test
    fun connectionLostFromStreaming() {
        val session = streaming()
        session.stop(StopReason.CONNECTION_LOST)
        assertEquals(SenderState.Stopped(StopReason.CONNECTION_LOST), session.state)
    }

    @Test
    fun rttWhileStoppedChangesNothing() {
        val session = streaming()
        session.stop(StopReason.USER)
        session.onRtt(50)
        assertEquals(SenderState.Stopped(StopReason.USER), session.state)
    }

    @Test
    fun connectFromStoppedReconnects() {
        val session = streaming()
        session.stop(StopReason.USER)
        session.connect(endpoint)
        assertEquals(SenderState.Connecting(endpoint), session.state)
    }

    @Test
    fun ackAndRttAfterConnectionLostLeaveStopped() {
        val session = streaming()
        session.stop(StopReason.CONNECTION_LOST)
        session.onAck(Packet.HelloAck(true, ""))
        session.onRtt(10)
        assertEquals(SenderState.Stopped(StopReason.CONNECTION_LOST), session.state)
    }

    @Test
    fun stopWhileStoppedKeepsFirstReason() {
        val session = SenderSession()
        session.connect(endpoint)
        session.onAck(Packet.HelloAck(false, "busy"))
        session.stop(StopReason.CONNECTION_LOST)
        assertEquals(SenderState.Stopped(StopReason.REJECTED_BUSY), session.state)
    }
}
