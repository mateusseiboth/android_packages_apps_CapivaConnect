// SPDX-License-Identifier: GPL-3.0-or-later
package org.lineageos.capivaconnect.plugin.ping

import android.app.Notification
import android.content.Context
import org.lineageos.capivaconnect.R
import org.lineageos.capivaconnect.core.NotificationChannels
import org.lineageos.capivaconnect.core.Notifier
import org.lineageos.capivaconnect.device.Device
import org.lineageos.capivaconnect.plugin.PacketHandler
import org.lineageos.capivaconnect.plugin.Plugin
import org.lineageos.capivaconnect.protocol.Packet
import org.lineageos.capivaconnect.protocol.PacketTypes

/** A ping from the phone shows as a notification. */
class PingPlugin(private val context: Context) : Plugin() {
    override val key = "ping"
    override val outgoingTypes = setOf(PacketTypes.PING)
    override val handlers = mapOf(PacketTypes.PING to PacketHandler { device, packet, _ -> onPing(device, packet) })

    private fun onPing(device: Device, packet: Packet) {
        val notification =
            Notification.Builder(context, NotificationChannels.PHONE)
                .setSmallIcon(R.drawable.ic_phone_link)
                .setContentTitle(device.name)
                .setContentText(packet.string("message") ?: context.getString(R.string.ping_received))
                .setAutoCancel(true)
                .build()
        Notifier.show(context, Notifier.newId(), notification)
    }
}
