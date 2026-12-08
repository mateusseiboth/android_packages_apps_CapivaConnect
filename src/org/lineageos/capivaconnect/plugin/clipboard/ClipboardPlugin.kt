// SPDX-License-Identifier: GPL-3.0-or-later
// Adapted from CapivaConnect for Android's (formerly Elo) ClipboardPlugin by Mateus Seiboth.
package org.lineageos.capivaconnect.plugin.clipboard

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.core.content.FileProvider
import java.io.File
import kotlinx.coroutines.launch
import org.lineageos.capivaconnect.Connect
import org.lineageos.capivaconnect.R
import org.lineageos.capivaconnect.device.Device
import org.lineageos.capivaconnect.link.IncomingPayload
import org.lineageos.capivaconnect.plugin.PacketHandler
import org.lineageos.capivaconnect.plugin.Plugin
import org.lineageos.capivaconnect.plugin.sendToAll
import org.lineageos.capivaconnect.protocol.Packet
import org.lineageos.capivaconnect.protocol.PacketTypes

/**
 * One clipboard for both devices. Text copied here goes to the phone at once (this app may read
 * the clipboard in the background, READ_CLIPBOARD_IN_BACKGROUND); text, images and files copied on
 * the phone land on this computer's clipboard.
 */
class ClipboardPlugin(private val context: Context) : Plugin() {
    override val key = "clipboard"
    override val outgoingTypes = setOf(PacketTypes.CLIPBOARD, PacketTypes.CLIPBOARD_CONNECT)
    override val handlers =
        mapOf(
            PacketTypes.CLIPBOARD to PacketHandler { _, packet, _ -> onRemoteText(packet.string("content")) },
            PacketTypes.CLIPBOARD_CONNECT to PacketHandler { _, packet, _ -> onRemoteConnect(packet) },
            PacketTypes.ELO_CLIPBOARD_FILE to PacketHandler { _, packet, payload -> payload?.let { onRemoteFile(packet, it) } },
        )

    private val main = Handler(Looper.getMainLooper())
    private val clipboard: ClipboardManager
        get() = context.getSystemService(ClipboardManager::class.java)

    /** The last text both sides have: what came from the phone is not sent back. */
    @Volatile private var lastContent: String? = null
    @Volatile private var lastTimestamp: Long = 0

    private val listener = ClipboardManager.OnPrimaryClipChangedListener { readAndSend(isForced = false) }

    override fun onStart(context: Context) {
        main.post { clipboard.addPrimaryClipChangedListener(listener) }
    }

    override fun onStop(context: Context) {
        main.post { clipboard.removePrimaryClipChangedListener(listener) }
    }

    override fun onConnected(device: Device) {
        val content = lastContent ?: return
        device.send(
            Packet.create(PacketTypes.CLIPBOARD_CONNECT) {
                put("content", content)
                put("timestamp", lastTimestamp)
            }
        )
    }

    /** Sends the clipboard's text to the phone; [isForced] sends it even when the phone has it. */
    fun readAndSend(isForced: Boolean): Boolean {
        val item = runCatching { clipboard.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0) }.getOrNull() ?: return false
        val text = runCatching { item.coerceToText(context)?.toString() }.getOrNull()?.takeIf { it.isNotEmpty() } ?: return false
        if (!isForced && text == lastContent) return false
        lastContent = text
        lastTimestamp = System.currentTimeMillis()
        sendToAll(Packet.create(PacketTypes.CLIPBOARD) { put("content", text) })
        return true
    }

    private fun onRemoteText(content: String?) {
        if (content.isNullOrEmpty() || content == lastContent) return
        lastContent = content
        lastTimestamp = System.currentTimeMillis()
        main.post { clipboard.setPrimaryClip(ClipData.newPlainText(context.getString(R.string.app_name), content)) }
    }

    /** Only newer than ours: the phone sends its clipboard on every connection. */
    private fun onRemoteConnect(packet: Packet) {
        val timestamp = packet.long("timestamp") ?: 0
        if (timestamp <= lastTimestamp) return
        onRemoteText(packet.string("content"))
    }

    /** An image or file copied on the phone: kept in the cache and put on the clipboard as a content uri. */
    private fun onRemoteFile(packet: Packet, payload: IncomingPayload) {
        val filename = packet.string("filename")?.substringAfterLast('/')?.takeIf { it.isNotBlank() } ?: return
        val mime = packet.string("mime") ?: "application/octet-stream"
        Connect.scope.launch {
            val folder = File(context.cacheDir, CLIP_FOLDER).apply { deleteRecursively(); mkdirs() }
            val file = File(folder, filename)
            val isSaved = runCatching { payload.open().use { input -> file.outputStream().use { input.copyTo(it) } } }.isSuccess
            if (!isSaved) return@launch
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.clipboard", file)
            val clip = ClipData(filename, arrayOf(mime), ClipData.Item(uri))
            lastContent = null
            main.post { clipboard.setPrimaryClip(clip) }
        }
    }

    private companion object {
        const val CLIP_FOLDER = "clipboard"
    }
}
