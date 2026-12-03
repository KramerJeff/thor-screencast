package com.thorcast.protocol

class SettleGate(private val settleMs: Long = 1500) {
    fun remainingMs(startedAtMs: Long, nowMs: Long): Long =
        (settleMs - (nowMs - startedAtMs)).coerceIn(0, settleMs)
}
