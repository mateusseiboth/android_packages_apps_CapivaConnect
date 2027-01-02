// SPDX-License-Identifier: GPL-3.0-or-later
// Ported from CapivaConnect for Android's (formerly Elo) NotificationsPlugin by Mateus Seiboth: here this
// computer's notifications go to the phone.
package org.lineageos.capivaconnect.plugin.notifications

import android.app.ActivityOptions
import android.app.Notification
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.graphics.drawable.Icon
import android.os.Bundle
import android.service.notification.StatusBarNotification
import android.util.Log
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import org.json.JSONArray
import org.json.JSONObject
import org.lineageos.capivaconnect.Connect
import org.lineageos.capivaconnect.core.runQuietly
import org.lineageos.capivaconnect.device.Device
import org.lineageos.capivaconnect.link.OutgoingPayload
import org.lineageos.capivaconnect.notifications.PcNotificationListener
import org.lineageos.capivaconnect.plugin.PacketHandler
import org.lineageos.capivaconnect.plugin.Plugin
import org.lineageos.capivaconnect.plugin.devicesAccepting
import org.lineageos.capivaconnect.protocol.Packet
import org.lineageos.capivaconnect.protocol.PacketTypes
import org.lineageos.capivaconnect.protocol.jsonArrayOf

/** A pending reply of a notification that takes text. */
private class Repliable(val intent: PendingIntent, val inputs: List<RemoteInput>)

/**
 * This computer's notifications on the phone, with their actions, the reply and dismissal both
 * ways. The phone app shows them only when its "PC notifications" function is on; here the
 * [org.lineageos.capivaconnect.notifications.NotificationFilter] picks the apps.
 */
class NotificationSourcePlugin(private val context: Context) : Plugin(), PcNotificationListener.Sink {
    override val key = "notification_source"
    override val outgoingTypes = setOf(PacketTypes.NOTIFICATION)
    override val handlers =
        mapOf(
            PacketTypes.NOTIFICATION_REQUEST to PacketHandler { device, packet, _ -> onRequest(device, packet) },
            PacketTypes.NOTIFICATION_ACTION to PacketHandler { _, packet, _ -> onAction(packet) },
            PacketTypes.NOTIFICATION_REPLY to PacketHandler { _, packet, _ -> onReply(packet) },
        )

    private val actions = ConcurrentHashMap<String, List<Notification.Action>>()
    private val replies = ConcurrentHashMap<String, Repliable>()
    private val sentIcons = ConcurrentHashMap<String, String>()

    override fun onStart(context: Context) {
        PcNotificationListener.sink = this
    }

    override fun onStop(context: Context) {
        if (PcNotificationListener.sink === this) PcNotificationListener.sink = null
    }

    override fun onListenerReady(listener: PcNotificationListener) = Unit

    /** On connecting, the phone gets the notifications already on screen, silently. */
    override fun onConnected(device: Device) = sendExisting(device)

    private fun sendExisting(device: Device) {
        val listener = PcNotificationListener.current ?: return
        val active = runCatching { listener.activeNotifications }.getOrNull().orEmpty()
        active.forEach { sbn -> buildPacket(sbn, isSilent = true)?.let { send(device, it) } }
    }

    override fun onPosted(sbn: StatusBarNotification) {
        val built = buildPacket(sbn, isSilent = false) ?: return
        devicesAccepting(PacketTypes.NOTIFICATION).forEach { send(it, built) }
    }

    override fun onRemoved(sbn: StatusBarNotification) {
        actions.remove(sbn.key)
        sentIcons.keys.removeAll { it.endsWith("|${sbn.key}") }
        if (!isMirrorable(sbn)) return
        val packet =
            Packet.create(PacketTypes.NOTIFICATION) {
                put("id", sbn.key)
                put("isCancel", true)
            }
        devicesAccepting(PacketTypes.NOTIFICATION).forEach { it.send(packet) }
    }

    /** The icon goes only when it changed; the hash always, so the phone uses the one it has. */
    private fun send(device: Device, built: BuiltNotification) {
        val icon = built.icon
        val hash = built.iconHash
        if (icon == null || hash == null || sentIcons.put("${device.id}|${built.key}", hash) == hash) {
            device.send(built.packet)
            return
        }
        device.sendWithPayload(built.packet, OutgoingPayload(icon.size.toLong()) { icon.inputStream() })
    }

    private class BuiltNotification(val key: String, val packet: Packet, val icon: ByteArray?, val iconHash: String?)

    /** Services, ongoing events, group summaries, media controls and the phone's own mirrors stay here. */
    private fun isMirrorable(sbn: StatusBarNotification): Boolean {
        val notification = sbn.notification
        val blockedFlags =
            Notification.FLAG_FOREGROUND_SERVICE or Notification.FLAG_ONGOING_EVENT or Notification.FLAG_LOCAL_ONLY or Notification.FLAG_GROUP_SUMMARY
        if (notification.flags and blockedFlags != 0) return false
        if (notification.category == Notification.CATEGORY_TRANSPORT) return false
        if (sbn.packageName == context.packageName) return false
        return Connect.notificationFilter.isAllowed(sbn.packageName)
    }

