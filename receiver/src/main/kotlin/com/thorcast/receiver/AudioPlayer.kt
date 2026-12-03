package com.thorcast.receiver

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Build
import com.thorcast.protocol.AudioBacklog

class AudioPlayer {

    private val backlog = AudioBacklog()
    private val track: AudioTrack
    private var writtenFrames = 0L
    private var released = false

    init {
        val format = AudioFormat.Builder()
            .setSampleRate(SAMPLE_RATE)
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
            .build()
        val minBuffer = AudioTrack.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_OUT_STEREO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        val builder = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                    .build(),
            )
            .setAudioFormat(format)
            .setBufferSizeInBytes(maxOf(minBuffer, MIN_BUFFER_BYTES))
            .setTransferMode(AudioTrack.MODE_STREAM)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            builder.setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
        }
        track = builder.build()
        track.play()
    }

    @Synchronized
    fun write(data: ByteArray) {
        if (released || data.isEmpty()) return
        val head = track.playbackHeadPosition.toLong() and 0xFFFFFFFFL
        val queuedBytes = ((writtenFrames - head).coerceAtLeast(0) * BYTES_PER_FRAME).toInt()
        if (backlog.shouldDrop(queuedBytes + data.size)) return
        val usable = data.size - data.size % BYTES_PER_FRAME
        val written = track.write(data, 0, usable, AudioTrack.WRITE_NON_BLOCKING)
        if (written > 0) writtenFrames += written / BYTES_PER_FRAME
    }

    @Synchronized
    fun release() {
        if (released) return
        released = true
        try {
            track.pause()
            track.flush()
        } catch (e: IllegalStateException) {
            android.util.Log.d("AudioPlayer", "pause failed", e)
        }
        track.release()
    }

    private companion object {
        const val SAMPLE_RATE = 48000
        const val BYTES_PER_FRAME = 4
        const val MIN_BUFFER_BYTES = 19_200 + 1_920
    }
}
