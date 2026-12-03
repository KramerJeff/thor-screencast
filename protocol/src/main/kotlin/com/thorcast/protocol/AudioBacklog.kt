package com.thorcast.protocol

class AudioBacklog(
    private val maxMs: Int = 100,
    private val bytesPerMs: Int = 192,
    private val lowWaterMs: Int = 40,
) {
    private var dropping = false

    @Synchronized
    fun shouldDrop(queuedBytes: Int): Boolean {
        if (dropping) {
            if (queuedBytes <= lowWaterMs * bytesPerMs) dropping = false
        } else if (queuedBytes > maxMs * bytesPerMs) {
            dropping = true
        }
        return dropping
    }
}
