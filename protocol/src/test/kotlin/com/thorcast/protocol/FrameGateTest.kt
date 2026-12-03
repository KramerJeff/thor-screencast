package com.thorcast.protocol

import kotlin.test.Test
import kotlin.test.assertEquals

class FrameGateTest {
    private fun frame(key: Boolean) = Packet.VideoFrame(0, key, ByteArray(1))

    private fun steady(gate: FrameGate, pending: Int, count: Int = 70) {
        repeat(count) { gate.onFrame(frame(false), pending) }
    }

    @Test
    fun decodesWhenDecoderIsIdle() {
        assertEquals(GateDecision.DECODE, FrameGate().onFrame(frame(false), 0))
    }

    @Test
    fun steadyPendingAtBaselineDecodes() {
        val gate = FrameGate()
        steady(gate, 5)
        assertEquals(GateDecision.DECODE, gate.onFrame(frame(false), 5))
    }

    @Test
    fun suddenJumpAboveBaselineDrops() {
        val gate = FrameGate()
        steady(gate, 5)
        assertEquals(GateDecision.DROP_AND_REQUEST_KEYFRAME, gate.onFrame(frame(false), 12))
    }

    @Test
    fun dropsUntilKeyframeAfterBacklog() {
        val gate = FrameGate()
        steady(gate, 0)
        assertEquals(GateDecision.DROP_AND_REQUEST_KEYFRAME, gate.onFrame(frame(false), 7))
        assertEquals(GateDecision.DROP, gate.onFrame(frame(false), 0))
        assertEquals(GateDecision.DECODE, gate.onFrame(frame(true), 0))
        assertEquals(GateDecision.DECODE, gate.onFrame(frame(false), 0))
    }

    @Test
    fun backlogAtLimitStillDecodes() {
        val gate = FrameGate()
        steady(gate, 0)
        assertEquals(GateDecision.DECODE, gate.onFrame(frame(false), 6))
    }

    @Test
    fun keyframeAlwaysDecodesEvenWithBacklog() {
        val gate = FrameGate()
        steady(gate, 0)
        assertEquals(GateDecision.DECODE, gate.onFrame(frame(true), 10))
    }

    @Test
    fun requestsKeyframeOnlyOncePerDropRun() {
        val gate = FrameGate()
        steady(gate, 0)
        assertEquals(GateDecision.DROP_AND_REQUEST_KEYFRAME, gate.onFrame(frame(false), 8))
        assertEquals(GateDecision.DROP, gate.onFrame(frame(false), 9))
    }

    @Test
    fun baselineForgetsOldLowValues() {
        val gate = FrameGate()
        steady(gate, 0, 10)
        steady(gate, 5, 70)
        assertEquals(GateDecision.DECODE, gate.onFrame(frame(false), 5))
    }
}
