package com.thorcast.protocol

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class EndpointTest {
    @Test
    fun defaultPort() {
        assertEquals(Endpoint("192.168.1.20", 47800), parseEndpoint("192.168.1.20"))
    }

    @Test
    fun explicitPort() {
        assertEquals(5000, parseEndpoint("192.168.1.20:5000")?.port)
    }

    @Test
    fun trimmed() {
        assertEquals(Endpoint("10.0.0.5", 47800), parseEndpoint("  10.0.0.5 "))
    }

    @Test
    fun hostname() {
        assertEquals(Endpoint("firetv.local", 47800), parseEndpoint("firetv.local"))
    }

    @Test
    fun rejectsInvalid() {
        assertNull(parseEndpoint(""))
        assertNull(parseEndpoint("abc:def"))
        assertNull(parseEndpoint("1.2.3.4:70000"))
        assertNull(parseEndpoint("1.2.3.4:0"))
        assertNull(parseEndpoint("a b"))
        assertNull(parseEndpoint(":5000"))
    }
}
