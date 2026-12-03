package com.thorcast.protocol

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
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

    @Test
    fun rejectsOversizedLength() {
        val valid = encode(Packet.Ping(1L))
        val bytes = header(valid[0].toInt(), 8 * 1024 * 1024 + 1)
        assertFailsWith<ProtocolException> { decode(bytes) }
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
