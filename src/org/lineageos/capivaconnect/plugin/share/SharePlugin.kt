// SPDX-License-Identifier: GPL-3.0-or-later
// Adapted from CapivaConnect for Android's (formerly Elo) SharePlugin and FileSender by Mateus Seiboth.
package org.lineageos.capivaconnect.plugin.share

import android.app.Notification
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.util.Patterns
import java.io.InputStream
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import org.lineageos.capivaconnect.Connect
import org.lineageos.capivaconnect.R
import org.lineageos.capivaconnect.core.Downloads
import org.lineageos.capivaconnect.core.NotificationChannels
import org.lineageos.capivaconnect.core.Notifier
import org.lineageos.capivaconnect.device.Device
import org.lineageos.capivaconnect.hub.LinkInfo
import org.lineageos.capivaconnect.hub.RecentLinks
import org.lineageos.capivaconnect.link.IncomingPayload
import org.lineageos.capivaconnect.link.OutgoingPayload
import org.lineageos.capivaconnect.link.PayloadListener
import org.lineageos.capivaconnect.plugin.PacketHandler
import org.lineageos.capivaconnect.plugin.Plugin
import org.lineageos.capivaconnect.protocol.Packet
import org.lineageos.capivaconnect.protocol.PacketTypes

/** A file ready to send: its stream is opened while the permission to read it lasts. */
private class PendingFile(val name: String, val size: Long, val input: InputStream)

/**
 * Files, links and text both ways. From the phone: files land in Downloads/CapivaConnect, a link
 * opens in the browser of this computer ("open on PC") and text goes to the clipboard.
 */
class SharePlugin(private val context: Context) : Plugin() {
    override val key = "share"
    override val outgoingTypes = setOf(PacketTypes.SHARE_REQUEST, PacketTypes.SHARE_REQUEST_UPDATE)
    override val handlers =
        mapOf(
            PacketTypes.SHARE_REQUEST to PacketHandler(::onShareRequest),
            PacketTypes.SHARE_REQUEST_UPDATE to PacketHandler { _, _, _ -> },
        )

    private val main = Handler(Looper.getMainLooper())

    /** What came: each body key has its own handling, in this order. */
    private val strategies: List<Pair<String, (Device, Packet, IncomingPayload?) -> Unit>> =
        listOf(
            "filename" to { device, packet, payload -> payload?.let { receiveFile(device, packet, it) } },
            "url" to { device, packet, _ -> receiveUrl(device, packet.string("url").orEmpty()) },
            "text" to { device, packet, _ -> receiveText(device, packet.string("text").orEmpty()) },
        )

    private fun onShareRequest(device: Device, packet: Packet, payload: IncomingPayload?) {
        strategies.firstOrNull { (field, _) -> packet.has(field) }?.second?.invoke(device, packet, payload)
    }

    private fun receiveFile(device: Device, packet: Packet, payload: IncomingPayload) {
        val filename = packet.string("filename") ?: "file"
        Connect.scope.launch {
            val uri = runCatching { payload.open().use { Downloads.save(context, filename, it) } }.getOrNull()
            val title = uri?.let { context.getString(R.string.share_file_received, filename, device.name) } ?: context.getString(R.string.share_file_failed, device.name)
            val open = uri?.let { Downloads.viewIntent(it, Downloads.mimeOf(filename)) }
            notify(title, null, open)
        }
    }

    private fun receiveUrl(device: Device, url: String) {
        if (url.isEmpty()) return
        RecentLinks.remember(device.id, LinkInfo(url, url))
        val open = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        // The person sent it to this computer to open it here; a notification is the fallback.
        val isOpened = runCatching { context.startActivity(open) }.isSuccess
        if (!isOpened) notify(context.getString(R.string.share_url_received, device.name), url, open)
    }

    private fun receiveText(device: Device, text: String) {
        if (text.isEmpty()) return
        main.post {
            context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(context.getString(R.string.app_name), text))
        }
        notify(context.getString(R.string.share_text_received, device.name), text, null)
    }

    private fun notify(title: String, text: String?, open: Intent?) {
        val builder =
            Notification.Builder(context, NotificationChannels.TRANSFERS)
                .setSmallIcon(R.drawable.ic_phone_link)
                .setContentTitle(title)
                .setAutoCancel(true)
        text?.let { builder.setContentText(it).setStyle(Notification.BigTextStyle().bigText(it)) }
        open?.let { builder.setContentIntent(Notifier.activityIntent(context, Notifier.newId(), it)) }
        Notifier.show(context, Notifier.newId(), builder.build())
    }

    /** A link goes as `url` (the phone opens it), anything else as `text`. */
    fun sendText(deviceId: String, text: String) {
        val device = Connect.registry.find(deviceId) ?: return
        val trimmed = text.trim()
        val field = if (Patterns.WEB_URL.matcher(trimmed).matches()) "url" else "text"
        device.send(Packet.create(PacketTypes.SHARE_REQUEST) { put(field, trimmed) })
    }

    /** Opens every file now: the permission to read what was shared ends with the screen. */
    fun sendFiles(deviceId: String, uris: List<Uri>) {
        val device = Connect.registry.find(deviceId) ?: return
        val files = uris.mapNotNull(::openFile)
        if (files.isEmpty()) return
        Connect.scope.launch { upload(device, files) }
    }

    private fun openFile(uri: Uri): PendingFile? =
        runCatching {
                val resolver = context.contentResolver
                val (name, size) =
                    resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                        if (!cursor.moveToFirst()) return@use null
                        val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                        val name = cursor.getString(cursor.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME))
                        val size = if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) cursor.getLong(sizeIndex) else -1L
                        name to size
                    } ?: ((uri.lastPathSegment ?: "file") to -1L)
                val input = resolver.openInputStream(uri) ?: return null
                PendingFile(name ?: "file", size, input)
            }
            .getOrNull()

    private suspend fun upload(device: Device, files: List<PendingFile>) {
        val total = files.sumOf { it.size.coerceAtLeast(0) }
        device.send(
            Packet.create(PacketTypes.SHARE_REQUEST_UPDATE) {
                put("numberOfFiles", files.size)
                put("totalPayloadSize", total)
            }
        )
        val failures = files.count { file -> !uploadOne(device, file, files.size, total) }
        val title =
            if (failures > 0) context.getString(R.string.share_send_failed, device.name)
            else context.resources.getQuantityString(R.plurals.share_sent, files.size, files.size, device.name)
        notify(title, null, null)
    }

    private suspend fun uploadOne(device: Device, file: PendingFile, count: Int, total: Long): Boolean {
        val done = CompletableDeferred<Boolean>()
        val packet =
            Packet.create(PacketTypes.SHARE_REQUEST) {
                put("filename", file.name)
                put("open", false)
                put("numberOfFiles", count)
                put("totalPayloadSize", total)
            }
        val listener =
            object : PayloadListener {
                override fun onFinished() {
                    done.complete(true)
                }

                override fun onFailed(error: Throwable) {
                    done.complete(false)
                }
            }
        if (!device.sendWithPayload(packet, OutgoingPayload(file.size) { file.input }, listener)) {
            file.input.close()
            return false
        }
        return done.await()
    }
}
