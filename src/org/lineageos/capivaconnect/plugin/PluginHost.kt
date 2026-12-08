// SPDX-License-Identifier: GPL-3.0-or-later
// Ported from CapivaConnect for Android (formerly Elo) by Mateus Seiboth.
package org.lineageos.capivaconnect.plugin

import android.content.Context
import android.util.Log
import org.lineageos.capivaconnect.device.Device
import org.lineageos.capivaconnect.link.IncomingPayload
import org.lineageos.capivaconnect.plugin.battery.BatteryPlugin
import org.lineageos.capivaconnect.plugin.clipboard.ClipboardPlugin
import org.lineageos.capivaconnect.plugin.connectivity.ConnectivityPlugin
import org.lineageos.capivaconnect.plugin.findmyphone.FindMyPhonePlugin
import org.lineageos.capivaconnect.plugin.gallery.GalleryPlugin
import org.lineageos.capivaconnect.plugin.handoff.HandoffPlugin
import org.lineageos.capivaconnect.plugin.media.MediaPlugin
import org.lineageos.capivaconnect.plugin.media.MediaSourcePlugin
import org.lineageos.capivaconnect.plugin.notifications.NotificationSourcePlugin
import org.lineageos.capivaconnect.plugin.notifications.NotificationsPlugin
import org.lineageos.capivaconnect.plugin.ping.PingPlugin
import org.lineageos.capivaconnect.plugin.share.SharePlugin
import org.lineageos.capivaconnect.plugin.sms.SmsPlugin
import org.lineageos.capivaconnect.plugin.telephony.TelephonyPlugin
import org.lineageos.capivaconnect.protocol.Packet

/** Builds every plugin of the computer's side. */
object PluginFactory {
    fun create(context: Context): List<Plugin> =
        listOf(
            BatteryPlugin(context),
            ConnectivityPlugin(),
            MediaPlugin(),
            MediaSourcePlugin(context),
            NotificationsPlugin(context),
            NotificationSourcePlugin(context),
            SmsPlugin(),
            TelephonyPlugin(context),
            GalleryPlugin(context),
            SharePlugin(context),
            ClipboardPlugin(context),
            FindMyPhonePlugin(context),
            HandoffPlugin(context),
            PingPlugin(context),
        )
}

/** Joins the plugins in one packet type to handler map. */
class PluginHost(private val context: Context, val all: List<Plugin>) {
    private val router: Map<String, PacketHandler> = all.flatMap { it.handlers.entries }.associate { it.key to it.value }

    inline fun <reified T : Plugin> get(): T = all.filterIsInstance<T>().first()

    fun incomingCapabilities(): List<String> = router.keys.sorted()

    fun outgoingCapabilities(): List<String> = all.flatMap { it.outgoingTypes }.distinct().sorted()

    fun dispatch(device: Device, packet: Packet, payload: IncomingPayload?) {
        val handler = router[packet.type]
        if (handler == null) {
            Log.d(TAG, "no handler for ${packet.type}")
            return
        }
        handler.handle(device, packet, payload)
    }

    fun start() = all.forEach { plugin -> guard(plugin) { plugin.onStart(context) } }

    fun stop() = all.forEach { plugin -> guard(plugin) { plugin.onStop(context) } }

    fun onConnected(device: Device) = all.forEach { plugin -> guard(plugin) { plugin.onConnected(device) } }

    fun onDisconnected(device: Device) = all.forEach { plugin -> guard(plugin) { plugin.onDisconnected(device) } }

    private fun guard(plugin: Plugin, block: () -> Unit) {
        runCatching(block).onFailure { Log.e(TAG, "error in plugin ${plugin.key}", it) }
    }

    private companion object {
        const val TAG = "CapivaConnect/Plugins"
    }
}
