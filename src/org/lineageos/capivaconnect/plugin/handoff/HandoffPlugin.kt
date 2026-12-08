// SPDX-License-Identifier: GPL-3.0-or-later
package org.lineageos.capivaconnect.plugin.handoff

import android.app.Notification
import android.content.Context
import android.content.Intent
import android.net.Uri
import org.lineageos.capivaconnect.R
import org.lineageos.capivaconnect.core.NotificationChannels
import org.lineageos.capivaconnect.core.Notifier
import org.lineageos.capivaconnect.device.Device
import org.lineageos.capivaconnect.hub.LinkInfo
import org.lineageos.capivaconnect.hub.RecentLinks
import org.lineageos.capivaconnect.plugin.PacketHandler
import org.lineageos.capivaconnect.plugin.Plugin
import org.lineageos.capivaconnect.protocol.Packet
import org.lineageos.capivaconnect.protocol.PacketTypes

/**
 * Handoff (`elo.handoff`): the phone suggests continuing here. It only suggests: the link shows as
 * a notification and in the phone panel, and opens when the person clicks it.
 */
class HandoffPlugin(private val context: Context) : Plugin() {
    override val key = "handoff"
    override val outgoingTypes = setOf(PacketTypes.ELO_HANDOFF)
    override val handlers = mapOf(PacketTypes.ELO_HANDOFF to PacketHandler { device, packet, _ -> onHandoff(device, packet) })

    private fun onHandoff(device: Device, packet: Packet) {
        if (packet.bool("clear") == true) return Notifier.cancel(context, TAG, device.id.hashCode())
        val url = packet.string("url")?.takeIf { it.isNotBlank() } ?: return
        val title = packet.string("title")?.takeIf { it.isNotBlank() } ?: url
        RecentLinks.remember(device.id, LinkInfo(url, title))
        val open = Intent(Intent.ACTION_VIEW, Uri.parse(url))
        val notification =
            Notification.Builder(context, NotificationChannels.PHONE)
                .setSmallIcon(R.drawable.ic_phone_link)
                .setContentTitle(context.getString(R.string.handoff_title, device.name))
                .setContentText(title)
                .setContentIntent(Notifier.activityIntent(context, device.id.hashCode(), open))
                .setAutoCancel(true)
                .build()
        Notifier.show(context, TAG, device.id.hashCode(), notification)
    }

    private companion object {
        const val TAG = "handoff"
    }
}
