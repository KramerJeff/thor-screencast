package com.thorcast.receiver

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.provider.Settings
import android.util.Log
import com.thorcast.protocol.ProtocolInfo

class ServiceAdvertiser(private val context: Context) {

    private val nsd = context.getSystemService(Context.NSD_SERVICE) as NsdManager
    private var listener: NsdManager.RegistrationListener? = null

    val deviceName: String
        get() = Settings.Global.getString(context.contentResolver, Settings.Global.DEVICE_NAME)
            ?.takeIf { it.isNotBlank() }
            ?: Build.MODEL

    @Synchronized
    fun register() {
        if (listener != null) return
        val info = NsdServiceInfo().apply {
            serviceName = deviceName
            serviceType = ProtocolInfo.SERVICE_TYPE
            port = ProtocolInfo.PORT
        }
        val registration = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(serviceInfo: NsdServiceInfo) {
                Log.i(TAG, "Registered as ${serviceInfo.serviceName}")
            }

            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                Log.w(TAG, "Registration failed: $errorCode")
                clearIfCurrent(this)
            }

            override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) {
                Log.i(TAG, "Unregistered")
            }

            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                Log.w(TAG, "Unregistration failed: $errorCode")
            }
        }
        try {
            nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, registration)
            listener = registration
        } catch (e: Exception) {
            Log.w(TAG, "registerService threw", e)
        }
    }

    @Synchronized
    fun unregister() {
        val current = listener ?: return
        listener = null
        try {
            nsd.unregisterService(current)
        } catch (e: Exception) {
            Log.w(TAG, "unregisterService threw", e)
        }
    }

    @Synchronized
    private fun clearIfCurrent(registration: NsdManager.RegistrationListener) {
        if (listener === registration) listener = null
    }

    private companion object {
        const val TAG = "ServiceAdvertiser"
    }
}
