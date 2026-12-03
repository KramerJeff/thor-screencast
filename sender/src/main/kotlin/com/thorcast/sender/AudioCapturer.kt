package com.thorcast.sender

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.projection.MediaProjection
import android.util.Log
import com.thorcast.protocol.Packet

class AudioCapturer private constructor(
    private val record: AudioRecord,
    private val listener: Listener,
) {
    interface Listener {
        fun onChunk(chunk: Packet.AudioChunk)
        fun onError(error: Exception)
    }

    private var thread: Thread? = null

    @Volatile
    private var running = false

    fun start() {
        record.startRecording()
        running = true
        thread = Thread({ pump() }, "audio-capture").also { it.start() }
    }

    fun stop() {
        running = false
        val worker = thread
        if (worker != null && worker !== Thread.currentThread()) worker.join(JOIN_TIMEOUT_MS)
        thread = null
        try {
            record.stop()
        } catch (e: IllegalStateException) {
            Log.d(TAG, "AudioRecord stop failed", e)
        }
        record.release()
    }

    private fun pump() {
        val buffer = ByteArray(CHUNK_BYTES)
        try {
            while (running) {
                val read = record.read(buffer, 0, CHUNK_BYTES, AudioRecord.READ_BLOCKING)
                if (read < 0) throw IllegalStateException("AudioRecord read failed: $read")
                if (read > 0) {
                    listener.onChunk(Packet.AudioChunk(System.nanoTime() / 1000, buffer.copyOf(read)))
                }
            }
        } catch (e: Exception) {
            if (running) listener.onError(e)
        }
    }

    companion object {
        private const val TAG = "AudioCapturer"
        private const val SAMPLE_RATE = 48000
        private const val CHUNK_BYTES = 1920
        private const val JOIN_TIMEOUT_MS = 1000L

        @SuppressLint("MissingPermission")
        fun create(projection: MediaProjection, listener: Listener): AudioCapturer? {
            return try {
                val config = AudioPlaybackCaptureConfiguration.Builder(projection)
                    .addMatchingUsage(AudioAttributes.USAGE_GAME)
                    .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                    .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                    .build()
                val format = AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
                    .build()
                val minimum = AudioRecord.getMinBufferSize(
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_STEREO,
                    AudioFormat.ENCODING_PCM_16BIT,
                )
                val record = AudioRecord.Builder()
                    .setAudioFormat(format)
                    .setAudioPlaybackCaptureConfig(config)
                    .setBufferSizeInBytes(maxOf(minimum, CHUNK_BYTES * 8))
                    .build()
                if (record.state != AudioRecord.STATE_INITIALIZED) {
                    record.release()
                    null
                } else {
                    AudioCapturer(record, listener)
                }
            } catch (e: Exception) {
                Log.w(TAG, "Audio capture unavailable", e)
                null
            }
        }
    }
}
