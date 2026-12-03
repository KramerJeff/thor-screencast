package com.thorcast.sender

import android.os.SystemClock
import android.util.Log
import com.thorcast.protocol.Endpoint
import com.thorcast.protocol.Heartbeat
import com.thorcast.protocol.LatencyStats
import com.thorcast.protocol.Packet
import com.thorcast.protocol.PacketCodec
import com.thorcast.protocol.SendQueue
import com.thorcast.protocol.SenderSession
import com.thorcast.protocol.SenderState
import com.thorcast.protocol.StopReason
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

class StreamClient(
    private val endpoint: Endpoint,
    private val session: SenderSession,
    private val listener: Listener,
) {
    interface Listener {
        fun onKeyframeRequested()
        fun onRtt(ms: Long)
        fun onFailure(reason: StopReason, message: String)
    }

    data class Failure(val reason: StopReason, val message: String)

    private val queue = SendQueue()
    private val heartbeat = Heartbeat()
    private val socket = Socket()
    private val writeLock = ReentrantLock()
    private val closed = AtomicBoolean(false)
    private var configSent = false
    private var droppingUntilKeyframe = false
    private var warnedNoConfig = false
    private val captureToWriteStats = LatencyStats("captureToWrite")
    private val rttStats = LatencyStats("rtt")

    @Volatile
    private var statsTimer: ScheduledExecutorService? = null

    @Volatile
    private var output: DataOutputStream? = null

    @Volatile
    private var input: DataInputStream? = null

    val needsKeyframe: Boolean
        get() = queue.needsKeyframe

    fun clearKeyframeNeed() = queue.clearKeyframeNeed()

    fun offer(packet: Packet): Boolean = queue.offer(packet)

    fun connect(hello: Packet.Hello): Failure? {
        try {
            socket.tcpNoDelay = true
            socket.sendBufferSize = SEND_BUFFER_BYTES
            socket.connect(InetSocketAddress(endpoint.host, endpoint.port), CONNECT_TIMEOUT_MS)
            socket.soTimeout = ACK_TIMEOUT_MS
            heartbeat.onReceived(SystemClock.elapsedRealtime())
            val reader = DataInputStream(BufferedInputStream(socket.getInputStream()))
            val writer = DataOutputStream(BufferedOutputStream(socket.getOutputStream()))
            output = writer
            write(hello)
            val reply = PacketCodec.read(reader)
            val ack = reply as? Packet.HelloAck
            if (ack == null) {
                closeSocket()
                return Failure(StopReason.CODEC_ERROR, "Unexpected reply from TV")
            }
            session.onAck(ack)
            val state = session.state
            if (state is SenderState.Stopped) {
                closeSocket()
                val detail = if (state.reason == StopReason.CODEC_ERROR) ack.reason else ""
                return Failure(state.reason, detail)
            }
            socket.soTimeout = 0
            input = reader
            return null
        } catch (e: IOException) {
            closeSocket()
            return Failure(StopReason.CONNECTION_LOST, e.message ?: "Could not reach the TV")
        }
    }

    fun start() {
        val reader = input ?: return
        startThread("stream-write") { writeLoop() }
        startThread("stream-read") { readLoop(reader) }
        startThread("stream-watch") { watchLoop() }
        val timer = Executors.newSingleThreadScheduledExecutor { Thread(it, "stream-stats").apply { isDaemon = true } }
        statsTimer = timer
        timer.scheduleWithFixedDelay({
            captureToWriteStats.drain()?.let { Log.i(TAG, it) }
            rttStats.drain()?.let { Log.i(TAG, it) }
        }, STATS_INTERVAL_S, STATS_INTERVAL_S, TimeUnit.SECONDS)
        if (closed.get()) timer.shutdownNow()
    }

    fun close(sendBye: Boolean) {
        if (!closed.compareAndSet(false, true)) return
        statsTimer?.shutdownNow()
        if (sendBye) sayBye()
        queue.close()
        closeSocket()
    }

    private fun sayBye() {
        val writer = output ?: return
        val thread = Thread({
            try {
                if (writeLock.tryLock(BYE_TIMEOUT_MS, TimeUnit.MILLISECONDS)) {
                    try {
                        PacketCodec.write(writer, Packet.Bye)
                    } finally {
                        writeLock.unlock()
                    }
                }
            } catch (e: IOException) {
                Log.d(TAG, "Bye not delivered", e)
            } catch (e: InterruptedException) {
                Log.d(TAG, "Bye interrupted", e)
            }
        }, "stream-bye")
        thread.start()
        thread.join(BYE_TIMEOUT_MS)
    }

    private fun fail(reason: StopReason, message: String) {
        if (!closed.compareAndSet(false, true)) return
        statsTimer?.shutdownNow()
        queue.close()
        closeSocket()
        listener.onFailure(reason, message)
    }

    private fun writeLoop() {
        try {
            while (!closed.get()) {
                val packet = queue.take(WRITE_POLL_MS)
                if (packet != null) writeMedia(packet)
                val now = SystemClock.elapsedRealtime()
                if (heartbeat.shouldPing(now)) {
                    write(Packet.Ping(now))
                    heartbeat.onSent(now)
                }
            }
        } catch (e: IOException) {
            fail(StopReason.CONNECTION_LOST, e.message ?: "Connection lost")
        }
    }

    private fun readLoop(reader: DataInputStream) {
        try {
            while (!closed.get()) {
                val packet = PacketCodec.read(reader)
                val now = SystemClock.elapsedRealtime()
                heartbeat.onReceived(now)
                when (packet) {
                    is Packet.Pong -> {
                        val rtt = heartbeat.onPong(packet, now)
                        rttStats.record(rtt.toDouble())
                        session.onRtt(rtt)
                        listener.onRtt(rtt)
                    }
                    Packet.KeyframeRequest -> listener.onKeyframeRequested()
                    Packet.Bye -> {
                        fail(StopReason.CONNECTION_LOST, "The TV ended the stream")
                        return
                    }
                    else -> Unit
                }
            }
        } catch (e: IOException) {
            fail(StopReason.CONNECTION_LOST, e.message ?: "Connection lost")
        }
    }

    private fun watchLoop() {
        try {
            while (!closed.get()) {
                Thread.sleep(WATCH_INTERVAL_MS)
                if (heartbeat.isDead(SystemClock.elapsedRealtime())) {
                    fail(StopReason.CONNECTION_LOST, "No response from the TV")
                    return
                }
            }
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    private fun writeMedia(packet: Packet) {
        when (packet) {
            is Packet.VideoConfig -> {
                configSent = true
                droppingUntilKeyframe = true
            }
            is Packet.VideoFrame -> {
                if (!configSent) {
                    if (!warnedNoConfig) Log.w(TAG, "Video frame sent before any VideoConfig")
                    warnedNoConfig = true
                }
                if (droppingUntilKeyframe) {
                    if (!packet.keyframe) return
                    droppingUntilKeyframe = false
                }
            }
            else -> Unit
        }
        write(packet)
        if (packet is Packet.VideoFrame) {
            captureToWriteStats.record((System.nanoTime() / 1000 - packet.ptsUs) / 1000.0)
        }
    }

    private fun write(packet: Packet) {
        val writer = output ?: throw IOException("Not connected")
        writeLock.withLock { PacketCodec.write(writer, packet) }
    }

    private fun closeSocket() {
        try {
            socket.close()
        } catch (e: IOException) {
            Log.d(TAG, "Socket close failed", e)
        }
    }

    private fun startThread(name: String, body: () -> Unit) {
        Thread(body, name).apply { isDaemon = true }.start()
    }

    private companion object {
        const val TAG = "ThorCast"
        const val SEND_BUFFER_BYTES = 256 * 1024
        const val CONNECT_TIMEOUT_MS = 3000
        const val ACK_TIMEOUT_MS = 5000
        const val BYE_TIMEOUT_MS = 300L
        const val WRITE_POLL_MS = 100L
        const val WATCH_INTERVAL_MS = 250L
        const val STATS_INTERVAL_S = 2L
    }
}
