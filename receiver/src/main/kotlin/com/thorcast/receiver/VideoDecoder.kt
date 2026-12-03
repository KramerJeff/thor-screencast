package com.thorcast.receiver

import android.media.MediaCodec
import android.media.MediaFormat
import android.os.Build
import android.util.Log
import android.view.Surface
import com.thorcast.protocol.CodecFormats
import com.thorcast.protocol.FrameGate
import com.thorcast.protocol.GateDecision
import com.thorcast.protocol.LatencyStats
import com.thorcast.protocol.Packet
import com.thorcast.protocol.RenderPolicy
import java.nio.ByteBuffer
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class VideoDecoder(
    private val surface: Surface,
    private val onKeyframeNeeded: () -> Unit,
    private val onError: (Exception) -> Unit,
) {

    private class Instance(val codec: MediaCodec) {
        @Volatile var running = true
        val queued = AtomicInteger()
        val released = AtomicInteger()
        var thread: Thread? = null
        val inputTimes = object : LinkedHashMap<Long, Long>() {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, Long>?): Boolean =
                size > MAX_TRACKED
        }
        @Volatile var formatLogged = false
        val policy = RenderPolicy()
    }

    private val lock = Any()
    private var instance: Instance? = null
    private var gate = FrameGate()
    private var awaitingKeyframe = false
    private val recvGapStats = LatencyStats("recvGap")
    private val decodeStats = LatencyStats("decode")
    private val pendingStats = LatencyStats("pending")
    private val skippedSinceLog = AtomicInteger()
    private var lastArrivalNs = 0L
    private var statsTimer: ScheduledExecutorService? = null

    fun configure(config: Packet.VideoConfig) {
        synchronized(lock) {
            releaseLocked()
            gate = FrameGate()
            awaitingKeyframe = true
            val vendorKeys = CodecFormats.decoderKeys(Build.VERSION.SDK_INT)
            var usedVendorKeys = true
            val codec = try {
                create(config, vendorKeys)
            } catch (e: Exception) {
                Log.w(TAG, "Configure with vendor keys failed, retrying", e)
                usedVendorKeys = false
                create(config, vendorKeys - VENDOR_KEYS)
            }
            Log.i(TAG, "decoder codec=${codec.name} vendorLowLatencyKeys=$usedVendorKeys retryWithoutThem=${!usedVendorKeys}")
            lastArrivalNs = 0L
            startStatsTimer()
            val created = Instance(codec)
            created.thread = Thread({ drain(created) }, "video-drain").also { it.start() }
            instance = created
        }
    }

    fun queue(frame: Packet.VideoFrame) {
        synchronized(lock) {
            val current = instance ?: return
            val arrivalNs = System.nanoTime()
            if (lastArrivalNs != 0L) recvGapStats.record((arrivalNs - lastArrivalNs) / 1_000_000.0)
            lastArrivalNs = arrivalNs
            if (awaitingKeyframe) {
                if (!frame.keyframe) return
                awaitingKeyframe = false
            }
            val pending = current.queued.get() - current.released.get()
            val decision = gate.onFrame(frame, pending)
            pendingStats.record(pending.toDouble())
            when (decision) {
                GateDecision.DROP -> return
                GateDecision.DROP_AND_REQUEST_KEYFRAME -> {
                    onKeyframeNeeded()
                    return
                }
                GateDecision.DECODE -> Unit
            }
            val codec = current.codec
            val index = codec.dequeueInputBuffer(INPUT_TIMEOUT_US)
            if (index < 0) {
                awaitingKeyframe = true
                onKeyframeNeeded()
                return
            }
            val buffer: ByteBuffer = codec.getInputBuffer(index) ?: run {
                codec.queueInputBuffer(index, 0, 0, 0, 0)
                return
            }
            if (frame.data.size > buffer.capacity()) {
                codec.queueInputBuffer(index, 0, 0, 0, 0)
                awaitingKeyframe = true
                onKeyframeNeeded()
                return
            }
            buffer.clear()
            buffer.put(frame.data)
            val flags = if (frame.keyframe) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
            synchronized(current.inputTimes) { current.inputTimes[frame.ptsUs] = System.nanoTime() }
            codec.queueInputBuffer(index, 0, frame.data.size, frame.ptsUs, flags)
            current.queued.incrementAndGet()
        }
    }

    fun release() {
        synchronized(lock) {
            statsTimer?.shutdownNow()
            statsTimer = null
            releaseLocked()
        }
    }

    private fun startStatsTimer() {
        if (statsTimer != null) return
        val timer = Executors.newSingleThreadScheduledExecutor { Thread(it, "decoder-stats").apply { isDaemon = true } }
        statsTimer = timer
        timer.scheduleWithFixedDelay({
            recvGapStats.drain()?.let { Log.i(TAG, it) }
            decodeStats.drain()?.let { Log.i(TAG, it) }
            pendingStats.drain()?.let { Log.i(TAG, it) }
            Log.i(TAG, "render skipped=${skippedSinceLog.getAndSet(0)}")
        }, STATS_INTERVAL_S, STATS_INTERVAL_S, TimeUnit.SECONDS)
    }

    private fun create(config: Packet.VideoConfig, keys: Map<String, Int>): MediaCodec {
        val format = MediaFormat.createVideoFormat(CodecFormats.MIME, config.width, config.height)
        format.setByteBuffer("csd-0", ByteBuffer.wrap(config.csd))
        format.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, MAX_INPUT_SIZE)
        keys.forEach { (key, value) -> format.setInteger(key, value) }
        val codec = MediaCodec.createDecoderByType(CodecFormats.MIME)
        try {
            codec.configure(format, surface, null, 0)
            codec.start()
        } catch (e: Exception) {
            try {
                codec.release()
            } catch (ignored: Exception) {
                Log.d(TAG, "release after failed configure", ignored)
            }
            throw e
        }
        return codec
    }

    private fun releaseLocked() {
        val current = instance ?: return
        instance = null
        current.running = false
        current.thread?.let {
            try {
                it.join(JOIN_TIMEOUT_MS)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
        try {
            current.codec.stop()
        } catch (e: Exception) {
            Log.d(TAG, "stop failed", e)
        }
        try {
            current.codec.release()
        } catch (e: Exception) {
            Log.d(TAG, "release failed", e)
        }
    }

    private fun drain(current: Instance) {
        val info = MediaCodec.BufferInfo()
        val peekInfo = MediaCodec.BufferInfo()
        try {
            while (current.running) {
                val index = current.codec.dequeueOutputBuffer(info, OUTPUT_TIMEOUT_US)
                if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) logFormatOnce(current)
                if (index < 0) continue
                var currentIndex = index
                var currentPtsUs = info.presentationTimeUs
                while (true) {
                    val peek = current.codec.dequeueOutputBuffer(peekInfo, 0)
                    if (peek == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        logFormatOnce(current)
                        continue
                    }
                    if (peek < 0) break
                    finish(current, currentIndex, currentPtsUs, true)
                    currentIndex = peek
                    currentPtsUs = peekInfo.presentationTimeUs
                }
                finish(current, currentIndex, currentPtsUs, false)
            }
        } catch (e: Exception) {
            if (current.running) {
                Log.w(TAG, "Decoder output failed", e)
                onError(e)
            }
        }
    }

    private fun logFormatOnce(current: Instance) {
        if (current.formatLogged) return
        current.formatLogged = true
        Log.i(TAG, "decoder outputFormat=${current.codec.outputFormat}")
    }

    private fun finish(current: Instance, index: Int, ptsUs: Long, newerReady: Boolean) {
        val outNs = System.nanoTime()
        val inNs = synchronized(current.inputTimes) { current.inputTimes.remove(ptsUs) }
        if (inNs != null) decodeStats.record((outNs - inNs) / 1_000_000.0)
        val pendingAfterRelease = current.queued.get() - current.released.get() - 1
        val render = current.policy.shouldRender(pendingAfterRelease, newerReady)
        if (!render) skippedSinceLog.incrementAndGet()
        current.codec.releaseOutputBuffer(index, render)
        current.released.incrementAndGet()
    }

    private companion object {
        const val TAG = "ThorCast"
        const val MAX_INPUT_SIZE = 2 * 1024 * 1024
        const val INPUT_TIMEOUT_US = 10_000L
        const val OUTPUT_TIMEOUT_US = 10_000L
        const val JOIN_TIMEOUT_MS = 500L
        const val STATS_INTERVAL_S = 2L
        const val MAX_TRACKED = 64
        val VENDOR_KEYS = setOf("vdec-lowlatency", "vendor.low-latency.enable")
    }
}
