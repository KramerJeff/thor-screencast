package com.thorcast.receiver

import android.view.Surface
import com.thorcast.protocol.Packet
import java.io.IOException

interface ScreenController {
    fun showStreaming()
    fun resizeVideo(width: Int, height: Int)
    fun showWaiting()
}

class StreamPipeline(
    hello: Packet.Hello,
    private val control: StreamControl,
    private val surfaceProvider: () -> Surface?,
    private val screen: ScreenController,
) : StreamSink {

    private val audio: AudioPlayer? = if (hello.audioChannels > 0) AudioPlayer() else null
    private var decoder: VideoDecoder? = null

    init {
        screen.showStreaming()
    }

    override fun onVideoConfig(config: Packet.VideoConfig) {
        val surface = surfaceProvider()?.takeIf { it.isValid } ?: throw IOException("No surface")
        screen.resizeVideo(config.width, config.height)
        val active = decoder ?: VideoDecoder(
            surface,
            onKeyframeNeeded = control::requestKeyframe,
            onError = { control.close() },
        ).also { decoder = it }
        active.configure(config)
    }

    override fun onVideoFrame(frame: Packet.VideoFrame) {
        decoder?.queue(frame)
    }

    override fun onAudioChunk(chunk: Packet.AudioChunk) {
        audio?.write(chunk.data)
    }

    override fun onEnded() {
        decoder?.release()
        decoder = null
        audio?.release()
        screen.showWaiting()
    }
}
