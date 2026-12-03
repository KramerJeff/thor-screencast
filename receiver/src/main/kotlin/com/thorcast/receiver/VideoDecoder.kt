package com.thorcast.receiver

import android.media.MediaCodec
import android.media.MediaFormat
import android.os.Build
import android.util.Log
import android.view.Surface
import com.thorcast.protocol.CodecFormats
import com.thorcast.protocol.FrameGate
import com.thorcast.protocol.GateDecision
import com.thorcast.protocol.Packet
import java.nio.ByteBuffer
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
    }

    private val lock = Any()
    private var instance: Instance? = null
    private var gate = FrameGate()
    private var awaitingKeyframe = false

    fun configure(config: Packet.VideoConfig) {
        synchronized(lock) {
            releaseLocked()
            gate = FrameGate()
            awaitingKeyframe = false
            val vendorKeys = CodecFormats.decoderKeys(Build.VERSION.SDK_INT)
            val codec = try {
                create(config, vendorKeys)
            } catch (e: Exception) {
                Log.w(TAG, "Configure with vendor keys failed, retrying", e)
                create(config, vendorKeys - VENDOR_KEYS)
            }
            val created = Instance(codec)
            created.thread = Thread({ drain(created) }, "video-drain").also { it.start() }
            instance = created
        }
    }

    fun queue(frame: Packet.VideoFrame) {
        synchronized(lock) {
            val current = instance ?: return
            if (awaitingKeyframe) {
                if (!frame.keyframe) return
                awaitingKeyframe = false
            }
            val pending = current.queued.get() - current.released.get()
            val decision = gate.onFrame(frame, pending)
            Log.d(LOG_TAG, "pending=$pending key=${frame.keyframe} decision=$decision")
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
            codec.queueInputBuffer(index, 0, frame.data.size, frame.ptsUs, flags)
            current.queued.incrementAndGet()
        }
    }

    fun release() {
        synchronized(lock) { releaseLocked() }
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
        try {
            while (current.running) {
                val index = current.codec.dequeueOutputBuffer(info, OUTPUT_TIMEOUT_US)
                if (index >= 0) {
                    current.codec.releaseOutputBuffer(index, true)
                    current.released.incrementAndGet()
                }
            }
        } catch (e: Exception) {
            if (current.running) {
                Log.w(TAG, "Decoder output failed", e)
                onError(e)
            }
        }
    }

    private companion object {
        const val TAG = "VideoDecoder"
        const val LOG_TAG = "ThorCast"
        const val MAX_INPUT_SIZE = 2 * 1024 * 1024
        const val INPUT_TIMEOUT_US = 10_000L
        const val OUTPUT_TIMEOUT_US = 10_000L
        const val JOIN_TIMEOUT_MS = 500L
        val VENDOR_KEYS = setOf("vdec-lowlatency", "vendor.low-latency.enable")
    }
}
