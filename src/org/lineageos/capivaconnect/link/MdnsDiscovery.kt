// SPDX-License-Identifier: GPL-3.0-or-later
// Ported from CapivaConnect for Android (formerly Elo) by Mateus Seiboth.
package org.lineageos.capivaconnect.link

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.util.Log
import java.net.InetAddress
import java.util.ArrayDeque
import org.lineageos.capivaconnect.core.runQuietly
import org.lineageos.capivaconnect.protocol.PROTOCOL_VERSION

/**
 * mDNS `_kdeconnect._udp`: registers this computer (TXT `id`, `protocol`) and looks for the others.
 * When one is found our UDP identity goes straight to its address, as KDE Connect does: the other
 * side then connects to us.
 */
class MdnsDiscovery(
    context: Context,
    private val deviceId: String,
    private val onPeerFound: (InetAddress) -> Unit,
) {
    private val nsd = context.getSystemService(NsdManager::class.java)
    private var registration: NsdManager.RegistrationListener? = null
    private var discovery: NsdManager.DiscoveryListener? = null
    private val pending = ArrayDeque<NsdServiceInfo>()
    private var isResolving = false

    @Synchronized
    fun start(tcpPort: Int) {
        register(tcpPort)
        discover()
    }

    @Synchronized
    fun stop() {
        registration?.let { runQuietly { nsd.unregisterService(it) } }
        discovery?.let { runQuietly { nsd.stopServiceDiscovery(it) } }
        registration = null
        discovery = null
        pending.clear()
    }

    @Synchronized
    fun restartDiscovery() {
        discovery?.let { runQuietly { nsd.stopServiceDiscovery(it) } }
        discovery = null
        discover()
    }

    private fun register(tcpPort: Int) {
        if (registration != null) return
        val info =
            NsdServiceInfo().apply {
                serviceName = deviceId
                serviceType = SERVICE_TYPE
                port = tcpPort
                setAttribute("id", deviceId)
                setAttribute("protocol", PROTOCOL_VERSION.toString())
            }
        val listener =
            object : NsdManager.RegistrationListener {
                override fun onServiceRegistered(serviceInfo: NsdServiceInfo) = Unit

                override fun onRegistrationFailed(serviceInfo: NsdServiceInfo?, errorCode: Int) {
                    Log.w(TAG, "mDNS registration failed: $errorCode")
                }

                override fun onServiceUnregistered(serviceInfo: NsdServiceInfo?) = Unit

                override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo?, errorCode: Int) = Unit
            }
        runCatching { nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener) }.onSuccess { registration = listener }
    }

    private fun discover() {
        if (discovery != null) return
        val listener =
            object : NsdManager.DiscoveryListener {
                override fun onDiscoveryStarted(serviceType: String?) = Unit

                override fun onDiscoveryStopped(serviceType: String?) = Unit

                override fun onStartDiscoveryFailed(serviceType: String?, errorCode: Int) {
                    Log.w(TAG, "mDNS discovery failed: $errorCode")
                }

                override fun onStopDiscoveryFailed(serviceType: String?, errorCode: Int) = Unit

                override fun onServiceLost(serviceInfo: NsdServiceInfo?) = Unit

                override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                    if (serviceInfo.serviceName == deviceId) return
                    enqueue(serviceInfo)
                }
            }
        runCatching { nsd.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener) }.onSuccess { discovery = listener }
    }

    /** NsdManager resolves one service at a time. */
    @Synchronized
    private fun enqueue(info: NsdServiceInfo) {
        pending.add(info)
        resolveNext()
    }

    @Synchronized
    private fun resolveNext() {
        if (isResolving) return
        val next = pending.poll() ?: return
        isResolving = true
        @Suppress("DEPRECATION")
        nsd.resolveService(
            next,
            object : NsdManager.ResolveListener {
                override fun onResolveFailed(serviceInfo: NsdServiceInfo?, errorCode: Int) = onResolved(null)

                override fun onServiceResolved(serviceInfo: NsdServiceInfo) = onResolved(serviceInfo)
            },
        )
    }

    private fun onResolved(info: NsdServiceInfo?) {
        @Suppress("DEPRECATION")
        val host = info?.host
        host?.let(onPeerFound)
        synchronized(this) { isResolving = false }
        resolveNext()
    }

    private companion object {
        const val TAG = "CapivaConnect/Mdns"
        const val SERVICE_TYPE = "_kdeconnect._udp"
    }
}
