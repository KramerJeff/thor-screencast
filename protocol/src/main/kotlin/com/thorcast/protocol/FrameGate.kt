package com.thorcast.protocol

enum class GateDecision { DECODE, DROP, DROP_AND_REQUEST_KEYFRAME }

class FrameGate(private val maxBacklog: Int = 3) {
    private var awaitingKeyframe = false

    @Synchronized
    fun onFrame(frame: Packet.VideoFrame, pendingInDecoder: Int): GateDecision {
        if (frame.keyframe) {
            awaitingKeyframe = false
            return GateDecision.DECODE
        }
        if (awaitingKeyframe) return GateDecision.DROP
        if (pendingInDecoder > maxBacklog) {
            awaitingKeyframe = true
            return GateDecision.DROP_AND_REQUEST_KEYFRAME
        }
        return GateDecision.DECODE
    }
}
