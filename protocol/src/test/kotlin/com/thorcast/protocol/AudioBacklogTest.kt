package com.thorcast.protocol

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AudioBacklogTest {
    @Test
    fun dropsOnlyAboveLimit() {
        val backlog = AudioBacklog()
        assertFalse(backlog.shouldDrop(19_200))
        assertTrue(backlog.shouldDrop(19_201))
    }
}
