// SPDX-License-Identifier: GPL-3.0-or-later
package org.lineageos.capivaconnect.hub

/**
 * How SystemUI's phone panel talks to [PhoneHubService], by Messenger: one-way messages with
 * Bundles, so a slow or crashed app never holds SystemUI. A copy of it is SystemUI's
 * PhoneHubContract (frameworks/base, desktop/phonehub): change both together.
 *
 * Pictures travel in their own messages ([MSG_ART], [MSG_PHOTOS]), only when they change, so the
 * frequent state updates stay small.
 */
object PhoneHubContract {
    const val PACKAGE = "org.lineageos.capivaconnect"
    const val SERVICE_CLASS = "$PACKAGE.hub.PhoneHubService"

    /** To the service: replyTo gets [MSG_STATE], [MSG_ART] and [MSG_PHOTOS] now and after every change. */
    const val MSG_REGISTER = 1
    const val MSG_UNREGISTER = 2

    /** To the service: [KEY_COMMAND] (one of the CMD_ values) with its arguments. */
    const val MSG_COMMAND = 3

    const val MSG_STATE = 100
    const val MSG_ART = 101
    const val MSG_PHOTOS = 102

    // MSG_STATE
    const val KEY_ENABLED = "enabled"
    const val KEY_HAS_PHONE = "hasPhone"
    const val KEY_NAME = "name"
    const val KEY_CONNECTED = "connected"
    /** 0 to 100, or -1 when unknown. */
    const val KEY_BATTERY = "battery"
    const val KEY_CHARGING = "charging"
    /** 0 to 4, or -1 without a mobile signal report. */
    const val KEY_SIGNAL = "signal"
    const val KEY_NETWORK = "network"
    /** A Bundle, absent when nothing plays. */
    const val KEY_PLAYER = "player"
    const val KEY_PLAYER_NAME = "playerName"
    const val KEY_TITLE = "title"
    const val KEY_ARTIST = "artist"
    const val KEY_IS_PLAYING = "isPlaying"
    /** Milliseconds, at [KEY_UPDATED_AT] (SystemClock.elapsedRealtime). */
    const val KEY_POSITION = "position"
    const val KEY_LENGTH = "length"
    const val KEY_UPDATED_AT = "updatedAt"
    const val KEY_CAN_SEEK = "canSeek"
    const val KEY_CAN_NEXT = "canNext"
    const val KEY_CAN_PREVIOUS = "canPrevious"
    const val KEY_CAN_PLAY_PAUSE = "canPlayPause"
    /** ArrayList of Bundles, newest first. */
    const val KEY_NOTIFICATIONS = "notifications"
    const val KEY_ID = "id"
    const val KEY_APP = "app"
    const val KEY_TEXT = "text"
    const val KEY_TIME = "time"
    /** A small PNG. */
    const val KEY_ICON = "icon"
    const val KEY_REPLY_ID = "replyId"
    const val KEY_ACTIONS = "actions"
    const val KEY_CLEARABLE = "clearable"
    /** A Bundle with [KEY_EVENT] (ringing, talking) and [KEY_CALLER], absent without a call. */
    const val KEY_CALL = "call"
    const val KEY_EVENT = "event"
    const val KEY_CALLER = "caller"
    const val KEY_LINK_URL = "linkUrl"
    const val KEY_LINK_TITLE = "linkTitle"
    /** ArrayList of Bundles, newest first: [KEY_THREAD], KEY_TITLE (the numbers), KEY_TEXT, KEY_TIME, [KEY_UNREAD]. */
    const val KEY_CONVERSATIONS = "conversations"
    const val KEY_THREAD = "thread"
    const val KEY_UNREAD = "unread"

    // MSG_ART: the cover of what plays, a small JPEG, absent when there is none.
    const val KEY_ART = "art"

    // MSG_PHOTOS: ArrayList of Bundles with KEY_ID, KEY_FILENAME, KEY_TAKEN_AT and KEY_THUMBNAIL (JPEG).
    const val KEY_PHOTOS = "photos"
    const val KEY_FILENAME = "filename"
    const val KEY_TAKEN_AT = "takenAt"
    const val KEY_THUMBNAIL = "thumbnail"

    // MSG_COMMAND
    const val KEY_COMMAND = "command"
    const val KEY_ACTION = "action"
    /** KEY_ACTION is MPRIS's PlayPause, Next or Previous. */
    const val CMD_MEDIA = "media"
    /** KEY_POSITION. */
    const val CMD_SEEK = "seek"
    /** KEY_ID, KEY_REPLY_ID and KEY_TEXT. */
    const val CMD_REPLY = "reply"
    /** KEY_ID and KEY_ACTION, one of the notification's actions. */
    const val CMD_NOTIFICATION_ACTION = "notificationAction"
    /** KEY_ID. */
    const val CMD_DISMISS = "dismiss"
    const val CMD_RING = "ring"
    /** KEY_ID: the photo opens in the viewer of this computer. */
    const val CMD_OPEN_PHOTO = "openPhoto"
    /** KEY_ID: the photo is saved in Downloads. */
    const val CMD_SAVE_PHOTO = "savePhoto"
    const val CMD_REFRESH_PHOTOS = "refreshPhotos"
    const val CMD_SEND_FILES = "sendFiles"
    const val CMD_SEND_CLIPBOARD = "sendClipboard"
    const val CMD_OPEN_LINK = "openLink"
    const val CMD_OPEN_SETTINGS = "openSettings"
    /** Opens the messages window, on the conversation [KEY_THREAD] when given. */
    const val CMD_OPEN_MESSAGES = "openMessages"
    /** KEY_ACTION: mute, answer, reject or hangup. */
    const val CMD_CALL_ACTION = "callAction"
}
