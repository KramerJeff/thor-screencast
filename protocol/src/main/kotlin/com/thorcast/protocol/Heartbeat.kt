package com.thorcast.protocol

class Heartbeat(private val timeoutMs: Long = 3000, private val intervalMs: Long = 1000) {
    private var lastSentMs = 0L
    private var lastReceivedMs = 0L

    fun onSent(nowMs: Long) {
        lastSentMs = nowMs
    }

    fun onReceived(nowMs: Long) {
        lastReceivedMs = nowMs
    }

    fun shouldPing(nowMs: Long): Boolean = nowMs - lastSentMs >= intervalMs

    fun isDead(nowMs: Long): Boolean = nowMs - lastReceivedMs >= timeoutMs

    fun onPong(pong: Packet.Pong, nowMs: Long): Long {
        onReceived(nowMs)
        return nowMs - pong.sentAtMs
    }
}
