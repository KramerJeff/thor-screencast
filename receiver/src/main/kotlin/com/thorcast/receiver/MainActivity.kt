package com.thorcast.receiver

import android.content.Context
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import com.thorcast.protocol.Packet
import com.thorcast.protocol.ProtocolInfo
import com.thorcast.protocol.ReceiverSession
import java.io.IOException
import java.net.Inet4Address
import java.net.NetworkInterface

class MainActivity : AppCompatActivity(), ScreenController, StreamListener {

    private val session = ReceiverSession()
    private lateinit var advertiser: ServiceAdvertiser
    private lateinit var server: StreamServer
    private lateinit var root: FrameLayout
    private lateinit var surfaceView: SurfaceView
    private lateinit var waiting: View
    private lateinit var nameView: TextView
    private lateinit var addressView: TextView
    private lateinit var errorView: TextView
    private lateinit var backCallback: OnBackPressedCallback

    private var wifiLock: WifiManager.WifiLock? = null

    @Volatile
    private var surface: Surface? = null

    @Volatile
    private var videoWidth = 0

    @Volatile
    private var videoHeight = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        root = findViewById(R.id.root)
        surfaceView = findViewById(R.id.surface)
        waiting = findViewById(R.id.waiting)
        nameView = findViewById(R.id.tv_name)
        addressView = findViewById(R.id.tv_address)
        errorView = findViewById(R.id.tv_error)
        advertiser = ServiceAdvertiser(applicationContext)
        server = StreamServer(session, this)
        surfaceView.holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) {
                surface = holder.surface
            }

            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
                surface = holder.surface
            }

            override fun surfaceDestroyed(holder: SurfaceHolder) {
                surface = null
                server.stopCurrent()
            }
        })
        root.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> applyVideoSize() }
        backCallback = object : OnBackPressedCallback(false) {
            override fun handleOnBackPressed() {
                server.stopCurrent()
            }
        }
        onBackPressedDispatcher.addCallback(this, backCallback)
    }

    override fun onStart() {
        super.onStart()
        hideSystemUi()
        showWaitingNow()
        nameView.text = advertiser.deviceName
        val address = localAddress()
        addressView.text = if (address == null) {
            getString(R.string.unknown_address)
        } else {
            getString(R.string.waiting_address, address, ProtocolInfo.PORT)
        }
        try {
            server.start()
            errorView.visibility = View.GONE
            advertiser.register()
        } catch (e: IOException) {
            Log.w(TAG, "Server start failed", e)
            errorView.text = getString(R.string.port_busy, ProtocolInfo.PORT)
            errorView.visibility = View.VISIBLE
        }
    }

    override fun onStop() {
        advertiser.unregister()
        server.stop()
        showWaitingNow()
        super.onStop()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemUi()
    }

    override fun onStreamAccepted(hello: Packet.Hello, control: StreamControl): StreamSink =
        StreamPipeline(hello, control, { surface }, this)

    override fun showStreaming() {
        runOnUiThread {
            waiting.visibility = View.GONE
            window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            backCallback.isEnabled = true
            acquireWifiLock()
        }
    }

    override fun resizeVideo(width: Int, height: Int) {
        videoWidth = width
        videoHeight = height
        runOnUiThread { applyVideoSize() }
    }

    override fun showWaiting() {
        runOnUiThread { showWaitingNow() }
    }

    private fun showWaitingNow() {
        waiting.visibility = View.VISIBLE
        window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        backCallback.isEnabled = false
        releaseWifiLock()
        videoWidth = 0
        videoHeight = 0
        val params = surfaceView.layoutParams
        params.width = ViewGroup.LayoutParams.MATCH_PARENT
        params.height = ViewGroup.LayoutParams.MATCH_PARENT
        surfaceView.layoutParams = params
    }

    private fun acquireWifiLock() {
        if (wifiLock?.isHeld == true) return
        val manager = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            WifiManager.WIFI_MODE_FULL_LOW_LATENCY
        } else {
            @Suppress("DEPRECATION")
            WifiManager.WIFI_MODE_FULL_HIGH_PERF
        }
        val lock = manager.createWifiLock(mode, TAG)
        lock.setReferenceCounted(false)
        lock.acquire()
        wifiLock = lock
    }

    private fun releaseWifiLock() {
        try {
            wifiLock?.takeIf { it.isHeld }?.release()
        } catch (e: RuntimeException) {
            Log.d(TAG, "Wifi lock release failed", e)
        }
        wifiLock = null
    }

    private fun applyVideoSize() {
        val vw = videoWidth
        val vh = videoHeight
        val cw = root.width
        val ch = root.height
        if (vw <= 0 || vh <= 0 || cw <= 0 || ch <= 0) return
        val scale = minOf(cw.toFloat() / vw, ch.toFloat() / vh)
        val targetWidth = (vw * scale).toInt().coerceAtLeast(1)
        val targetHeight = (vh * scale).toInt().coerceAtLeast(1)
        val params = surfaceView.layoutParams
        if (params.width != targetWidth || params.height != targetHeight) {
            params.width = targetWidth
            params.height = targetHeight
            surfaceView.layoutParams = params
        }
    }

    @Suppress("DEPRECATION")
    private fun hideSystemUi() {
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or
            View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
            View.SYSTEM_UI_FLAG_LAYOUT_STABLE
    }

    private fun localAddress(): String? = try {
        NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { it.inetAddresses.toList() }
            .filterIsInstance<Inet4Address>()
            .firstOrNull { !it.isLoopbackAddress }
            ?.hostAddress
    } catch (e: Exception) {
        null
    }

    private companion object {
        const val TAG = "ThorCast"
    }
}