    private fun buildPacket(sbn: StatusBarNotification, isSilent: Boolean): BuiltNotification? {
        if (!isMirrorable(sbn)) return null
        val notification = sbn.notification
        val extras = notification.extras
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: extras.getCharSequence(Notification.EXTRA_TEXT))?.toString().orEmpty()
        val iconBytes = extractIcon(sbn)?.let(::toPng)
        val iconHash = iconBytes?.let(::md5)
        val replyId = registerReply(notification)
        val packet =
            Packet.create(PacketTypes.NOTIFICATION) {
                put("id", sbn.key)
                put("appName", appName(sbn.packageName))
                put("title", title)
                put("text", text)
                put("ticker", listOf(title, text).filter { it.isNotEmpty() }.joinToString(": "))
                put("isClearable", sbn.isClearable)
                put("time", sbn.postTime.toString())
                put("silent", isSilent)
                iconHash?.let { put("payloadHash", it) }
                replyId?.let { put("requestReplyId", it) }
                putActions(sbn.key, notification)
                putConversation(extras)
            }
        return BuiltNotification(sbn.key, packet, iconBytes, iconHash)
    }

    private fun JSONObject.putActions(key: String, notification: Notification) {
        val usable = notification.actions.orEmpty().filter { it.title != null && it.remoteInputs.isNullOrEmpty() }
        if (usable.isEmpty()) return
        actions[key] = usable
        put("actions", jsonArrayOf(usable.map { it.title.toString() }))
    }

    private fun JSONObject.putConversation(extras: Bundle) {
        val messages = extras.getParcelableArray(Notification.EXTRA_MESSAGES, Bundle::class.java).orEmpty()
        if (messages.isEmpty()) return
        val conversation = JSONArray()
        messages.forEach { message ->
            conversation.put(
                JSONObject()
                    .put("sender", message.getCharSequence("sender")?.toString().orEmpty())
                    .put("content", message.getCharSequence("text")?.toString().orEmpty())
            )
        }
        put("conversation", conversation)
    }

    private fun registerReply(notification: Notification): String? {
        val action = notification.actions.orEmpty().firstOrNull { !it.remoteInputs.isNullOrEmpty() && it.actionIntent != null } ?: return null
        val id = UUID.randomUUID().toString()
        replies[id] = Repliable(action.actionIntent, action.remoteInputs.toList())
        return id
    }

    private fun appName(packageName: String): String =
        runCatching {
                val info = context.packageManager.getApplicationInfo(packageName, 0)
                context.packageManager.getApplicationLabel(info).toString()
            }
            .getOrDefault(packageName)

    private fun extractIcon(sbn: StatusBarNotification): Bitmap? =
        runCatching {
                val foreign = context.createPackageContext(sbn.packageName, 0)
                val icon: Icon = sbn.notification.getLargeIcon() ?: sbn.notification.smallIcon ?: return null
                icon.loadDrawable(foreign)?.let(::toBitmap)
            }
            .getOrNull()

    private fun toBitmap(drawable: Drawable): Bitmap {
        val size = drawable.intrinsicWidth.takeIf { it in 65..128 } ?: ICON_SIZE
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        drawable.setBounds(0, 0, size, size)
        drawable.draw(Canvas(bitmap))
        return bitmap
    }

    private fun toPng(bitmap: Bitmap): ByteArray = ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 90, it) }.toByteArray()

    private fun md5(bytes: ByteArray): String = MessageDigest.getInstance("MD5").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 0xFF) }

    private fun onRequest(device: Device, packet: Packet) {
        packet.string("cancel")?.let { key ->
            runQuietly { PcNotificationListener.current?.cancelNotification(key) }
            return
        }
        if (packet.bool("request") == true) sendExisting(device)
    }

    private fun onAction(packet: Packet) {
        val key = packet.string("key") ?: return
        val action = findAction(actions[key].orEmpty(), packet.int("actionIndex"), packet.string("action")) ?: return
        runCatching { sendForUser(action.actionIntent) }.onFailure { Log.w(TAG, "action failed", it) }
    }

    /**
     * The tapped action: by its place in the sent list ("actionIndex"), checked against the title
     * in case the notification changed since; by the title alone for peers that send no index.
     */
    private fun findAction(usable: List<Notification.Action>, index: Int?, title: String?): Notification.Action? {
        val byIndex = index?.let(usable::getOrNull)?.takeIf { title == null || it.title.toString() == title }
        return byIndex ?: usable.firstOrNull { it.title.toString() == title }
    }

    private fun onReply(packet: Packet) {
        val id = packet.string("requestReplyId") ?: return
        val message = packet.string("message") ?: return
        val repliable = replies.remove(id) ?: return
        val results = Bundle().apply { repliable.inputs.forEach { putCharSequence(it.resultKey, message) } }
        val intent = Intent().addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        RemoteInput.addResultsToIntent(repliable.inputs.toTypedArray(), intent, results)
        runCatching { sendForUser(repliable.intent, intent) }.onFailure { Log.w(TAG, "reply failed", it) }
    }

    /**
     * The person tapped on the phone, so an action that opens an activity must open it here even
     * though this app has no window. ALLOW_ALWAYS is the only mode that counts this app's
     * START_ACTIVITIES_FROM_BACKGROUND (platform signature) for a PendingIntent it sends: ALLOWED
     * leaves the permission out and ALLOW_IF_VISIBLE needs a visible window.
     */
    private fun sendForUser(pending: PendingIntent, fillIn: Intent? = null) {
        val options =
            ActivityOptions.makeBasic().setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_ALWAYS).toBundle()
        pending.send(context, 0, fillIn, null, null, null, options)
    }

    private companion object {
        const val TAG = "CapivaConnect/PcNotifications"
        const val ICON_SIZE = 96
    }
}
