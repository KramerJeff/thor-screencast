package com.thorcast.protocol

import java.io.IOException

class ProtocolException(message: String) : IOException(message)

sealed interface Packet {

    data class Hello(
        val version: Int,
        val width: Int,
        val height: Int,
        val audioSampleRate: Int,
        val audioChannels: Int,
        val deviceName: String,
    ) : Packet

    data class HelloAck(val accepted: Boolean, val reason: String) : Packet

    class VideoConfig(val width: Int, val height: Int, val csd: ByteArray) : Packet {
        override fun equals(other: Any?): Boolean =
            other is VideoConfig && width == other.width && height == other.height && csd.contentEquals(other.csd)

        override fun hashCode(): Int = 31 * (31 * width + height) + csd.contentHashCode()

        override fun toString(): String = "VideoConfig(width=$width, height=$height, csd=${csd.size} bytes)"
    }

    class VideoFrame(val ptsUs: Long, val keyframe: Boolean, val data: ByteArray) : Packet {
        override fun equals(other: Any?): Boolean =
            other is VideoFrame && ptsUs == other.ptsUs && keyframe == other.keyframe && data.contentEquals(other.data)

        override fun hashCode(): Int = 31 * (31 * ptsUs.hashCode() + keyframe.hashCode()) + data.contentHashCode()

        override fun toString(): String = "VideoFrame(ptsUs=$ptsUs, keyframe=$keyframe, data=${data.size} bytes)"
    }

    class AudioChunk(val ptsUs: Long, val data: ByteArray) : Packet {
        override fun equals(other: Any?): Boolean =
            other is AudioChunk && ptsUs == other.ptsUs && data.contentEquals(other.data)

        override fun hashCode(): Int = 31 * ptsUs.hashCode() + data.contentHashCode()

        override fun toString(): String = "AudioChunk(ptsUs=$ptsUs, data=${data.size} bytes)"
    }

    data class Ping(val sentAtMs: Long) : Packet

    data class Pong(val sentAtMs: Long) : Packet

    object KeyframeRequest : Packet

    object Bye : Packet
}
