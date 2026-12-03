package com.thorcast.sender

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.net.wifi.WifiManager
import android.os.SystemClock
import android.util.DisplayMetrics
import android.util.Log
import android.view.Display
import androidx.core.content.IntentCompat
import com.thorcast.protocol.Endpoint
import com.thorcast.protocol.Handshake
import com.thorcast.protocol.KeyframeRequestLimiter
import com.thorcast.protocol.Packet
import com.thorcast.protocol.ProtocolInfo
import com.thorcast.protocol.SettleGate
import com.thorcast.protocol.SenderSession
import com.thorcast.protocol.SenderState
import com.thorcast.protocol.StopReason
import com.thorcast.protocol.StreamSettings
import com.thorcast.protocol.VideoSize
import com.thorcast.protocol.encodeSize
import com.thorcast.protocol.topScreenSize
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

data class CastStatus(val state: SenderState, val tvName: String, val message: String)

class CastService : Service() {

    private val main = Handler(Looper.getMainLooper())
    private var session = SenderSession()
    private val lifecycle = ReentrantLock()
    private var control = newControl()
    private val stopping = AtomicBoolean(false)
    private val started = AtomicBoolean(false)

    private lateinit var settings: StreamSettings
    private lateinit var endpoint: Endpoint
    private var tvName = ""
    private var dpi = 320

    @Volatile
    private var projectionObtainedAt = 0L

    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    @Volatile
    private var encoder: ScreenEncoder? = null

    @Volatile
    private var lastStartId = 0
    private var audio: AudioCapturer? = null
    private var currentSize: VideoSize? = null
    private var displayListenerRegistered = false
    private var wifiLock: WifiManager.WifiLock? = null
    private val keyframeLimiter = KeyframeRequestLimiter()

    @Volatile
    private var pendingStart: Intent? = null

