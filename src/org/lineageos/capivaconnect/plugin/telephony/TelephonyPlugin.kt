// SPDX-License-Identifier: GPL-3.0-or-later
package org.lineageos.capivaconnect.plugin.telephony

import android.app.Notification
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import org.lineageos.capivaconnect.Connect
import org.lineageos.capivaconnect.R
import org.lineageos.capivaconnect.core.NotificationChannels
import org.lineageos.capivaconnect.core.Notifier
import org.lineageos.capivaconnect.device.Device
import org.lineageos.capivaconnect.hub.PhoneCall
import org.lineageos.capivaconnect.plugin.DeviceStates
import org.lineageos.capivaconnect.plugin.PacketHandler
import org.lineageos.capivaconnect.plugin.Plugin
import org.lineageos.capivaconnect.protocol.Packet
import org.lineageos.capivaconnect.protocol.PacketTypes

/**
 * Calls on the phone, read only: a ringing call shows with silence, answer and decline (the phone
 * app's `elo.telephony.action`), a missed one stays as a notification.
 */
class TelephonyPlugin(private val context: Context) : Plugin() {
    override val key = "telephony"
    override val outgoingTypes = setOf(PacketTypes.TELEPHONY_REQUEST_MUTE, PacketTypes.ELO_TELEPHONY_ACTION)
    override val handlers = mapOf(PacketTypes.TELEPHONY to PacketHandler { device, packet, _ -> onTelephony(device, packet) })

    val calls = DeviceStates<PhoneCall>()

    /** What each event shows. */
    private val events: Map<String, (Device, PhoneCall) -> Unit> =
        mapOf(
            EVENT_RINGING to { device, call -> showCall(device, call, R.string.call_ringing, RINGING_ACTIONS) },
            EVENT_TALKING to { device, call -> showCall(device, call, R.string.call_talking, TALKING_ACTIONS) },
            EVENT_MISSED to { device, call -> showMissed(device, call) },
        )

    override fun onDisconnected(device: Device) {
        calls.remove(device.id)
        Notifier.cancel(context, TAG, device.id.hashCode())
    }

    private fun onTelephony(device: Device, packet: Packet) {
        val event = packet.string("event") ?: return
        val call = PhoneCall(event, packet.string("contactName"), packet.string("phoneNumber"))
        if (packet.bool("isCancel") == true) return endCall(device)
        val show = events[event] ?: return
        if (event == EVENT_MISSED) calls.remove(device.id) else calls[device.id] = call
        show(device, call)
    }

    private fun endCall(device: Device) {
        calls.remove(device.id)
        Notifier.cancel(context, TAG, device.id.hashCode())
    }

    private fun showCall(device: Device, call: PhoneCall, title: Int, actions: List<Pair<String, Int>>) {
        val builder =
            Notification.Builder(context, NotificationChannels.CALLS)
                .setSmallIcon(R.drawable.ic_phone_link)
                .setContentTitle(context.getString(title, callerOf(call)))
                .setContentText(device.name)
                .setCategory(Notification.CATEGORY_CALL)
                .setOngoing(true)
        actions.forEachIndexed { index, (action, label) ->
            val intent = CallActionReceiver.intent(context, device.id, action)
            val pending = Notifier.broadcastIntent(context, device.id.hashCode() + index, intent)
            builder.addAction(Notification.Action.Builder(null, context.getString(label), pending).build())
        }
        Notifier.show(context, TAG, device.id.hashCode(), builder.build())
    }

    private fun showMissed(device: Device, call: PhoneCall) {
        val notification =
            Notification.Builder(context, NotificationChannels.CALLS)
                .setSmallIcon(R.drawable.ic_phone_link)
                .setContentTitle(context.getString(R.string.call_missed, callerOf(call)))
                .setContentText(device.name)
                .setAutoCancel(true)
                .build()
        Notifier.show(context, TAG, device.id.hashCode(), notification)
    }

    private fun callerOf(call: PhoneCall): String =
        call.contactName?.takeIf { it.isNotBlank() } ?: call.phoneNumber?.takeIf { it.isNotBlank() } ?: context.getString(R.string.call_unknown)

    /** [action] is "mute", or the phone app's "answer", "reject" and "hangup". */
    fun sendAction(deviceId: String, action: String) {
        val device = Connect.registry.find(deviceId) ?: return
        if (action == ACTION_MUTE) {
            device.send(Packet.create(PacketTypes.TELEPHONY_REQUEST_MUTE))
            return
        }
        device.send(Packet.create(PacketTypes.ELO_TELEPHONY_ACTION) { put("action", action) })
    }

    companion object {
        private const val TAG = "call"
        const val ACTION_MUTE = "mute"
        const val EVENT_RINGING = "ringing"
        const val EVENT_TALKING = "talking"
        const val EVENT_MISSED = "missedCall"

        private val RINGING_ACTIONS = listOf("answer" to R.string.call_answer, "reject" to R.string.call_reject, ACTION_MUTE to R.string.call_mute)
        private val TALKING_ACTIONS = listOf("hangup" to R.string.call_hang_up)
    }
}

class CallActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val deviceId = intent.getStringExtra(EXTRA_DEVICE) ?: return
        val action = intent.getStringExtra(EXTRA_ACTION) ?: return
        Connect.plugins.get<TelephonyPlugin>().sendAction(deviceId, action)
    }

    companion object {
        private const val EXTRA_DEVICE = "device"
        private const val EXTRA_ACTION = "action"

        fun intent(context: Context, deviceId: String, action: String): Intent =
            Intent(context, CallActionReceiver::class.java).setAction("org.lineageos.capivaconnect.CALL_$action")
                .putExtra(EXTRA_DEVICE, deviceId)
                .putExtra(EXTRA_ACTION, action)
    }
}
