package com.thorcast.protocol

import kotlin.test.Test
import kotlin.test.assertEquals

class HandshakeTest {
    private val size = VideoSize(1920, 1080)

    @Test
    fun audioOffZeroesAudioFields() {
        val hello = Handshake.hello(size, false, "Thor")
        assertEquals(0, hello.audioChannels)
        assertEquals(0, hello.audioSampleRate)
    }

    @Test
    fun audioOnUsesStandardFormat() {
        val hello = Handshake.hello(size, true, "Thor")
        assertEquals(2, hello.audioChannels)
        assertEquals(48000, hello.audioSampleRate)
        assertEquals(ProtocolInfo.VERSION, hello.version)
        assertEquals(1920, hello.width)
        assertEquals(1080, hello.height)
        assertEquals("Thor", hello.deviceName)
    }

    @Test
    fun matchingHelloIsAccepted() {
        val ack = Handshake.answer(Handshake.hello(size, true, "Thor"), busy = false)
        assertEquals(Packet.HelloAck(true, ""), ack)
    }

    @Test
    fun versionMismatchIsRejected() {
        val hello = Handshake.hello(size, true, "Thor").copy(version = 2)
        assertEquals(Packet.HelloAck(false, "version"), Handshake.answer(hello, busy = false))
    }

    @Test
    fun busyIsRejected() {
        val ack = Handshake.answer(Handshake.hello(size, true, "Thor"), busy = true)
        assertEquals(Packet.HelloAck(false, "busy"), ack)
    }

    @Test
    fun zeroWidthIsRejected() {
        val hello = Handshake.hello(VideoSize(0, 1080), true, "Thor")
        assertEquals(Packet.HelloAck(false, "size"), Handshake.answer(hello, busy = false))
    }

    @Test
    fun zeroHeightIsRejected() {
        val hello = Handshake.hello(VideoSize(1920, 0), true, "Thor")
        assertEquals(Packet.HelloAck(false, "size"), Handshake.answer(hello, busy = false))
    }
}
