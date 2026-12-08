// SPDX-License-Identifier: GPL-3.0-or-later
// Ported from CapivaConnect for Android's (formerly Elo) MprisReceiverPlugin by Mateus Seiboth: here the
// computer's media sessions are what the phone controls.
package org.lineageos.capivaconnect.plugin.media

import android.content.Context
import android.graphics.Bitmap
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.io.ByteArrayOutputStream
import java.util.concurrent.ConcurrentHashMap
import org.lineageos.capivaconnect.core.runQuietly
import org.lineageos.capivaconnect.device.Device
import org.lineageos.capivaconnect.link.OutgoingPayload
import org.lineageos.capivaconnect.plugin.PacketHandler
import org.lineageos.capivaconnect.plugin.Plugin
import org.lineageos.capivaconnect.plugin.devicesAccepting
import org.lineageos.capivaconnect.protocol.Packet
import org.lineageos.capivaconnect.protocol.PacketTypes
import org.lineageos.capivaconnect.protocol.jsonArrayOf

/** An app of this computer that plays, as the phone sees it. */
private class LocalPlayer(val name: String, val controller: MediaController, onChange: (LocalPlayer) -> Unit) {
    private val callback =
        object : MediaController.Callback() {
            override fun onMetadataChanged(metadata: MediaMetadata?) = onChange(this@LocalPlayer)

            override fun onPlaybackStateChanged(state: PlaybackState?) = onChange(this@LocalPlayer)
        }

    init {
        controller.registerCallback(callback, Handler(Looper.getMainLooper()))
    }

    fun release() = controller.unregisterCallback(callback)

    val art: Bitmap?
        get() = controller.metadata?.let { it.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: it.getBitmap(MediaMetadata.METADATA_KEY_ART) }

    /** Changes only with the track: the phone asks for the cover by it. */
    val artUrl: String
        get() {
            val bitmap = art ?: return ""
            val metadata = controller.metadata
            val track =
                listOf(MediaMetadata.METADATA_KEY_TITLE, MediaMetadata.METADATA_KEY_ARTIST, MediaMetadata.METADATA_KEY_ALBUM)
                    .joinToString("|") { metadata?.getString(it).orEmpty() }
            return "file:///capivaconnect-album-art/${Integer.toHexString(track.hashCode())}-${bitmap.width}x${bitmap.height}.jpg"
        }

    fun has(action: Long): Boolean = (controller.playbackState?.actions ?: 0L) and action != 0L
}

/**
 * The media of this computer on the phone (`mpris` as the source): the phone lists the players,
 * shows what plays with its cover and plays, pauses, skips and seeks. The sessions come from
 * MediaSessionManager (MEDIA_CONTENT_CONTROL, platform signed); CapivaConnect's own sessions, the
 * phone's players, are left out so nothing goes back to where it came from.
 */
class MediaSourcePlugin(private val context: Context) : Plugin() {
    override val key = "media_source"
    override val outgoingTypes = setOf(PacketTypes.MPRIS)
    override val handlers = mapOf(PacketTypes.MPRIS_REQUEST to PacketHandler { device, packet, _ -> onRequest(device, packet) })

    private val players = ConcurrentHashMap<String, LocalPlayer>()
    private val main = Handler(Looper.getMainLooper())
    private val sessionListener = MediaSessionManager.OnActiveSessionsChangedListener { controllers -> rebuild(controllers.orEmpty()) }
    private var isListening = false

    private val sessionManager: MediaSessionManager
        get() = context.getSystemService(MediaSessionManager::class.java)

    override fun onStart(context: Context) {
        main.post(::startListening)
    }

    override fun onStop(context: Context) {
        main.post {
            runQuietly { sessionManager.removeOnActiveSessionsChangedListener(sessionListener) }
            isListening = false
            players.values.forEach(LocalPlayer::release)
            players.clear()
        }
    }

    override fun onConnected(device: Device) {
        main.post {
            startListening()
            sendPlayerList(device)
        }
    }

    private fun startListening() {
        if (isListening) return
        runQuietly {
            sessionManager.addOnActiveSessionsChangedListener(sessionListener, null, main)
            rebuild(sessionManager.getActiveSessions(null))
            isListening = true
        }
    }

    private fun rebuild(controllers: List<MediaController>) {
        players.values.forEach(LocalPlayer::release)
        players.clear()
        controllers.filter { it.packageName != context.packageName }.forEach { controller ->
            val name = appName(controller.packageName)
            players.put(name, LocalPlayer(name, controller, ::onPlayerChanged))?.release()
        }
        devicesAccepting(PacketTypes.MPRIS).forEach(::sendPlayerList)
    }

    private fun onPlayerChanged(player: LocalPlayer) {
        val packet = buildStatus(player)
        devicesAccepting(PacketTypes.MPRIS).forEach { it.send(packet) }
    }

