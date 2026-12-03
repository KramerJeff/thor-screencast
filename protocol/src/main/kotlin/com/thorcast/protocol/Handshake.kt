package com.thorcast.protocol

object Handshake {
    fun hello(size: VideoSize, audio: Boolean, deviceName: String): Packet.Hello = Packet.Hello(
        version = ProtocolInfo.VERSION,
        width = size.width,
        height = size.height,
        audioSampleRate = if (audio) 48000 else 0,
        audioChannels = if (audio) 2 else 0,
        deviceName = deviceName,
    )

    fun answer(hello: Packet.Hello, busy: Boolean): Packet.HelloAck = when {
        hello.version != ProtocolInfo.VERSION -> Packet.HelloAck(false, "version")
        busy -> Packet.HelloAck(false, "busy")
        hello.width <= 0 || hello.height <= 0 -> Packet.HelloAck(false, "size")
        else -> Packet.HelloAck(true, "")
    }
}
