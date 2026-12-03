package com.thorcast.protocol

import kotlin.test.Test
import kotlin.test.assertEquals

class FrameGateTest {
    private fun frame(key: Boolean) = Packet.VideoFrame(0, key, ByteArray(1))

    @Test
    fun decodesWhenDecoderIsIdle() {
        assertEquals(GateDecision.DECODE, FrameGate().onFrame(frame(false), 0))
    }

    @Test
    fun dropsUntilKeyframeAfterBacklog() {
        val gate = FrameGate()
        assertEquals(GateDecision.DROP_AND_REQUEST_KEYFRAME, gate.onFrame(frame(false), 4))
        assertEquals(GateDecision.DROP, gate.onFrame(frame(false), 0))
        assertEquals(GateDecision.DECODE, gate.onFrame(frame(true), 0))
        assertEquals(GateDecision.DECODE, gate.onFrame(frame(false), 0))
    }

    @Test
    fun backlogAtLimitStillDecodes() {
        assertEquals(GateDecision.DECODE, FrameGate().onFrame(frame(false), 3))
    }

    @Test
    fun keyframeAlwaysDecodesEvenWithBacklog() {
        assertEquals(GateDecision.DECODE, FrameGate().onFrame(frame(true), 10))
    }

    @Test
    fun requestsKeyframeOnlyOncePerDropRun() {
        val gate = FrameGate()
        assertEquals(GateDecision.DROP_AND_REQUEST_KEYFRAME, gate.onFrame(frame(false), 5))
        assertEquals(GateDecision.DROP, gate.onFrame(frame(false), 9))
    }
}
