package com.thorcast.protocol

class RenderPolicy(private val maxPending: Int = 1, private val maxConsecutiveSkips: Int = 3) {
    private var consecutiveSkips = 0

    var skipped = 0
        private set

    fun shouldRender(pendingAfterRelease: Int, newerOutputReady: Boolean): Boolean {
        val behind = newerOutputReady || pendingAfterRelease > maxPending
        if (behind && consecutiveSkips < maxConsecutiveSkips) {
            consecutiveSkips++
            skipped++
            return false
        }
        consecutiveSkips = 0
        return true
    }
}
