package com.thorcast.protocol

import kotlin.test.Test
import kotlin.test.assertEquals

class StreamSettingsTest {
    @Test
    fun defaults() {
        val s = StreamSettings()
        assertEquals(Resolution.P1080, s.resolution)
        assertEquals(12, s.bitrateMbps)
        assertEquals(60, s.fps)
        assertEquals(true, s.audioEnabled)
    }

    @Test
    fun validatedClampsHigh() {
        assertEquals(20, StreamSettings(bitrateMbps = 50).validated().bitrateMbps)
    }

    @Test
    fun validatedClampsLow() {
        assertEquals(4, StreamSettings(bitrateMbps = 2).validated().bitrateMbps)
    }

    @Test
    fun validatedKeepsInRange() {
        assertEquals(12, StreamSettings().validated().bitrateMbps)
    }

    @Test
    fun encodeSizeFullHd() {
        assertEquals(VideoSize(1920, 1080), encodeSize(1920, 1080, Resolution.P1080))
    }

    @Test
    fun encodeSize720() {
        assertEquals(VideoSize(1280, 720), encodeSize(1920, 1080, Resolution.P720))
    }

    @Test
    fun encodeSizePortrait() {
        assertEquals(VideoSize(720, 1280), encodeSize(1080, 1920, Resolution.P720))
    }

    @Test
    fun encodeSizeSmallerDisplay() {
        assertEquals(VideoSize(1280, 720), encodeSize(1280, 720, Resolution.P1080))
    }

    @Test
    fun encodeSizeRoundsEven() {
        assertEquals(VideoSize(1600, 720), encodeSize(2400, 1080, Resolution.P720))
    }
}
