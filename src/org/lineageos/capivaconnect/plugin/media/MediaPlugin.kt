// SPDX-License-Identifier: GPL-3.0-or-later
// Adapted from CapivaConnect for Android's (formerly Elo) MprisRemotePlugin by Mateus Seiboth.
package org.lineageos.capivaconnect.plugin.media

import android.graphics.Bitmap
import android.os.SystemClock
import kotlinx.coroutines.launch
import org.json.JSONObject
import org.lineageos.capivaconnect.Connect
import org.lineageos.capivaconnect.device.Device
import org.lineageos.capivaconnect.hub.Images
import org.lineageos.capivaconnect.hub.PhoneMedia
import org.lineageos.capivaconnect.hub.PhonePlayer
import org.lineageos.capivaconnect.link.IncomingPayload
import org.lineageos.capivaconnect.plugin.DeviceStates
import org.lineageos.capivaconnect.plugin.PacketHandler
import org.lineageos.capivaconnect.plugin.Plugin
import org.lineageos.capivaconnect.protocol.Packet
import org.lineageos.capivaconnect.protocol.PacketTypes

/** Controls the phone's media players (`mpris`), with their covers, from the phone panel. */
class MediaPlugin : Plugin() {
    override val key = "media"
    override val outgoingTypes = setOf(PacketTypes.MPRIS_REQUEST)
    override val handlers = mapOf(PacketTypes.MPRIS to PacketHandler(::onMpris))

    val media = DeviceStates<PhoneMedia>()

    override fun onConnected(device: Device) {
        device.send(Packet.create(PacketTypes.MPRIS_REQUEST) { put("requestPlayerList", true) })
    }

    override fun onDisconnected(device: Device) = media.remove(device.id)

    private fun onMpris(device: Device, packet: Packet, payload: IncomingPayload?) {
        if (packet.has("playerList")) return onPlayerList(device, packet)
        val name = packet.string("player") ?: return
        if (packet.bool("transferringAlbumArt") == true && payload != null) {
            receiveAlbumArt(device, name, packet.string("albumArtUrl").orEmpty(), payload)
            return
        }
        val before = media[device.id]?.players?.get(name)
        media.update(device.id, ::PhoneMedia) { current ->
            val player = merge(current.players[name] ?: PhonePlayer(name), packet)
            current.copy(players = current.players + (name to player))
        }
        val after = media[device.id]?.players?.get(name) ?: return
        if (after.albumArtUrl != before?.albumArtUrl) requestAlbumArt(device, after)
    }

    private fun onPlayerList(device: Device, packet: Packet) {
        val names = packet.strings("playerList")
        media.update(device.id, ::PhoneMedia) { current ->
            current.copy(
                players = names.associateWith { current.players[it] ?: PhonePlayer(it) },
                supportsAlbumArt = packet.bool("supportAlbumArtPayload") ?: current.supportsAlbumArt,
            )
        }
        names.forEach { name ->
            device.send(
                Packet.create(PacketTypes.MPRIS_REQUEST) {
                    put("player", name)
                    put("requestNowPlaying", true)
                }
            )
        }
    }

    /** Status packets may be partial: only what came changes. */
    private fun merge(player: PhonePlayer, packet: Packet): PhonePlayer {
        val newUrl = packet.string("albumArtUrl")
        return player.copy(
            title = packet.string("title") ?: player.title,
            artist = packet.string("artist") ?: player.artist,
            album = packet.string("album") ?: player.album,
            isPlaying = packet.bool("isPlaying") ?: player.isPlaying,
            position = packet.long("pos") ?: player.currentPosition(),
            length = packet.long("length") ?: player.length,
            canPlay = packet.bool("canPlay") ?: player.canPlay,
            canPause = packet.bool("canPause") ?: player.canPause,
            canGoNext = packet.bool("canGoNext") ?: player.canGoNext,
            canGoPrevious = packet.bool("canGoPrevious") ?: player.canGoPrevious,
            canSeek = packet.bool("canSeek") ?: player.canSeek,
            albumArtUrl = newUrl ?: player.albumArtUrl,
            art = if (newUrl != null && newUrl != player.albumArtUrl) null else player.art,
            updatedAt = SystemClock.elapsedRealtime(),
        )
    }

    private fun requestAlbumArt(device: Device, player: PhonePlayer) {
        val url = player.albumArtUrl
        if (url.isEmpty() || media[device.id]?.supportsAlbumArt != true) return
        device.send(
            Packet.create(PacketTypes.MPRIS_REQUEST) {
                put("player", player.name)
                put("albumArtUrl", url)
            }
        )
    }

    private fun receiveAlbumArt(device: Device, name: String, url: String, payload: IncomingPayload) {
        Connect.scope.launch {
            val bytes = runCatching { payload.readBytes() }.getOrNull() ?: return@launch
            val art = Images.shrink(bytes, ART_SIZE, Bitmap.CompressFormat.JPEG) ?: return@launch
            media.update(device.id, ::PhoneMedia) { current ->
                val player = current.players[name]?.takeIf { it.albumArtUrl == url } ?: return@update current
                current.copy(players = current.players + (name to player.copy(art = art)))
            }
        }
    }

    /** [action] is MPRIS's: PlayPause, Play, Pause, Next or Previous. */
    fun sendAction(deviceId: String, player: String, action: String) = request(deviceId, player) { put("action", action) }

    fun seekTo(deviceId: String, player: String, positionMs: Long) = request(deviceId, player) { put("SetPosition", positionMs) }

    private fun request(deviceId: String, player: String, body: JSONObject.() -> Unit) {
        Connect.registry.find(deviceId)?.send(
            Packet.create(PacketTypes.MPRIS_REQUEST) {
                put("player", player)
                body()
            }
        )
    }

    private companion object {
        const val ART_SIZE = 320
    }
}
