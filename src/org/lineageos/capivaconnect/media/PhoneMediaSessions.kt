// SPDX-License-Identifier: GPL-3.0-or-later
package org.lineageos.capivaconnect.media

import android.app.Notification
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.drawable.Icon
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import org.lineageos.capivaconnect.Connect
import org.lineageos.capivaconnect.R
import org.lineageos.capivaconnect.core.NotificationChannels
import org.lineageos.capivaconnect.core.Notifier
import org.lineageos.capivaconnect.hub.PhoneMedia
import org.lineageos.capivaconnect.hub.PhonePlayer
import org.lineageos.capivaconnect.plugin.media.MediaPlugin

/**
 * The phone's players as media sessions of this computer, one per player: the media keys, the
 * status bar's media chip and the lock screen control what plays on the phone. The one that plays
 * also has a media notification, which the shade and the lock screen show. Main thread only.
 */
class PhoneMediaSessions(private val context: Context) {
    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(Dispatchers.Main)
    private val sessions = HashMap<String, MediaSession>()
    /** What each session's metadata was made from: it is rebuilt only when that changes. */
    private val shownMetadata = HashMap<String, List<Any?>>()
    private var job: Job? = null
    private var deviceId: String? = null

    private val media: MediaPlugin
        get() = Connect.plugins.get<MediaPlugin>()

    fun start() {
        if (job != null) return
        job = scope.launch { combine(media.media.state, Connect.hub.state) { players, hub -> hub.deviceId to players }.collect { (id, players) -> update(id, players) } }
    }

    fun stop() {
        job?.cancel()
        job = null
        main.post { update(null, emptyMap()) }
    }

    private fun update(id: String?, all: Map<String, PhoneMedia>) {
        deviceId = id
        val players = id?.let { all[it]?.players }.orEmpty()
        (sessions.keys - players.keys).forEach(::release)
        players.values.forEach(::apply)
        showNotification(id?.let { all[it]?.active })
    }

    private fun apply(player: PhonePlayer) {
        val session = sessions.getOrPut(player.name) { create(player.name) }
        val metadataKey = listOf(player.title, player.artist, player.album, player.length, player.art)
        if (shownMetadata[player.name] != metadataKey) {
            shownMetadata[player.name] = metadataKey
            session.setMetadata(metadataOf(player))
        }
        session.setPlaybackState(stateOf(player))
        session.isActive = true
    }

