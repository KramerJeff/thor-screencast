package com.thorcast.protocol

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.InputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class PacketCodecTest {

    private fun encode(packet: Packet): ByteArray {
        val bytes = ByteArrayOutputStream()
        PacketCodec.write(DataOutputStream(bytes), packet)
        return bytes.toByteArray()
    }

    private fun decode(bytes: ByteArray): Packet =
        PacketCodec.read(DataInputStream(ByteArrayInputStream(bytes)))

    private fun header(type: Int, length: Int): ByteArray {
        val bytes = ByteArrayOutputStream()
        val out = DataOutputStream(bytes)
        out.writeByte(type)
        out.writeInt(length)
        return bytes.toByteArray()
    }

    private val samples: List<Packet> = listOf(
        Packet.Hello(1, 1920, 1080, 48000, 2, "Thor é中"),
        Packet.HelloAck(true, ""),
        Packet.HelloAck(false, "busy"),
        Packet.VideoConfig(1920, 1080, byteArrayOf(0, 0, 0, 1, 103, 66)),
        Packet.VideoFrame(123456789L, true, byteArrayOf(1, 2, 3, 4, 5)),
        Packet.VideoFrame(5L, false, ByteArray(0)),
        Packet.AudioChunk(987654321L, byteArrayOf(9, 8, 7)),
        Packet.Ping(1111L),
        Packet.Pong(2222L),
        Packet.KeyframeRequest,
        Packet.Bye,
    )

    @Test
    fun roundTripsEveryPacketType() {
        for (packet in samples) {
            assertEquals(packet, decode(encode(packet)))
        }
    }

    @Test
    fun rejectsUnknownType() {
        assertFailsWith<ProtocolException> {
            decode(byteArrayOf(0x7F, 0, 0, 0, 0))
        }
    }

    private class HeaderOnlyStream(private val header: ByteArray) : InputStream() {
        private var position = 0

        override fun read(): Int {
            if (position >= header.size) throw AssertionError("read past header")
            return header[position++].toInt() and 0xFF
        }
    }

    private val maxPayload = 8 * 1024 * 1024

    @Test
    fun rejectsOversizedLengthWithoutReadingBody() {
        val pingType = encode(Packet.Ping(1L))[0].toInt()
        val stream = HeaderOnlyStream(header(pingType, maxPayload + 1))
        assertFailsWith<ProtocolException> { PacketCodec.read(DataInputStream(stream)) }
    }

    @Test
    fun acceptsLengthExactlyAtLimit() {
        val frameType = encode(Packet.VideoFrame(1L, false, ByteArray(0)))[0].toInt()
        val truncated = header(frameType, maxPayload) + ByteArray(10)
        val failure = assertFailsWith<ProtocolException> { decode(truncated) }
        assertEquals("Stream ended inside packet body", failure.message)
    }

    @Test
    fun roundTripsMaximumSizeFrame() {
        val frame = Packet.VideoFrame(7L, true, ByteArray(maxPayload - 9) { it.toByte() })
        assertEquals(frame, decode(encode(frame)))
    }

    @Test
    fun rejectsHeaderCutMidway() {
        val pingType = encode(Packet.Ping(1L))[0]
        assertFailsWith<ProtocolException> { decode(byteArrayOf(pingType, 0, 0)) }
    }

    @Test
    fun rejectsTooShortBody() {
        val pingType = encode(Packet.Ping(1L))[0].toInt()
        assertFailsWith<ProtocolException> { decode(header(pingType, 3) + ByteArray(3)) }
    }

    @Test
    fun rejectsTrailingBytes() {
        val pingType = encode(Packet.Ping(1L))[0].toInt()
        assertFailsWith<ProtocolException> { decode(header(pingType, 9) + ByteArray(9)) }
    }

    @Test
    fun rejectsStringLengthLargerThanBody() {
        val ackType = encode(Packet.HelloAck(true, ""))[0].toInt()
        val body = ByteArrayOutputStream()
        DataOutputStream(body).apply {
            writeBoolean(true)
            writeInt(100)
        }
        val bodyBytes = body.toByteArray()
        assertFailsWith<ProtocolException> {
            decode(header(ackType, bodyBytes.size) + bodyBytes)
        }
    }

    @Test
    fun writeRejectsOversizedBodyAndWritesNothing() {
        val sink = ByteArrayOutputStream()
        val frame = Packet.VideoFrame(1L, false, ByteArray(maxPayload))
        assertFailsWith<ProtocolException> { PacketCodec.write(DataOutputStream(sink), frame) }
        assertEquals(0, sink.size())
    }

    @Test
    fun rejectsNegativeLength() {
        val valid = encode(Packet.Ping(1L))
        val bytes = header(valid[0].toInt(), -1)
        assertFailsWith<ProtocolException> { decode(bytes) }
    }

    @Test
    fun rejectsTruncatedBody() {
        val valid = encode(Packet.Ping(1L))
        val bytes = header(valid[0].toInt(), 100) + ByteArray(10)
        assertFailsWith<ProtocolException> { decode(bytes) }
    }

    @Test
    fun cleanEofBeforeHeaderIsEof() {
        assertFailsWith<EOFException> { decode(ByteArray(0)) }
    }

    @Test
    fun rejectsGarbage() {
        val garbage = "GET / HTTP/1.1\r\nHost: example.com\r\nAccept: */*\r\nX: yyyyyyyyyyyyy\r\n"
            .toByteArray(Charsets.US_ASCII)
            .copyOf(64)
        assertFailsWith<ProtocolException> { decode(garbage) }
    }
}
