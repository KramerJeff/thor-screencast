package com.thorcast.protocol

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.IOException

object PacketCodec {

    const val MAX_PAYLOAD = 8 * 1024 * 1024

    private const val TYPE_HELLO = 1
    private const val TYPE_HELLO_ACK = 2
    private const val TYPE_VIDEO_CONFIG = 3
    private const val TYPE_VIDEO_FRAME = 4
    private const val TYPE_AUDIO_CHUNK = 5
    private const val TYPE_PING = 6
    private const val TYPE_PONG = 7
    private const val TYPE_KEYFRAME_REQUEST = 8
    private const val TYPE_BYE = 9

    fun write(out: DataOutputStream, packet: Packet) {
        val body = ByteArrayOutputStream()
        val bodyOut = DataOutputStream(body)
        val type = when (packet) {
            is Packet.Hello -> {
                bodyOut.writeInt(packet.version)
                bodyOut.writeInt(packet.width)
                bodyOut.writeInt(packet.height)
                bodyOut.writeInt(packet.audioSampleRate)
                bodyOut.writeInt(packet.audioChannels)
                writeString(bodyOut, packet.deviceName)
                TYPE_HELLO
            }
            is Packet.HelloAck -> {
                bodyOut.writeBoolean(packet.accepted)
                writeString(bodyOut, packet.reason)
                TYPE_HELLO_ACK
            }
            is Packet.VideoConfig -> {
                bodyOut.writeInt(packet.width)
                bodyOut.writeInt(packet.height)
                bodyOut.write(packet.csd)
                TYPE_VIDEO_CONFIG
            }
            is Packet.VideoFrame -> {
                bodyOut.writeLong(packet.ptsUs)
                bodyOut.writeBoolean(packet.keyframe)
                bodyOut.write(packet.data)
                TYPE_VIDEO_FRAME
            }
            is Packet.AudioChunk -> {
                bodyOut.writeLong(packet.ptsUs)
                bodyOut.write(packet.data)
                TYPE_AUDIO_CHUNK
            }
            is Packet.Ping -> {
                bodyOut.writeLong(packet.sentAtMs)
                TYPE_PING
            }
            is Packet.Pong -> {
                bodyOut.writeLong(packet.sentAtMs)
                TYPE_PONG
            }
            Packet.KeyframeRequest -> TYPE_KEYFRAME_REQUEST
            Packet.Bye -> TYPE_BYE
        }
        if (body.size() > MAX_PAYLOAD) {
            throw ProtocolException("Packet body too large: ${body.size()}")
        }
        out.writeByte(type)
        out.writeInt(body.size())
        body.writeTo(out)
        out.flush()
    }

    fun read(input: DataInputStream): Packet {
        val first = input.read()
        if (first < 0) throw EOFException("End of stream before packet header")
        val length = try {
            input.readInt()
        } catch (e: EOFException) {
            throw ProtocolException("Stream ended inside packet header")
        }
        if (first !in TYPE_HELLO..TYPE_BYE) throw ProtocolException("Unknown packet type: $first")
        if (length < 0 || length > MAX_PAYLOAD) throw ProtocolException("Invalid packet length: $length")
        val body = ByteArray(length)
        try {
            input.readFully(body)
        } catch (e: EOFException) {
            throw ProtocolException("Stream ended inside packet body")
        }
        return try {
            decodeBody(first, DataInputStream(ByteArrayInputStream(body)), length)
        } catch (e: ProtocolException) {
            throw e
        } catch (e: IOException) {
            throw ProtocolException("Malformed packet body: ${e.message}")
        }
    }

    private fun decodeBody(type: Int, body: DataInputStream, length: Int): Packet {
        val packet = when (type) {
            TYPE_HELLO -> Packet.Hello(
                version = body.readInt(),
                width = body.readInt(),
                height = body.readInt(),
                audioSampleRate = body.readInt(),
                audioChannels = body.readInt(),
                deviceName = readString(body, length),
            )
            TYPE_HELLO_ACK -> Packet.HelloAck(body.readBoolean(), readString(body, length))
            TYPE_VIDEO_CONFIG -> {
                val width = body.readInt()
                val height = body.readInt()
                Packet.VideoConfig(width, height, body.readBytes())
            }
            TYPE_VIDEO_FRAME -> {
                val ptsUs = body.readLong()
                val keyframe = body.readBoolean()
                Packet.VideoFrame(ptsUs, keyframe, body.readBytes())
            }
            TYPE_AUDIO_CHUNK -> {
                val ptsUs = body.readLong()
                Packet.AudioChunk(ptsUs, body.readBytes())
            }
            TYPE_PING -> Packet.Ping(body.readLong())
            TYPE_PONG -> Packet.Pong(body.readLong())
            TYPE_KEYFRAME_REQUEST -> Packet.KeyframeRequest
            TYPE_BYE -> Packet.Bye
            else -> throw ProtocolException("Unknown packet type: $type")
        }
        if (body.available() != 0) throw ProtocolException("Trailing bytes in packet body")
        return packet
    }

    private fun writeString(out: DataOutputStream, value: String) {
        val bytes = value.toByteArray(Charsets.UTF_8)
        out.writeInt(bytes.size)
        out.write(bytes)
    }

    private fun readString(input: DataInputStream, bodyLength: Int): String {
        val size = input.readInt()
        if (size < 0 || size > bodyLength) throw ProtocolException("Invalid string length: $size")
        val bytes = ByteArray(size)
        input.readFully(bytes)
        return String(bytes, Charsets.UTF_8)
    }
}
