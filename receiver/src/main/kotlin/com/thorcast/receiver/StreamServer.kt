package com.thorcast.receiver

import android.os.SystemClock
import android.util.Log
import com.thorcast.protocol.Heartbeat
import com.thorcast.protocol.KeyframeRequestLimiter
import com.thorcast.protocol.Packet
import com.thorcast.protocol.PacketCodec
import com.thorcast.protocol.ProtocolInfo
import com.thorcast.protocol.ReceiverSession
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Collections
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

interface StreamControl {
    fun requestKeyframe()
    fun close()
}

interface StreamSink {
    fun onVideoConfig(config: Packet.VideoConfig)
    fun onVideoFrame(frame: Packet.VideoFrame)
    fun onAudioChunk(chunk: Packet.AudioChunk)
    fun onEnded()
}

interface StreamListener {
    fun onStreamAccepted(hello: Packet.Hello, control: StreamControl): StreamSink
}

class StreamServer(
    private val session: ReceiverSession,
    private val listener: StreamListener,
    private val port: Int = ProtocolInfo.PORT,
) {

    private class Connection(val socket: Socket, val output: DataOutputStream) {
        fun send(packet: Packet) {
            try {
                synchronized(output) { PacketCodec.write(output, packet) }
            } catch (e: IOException) {
                closeQuietly(socket)
                throw e
            }
        }
    }

    private val lock = Any()
    private var serverSocket: ServerSocket? = null
    private var executor: ScheduledExecutorService? = null
    private val connections: MutableSet<Connection> = Collections.synchronizedSet(mutableSetOf())

    @Volatile
    private var active: Connection? = null

    fun start() {
        synchronized(lock) {
            if (serverSocket != null) return
            val server = ServerSocket()
            try {
                server.reuseAddress = true
                server.bind(InetSocketAddress(port))
            } catch (e: IOException) {
                closeQuietly(server)
                throw e
            }
            serverSocket = server
            val scheduler = Executors.newSingleThreadScheduledExecutor()
            executor = scheduler
            Thread({ acceptLoop(server, scheduler) }, "stream-accept").start()
        }
    }

    fun stop() {
        val server: ServerSocket?
        val scheduler: ScheduledExecutorService?
        synchronized(lock) {
            server = serverSocket
            scheduler = executor
            serverSocket = null
            executor = null
        }
        closeQuietly(server)
        val open = synchronized(connections) { connections.toList() }
        open.forEach { closeQuietly(it.socket) }
        scheduler?.shutdownNow()
    }

    fun stopCurrent() {
        val connection = active ?: return
        Thread({
            try {
                connection.send(Packet.Bye)
            } catch (e: IOException) {
                Log.d(TAG, "Bye not delivered", e)
            }
            closeQuietly(connection.socket)
        }, "stream-stop").start()
    }

    private fun acceptLoop(server: ServerSocket, scheduler: ScheduledExecutorService) {
        while (!server.isClosed) {
            val socket = try {
                server.accept()
            } catch (e: IOException) {
                break
            }
            try {
                Thread({ handle(socket, scheduler) }, "stream-conn").start()
            } catch (e: Exception) {
                closeQuietly(socket)
            }
        }
    }

    private fun handle(socket: Socket, scheduler: ScheduledExecutorService) {
        val peer = socket.remoteSocketAddress.toString()
        val heartbeat = Heartbeat()
        heartbeat.onReceived(SystemClock.elapsedRealtime())
        var connection: Connection? = null
        var check: java.util.concurrent.ScheduledFuture<*>? = null
        var sink: StreamSink? = null
        var accepted = false
        try {
            socket.tcpNoDelay = true
            val input = DataInputStream(BufferedInputStream(socket.getInputStream()))
            val conn = Connection(socket, DataOutputStream(BufferedOutputStream(socket.getOutputStream())))
            connection = conn
            connections.add(conn)
            check = scheduler.scheduleWithFixedDelay(
                { if (heartbeat.isDead(SystemClock.elapsedRealtime())) closeQuietly(socket) },
                CHECK_INTERVAL_MS,
                CHECK_INTERVAL_MS,
                TimeUnit.MILLISECONDS,
            )
            val first = PacketCodec.read(input)
            heartbeat.onReceived(SystemClock.elapsedRealtime())
            if (first !is Packet.Hello) throw IOException("Expected Hello")
            val ack = session.onHello(peer, first)
            conn.send(ack)
            if (!ack.accepted) return
            accepted = true
            active = conn
            val limiter = KeyframeRequestLimiter()
            val control = object : StreamControl {
                override fun requestKeyframe() {
                    if (!limiter.tryRequest(SystemClock.elapsedRealtime())) return
                    try {
                        conn.send(Packet.KeyframeRequest)
                    } catch (e: IOException) {
                        Log.d(TAG, "Keyframe request failed", e)
                    }
                }

                override fun close() {
                    closeQuietly(socket)
                }
            }
            val streamSink = listener.onStreamAccepted(first, control)
            sink = streamSink
            while (true) {
                val packet = PacketCodec.read(input)
                heartbeat.onReceived(SystemClock.elapsedRealtime())
                when (packet) {
                    is Packet.Ping -> conn.send(Packet.Pong(packet.sentAtMs))
                    is Packet.VideoConfig -> streamSink.onVideoConfig(packet)
                    is Packet.VideoFrame -> streamSink.onVideoFrame(packet)
                    is Packet.AudioChunk -> streamSink.onAudioChunk(packet)
                    Packet.Bye -> return
                    else -> Unit
                }
            }
        } catch (e: Throwable) {
            Log.i(TAG, "Connection $peer ended", e)
        } finally {
            check?.cancel(false)
            closeQuietly(socket)
            if (connection != null) {
                connections.remove(connection)
                if (active === connection) active = null
            }
            if (accepted) {
                try {
                    sink?.onEnded()
                } catch (e: Throwable) {
                    Log.w(TAG, "onEnded threw", e)
                }
                session.onEnded(peer)
            }
        }
    }

    private companion object {
        const val TAG = "ThorCast"
        const val CHECK_INTERVAL_MS = 500L
    }
}

internal fun closeQuietly(closeable: java.io.Closeable?) {
    try {
        closeable?.close()
    } catch (e: IOException) {
        Log.d("ThorCast", "close failed", e)
    }
}