    @Volatile
    private var client: StreamClient? = null

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            stop(StopReason.CAPTURE_STOPPED, "")
        }
    }

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = Unit

        override fun onDisplayRemoved(displayId: Int) = Unit

        override fun onDisplayChanged(displayId: Int) {
            if (displayId != Display.DEFAULT_DISPLAY || stopping.get()) return
            runControl { lifecycle.withLock { onDisplayResized() } }
        }
    }

    private val clientListener = object : StreamClient.Listener {
        override fun onKeyframeRequested() {
            if (keyframeLimiter.tryRequest(SystemClock.elapsedRealtime())) encoder?.requestKeyframe()
        }

        override fun onRtt(ms: Long) {
            publish("")
        }

        override fun onFailure(reason: StopReason, message: String) {
            stop(reason, message)
        }
    }

    private val encoderListener = object : ScreenEncoder.Listener {
        override fun onConfig(size: VideoSize, csd: ByteArray) {
            client?.offer(Packet.VideoConfig(size.width, size.height, csd))
        }

        override fun onFrame(ptsUs: Long, keyframe: Boolean, data: ByteArray) {
            val active = client ?: return
            active.offer(Packet.VideoFrame(ptsUs, keyframe, data))
            if (active.needsKeyframe && keyframeLimiter.tryRequest(SystemClock.elapsedRealtime())) {
                encoder?.requestKeyframe()
                active.clearKeyframeNeed()
            }
        }

        override fun onError(error: Exception) {
            stop(StopReason.CODEC_ERROR, error.message ?: "Video encoder failed")
        }
    }

    private val audioListener = object : AudioCapturer.Listener {
        override fun onChunk(chunk: Packet.AudioChunk) {
            client?.offer(chunk)
        }

        override fun onError(error: Exception) {
            stop(StopReason.CODEC_ERROR, error.message ?: "Audio capture failed")
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        if (intent?.action == ACTION_STOP) {
            pendingStart = null
            stop(StopReason.USER, "")
            return START_NOT_STICKY
        }
        if (intent == null) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        if (tvName.isEmpty()) tvName = intent.getStringExtra(EXTRA_TV_NAME).orEmpty()
        startInForeground()
        if (stopping.get()) {
            pendingStart = intent
            return START_NOT_STICKY
        }
        if (!started.compareAndSet(false, true)) return START_NOT_STICKY
        begin(intent)
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        stop(StopReason.USER, "")
        super.onDestroy()
    }

    private fun begin(intent: Intent) {
        settings = SenderPrefs.load(this)
        endpoint = Endpoint(
            intent.getStringExtra(EXTRA_HOST).orEmpty(),
            intent.getIntExtra(EXTRA_PORT, ProtocolInfo.PORT),
        )
        tvName = intent.getStringExtra(EXTRA_TV_NAME) ?: endpoint.host
        session.connect(endpoint)
        acquireWifiLock()
        publish("")

        val resultData = IntentCompat.getParcelableExtra(intent, EXTRA_RESULT_DATA, Intent::class.java)
        val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, 0)
        if (resultData == null) {
            stop(StopReason.PERMISSION_DENIED, "")
            return
        }
        try {
            val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            val granted = manager.getMediaProjection(resultCode, resultData) ?: throw IllegalStateException("No projection")
            granted.registerCallback(projectionCallback, main)
            projection = granted
            projectionObtainedAt = SystemClock.elapsedRealtime()
        } catch (e: Exception) {
            Log.w(TAG, "Projection unavailable", e)
            stop(StopReason.PERMISSION_DENIED, e.message.orEmpty())
            return
        }
        runControl { lifecycle.withLock { connectAndStream() } }
    }

    private fun startInForeground() {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, getString(R.string.notification_channel), NotificationManager.IMPORTANCE_LOW)
        )
        val stopIntent = PendingIntent.getService(
            this,
            0,
            Intent(this, CastService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val action = Notification.Action.Builder(
            Icon.createWithResource(this, android.R.drawable.ic_media_pause),
            getString(R.string.stop),
            stopIntent,
        ).build()
        val notification = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(getString(R.string.notification_title))
            .setContentText(tvName)
            .setOngoing(true)
            .addAction(action)
            .build()
        startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
    }

    private fun connectAndStream() {
        if (stopping.get()) return
        val granted = projection ?: return
        try {
            val size = encodeSizeForDisplay()
            val wantsAudio = settings.audioEnabled &&
                checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
            val capturer = if (wantsAudio) AudioCapturer.create(granted, audioListener) else null
            audio = capturer
            val stream = StreamClient(endpoint, session, clientListener)
            client = stream
            val hello = Handshake.hello(size, capturer != null, deviceName())
            val failure = stream.connect(hello)
            if (failure != null) {
                stop(failure.reason, failure.message)
                return
            }
            if (stopping.get()) return
            publish("")
            stream.start()
            startEncoder(size)
            capturer?.start()
            encoder?.requestKeyframe()
            val displays = getSystemService(DisplayManager::class.java)
            displays.registerDisplayListener(displayListener, main)
            displayListenerRegistered = true
        } catch (e: Exception) {
            Log.w(TAG, "Start failed", e)
            stop(StopReason.CODEC_ERROR, e.message ?: "Could not start the stream")
        }
    }

    private fun startEncoder(size: VideoSize) {
        val granted = projection ?: return
        val created = ScreenEncoder(settings, size, encoderListener)
        created.start()
        encoder = created
        currentSize = size
        val existing = virtualDisplay
        if (existing == null) {
            if (!awaitSettle()) return
            virtualDisplay = granted.createVirtualDisplay(
                "thorcast",
                size.width,
                size.height,
                dpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                created.inputSurface,
                null,
                null,
            )
        } else {
            existing.resize(size.width, size.height, dpi)
            existing.surface = created.inputSurface
        }
    }

    private fun awaitSettle(): Boolean {
        val gate = SettleGate()
        while (!stopping.get()) {
            val remaining = gate.remainingMs(projectionObtainedAt, SystemClock.elapsedRealtime())
            if (remaining <= 0) return true
            Thread.sleep(minOf(remaining, SETTLE_SLICE_MS))
        }
        return false
    }

    private fun onDisplayResized() {
        if (stopping.get() || encoder == null) return
        try {
            val size = encodeSizeForDisplay()
            if (size == currentSize) return
            virtualDisplay?.surface = null
            encoder?.release()
            encoder = null
            startEncoder(size)
            encoder?.requestKeyframe()
        } catch (e: Exception) {
            Log.w(TAG, "Restart failed", e)
            stop(StopReason.CODEC_ERROR, e.message ?: "Could not resize the stream")
        }
    }

    @Suppress("DEPRECATION")
    private fun encodeSizeForDisplay(): VideoSize {
        val display = getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
        val metrics = DisplayMetrics()
        display.getRealMetrics(metrics)
        dpi = metrics.densityDpi
        val mode = display.mode
        val top = topScreenSize(mode.physicalWidth, mode.physicalHeight, display.rotation)
        val size = encodeSize(top.width, top.height, settings.resolution)
        Log.i(
            TAG,
            "physical=${mode.physicalWidth}x${mode.physicalHeight} rotation=${display.rotation} " +
                "realMetrics=${metrics.widthPixels}x${metrics.heightPixels} encode=${size.width}x${size.height}",
        )
        return size
    }

    private fun deviceName(): String =
        Settings.Global.getString(contentResolver, Settings.Global.DEVICE_NAME)
            ?.takeIf { it.isNotBlank() }
            ?: Build.MODEL

    private fun stop(reason: StopReason, message: String) {
        if (!stopping.compareAndSet(false, true)) return
        session.stop(reason)
        publish(message)
        Thread({
            client?.close(sendBye = true)
            lifecycle.withLock { releaseAll() }
            main.post {
                val next = pendingStart
                pendingStart = null
                if (next != null) {
                    restart(next)
                } else {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf(lastStartId)
                }
            }
        }, "cast-stop").start()
    }

    private fun restart(intent: Intent) {
        session = SenderSession()
        control = newControl()
        client = null
        encoder = null
        audio = null
        virtualDisplay = null
        currentSize = null
        tvName = intent.getStringExtra(EXTRA_TV_NAME).orEmpty()
        stopping.set(false)
        started.set(true)
        startInForeground()
        begin(intent)
    }

    private fun newControl() = Executors.newSingleThreadExecutor { Thread(it, "cast-control") }

    private fun runControl(block: () -> Unit) {
        try {
            control.execute(block)
        } catch (e: RejectedExecutionException) {
            Log.d(TAG, "Control task rejected", e)
        }
    }

    private fun acquireWifiLock() {
        val manager = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        val lock = manager.createWifiLock(WifiManager.WIFI_MODE_FULL_LOW_LATENCY, TAG)
        lock.setReferenceCounted(false)
        lock.acquire()
        wifiLock = lock
    }

    private fun releaseWifiLock() {
        try {
            wifiLock?.takeIf { it.isHeld }?.release()
        } catch (e: Exception) {
            Log.d(TAG, "Wifi lock release failed", e)
        }
        wifiLock = null
    }

    private fun releaseAll() {
        if (displayListenerRegistered) {
            getSystemService(DisplayManager::class.java).unregisterDisplayListener(displayListener)
            displayListenerRegistered = false
        }
        try {
            audio?.stop()
        } catch (e: Exception) {
            Log.d(TAG, "Audio release failed", e)
        }
        audio = null
        try {
            virtualDisplay?.surface = null
        } catch (e: Exception) {
            Log.d(TAG, "Surface detach failed", e)
        }
        try {
            encoder?.release()
        } catch (e: Exception) {
            Log.d(TAG, "Encoder release failed", e)
        }
        try {
            virtualDisplay?.release()
        } catch (e: Exception) {
            Log.d(TAG, "Display release failed", e)
        }
        encoder = null
        virtualDisplay = null
        try {
            client?.close(sendBye = false)
        } catch (e: Exception) {
            Log.d(TAG, "Client close failed", e)
        }
        try {
            projection?.let {
                it.unregisterCallback(projectionCallback)
                it.stop()
            }
        } catch (e: Exception) {
            Log.d(TAG, "Projection release failed", e)
        }
        projection = null
        releaseWifiLock()
        control.shutdown()
    }

    private fun publish(message: String) {
        val current = status
        val text = message.ifEmpty { current.message }
        status = CastStatus(session.state, tvName, if (session.state is SenderState.Stopped) text else "")
        sendBroadcast(Intent(ACTION_STATE).setPackage(packageName))
    }

    companion object {
        const val ACTION_START = "com.thorcast.sender.START"
        const val ACTION_STOP = "com.thorcast.sender.STOP"
        const val ACTION_STATE = "com.thorcast.sender.STATE"
        const val EXTRA_RESULT_CODE = "resultCode"
        const val EXTRA_RESULT_DATA = "resultData"
        const val EXTRA_HOST = "host"
        const val EXTRA_PORT = "port"
        const val EXTRA_TV_NAME = "tvName"

        private const val TAG = "ThorCast"
        private const val SETTLE_SLICE_MS = 50L
        private const val CHANNEL_ID = "cast"
        private const val NOTIFICATION_ID = 1

        @Volatile
        var status: CastStatus = CastStatus(SenderState.Idle, "", "")
            private set
    }
}
