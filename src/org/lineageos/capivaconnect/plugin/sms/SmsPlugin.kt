// SPDX-License-Identifier: GPL-3.0-or-later
package org.lineageos.capivaconnect.plugin.sms

import org.json.JSONArray
import org.json.JSONObject
import org.lineageos.capivaconnect.Connect
import org.lineageos.capivaconnect.device.Device
import org.lineageos.capivaconnect.plugin.DeviceStates
import org.lineageos.capivaconnect.plugin.PacketHandler
import org.lineageos.capivaconnect.plugin.Plugin
import org.lineageos.capivaconnect.protocol.Packet
import org.lineageos.capivaconnect.protocol.PacketTypes
import org.lineageos.capivaconnect.protocol.longOf
import org.lineageos.capivaconnect.protocol.objectsOf
import org.lineageos.capivaconnect.protocol.stringOf

/** One SMS or MMS of the phone. [isSent] when the phone sent it (Telephony's type 2). */
data class SmsMessage(
    val id: Long,
    val threadId: Long,
    val addresses: List<String>,
    val body: String,
    val date: Long,
    val isSent: Boolean,
    val isRead: Boolean,
    val subscriptionId: Int,
)

/** A conversation: its newest message and, once opened, its messages oldest first. */
data class SmsThread(val threadId: Long, val latest: SmsMessage, val messages: List<SmsMessage> = emptyList(), val isLoaded: Boolean = false) {
    /** The other side's numbers: the person, or everyone in a group. */
    val addresses: List<String>
        get() = latest.addresses
}

/**
 * Messages of the phone (KDE Connect's SMS plugin, version 2): the conversations, a conversation's
 * messages, sending and replying. The phone pushes new messages by itself once asked for the list.
 * Contacts are not sent by the phone app: the numbers show as they are.
 */
class SmsPlugin : Plugin() {
    override val key = "sms"
    override val outgoingTypes = setOf(PacketTypes.SMS_REQUEST_CONVERSATIONS, PacketTypes.SMS_REQUEST_CONVERSATION, PacketTypes.SMS_REQUEST)
    override val handlers = mapOf(PacketTypes.SMS_MESSAGES to PacketHandler { device, packet, _ -> onMessages(device, packet) })

    /** Conversations by thread id, per device. */
    val threads = DeviceStates<Map<Long, SmsThread>>()

    override fun onConnected(device: Device) = requestConversations(device.id)

    override fun onDisconnected(device: Device) = threads.remove(device.id)

    fun requestConversations(deviceId: String) {
        Connect.registry.find(deviceId)?.send(Packet.create(PacketTypes.SMS_REQUEST_CONVERSATIONS) { put("version", PROTOCOL_VERSION) })
    }

    /** The newest [PAGE_SIZE] messages of a conversation. */
    fun requestConversation(deviceId: String, threadId: Long) {
        threads.update(deviceId, { emptyMap() }) { current ->
            current[threadId]?.let { current + (threadId to it.copy(isLoaded = true)) } ?: current
        }
        Connect.registry.find(deviceId)?.send(
            Packet.create(PacketTypes.SMS_REQUEST_CONVERSATION) {
                put("threadID", threadId)
                put("numberToRequest", PAGE_SIZE)
            }
        )
    }

    /** Sends [body] to [addresses]; the phone sends the sent message back, so it shows in the thread. */
    fun send(deviceId: String, addresses: List<String>, body: String, subscriptionId: Int = -1) {
        if (body.isBlank() || addresses.isEmpty()) return
        Connect.registry.find(deviceId)?.send(
            Packet.create(PacketTypes.SMS_REQUEST) {
                put("version", PROTOCOL_VERSION)
                put("addresses", JSONArray().apply { addresses.forEach { put(JSONObject().put("address", it)) } })
                put("messageBody", body.trim())
                if (subscriptionId >= 0) put("subID", subscriptionId)
            }
        )
    }

    private fun onMessages(device: Device, packet: Packet) {
        val messages = packet.objects("messages").mapNotNull(::toMessage)
        if (messages.isEmpty()) return
        threads.update(device.id, { emptyMap() }) { current -> messages.groupBy { it.threadId }.entries.fold(current, ::merge) }
    }

    private fun merge(current: Map<Long, SmsThread>, entry: Map.Entry<Long, List<SmsMessage>>): Map<Long, SmsThread> {
        val (threadId, incoming) = entry
        val newest = incoming.maxBy { it.date }
        val thread = current[threadId]
        val latest = thread?.latest?.takeIf { it.date >= newest.date } ?: newest
        val messages = ((thread?.messages.orEmpty()) + incoming).distinctBy { it.id to it.isSent }.sortedBy { it.date }
        return current + (threadId to SmsThread(threadId, latest, messages, thread?.isLoaded == true))
    }

    private fun toMessage(json: JSONObject): SmsMessage? {
        val threadId = json.longOf("thread_id") ?: return null
        return SmsMessage(
            id = json.longOf("_id") ?: 0,
            threadId = threadId,
            addresses = json.objectsOf("addresses").mapNotNull { it.stringOf("address") },
            body = json.stringOf("body").orEmpty(),
            date = json.longOf("date") ?: 0,
            isSent = json.longOf("type")?.toInt() == TYPE_SENT,
            isRead = json.longOf("read")?.toInt() != 0,
            subscriptionId = json.longOf("sub_id")?.toInt() ?: -1,
        )
    }

    private companion object {
        const val PROTOCOL_VERSION = 2
        const val PAGE_SIZE = 50
        /** Telephony.Sms.MESSAGE_TYPE_SENT. */
        const val TYPE_SENT = 2
    }
}
