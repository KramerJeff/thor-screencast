package com.thorcast.protocol

import java.util.Collections
import java.util.IdentityHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class SendQueueTest {
    private fun video(pts: Long, key: Boolean = false) = Packet.VideoFrame(pts, key, ByteArray(4))
    private fun audio(pts: Long) = Packet.AudioChunk(pts, ByteArray(1920))

    private fun drain(queue: SendQueue): List<Packet> {
        val out = mutableListOf<Packet>()
        while (true) {
            val packet = queue.take(0) ?: break
            out.add(packet)
        }
        return out
    }

    @Test
    fun overflowDropsAllVideoAndRequestsKeyframe() {
        val queue = SendQueue()
        for (i in 1..3) assertTrue(queue.offer(video(i.toLong())))
        assertFalse(queue.needsKeyframe)
        assertFalse(queue.offer(video(4)))
        assertTrue(queue.needsKeyframe)
        assertTrue(drain(queue).filterIsInstance<Packet.VideoFrame>().isEmpty())
    }

    @Test
    fun rejectsNonKeyframesUntilKeyframeThenAccepts() {
        val queue = SendQueue()
        for (i in 1..4) queue.offer(video(i.toLong()))
        assertFalse(queue.offer(video(5)))
        val key = video(6, key = true)
        assertTrue(queue.offer(key))
        assertSame(key, queue.take(0))
        assertTrue(queue.offer(video(7)))
    }

    @Test
    fun needsKeyframeStaysUntilCleared() {
        val queue = SendQueue()
        for (i in 1..4) queue.offer(video(i.toLong()))
        queue.offer(video(5, key = true))
        assertTrue(queue.needsKeyframe)
        queue.clearKeyframeNeed()
        assertFalse(queue.needsKeyframe)
    }

    @Test
    fun overflowKeyframeIsAcceptedAfterDroppingQueued() {
        val queue = SendQueue()
        for (i in 1..3) queue.offer(video(i.toLong()))
        val key = video(4, key = true)
        assertTrue(queue.offer(key))
        assertFalse(queue.needsKeyframe)
        assertEquals(listOf<Packet>(key), drain(queue))
    }

    @Test
    fun takeFreesVideoCapacity() {
        val queue = SendQueue()
        for (i in 1..3) assertTrue(queue.offer(video(i.toLong())))
        assertNotNull(queue.take(0))
        assertNotNull(queue.take(0))
        assertTrue(queue.offer(video(4)))
        assertTrue(queue.offer(video(5)))
        assertFalse(queue.needsKeyframe)
    }

    @Test
    fun controlJumpsAheadOfMedia() {
        val queue = SendQueue()
        val frame = video(1, key = true)
        queue.offer(frame)
        queue.offer(audio(2))
        queue.offer(Packet.Bye)
        assertSame(Packet.Bye, queue.take(0))
        assertSame(frame, queue.take(0))
    }

    @Test
    fun videoConfigIsControl() {
        val queue = SendQueue()
        queue.offer(video(1, key = true))
        val config = Packet.VideoConfig(1920, 1080, ByteArray(2))
        queue.offer(config)
        assertSame(config, queue.take(0))
    }

    @Test
    fun controlAndMediaAreFifo() {
        val queue = SendQueue()
        val first = Packet.Ping(1)
        val second = Packet.Ping(2)
        val a = audio(1)
        val b = audio(2)
        queue.offer(a)
        queue.offer(first)
        queue.offer(b)
        queue.offer(second)
        assertEquals(listOf<Packet>(first, second, a, b), drain(queue))
    }

    @Test
    fun controlNeverDroppedDuringVideoOverflow() {
        val queue = SendQueue()
        for (i in 1..3) queue.offer(video(i.toLong()))
        queue.offer(Packet.Ping(9))
        queue.offer(video(4))
        assertEquals(Packet.Ping(9), queue.take(0))
    }

    @Test
    fun audioOverflowDropsOldest() {
        val queue = SendQueue()
        for (i in 1..12) queue.offer(audio(i.toLong()))
        val remaining = drain(queue).filterIsInstance<Packet.AudioChunk>()
        assertEquals(10, remaining.size)
        assertEquals(3L, remaining.first().ptsUs)
        assertEquals(12L, remaining.last().ptsUs)
        assertTrue(remaining.sumOf { it.data.size } <= 100 * 192)
    }

    @Test
    fun audioDropLeavesVideoAlone() {
        val queue = SendQueue()
        val frame = video(0, key = true)
        queue.offer(frame)
        for (i in 1..12) queue.offer(audio(i.toLong()))
        assertTrue(drain(queue).contains(frame))
    }

    @Test
    fun takeTimesOutOnEmpty() {
        assertNull(SendQueue().take(10))
    }

    @Test
    fun closeMakesTakeReturnNullImmediately() {
        val queue = SendQueue()
        queue.close()
        val start = System.nanoTime()
        assertNull(queue.take(5_000))
        assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start) < 1_000)
    }

    @Test
    fun closeWakesBlockedTake() {
        val queue = SendQueue()
        var result: Packet? = Packet.Bye
        val taker = thread { result = queue.take(10_000) }
        Thread.sleep(100)
        queue.close()
        taker.join(2_000)
        assertFalse(taker.isAlive)
        assertNull(result)
    }

    @Test
    fun offerAfterCloseReturnsFalse() {
        val queue = SendQueue()
        queue.close()
        assertFalse(queue.offer(Packet.Bye))
    }

    @Test
    fun concurrentProducersAndConsumerLoseNoControlAndDuplicateNothing() {
        val queue = SendQueue()
        val controlCount = 500
        val taken = Collections.synchronizedList(mutableListOf<Packet>())
        val done = CountDownLatch(1)
        val consumer = thread {
            while (true) {
                val packet = queue.take(50)
                if (packet != null) taken += packet else if (done.count == 0L) break
            }
        }
        val producers = listOf(
            thread { for (i in 0 until controlCount) queue.offer(Packet.Ping(i.toLong())) },
            thread { for (i in 0 until 2000) queue.offer(audio(i.toLong())) },
            thread { for (i in 0 until 2000) queue.offer(video(i.toLong(), key = i % 10 == 0)) },
        )
        producers.forEach { it.join() }
        done.countDown()
        consumer.join(10_000)
        assertFalse(consumer.isAlive)
        val pings = taken.filterIsInstance<Packet.Ping>().map { it.sentAtMs }
        assertEquals((0 until controlCount).map { it.toLong() }, pings)
        val identities = Collections.newSetFromMap(IdentityHashMap<Packet, Boolean>())
        identities.addAll(taken)
        assertEquals(taken.size, identities.size)
    }
}
