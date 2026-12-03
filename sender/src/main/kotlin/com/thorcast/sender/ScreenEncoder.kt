package com.thorcast.sender

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.os.Bundle
import android.util.Log
import android.view.Surface
import com.thorcast.protocol.CodecFormats
import com.thorcast.protocol.LatencyStats
import com.thorcast.protocol.StreamSettings
import com.thorcast.protocol.VideoSize
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

class ScreenEncoder(
    private val settings: StreamSettings,
    val size: VideoSize,
    private val listener: Listener,
) {
    interface Listener {
        fun onConfig(size: VideoSize, csd: ByteArray)
        fun onFrame(ptsUs: Long, keyframe: Boolean, data: ByteArray)
        fun onError(error: Exception)
    }

    @Volatile
    private var codec: MediaCodec? = null
    private var thread: Thread? = null

    @Volatile
    private var running = false

    private val encodeStats = LatencyStats("encode")
    @Volatile private var statsTimer: ScheduledExecutorService? = null

    lateinit var inputSurface: Surface
        private set

    fun start() {
        val created = try {
            open(lowLatency = true)
        } catch (e: Exception) {
            Log.w(TAG, "Low-latency configure failed, retrying without", e)
            open(lowLatency = false)
        }
        try {
            inputSurface = created.createInputSurface()
            created.start()
        } catch (e: Exception) {
            created.release()
            throw e
        }
        codec = created
        running = true
        logStartup(created)
        startStatsTimer()
        thread = Thread({ drain(created) }, "encoder-out").also { it.start() }
    }

    fun requestKeyframe() {
        val current = codec ?: return
        try {
            current.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) })
        } catch (e: IllegalStateException) {
            Log.d(TAG, "Keyframe request ignored", e)
        }
    }

    fun release() {
        running = false
        statsTimer?.shutdownNow()
        statsTimer = null
        val worker = thread
        if (worker != null && worker !== Thread.currentThread()) {
            worker.join(JOIN_TIMEOUT_MS)
        }
        thread = null
        val current = codec
        codec = null
        if (current != null) {
            try {
                current.stop()
            } catch (e: IllegalStateException) {
                Log.d(TAG, "Encoder stop failed", e)
            }
            current.release()
        }
        if (this::inputSurface.isInitialized) inputSurface.release()
    }

    private fun logStartup(created: MediaCodec) {
        val format = try {
            created.inputFormat.toString()
        } catch (e: Exception) {
            "unavailable (${e.javaClass.simpleName})"
        }
        Log.i(TAG, "encoder codec=${created.name} inputFormat=$format")
    }

    private fun startStatsTimer() {
        val timer = Executors.newSingleThreadScheduledExecutor { Thread(it, "encoder-stats").apply { isDaemon = true } }
        statsTimer = timer
        timer.scheduleWithFixedDelay({
            encodeStats.drain()?.let { Log.i(TAG, it) }
        }, STATS_INTERVAL_S, STATS_INTERVAL_S, TimeUnit.SECONDS)
    }

    private fun open(lowLatency: Boolean): MediaCodec {
        val format = MediaFormat.createVideoFormat(CodecFormats.MIME, size.width, size.height)
        format.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
        for ((key, value) in CodecFormats.encoderKeys(settings)) {
            if (!lowLatency && (key == "latency" || key == "priority")) continue
            if (key == "repeat-previous-frame-after") {
                format.setLong(key, value.toLong())
            } else {
                format.setInteger(key, value)
            }
        }
        for ((key, value) in CodecFormats.encoderFloatKeys(settings)) format.setFloat(key, value)
        val encoder = MediaCodec.createEncoderByType(CodecFormats.MIME)
        try {
            encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        } catch (e: Exception) {
            encoder.release()
            throw e
        }
        return encoder
    }

    private fun drain(encoder: MediaCodec) {
        val info = MediaCodec.BufferInfo()
        try {
            while (running) {
                val index = encoder.dequeueOutputBuffer(info, DEQUEUE_TIMEOUT_US)
                if (index < 0) continue
                val dequeuedUs = System.nanoTime() / 1000
                val buffer = encoder.getOutputBuffer(index)
                if (buffer != null && info.size > 0) {
                    val data = ByteArray(info.size)
                    buffer.position(info.offset)
                    buffer.limit(info.offset + info.size)
                    buffer.get(data)
                    if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) {
                        listener.onConfig(size, data)
                    } else {
                        encodeStats.record((dequeuedUs - info.presentationTimeUs) / 1000.0)
                        listener.onFrame(
                            info.presentationTimeUs,
                            info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0,
                            data,
                        )
                    }
                }
                encoder.releaseOutputBuffer(index, false)
            }
        } catch (e: Exception) {
            if (running) listener.onError(e)
        }
    }

    private companion object {
        const val TAG = "ThorCast"
        const val DEQUEUE_TIMEOUT_US = 100_000L
        const val JOIN_TIMEOUT_MS = 1000L
        const val STATS_INTERVAL_S = 2L
    }
}
