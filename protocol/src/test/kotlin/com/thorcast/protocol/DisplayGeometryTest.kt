package com.thorcast.protocol

import kotlin.test.Test
import kotlin.test.assertEquals

class DisplayGeometryTest {
    @Test
    fun rotation90SwapsDimensions() {
        assertEquals(VideoSize(1920, 1080), topScreenSize(1080, 1920, 1))
    }

    @Test
    fun rotation270SwapsDimensions() {
        assertEquals(VideoSize(1920, 1080), topScreenSize(1080, 1920, 3))
    }

    @Test
    fun rotation0KeepsDimensions() {
        assertEquals(VideoSize(1080, 1920), topScreenSize(1080, 1920, 0))
    }

    @Test
    fun rotation180KeepsDimensions() {
        assertEquals(VideoSize(1080, 1920), topScreenSize(1080, 1920, 2))
    }
}
