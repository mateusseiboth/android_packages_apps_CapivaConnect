// SPDX-License-Identifier: GPL-3.0-or-later
// Adapted from CapivaConnect for Android's (formerly Elo) GalleryBrowserPlugin by Mateus Seiboth.
package org.lineageos.capivaconnect.plugin.gallery

import android.app.Notification
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.launch
import org.json.JSONObject
import org.lineageos.capivaconnect.Connect
import org.lineageos.capivaconnect.R
import org.lineageos.capivaconnect.core.Downloads
import org.lineageos.capivaconnect.core.NotificationChannels
import org.lineageos.capivaconnect.core.Notifier
import org.lineageos.capivaconnect.device.Device
import org.lineageos.capivaconnect.hub.Images
import org.lineageos.capivaconnect.hub.PhonePhoto
import org.lineageos.capivaconnect.link.IncomingPayload
import org.lineageos.capivaconnect.plugin.DeviceStates
import org.lineageos.capivaconnect.plugin.PacketHandler
import org.lineageos.capivaconnect.plugin.Plugin
import org.lineageos.capivaconnect.protocol.Packet
import org.lineageos.capivaconnect.protocol.PacketTypes
import org.lineageos.capivaconnect.protocol.longOf
import org.lineageos.capivaconnect.protocol.stringOf

/**
 * The phone's latest photos (`elo.gallery`): the newest items with thumbnails for the phone panel,
 * and the full file on demand, saved in Downloads/CapivaConnect and opened in the viewer.
 */
class GalleryPlugin(private val context: Context) : Plugin() {
    override val key = "gallery"
    override val outgoingTypes = setOf(PacketTypes.ELO_GALLERY_REQUEST)
    override val handlers =
        mapOf(
            PacketTypes.ELO_GALLERY_ITEMS to PacketHandler { device, packet, _ -> onItems(device, packet) },
            PacketTypes.ELO_GALLERY_THUMBNAIL to PacketHandler(::onThumbnail),
            PacketTypes.ELO_GALLERY_FILE to PacketHandler(::onFile),
            PacketTypes.ELO_GALLERY_CHANGED to PacketHandler { device, _, _ -> refresh(device.id) },
        )

    val photos = DeviceStates<List<PhonePhoto>>()

    /** What to do with each file asked for: open it or only save it. */
    private val pendingFiles = ConcurrentHashMap<String, Boolean>()

    override fun onConnected(device: Device) = refresh(device.id)

    override fun onDisconnected(device: Device) = photos.remove(device.id)

    /** Asks for the newest photos again (on connect, when one is taken and when the panel opens). */
    fun refresh(deviceId: String) =
        request(deviceId) {
            put("requestItems", true)
            put("limit", RECENT_COUNT)
        }

    fun open(deviceId: String, itemId: String) = fetch(deviceId, itemId, shouldOpen = true)

    fun save(deviceId: String, itemId: String) = fetch(deviceId, itemId, shouldOpen = false)

    private fun fetch(deviceId: String, itemId: String, shouldOpen: Boolean) {
        pendingFiles[itemId] = shouldOpen
        request(deviceId) { put("requestFile", itemId) }
    }

    private fun request(deviceId: String, body: JSONObject.() -> Unit) {
        Connect.registry.find(deviceId)?.send(Packet.create(PacketTypes.ELO_GALLERY_REQUEST, body))
    }

    /** Only the pages of the whole gallery: an album's page is somebody else's. */
    private fun onItems(device: Device, packet: Packet) {
        if (packet.has("album")) return
        val known = photos[device.id].orEmpty().associateBy { it.id }
        val items = packet.objects("items").mapNotNull(::toPhoto).take(RECENT_COUNT).map { it.copy(thumbnail = known[it.id]?.thumbnail) }
        photos[device.id] = items
        items.filter { it.thumbnail == null }.forEach { item ->
            request(device.id) {
                put("requestThumbnail", item.id)
                put("size", THUMBNAIL_REQUEST_SIZE)
            }
        }
    }

    /** `missing: true` without a payload: the item has no thumbnail and keeps its placeholder. */
    private fun onThumbnail(device: Device, packet: Packet, payload: IncomingPayload?) {
        val itemId = packet.string("itemId") ?: return
        val source = payload ?: return
        Connect.scope.launch {
            val bytes = runCatching { source.readBytes() }.getOrNull() ?: return@launch
            val thumbnail = Images.shrink(bytes, THUMBNAIL_SIZE, Bitmap.CompressFormat.JPEG) ?: return@launch
            photos.update(device.id, { emptyList() }) { list -> list.map { if (it.id == itemId) it.copy(thumbnail = thumbnail) else it } }
        }
    }

    private fun onFile(device: Device, packet: Packet, payload: IncomingPayload?) {
        val source = payload ?: return
        val itemId = packet.string("itemId").orEmpty()
        val filename = packet.string("filename") ?: "photo.jpg"
        val shouldOpen = pendingFiles.remove(itemId) ?: true
        Connect.scope.launch {
            val uri = runCatching { source.open().use { Downloads.save(context, filename, it) } }.getOrNull()
            onSaved(device, filename, packet.string("mime") ?: Downloads.mimeOf(filename), uri, shouldOpen)
        }
    }

    private fun onSaved(device: Device, filename: String, mime: String, uri: Uri?, shouldOpen: Boolean) {
        if (uri == null) return notify(context.getString(R.string.gallery_failed, device.name), null, mime)
        if (shouldOpen) {
            runCatching { context.startActivity(Downloads.viewIntent(uri, mime)) }
            return
        }
        notify(context.getString(R.string.gallery_saved, filename), uri, mime)
    }

    private fun notify(title: String, uri: Uri?, mime: String) {
        val builder =
            Notification.Builder(context, NotificationChannels.TRANSFERS)
                .setSmallIcon(R.drawable.ic_phone_link)
                .setContentTitle(title)
                .setAutoCancel(true)
        uri?.let { builder.setContentIntent(Notifier.activityIntent(context, Notifier.newId(), Downloads.viewIntent(it, mime))) }
        Notifier.show(context, Notifier.newId(), builder.build())
    }

    private fun toPhoto(json: JSONObject): PhonePhoto? {
        val id = json.stringOf("id") ?: return null
        return PhonePhoto(
            id = id,
            filename = json.stringOf("filename") ?: id,
            mime = json.stringOf("mime") ?: "image/jpeg",
            takenAt = json.longOf("takenAt") ?: 0,
            thumbnail = null,
        )
    }

    private companion object {
        const val RECENT_COUNT = 10
        const val THUMBNAIL_REQUEST_SIZE = 256
        const val THUMBNAIL_SIZE = 192
    }
}
