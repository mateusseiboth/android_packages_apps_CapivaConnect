// SPDX-License-Identifier: GPL-3.0-or-later
package org.lineageos.capivaconnect.hub

import android.os.Bundle
import org.lineageos.capivaconnect.hub.PhoneHubContract as C

/** [HubState] as the Bundles of [PhoneHubContract]. */
object HubBundles {
    // Every state update carries them: few, with small icons, keep the one-way transaction small.
    private const val MAX_NOTIFICATIONS = 10

    fun state(state: HubState): Bundle =
        Bundle().apply {
            putBoolean(C.KEY_ENABLED, state.isEnabled)
            putBoolean(C.KEY_HAS_PHONE, state.deviceId != null)
            putString(C.KEY_NAME, state.name)
            putBoolean(C.KEY_CONNECTED, state.isConnected)
            putInt(C.KEY_BATTERY, state.battery?.charge ?: -1)
            putBoolean(C.KEY_CHARGING, state.battery?.isCharging == true)
            putInt(C.KEY_SIGNAL, state.signal?.level ?: -1)
            putString(C.KEY_NETWORK, state.signal?.network.orEmpty())
            state.player?.let { putBundle(C.KEY_PLAYER, player(it)) }
            putParcelableArrayList(C.KEY_NOTIFICATIONS, ArrayList(state.notifications.take(MAX_NOTIFICATIONS).map(::notification)))
            state.call?.let { putBundle(C.KEY_CALL, call(it)) }
            state.link?.let {
                putString(C.KEY_LINK_URL, it.url)
                putString(C.KEY_LINK_TITLE, it.title)
            }
            putParcelableArrayList(C.KEY_CONVERSATIONS, ArrayList(state.conversations.map(::conversation)))
        }

    private fun conversation(conversation: PhoneConversation): Bundle =
        Bundle().apply {
            putLong(C.KEY_THREAD, conversation.threadId)
            putString(C.KEY_TITLE, conversation.title)
            putString(C.KEY_TEXT, conversation.snippet)
            putLong(C.KEY_TIME, conversation.date)
            putBoolean(C.KEY_UNREAD, conversation.isUnread)
        }

    fun art(art: ByteArray?): Bundle = Bundle().apply { art?.let { putByteArray(C.KEY_ART, it) } }

    fun photos(photos: List<PhonePhoto>): Bundle =
        Bundle().apply { putParcelableArrayList(C.KEY_PHOTOS, ArrayList(photos.map(::photo))) }

    private fun player(player: PhonePlayer): Bundle =
        Bundle().apply {
            putString(C.KEY_PLAYER_NAME, player.name)
            putString(C.KEY_TITLE, player.title)
            putString(C.KEY_ARTIST, player.artist)
            putBoolean(C.KEY_IS_PLAYING, player.isPlaying)
            putLong(C.KEY_POSITION, player.position)
            putLong(C.KEY_LENGTH, player.length)
            putLong(C.KEY_UPDATED_AT, player.updatedAt)
            putBoolean(C.KEY_CAN_SEEK, player.canSeek && player.length > 0)
            putBoolean(C.KEY_CAN_NEXT, player.canGoNext)
            putBoolean(C.KEY_CAN_PREVIOUS, player.canGoPrevious)
            putBoolean(C.KEY_CAN_PLAY_PAUSE, player.canPlay || player.canPause)
        }

    private fun notification(notification: PhoneNotification): Bundle =
        Bundle().apply {
            putString(C.KEY_ID, notification.id)
            putString(C.KEY_APP, notification.appName)
            putString(C.KEY_TITLE, notification.title)
            putString(C.KEY_TEXT, notification.text)
            putLong(C.KEY_TIME, notification.time)
            notification.icon?.let { putByteArray(C.KEY_ICON, it) }
            notification.replyId?.let { putString(C.KEY_REPLY_ID, it) }
            putStringArrayList(C.KEY_ACTIONS, ArrayList(notification.actions))
            putBoolean(C.KEY_CLEARABLE, notification.isClearable)
        }

    private fun call(call: PhoneCall): Bundle =
        Bundle().apply {
            putString(C.KEY_EVENT, call.event)
            putString(C.KEY_CALLER, call.contactName?.takeIf { it.isNotBlank() } ?: call.phoneNumber.orEmpty())
        }

    private fun photo(photo: PhonePhoto): Bundle =
        Bundle().apply {
            putString(C.KEY_ID, photo.id)
            putString(C.KEY_FILENAME, photo.filename)
            putLong(C.KEY_TAKEN_AT, photo.takenAt)
            photo.thumbnail?.let { putByteArray(C.KEY_THUMBNAIL, it) }
        }
}
