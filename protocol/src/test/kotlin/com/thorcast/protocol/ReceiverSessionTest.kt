package com.thorcast.protocol

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ReceiverSessionTest {
    private val hello = Handshake.hello(VideoSize(1920, 1080), true, "Thor")

    @Test
    fun startsWaiting() {
        assertEquals(ReceiverState.Waiting, ReceiverSession().state)
    }

    @Test
    fun firstHelloIsAcceptedAndStreams() {
        val session = ReceiverSession()
        assertEquals(Packet.HelloAck(true, ""), session.onHello("a", hello))
        assertEquals(ReceiverState.Streaming("a", hello), session.state)
    }

    @Test
    fun secondPeerIsRejectedBusyAndStreamKept() {
        val session = ReceiverSession()
        session.onHello("a", hello)
        assertEquals(Packet.HelloAck(false, "busy"), session.onHello("b", hello))
        assertEquals(ReceiverState.Streaming("a", hello), session.state)
    }

    @Test
    fun sameSenderReconnectingIsRejectedBusy() {
        val session = ReceiverSession()
        session.onHello("a", hello)
        assertEquals(Packet.HelloAck(false, "busy"), session.onHello("a", hello))
        assertTrue(session.state is ReceiverState.Streaming)
    }

    @Test
    fun endedFromOtherPeerIsIgnored() {
        val session = ReceiverSession()
        session.onHello("a", hello)
        session.onEnded("b")
        assertEquals(ReceiverState.Streaming("a", hello), session.state)
    }

    @Test
    fun endedFromCurrentPeerReturnsToWaitingAndAcceptsNew() {
        val session = ReceiverSession()
        session.onHello("a", hello)
        session.onEnded("a")
        assertEquals(ReceiverState.Waiting, session.state)
        assertEquals(Packet.HelloAck(true, ""), session.onHello("b", hello))
        assertEquals(ReceiverState.Streaming("b", hello), session.state)
    }

    @Test
    fun rejectedHelloWhileWaitingStaysWaiting() {
        val session = ReceiverSession()
        val bad = hello.copy(version = 2)
        assertEquals(Packet.HelloAck(false, "version"), session.onHello("a", bad))
        assertEquals(ReceiverState.Waiting, session.state)
    }
}
