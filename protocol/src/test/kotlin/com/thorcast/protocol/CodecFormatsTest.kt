package com.thorcast.protocol

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CodecFormatsTest {
    @Test
    fun mime() {
        assertEquals("video/avc", CodecFormats.MIME)
    }

    @Test
    fun encoderKeysDefault() {
        val keys = CodecFormats.encoderKeys(StreamSettings())
        assertEquals(12_000_000, keys["bitrate"])
        assertEquals(60, keys["frame-rate"])
        assertEquals(2, keys["i-frame-interval"])
        assertEquals(2, keys["bitrate-mode"])
        assertEquals(0, keys["latency"])
        assertEquals(0, keys["priority"])
        assertEquals(1_000_000 / 60, keys["repeat-previous-frame-after"])
    }

    @Test
    fun encoderKeysUseValidatedBitrate() {
        val keys = CodecFormats.encoderKeys(StreamSettings(bitrateMbps = 50))
        assertEquals(20_000_000, keys["bitrate"])
    }

    @Test
    fun encoderFloatKeysCapFps() {
        assertEquals(mapOf("max-fps-to-encoder" to 60f), CodecFormats.encoderFloatKeys(StreamSettings()))
    }

    @Test
    fun encoderFloatKeysUseValidatedFps() {
        val keys = CodecFormats.encoderFloatKeys(StreamSettings(fps = 30))
        assertEquals(30f, keys["max-fps-to-encoder"])
    }

    @Test
    fun decoderKeysApi28() {
        val keys = CodecFormats.decoderKeys(28)
        assertEquals(1, keys["vdec-lowlatency"])
        assertEquals(1, keys["vendor.low-latency.enable"])
        assertEquals(0, keys["priority"])
        assertFalse(keys.containsKey("low-latency"))
    }

    @Test
    fun decoderKeysApi30() {
        val keys = CodecFormats.decoderKeys(30)
        assertEquals(1, keys["low-latency"])
        assertEquals(1, keys["vdec-lowlatency"])
        assertEquals(0, keys["priority"])
        assertTrue(keys.containsKey("vendor.low-latency.enable"))
    }
}
