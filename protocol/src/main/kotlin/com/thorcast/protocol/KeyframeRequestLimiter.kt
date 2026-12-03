package com.thorcast.protocol

class KeyframeRequestLimiter(private val minIntervalMs: Long = 500) {
    private var lastMs = 0L
    private var any = false

    @Synchronized
    fun tryRequest(nowMs: Long): Boolean {
        if (any && nowMs - lastMs < minIntervalMs) return false
        any = true
        lastMs = nowMs
        return true
    }
}
