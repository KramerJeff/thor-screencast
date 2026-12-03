package com.thorcast.protocol

import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

class SendQueue(
    private val maxVideoFrames: Int = 3,
    maxAudioMs: Int = 100,
    bytesPerMs: Int = 192,
) {
    private val audioBacklog = AudioBacklog(maxAudioMs, bytesPerMs, maxAudioMs)
    private val lock = ReentrantLock()
    private val available = lock.newCondition()
    private val control = ArrayDeque<Packet>()
    private val media = ArrayDeque<Packet>()
    private var videoCount = 0
    private var audioBytes = 0
    private var awaitingKeyframe = false
    private var closed = false
    private var keyframeNeeded = false

    val needsKeyframe: Boolean
        get() = lock.withLock { keyframeNeeded }

    fun clearKeyframeNeed() {
        lock.withLock { keyframeNeeded = false }
    }

    fun offer(packet: Packet): Boolean = lock.withLock {
        if (closed) return@withLock false
        val accepted = when (packet) {
            is Packet.VideoFrame -> offerVideo(packet)
            is Packet.AudioChunk -> offerAudio(packet)
            else -> {
                control.addLast(packet)
                true
            }
        }
        if (accepted) available.signal()
        accepted
    }

    fun take(timeoutMs: Long): Packet? {
        lock.lock()
        try {
            var remaining = TimeUnit.MILLISECONDS.toNanos(timeoutMs)
            while (true) {
                if (closed) return null
                val next = pollNext()
                if (next != null) return next
                if (remaining <= 0) return null
                remaining = available.awaitNanos(remaining)
            }
        } finally {
            lock.unlock()
        }
    }

    fun close() {
        lock.withLock {
            closed = true
            available.signalAll()
        }
    }

    private fun pollNext(): Packet? {
        if (control.isNotEmpty()) return control.removeFirst()
        if (media.isEmpty()) return null
        val packet = media.removeFirst()
        when (packet) {
            is Packet.VideoFrame -> videoCount--
            is Packet.AudioChunk -> audioBytes -= packet.data.size
            else -> Unit
        }
        return packet
    }

    private fun offerVideo(frame: Packet.VideoFrame): Boolean {
        if (!frame.keyframe && awaitingKeyframe) return false
        if (videoCount + 1 > maxVideoFrames) {
            dropAllVideo()
            if (!frame.keyframe) {
                keyframeNeeded = true
                awaitingKeyframe = true
                return false
            }
        }
        if (frame.keyframe) awaitingKeyframe = false
        media.addLast(frame)
        videoCount++
        return true
    }

    private fun offerAudio(chunk: Packet.AudioChunk): Boolean {
        media.addLast(chunk)
        audioBytes += chunk.data.size
        val iterator = media.iterator()
        while (audioBacklog.shouldDrop(audioBytes) && iterator.hasNext()) {
            val candidate = iterator.next()
            if (candidate is Packet.AudioChunk) {
                audioBytes -= candidate.data.size
                iterator.remove()
            }
        }
        return true
    }

    private fun dropAllVideo() {
        media.removeAll { it is Packet.VideoFrame }
        videoCount = 0
    }
}
