package com.thorcast.sender

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.thorcast.protocol.Endpoint
import com.thorcast.protocol.ProtocolInfo

data class Tv(val name: String, val endpoint: Endpoint)

@Suppress("DEPRECATION")
class TvDiscovery(context: Context, private val onChanged: (List<Tv>) -> Unit) {

    private val nsd = context.applicationContext.getSystemService(Context.NSD_SERVICE) as NsdManager
    private val main = Handler(Looper.getMainLooper())
    private val lock = Any()
    private val found = LinkedHashMap<String, Tv>()
    private val pending = ArrayDeque<NsdServiceInfo>()
    private var resolving = false
    private var generation = 0
    private var listener: NsdManager.DiscoveryListener? = null

    fun start() {
        synchronized(lock) {
            if (listener != null) return
            val discovery = object : NsdManager.DiscoveryListener {
                override fun onDiscoveryStarted(serviceType: String) = Unit

                override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                    Log.w(TAG, "Discovery start failed: $errorCode")
                    synchronized(lock) { if (listener === this) listener = null }
                }

                override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
                    Log.w(TAG, "Discovery stop failed: $errorCode")
                }

                override fun onDiscoveryStopped(serviceType: String) = Unit

                override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                    synchronized(lock) {
                        if (listener !== this) return
                        pending.addLast(serviceInfo)
                    }
                    resolveNext()
                }

                override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                    synchronized(lock) {
                        pending.removeAll { it.serviceName == serviceInfo.serviceName }
                        found.remove(serviceInfo.serviceName)
                    }
                    publish()
                }
            }
            generation++
            listener = discovery
            try {
                nsd.discoverServices(ProtocolInfo.SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, discovery)
            } catch (e: Exception) {
                Log.w(TAG, "Discovery failed to start", e)
                listener = null
            }
        }
    }

    fun stop() {
        val current: NsdManager.DiscoveryListener?
        synchronized(lock) {
            current = listener
            listener = null
            pending.clear()
            found.clear()
            resolving = false
        }
        if (current != null) {
            try {
                nsd.stopServiceDiscovery(current)
            } catch (e: IllegalArgumentException) {
                Log.d(TAG, "Discovery already stopped", e)
            }
        }
    }

    private fun resolveNext() {
        val next: NsdServiceInfo
        val gen: Int
        synchronized(lock) {
            if (resolving || listener == null) return
            next = pending.removeFirstOrNull() ?: return
            resolving = true
            gen = generation
        }
        try {
            nsd.resolveService(next, object : NsdManager.ResolveListener {
                override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                    val retry: Boolean
                    synchronized(lock) {
                        if (gen != generation) return
                        retry = errorCode == NsdManager.FAILURE_ALREADY_ACTIVE
                        if (retry) pending.addLast(serviceInfo) else resolving = false
                    }
                    if (retry) {
                        main.postDelayed({
                            synchronized(lock) { if (gen == generation) resolving = false }
                            resolveNext()
                        }, RETRY_DELAY_MS)
                    } else {
                        resolveNext()
                    }
                }

                override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                    val address = serviceInfo.host?.hostAddress
                    synchronized(lock) {
                        if (gen != generation) return
                        resolving = false
                        if (address != null && listener != null) {
                            found[serviceInfo.serviceName] = Tv(
                                serviceInfo.serviceName,
                                Endpoint(address, serviceInfo.port),
                            )
                        }
                    }
                    publish()
                    resolveNext()
                }
            })
        } catch (e: Exception) {
            Log.w(TAG, "Resolve failed", e)
            synchronized(lock) { resolving = false }
        }
    }

    private fun publish() {
        val snapshot = synchronized(lock) { found.values.toList() }
        main.post { onChanged(snapshot) }
    }

    private companion object {
        const val TAG = "TvDiscovery"
        const val RETRY_DELAY_MS = 200L
    }
}
