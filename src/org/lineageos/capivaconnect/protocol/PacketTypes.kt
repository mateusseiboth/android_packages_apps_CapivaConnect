// SPDX-License-Identifier: GPL-3.0-or-later
// Ported from CapivaConnect for Android (formerly Elo), protocol module, by Mateus Seiboth.
package org.lineageos.capivaconnect.protocol

/**
 * Packet types this computer uses. The base is KDE Connect v8; `ELO_*` are the phone app's
 * extensions (protocol/README.md of the CapivaConnect repository), whose wire names keep "elo".
 */
object PacketTypes {
    const val IDENTITY = "kdeconnect.identity"
    const val PAIR = "kdeconnect.pair"

    const val PING = "kdeconnect.ping"
    const val BATTERY = "kdeconnect.battery"
    const val BATTERY_REQUEST = "kdeconnect.battery.request"
    const val CLIPBOARD = "kdeconnect.clipboard"
    const val CLIPBOARD_CONNECT = "kdeconnect.clipboard.connect"
    const val CONNECTIVITY_REPORT = "kdeconnect.connectivity_report"
    const val CONNECTIVITY_REPORT_REQUEST = "kdeconnect.connectivity_report.request"
    const val FIND_MY_PHONE = "kdeconnect.findmyphone.request"
    const val MPRIS = "kdeconnect.mpris"
    const val MPRIS_REQUEST = "kdeconnect.mpris.request"
    const val NOTIFICATION = "kdeconnect.notification"
    const val NOTIFICATION_ACTION = "kdeconnect.notification.action"
    const val NOTIFICATION_REPLY = "kdeconnect.notification.reply"
    const val NOTIFICATION_REQUEST = "kdeconnect.notification.request"
    const val SHARE_REQUEST = "kdeconnect.share.request"
    const val SMS_MESSAGES = "kdeconnect.sms.messages"
    const val SMS_REQUEST = "kdeconnect.sms.request"
    const val SMS_REQUEST_CONVERSATIONS = "kdeconnect.sms.request_conversations"
    const val SMS_REQUEST_CONVERSATION = "kdeconnect.sms.request_conversation"
    const val SHARE_REQUEST_UPDATE = "kdeconnect.share.request.update"
    const val TELEPHONY = "kdeconnect.telephony"
    const val TELEPHONY_REQUEST_MUTE = "kdeconnect.telephony.request_mute"

    const val ELO_GALLERY_REQUEST = "kdeconnect.elo.gallery.request"
    const val ELO_GALLERY_ALBUMS = "kdeconnect.elo.gallery.albums"
    const val ELO_GALLERY_ITEMS = "kdeconnect.elo.gallery.items"
    const val ELO_GALLERY_THUMBNAIL = "kdeconnect.elo.gallery.thumbnail"
    const val ELO_GALLERY_FILE = "kdeconnect.elo.gallery.file"
    const val ELO_GALLERY_CHANGED = "kdeconnect.elo.gallery.changed"
    const val ELO_HANDOFF = "kdeconnect.elo.handoff"
    const val ELO_TELEPHONY_ACTION = "kdeconnect.elo.telephony.action"
    const val ELO_CLIPBOARD_FILE = "kdeconnect.elo.clipboard.file"
}
