package com.thorcast.protocol

object CodecFormats {
    const val MIME = "video/avc"

    fun encoderKeys(settings: StreamSettings): Map<String, Int> {
        val valid = settings.validated()
        return mapOf(
            "bitrate" to valid.bitrateMbps * 1_000_000,
            "frame-rate" to valid.fps,
            "i-frame-interval" to 2,
            "bitrate-mode" to 2,
            "latency" to 0,
            "priority" to 0,
            "repeat-previous-frame-after" to 1_000_000 / valid.fps
        )
    }

    fun encoderFloatKeys(settings: StreamSettings): Map<String, Float> =
        mapOf("max-fps-to-encoder" to settings.validated().fps.toFloat())

    fun decoderKeys(sdkInt: Int): Map<String, Int> {
        val keys = linkedMapOf(
            "vdec-lowlatency" to 1,
            "vendor.low-latency.enable" to 1,
            "priority" to 0
        )
        if (sdkInt >= 30) keys["low-latency"] = 1
        return keys
    }
}