    private fun sendPlayerList(device: Device) {
        device.send(
            Packet.create(PacketTypes.MPRIS) {
                put("playerList", jsonArrayOf(players.keys.toList()))
                put("supportAlbumArtPayload", true)
            }
        )
    }

    private fun onRequest(device: Device, packet: Packet) {
        if (packet.bool("requestPlayerList") == true) {
            main.post {
                startListening()
                sendPlayerList(device)
            }
            return
        }
        val player = packet.string("player")?.let { players[it] } ?: return
        val artUrl = packet.string("albumArtUrl")?.takeIf { it.isNotEmpty() }
        if (artUrl != null) return sendAlbumArt(device, player, artUrl)
        main.post {
            applyCommands(player, packet)
            val wantsStatus = packet.bool("requestNowPlaying") == true || packet.bool("requestVolume") == true || packet.has("setVolume")
            if (wantsStatus) device.send(buildStatus(player))
        }
    }

    private fun applyCommands(player: LocalPlayer, packet: Packet) {
        val controls = player.controller.transportControls
        packet.long("SetPosition")?.let { controls.seekTo(it) }
        packet.long("Seek")?.let { offsetUs -> controls.seekTo(positionOf(player) + offsetUs / 1000) }
        packet.int("setVolume")?.let(::setMusicVolume)
        val action = packet.string("action") ?: return
        val commands: Map<String, () -> Unit> =
            mapOf(
                "Play" to controls::play,
                "Pause" to controls::pause,
                "PlayPause" to { if (isPlaying(player)) controls.pause() else controls.play() },
                "Stop" to controls::stop,
                "Next" to controls::skipToNext,
                "Previous" to controls::skipToPrevious,
            )
        commands[action]?.invoke()
    }

    private fun setMusicVolume(percent: Int) {
        val audio = context.getSystemService(AudioManager::class.java)
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, (percent.coerceIn(0, 100) * max + 50) / 100, 0)
    }

    private fun musicVolume(): Int {
        val audio = context.getSystemService(AudioManager::class.java)
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        return audio.getStreamVolume(AudioManager.STREAM_MUSIC) * 100 / max
    }

    private fun isPlaying(player: LocalPlayer) = player.controller.playbackState?.state == PlaybackState.STATE_PLAYING

    private fun positionOf(player: LocalPlayer): Long {
        val state = player.controller.playbackState ?: return 0
        if (state.state != PlaybackState.STATE_PLAYING) return state.position
        val elapsed = SystemClock.elapsedRealtime() - state.lastPositionUpdateTime
        return state.position + (elapsed * state.playbackSpeed).toLong()
    }

    private fun buildStatus(player: LocalPlayer): Packet {
        val metadata = player.controller.metadata
        val title = metadata?.getString(MediaMetadata.METADATA_KEY_TITLE).orEmpty()
        val artist = metadata?.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: metadata?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST).orEmpty()
        return Packet.create(PacketTypes.MPRIS) {
            put("player", player.name)
            put("title", title)
            put("artist", artist)
            // Old GSConnect only reads `nowPlaying`.
            put("nowPlaying", listOf(artist, title).filter { it.isNotEmpty() }.joinToString(" - "))
            put("album", metadata?.getString(MediaMetadata.METADATA_KEY_ALBUM).orEmpty())
            put("isPlaying", isPlaying(player))
            put("pos", positionOf(player))
            put("length", metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L)
            put("canPlay", player.has(PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PLAY_PAUSE))
            put("canPause", player.has(PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE))
            put("canGoNext", player.has(PlaybackState.ACTION_SKIP_TO_NEXT))
            put("canGoPrevious", player.has(PlaybackState.ACTION_SKIP_TO_PREVIOUS))
            put("canSeek", player.has(PlaybackState.ACTION_SEEK_TO))
            put("volume", musicVolume())
            put("albumArtUrl", player.artUrl)
        }
    }

    private fun sendAlbumArt(device: Device, player: LocalPlayer, requestedUrl: String) {
        if (requestedUrl != player.artUrl) return
        val art = player.art ?: return
        val bytes = ByteArrayOutputStream().also { art.compress(Bitmap.CompressFormat.JPEG, 85, it) }.toByteArray()
        val packet =
            Packet.create(PacketTypes.MPRIS) {
                put("player", player.name)
                put("transferringAlbumArt", true)
                put("albumArtUrl", requestedUrl)
            }
        device.sendWithPayload(packet, OutgoingPayload(bytes.size.toLong()) { bytes.inputStream() })
    }

    private fun appName(packageName: String): String =
        runCatching {
                val info = context.packageManager.getApplicationInfo(packageName, 0)
                context.packageManager.getApplicationLabel(info).toString()
            }
            .getOrDefault(packageName)
}
