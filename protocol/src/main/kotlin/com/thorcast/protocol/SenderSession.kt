package com.thorcast.protocol

enum class StopReason {
    USER,
    REJECTED_BUSY,
    REJECTED_VERSION,
    CONNECTION_LOST,
    CAPTURE_STOPPED,
    CODEC_ERROR,
    PERMISSION_DENIED,
}

sealed interface SenderState {
    object Idle : SenderState

    data class Connecting(val endpoint: Endpoint) : SenderState

    data class Streaming(val endpoint: Endpoint, val rttMs: Long) : SenderState

    data class Stopped(val reason: StopReason) : SenderState
}

class SenderSession {
    var state: SenderState = SenderState.Idle
        private set

    fun connect(endpoint: Endpoint) {
        state = SenderState.Connecting(endpoint)
    }

    fun onAck(ack: Packet.HelloAck) {
        val current = state as? SenderState.Connecting ?: return
        state = if (ack.accepted) {
            SenderState.Streaming(current.endpoint, 0)
        } else {
            SenderState.Stopped(
                when (ack.reason) {
                    "busy" -> StopReason.REJECTED_BUSY
                    "version" -> StopReason.REJECTED_VERSION
                    else -> StopReason.CODEC_ERROR
                }
            )
        }
    }

    fun onRtt(ms: Long) {
        val current = state as? SenderState.Streaming ?: return
        state = current.copy(rttMs = ms)
    }

    fun stop(reason: StopReason) {
        state = SenderState.Stopped(reason)
    }
}
