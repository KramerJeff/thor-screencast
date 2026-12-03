package com.thorcast.protocol

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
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

    @Test
    fun concurrentHellosAcceptExactlyOne() {
        val session = ReceiverSession()
        val threads = 32
        val pool = Executors.newFixedThreadPool(threads)
        val ready = CountDownLatch(threads)
        val go = CountDownLatch(1)
        val futures = (0 until threads).map { index ->
            pool.submit<Packet.HelloAck> {
                ready.countDown()
                go.await()
                session.onHello("peer$index", hello)
            }
        }
        ready.await()
        go.countDown()
        val acks = futures.map { it.get(10, TimeUnit.SECONDS) }
        pool.shutdown()
        assertEquals(1, acks.count { it.accepted })
        assertEquals(threads - 1, acks.count { !it.accepted && it.reason == "busy" })
    }
}
