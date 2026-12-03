package com.thorcast.protocol

sealed interface ReceiverState {
    object Waiting : ReceiverState

    data class Streaming(val peer: String, val hello: Packet.Hello) : ReceiverState
}

class ReceiverSession {
    @Volatile
    var state: ReceiverState = ReceiverState.Waiting
        private set

    @Synchronized
    fun onHello(peer: String, hello: Packet.Hello): Packet.HelloAck {
        val ack = Handshake.answer(hello, busy = state is ReceiverState.Streaming)
        if (ack.accepted) state = ReceiverState.Streaming(peer, hello)
        return ack
    }

    @Synchronized
    fun onEnded(peer: String) {
        val current = state
        if (current is ReceiverState.Streaming && current.peer == peer) state = ReceiverState.Waiting
    }
}
