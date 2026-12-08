// SPDX-License-Identifier: GPL-3.0-or-later
// Adapted from CapivaConnect for Android's (formerly Elo) EloService by Mateus Seiboth.
package org.lineageos.capivaconnect.service

import android.app.Notification
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import android.os.IBinder
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.lineageos.capivaconnect.Connect
import org.lineageos.capivaconnect.R
import org.lineageos.capivaconnect.core.ConnectSettings
import org.lineageos.capivaconnect.core.NotificationChannels
import org.lineageos.capivaconnect.core.Notifier
import org.lineageos.capivaconnect.core.runQuietly
import org.lineageos.capivaconnect.ui.SettingsActivity

/**
 * Keeps the link up while the main switch is on: discovery (UDP 1716 and mDNS), the TCP server,
 * the connections and the plugins. A foreground service (`connectedDevice`) with a silent
 * notification; it stops itself, closing every port, when the switch goes off.
 */
class ConnectService : Service() {
    private var multicastLock: WifiManager.MulticastLock? = null
    private var retryJob: Job? = null
    private var stopObserving: () -> Unit = {}

    private val networkCallback =
        object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = Connect.links.refresh()

            override fun onLost(network: Network) = Connect.links.refresh()
        }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        startForeground(NOTIFICATION_ID, buildNotification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        if (!ConnectSettings.isEnabled(contentResolver)) {
            stopSelf()
            return
        }
        multicastLock =
            getSystemService(WifiManager::class.java)?.createMulticastLock("capivaconnect")?.apply {
                setReferenceCounted(false)
                acquire()
            }
        Connect.scope.launch { Connect.startNetwork() }
        registerNetworkCallback()
        retryJob = Connect.scope.launch { retryPairedDevices() }
        stopObserving = ConnectSettings.observe(contentResolver) { isOn -> if (!isOn) stopSelf() }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_REFRESH) Connect.links.refresh()
        return START_STICKY
    }

    override fun onDestroy() {
        stopObserving()
        retryJob?.cancel()
        runQuietly { getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(networkCallback) }
        Connect.scope.launch { Connect.stopNetwork() }
        multicastLock?.release()
        super.onDestroy()
    }

    private fun registerNetworkCallback() {
        val request =
            NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .addTransportType(NetworkCapabilities.TRANSPORT_ETHERNET)
                .build()
        runQuietly { getSystemService(ConnectivityManager::class.java).registerNetworkCallback(request, networkCallback) }
    }

    /** While a paired phone is out of reach, the announcement goes out again now and then. */
    private suspend fun retryPairedDevices() {
        while (true) {
            delay(RETRY_INTERVAL_MS)
            val hasMissing = Connect.registry.snapshots.value.any { it.isPaired && !it.isReachable }
            if (hasMissing) Connect.links.broadcastIdentity()
        }
    }

    private fun buildNotification(): Notification =
        Notification.Builder(this, NotificationChannels.SERVICE)
            .setSmallIcon(R.drawable.ic_phone_link)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(getString(R.string.service_running))
            .setShowWhen(false)
            .setContentIntent(Notifier.activityIntent(this, 0, Intent(this, SettingsActivity::class.java)))
            .build()

    companion object {
        private const val NOTIFICATION_ID = 1
        private const val RETRY_INTERVAL_MS = 60_000L
        private const val ACTION_REFRESH = "org.lineageos.capivaconnect.REFRESH"

        fun start(context: Context) {
            runQuietly { context.startForegroundService(Intent(context, ConnectService::class.java)) }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, ConnectService::class.java))
        }

        /** Looks for phones again (the settings screen's refresh). */
        fun refresh(context: Context) {
            runQuietly { context.startForegroundService(Intent(context, ConnectService::class.java).setAction(ACTION_REFRESH)) }
        }
    }
}

/** Starts the link after a restart or an update, when the main switch is on. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (ConnectSettings.isEnabled(context.contentResolver)) ConnectService.start(context)
    }
}
