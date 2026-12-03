package com.thorcast.protocol

enum class GateDecision { DECODE, DROP, DROP_AND_REQUEST_KEYFRAME }

class FrameGate(private val maxBacklog: Int = 6, private val window: Int = 60) {
    private var awaitingKeyframe = false
    private val recent = IntArray(window)
    private var filled = 0
    private var next = 0

    @Synchronized
    fun onFrame(frame: Packet.VideoFrame, pendingInDecoder: Int): GateDecision {
        recent[next] = pendingInDecoder
        next = (next + 1) % window
        if (filled < window) filled++
        var baseline = Int.MAX_VALUE
        for (i in 0 until filled) if (recent[i] < baseline) baseline = recent[i]
        if (frame.keyframe) {
            awaitingKeyframe = false
            return GateDecision.DECODE
        }
        if (awaitingKeyframe) return GateDecision.DROP
        if (pendingInDecoder - baseline > maxBacklog) {
            awaitingKeyframe = true
            return GateDecision.DROP_AND_REQUEST_KEYFRAME
        }
        return GateDecision.DECODE
    }
}
