// SPDX-License-Identifier: GPL-3.0-or-later
// Adapted from CapivaConnect for Android's (formerly Elo) PcNotificationsPlugin by Mateus Seiboth.
package org.lineageos.capivaconnect.plugin.notifications

import android.app.Notification
import android.app.RemoteInput
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.Icon
import android.util.LruCache
import kotlinx.coroutines.launch
import org.json.JSONObject
import org.lineageos.capivaconnect.Connect
import org.lineageos.capivaconnect.R
import org.lineageos.capivaconnect.core.NotificationChannels
import org.lineageos.capivaconnect.core.Notifier
import org.lineageos.capivaconnect.device.Device
import org.lineageos.capivaconnect.hub.Images
import org.lineageos.capivaconnect.hub.PhoneNotification
import org.lineageos.capivaconnect.link.IncomingPayload
import org.lineageos.capivaconnect.plugin.DeviceStates
import org.lineageos.capivaconnect.plugin.PacketHandler
import org.lineageos.capivaconnect.plugin.Plugin
import org.lineageos.capivaconnect.protocol.Packet
import org.lineageos.capivaconnect.protocol.PacketTypes

/**
 * The phone's notifications on the computer: kept for the phone panel and posted as notifications
 * of this computer, with the app's actions, an inline reply and dismissal synced both ways.
 */
class NotificationsPlugin(private val context: Context) : Plugin() {
    override val key = "notifications"
    override val outgoingTypes = setOf(PacketTypes.NOTIFICATION_REQUEST, PacketTypes.NOTIFICATION_ACTION, PacketTypes.NOTIFICATION_REPLY)
    override val handlers = mapOf(PacketTypes.NOTIFICATION to PacketHandler(::onNotification))

    val notifications = DeviceStates<List<PhoneNotification>>()

    /** App icons by the payload's hash: the phone sends each one once. */
    private val icons = LruCache<String, ByteArray>(ICON_CACHE)

    override fun onConnected(device: Device) {
        device.send(Packet.create(PacketTypes.NOTIFICATION_REQUEST) { put("request", true) })
    }

    override fun onDisconnected(device: Device) {
        notifications.remove(device.id)
    }

    private fun onNotification(device: Device, packet: Packet, payload: IncomingPayload?) {
        val id = packet.string("id") ?: return
        if (packet.bool("isCancel") == true) return remove(device, id)
        val hash = packet.string("payloadHash")
        if (payload == null || hash == null) return receive(device, packet, id, hash?.let { icons.get(it) })
        Connect.scope.launch {
            val icon = runCatching { payload.readBytes() }.getOrNull()?.let { Images.shrink(it, ICON_SIZE, Bitmap.CompressFormat.PNG) }
            icon?.let { icons.put(hash, it) }
            receive(device, packet, id, icon)
        }
    }

    private fun receive(device: Device, packet: Packet, id: String, icon: ByteArray?) {
        val notification =
            PhoneNotification(
                id = id,
                appName = packet.string("appName").orEmpty(),
                title = packet.string("title").orEmpty(),
                text = packet.string("text").orEmpty(),
                time = packet.string("time")?.toLongOrNull() ?: System.currentTimeMillis(),
                icon = icon,
                replyId = packet.string("requestReplyId"),
                actions = packet.strings("actions"),
                isClearable = packet.bool("isClearable") != false,
            )
        notifications.update(device.id, { emptyList() }) { list -> (listOf(notification) + list.filterNot { it.id == id }).take(MAX_KEPT) }
        if (packet.bool("silent") == true) return
        post(device, notification)
    }

    private fun remove(device: Device, id: String) {
        notifications.update(device.id, { emptyList() }) { list -> list.filterNot { it.id == id } }
        Notifier.cancel(context, tagOf(device.id), id.hashCode())
    }

    private fun post(device: Device, notification: PhoneNotification) {
        val requestCode = (device.id + notification.id).hashCode()
        val builder =
            Notification.Builder(context, NotificationChannels.PHONE)
                .setSmallIcon(R.drawable.ic_phone_link)
                .setContentTitle(notification.title.ifEmpty { notification.appName })
                .setContentText(notification.text)
                .setSubText(context.getString(R.string.phone_notification_subtext, notification.appName, device.name))
                .setStyle(Notification.BigTextStyle().bigText(notification.text))
                .setWhen(notification.time)
                .setShowWhen(true)
                .setAutoCancel(true)
                // The app behind it lives on the phone: a tap closes it here and the phone keeps it.
                .setContentIntent(Notifier.broadcastIntent(context, requestCode, NotificationActionReceiver.tap(context, device.id, notification.id)))
        notification.icon?.let { bytes -> BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.let { builder.setLargeIcon(Icon.createWithBitmap(it)) } }
        if (notification.isClearable) {
            builder.setDeleteIntent(Notifier.broadcastIntent(context, requestCode, NotificationActionReceiver.dismiss(context, device.id, notification.id)))
        }
        notification.replyId?.let { replyId -> builder.addAction(replyAction(requestCode, device.id, notification.id, replyId)) }
        notification.actions.forEachIndexed { index, action ->
            val intent = NotificationActionReceiver.action(context, device.id, notification.id, action, index)
            builder.addAction(Notification.Action.Builder(null, action, Notifier.broadcastIntent(context, requestCode + index + 1, intent)).build())
        }
        Notifier.show(context, tagOf(device.id), notification.id.hashCode(), builder.build())
    }

