// SPDX-License-Identifier: GPL-3.0-or-later
package org.lineageos.capivaconnect

import android.app.Application
import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.lineageos.capivaconnect.core.CertificateManager
import org.lineageos.capivaconnect.core.LocalDevice
import org.lineageos.capivaconnect.core.NotificationChannels
import org.lineageos.capivaconnect.core.TrustStore
import org.lineageos.capivaconnect.device.DeviceRegistry
import org.lineageos.capivaconnect.hub.PhoneHub
import org.lineageos.capivaconnect.link.LanLinkProvider
import org.lineageos.capivaconnect.plugin.PluginFactory
import org.lineageos.capivaconnect.plugin.PluginHost

/** The app's objects, made once per process from the [ConnectApp]. */
object Connect {
    private lateinit var appContext: Context

    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val localDevice by lazy { LocalDevice(appContext) }
    val certificates by lazy { CertificateManager(appContext, localDevice.deviceId) }
    val trustStore by lazy { TrustStore(appContext) }
    val plugins by lazy { PluginHost(appContext, PluginFactory.create(appContext)) }
    val registry by lazy { DeviceRegistry(appContext, trustStore, plugins) }
    val links by lazy { LanLinkProvider(appContext, localDevice, certificates, trustStore, registry) }
    val hub by lazy { PhoneHub(registry, plugins) }

    fun init(context: Context) {
        appContext = context.applicationContext
        NotificationChannels.create(appContext)
    }

    /** The network side: discovery, ports and plugins. Only while the main switch is on. */
    fun startNetwork() {
        hub.start(scope)
        plugins.start()
        links.start()
        hub.setEnabled(true)
    }

    /** Closes every connection and port. The paired phones stay paired. */
    fun stopNetwork() {
        hub.setEnabled(false)
        links.stop()
        registry.closeAll()
        plugins.stop()
    }
}

class ConnectApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Connect.init(this)
    }
}
