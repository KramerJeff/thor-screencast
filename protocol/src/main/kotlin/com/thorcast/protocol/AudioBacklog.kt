package com.thorcast.protocol

class AudioBacklog(private val maxMs: Int = 100, private val bytesPerMs: Int = 192) {
    fun shouldDrop(queuedBytes: Int): Boolean = queuedBytes > maxMs * bytesPerMs
}