    private fun replyAction(requestCode: Int, deviceId: String, id: String, replyId: String): Notification.Action {
        val input = RemoteInput.Builder(NotificationActionReceiver.KEY_REPLY).setLabel(context.getString(R.string.action_reply)).build()
        val intent = NotificationActionReceiver.reply(context, deviceId, id, replyId)
        val pending = Notifier.broadcastIntent(context, requestCode + REPLY_OFFSET, intent, isMutable = true)
        return Notification.Action.Builder(null, context.getString(R.string.action_reply), pending).addRemoteInput(input).build()
    }

    private fun tagOf(deviceId: String) = "phone:$deviceId"

    /**
     * [index] is the action's place in the list the phone sent, so two actions with the same title
     * stay apart; without it (the panel sends only the title) it is looked up here. The title still
     * goes for peers that match by it.
     */
    fun sendAction(deviceId: String, id: String, action: String, index: Int? = null) {
        val actionIndex = index ?: findActionIndex(deviceId, id, action)
        send(deviceId, PacketTypes.NOTIFICATION_ACTION) {
            put("key", id)
            put("action", action)
            actionIndex?.let { put("actionIndex", it) }
        }
    }

    private fun findActionIndex(deviceId: String, id: String, action: String): Int? =
        notifications[deviceId]?.firstOrNull { it.id == id }?.actions?.indexOf(action)?.takeIf { it >= 0 }

    /** A tap on the body: there is nothing of the phone's app to open here, so it only closes here. */
    fun closeHere(deviceId: String, id: String) = Notifier.cancel(context, tagOf(deviceId), id.hashCode())

    /** The reply goes to the phone; the notification here is done. */
    fun sendReply(deviceId: String, id: String, replyId: String, message: String) {
        send(deviceId, PacketTypes.NOTIFICATION_REPLY) {
            put("requestReplyId", replyId)
            put("message", message)
        }
        Notifier.cancel(context, tagOf(deviceId), id.hashCode())
    }

    fun dismiss(deviceId: String, id: String) {
        send(deviceId, PacketTypes.NOTIFICATION_REQUEST) { put("cancel", id) }
        notifications.update(deviceId, { emptyList() }) { list -> list.filterNot { it.id == id } }
        Notifier.cancel(context, tagOf(deviceId), id.hashCode())
    }

    private fun send(deviceId: String, type: String, body: JSONObject.() -> Unit) {
        Connect.registry.find(deviceId)?.send(Packet.create(type, body))
    }

    private companion object {
        const val ICON_CACHE = 64
        const val ICON_SIZE = 48
        const val MAX_KEPT = 20
        const val REPLY_OFFSET = 100
    }
}

/** The buttons of the posted notifications: dismiss, the app's actions, the reply and a tap on the body. */
class NotificationActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val plugin = Connect.plugins.get<NotificationsPlugin>()
        val deviceId = intent.getStringExtra(EXTRA_DEVICE) ?: return
        val id = intent.getStringExtra(EXTRA_ID) ?: return
        val strategies: Map<String, () -> Unit> =
            mapOf(
                ACTION_DISMISS to { plugin.dismiss(deviceId, id) },
                ACTION_INVOKE to { onInvoke(plugin, deviceId, id, intent) },
                ACTION_REPLY to { onReply(plugin, deviceId, id, intent) },
                ACTION_TAP to { plugin.closeHere(deviceId, id) },
            )
        strategies[intent.action]?.invoke()
    }

    private fun onInvoke(plugin: NotificationsPlugin, deviceId: String, id: String, intent: Intent) {
        val index = intent.getIntExtra(EXTRA_INDEX, NO_INDEX).takeIf { it != NO_INDEX }
        plugin.sendAction(deviceId, id, intent.getStringExtra(EXTRA_ACTION).orEmpty(), index)
    }

    private fun onReply(plugin: NotificationsPlugin, deviceId: String, id: String, intent: Intent) {
        val replyId = intent.getStringExtra(EXTRA_REPLY_ID) ?: return
        val message = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(KEY_REPLY)?.toString() ?: return
        plugin.sendReply(deviceId, id, replyId, message)
    }

    companion object {
        const val KEY_REPLY = "reply"
        private const val EXTRA_DEVICE = "device"
        private const val EXTRA_ID = "id"
        private const val EXTRA_ACTION = "action"
        private const val EXTRA_INDEX = "index"
        private const val NO_INDEX = -1
        private const val EXTRA_REPLY_ID = "replyId"
        private const val ACTION_DISMISS = "org.lineageos.capivaconnect.NOTIFICATION_DISMISS"
        private const val ACTION_INVOKE = "org.lineageos.capivaconnect.NOTIFICATION_ACTION"
        private const val ACTION_REPLY = "org.lineageos.capivaconnect.NOTIFICATION_REPLY"
        private const val ACTION_TAP = "org.lineageos.capivaconnect.NOTIFICATION_TAP"

        private fun base(context: Context, action: String, deviceId: String, id: String) =
            Intent(context, NotificationActionReceiver::class.java).setAction(action).putExtra(EXTRA_DEVICE, deviceId).putExtra(EXTRA_ID, id)

        fun dismiss(context: Context, deviceId: String, id: String) = base(context, ACTION_DISMISS, deviceId, id)

        fun action(context: Context, deviceId: String, id: String, action: String, index: Int) =
            base(context, ACTION_INVOKE, deviceId, id).putExtra(EXTRA_ACTION, action).putExtra(EXTRA_INDEX, index)

        fun tap(context: Context, deviceId: String, id: String) = base(context, ACTION_TAP, deviceId, id)

        fun reply(context: Context, deviceId: String, id: String, replyId: String) =
            base(context, ACTION_REPLY, deviceId, id).putExtra(EXTRA_REPLY_ID, replyId)
    }
}