    private fun create(name: String): MediaSession =
        MediaSession(context, "CapivaConnect:$name").apply {
            setCallback(Callbacks(name), main)
            setPlaybackToLocal(
                android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_MEDIA).build()
            )
        }

    private fun release(name: String) {
        sessions.remove(name)?.release()
        shownMetadata.remove(name)
    }

    private fun metadataOf(player: PhonePlayer): MediaMetadata =
        MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, player.title)
            .putString(MediaMetadata.METADATA_KEY_ARTIST, player.artist)
            .putString(MediaMetadata.METADATA_KEY_ALBUM, player.album)
            .putLong(MediaMetadata.METADATA_KEY_DURATION, player.length)
            .apply { player.art?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }?.let { putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, it) } }
            .build()

    private fun stateOf(player: PhonePlayer): PlaybackState {
        val state = if (player.isPlaying) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED
        return PlaybackState.Builder()
            .setActions(actionsOf(player))
            .setState(state, player.position, if (player.isPlaying) 1f else 0f, player.updatedAt)
            .build()
    }

    private fun actionsOf(player: PhonePlayer): Long =
        ACTIONS.filter { (isAllowed, _) -> isAllowed(player) }.fold(0L) { all, (_, action) -> all or action }

    /** Clicks on the media keys, the chip or the lock screen go to the phone. */
    private inner class Callbacks(private val name: String) : MediaSession.Callback() {
        override fun onPlay() = send("Play")

        override fun onPause() = send("Pause")

        override fun onSkipToNext() = send("Next")

        override fun onSkipToPrevious() = send("Previous")

        override fun onStop() = send("Pause")

        override fun onSeekTo(position: Long) {
            val id = deviceId ?: return
            media.seekTo(id, name, position)
        }

        private fun send(action: String) {
            val id = deviceId ?: return
            media.sendAction(id, name, action)
        }
    }

    private fun showNotification(player: PhonePlayer?) {
        val session = player?.let { sessions[it.name] }
        if (player == null || session == null || player.title.isEmpty()) {
            Notifier.cancel(context, TAG, NOTIFICATION_ID)
            return
        }
        val builder =
            Notification.Builder(context, NotificationChannels.MEDIA)
                .setSmallIcon(R.drawable.ic_phone_link)
                .setContentTitle(player.title)
                .setContentText(player.artist)
                .setSubText(player.name)
                .setOngoing(player.isPlaying)
                .setShowWhen(false)
                .setStyle(Notification.MediaStyle().setMediaSession(session.sessionToken).setShowActionsInCompactView(0, 1, 2))
        player.art?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }?.let { builder.setLargeIcon(it) }
        MEDIA_BUTTONS.forEachIndexed { index, (action, icon) ->
            val shown = if (action == ACTION_PLAY_PAUSE && player.isPlaying) android.R.drawable.ic_media_pause else icon
            val intent = PendingIntent.getBroadcast(
                context,
                index,
                Intent(context, PhoneMediaReceiver::class.java).setAction(action).putExtra(EXTRA_PLAYER, player.name),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val label = context.getString(labelOf(action))
            builder.addAction(Notification.Action.Builder(Icon.createWithResource(context, shown), label, intent).build())
        }
        Notifier.show(context, TAG, NOTIFICATION_ID, builder.build())
    }

    fun onButton(action: String, player: String) {
        val id = deviceId ?: return
        media.sendAction(id, player, BUTTON_ACTIONS.getValue(action))
    }

    companion object {
        private const val TAG = "phone_media"
        private const val NOTIFICATION_ID = 1
        const val EXTRA_PLAYER = "player"
        const val ACTION_PREVIOUS = "org.lineageos.capivaconnect.MEDIA_PREVIOUS"
        const val ACTION_PLAY_PAUSE = "org.lineageos.capivaconnect.MEDIA_PLAY_PAUSE"
        const val ACTION_NEXT = "org.lineageos.capivaconnect.MEDIA_NEXT"

        private val MEDIA_BUTTONS =
            listOf(
                ACTION_PREVIOUS to android.R.drawable.ic_media_previous,
                ACTION_PLAY_PAUSE to android.R.drawable.ic_media_play,
                ACTION_NEXT to android.R.drawable.ic_media_next,
            )

        private val BUTTON_ACTIONS = mapOf(ACTION_PREVIOUS to "Previous", ACTION_PLAY_PAUSE to "PlayPause", ACTION_NEXT to "Next")

        private val LABELS = mapOf(ACTION_PREVIOUS to R.string.media_previous, ACTION_PLAY_PAUSE to R.string.media_play_pause, ACTION_NEXT to R.string.media_next)

        private fun labelOf(action: String): Int = LABELS.getValue(action)

        /** Which session actions each player allows. */
        private val ACTIONS: List<Pair<(PhonePlayer) -> Boolean, Long>> =
            listOf(
                { p: PhonePlayer -> p.canPlay } to (PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PLAY_PAUSE),
                { p: PhonePlayer -> p.canPause } to (PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_STOP),
                { p: PhonePlayer -> p.canGoNext } to PlaybackState.ACTION_SKIP_TO_NEXT,
                { p: PhonePlayer -> p.canGoPrevious } to PlaybackState.ACTION_SKIP_TO_PREVIOUS,
                { p: PhonePlayer -> p.canSeek } to PlaybackState.ACTION_SEEK_TO,
            )
    }
}

/** The media notification's buttons. */
class PhoneMediaReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val player = intent.getStringExtra(PhoneMediaSessions.EXTRA_PLAYER) ?: return
        Connect.phoneMedia.onButton(action, player)
    }
}
