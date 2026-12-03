package com.thorcast.protocol

import kotlin.test.Test
import kotlin.test.assertEquals

class SmokeTest {
    @Test
    fun protocolVersionIsOne() {
        assertEquals(1, ProtocolInfo.VERSION)
    }
}
