// SPDX-License-Identifier: GPL-3.0-or-later
package org.lineageos.capivaconnect.hub

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.SystemClock
import java.io.ByteArrayOutputStream
import kotlin.math.max

/** The phone's battery. A [charge] of -1 is unknown. */
data class BatteryStatus(val charge: Int, val isCharging: Boolean)

/** The phone's best mobile signal: [level] 0 to 4, [network] "LTE", "5G"... */
data class SignalStatus(val level: Int, val network: String)

/** One player of the phone. [position] is the one at [updatedAt] (elapsedRealtime, the same in every process). */
data class PhonePlayer(
    val name: String,
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val isPlaying: Boolean = false,
    val position: Long = 0,
    val length: Long = 0,
    val canPlay: Boolean = true,
    val canPause: Boolean = true,
    val canGoNext: Boolean = true,
    val canGoPrevious: Boolean = true,
    val canSeek: Boolean = false,
    val albumArtUrl: String = "",
    /** A small JPEG of the cover, or null. */
    val art: ByteArray? = null,
    val updatedAt: Long = SystemClock.elapsedRealtime(),
) {
    fun currentPosition(): Long {
        if (!isPlaying) return position
        val elapsed = SystemClock.elapsedRealtime() - updatedAt
        return (position + elapsed).coerceAtMost(length.takeIf { it > 0 } ?: Long.MAX_VALUE)
    }
}

data class PhoneMedia(val players: Map<String, PhonePlayer> = emptyMap(), val supportsAlbumArt: Boolean = false) {
    /** What plays or, when nothing does, the first one with a title. */
    val active: PhonePlayer?
        get() = players.values.firstOrNull { it.isPlaying } ?: players.values.firstOrNull { it.title.isNotEmpty() }
}

/** A notification of the phone. [icon] is a small PNG of the app's icon. */
data class PhoneNotification(
    val id: String,
    val appName: String,
    val title: String,
    val text: String,
    val time: Long,
    val icon: ByteArray?,
    val replyId: String?,
    val actions: List<String>,
    val isClearable: Boolean,
)

/** A call on the phone: [event] is ringing, talking or missedCall. */
data class PhoneCall(val event: String, val contactName: String?, val phoneNumber: String?)

/** One of the phone's latest photos, with a small JPEG thumbnail once it came. */
data class PhonePhoto(val id: String, val filename: String, val mime: String, val takenAt: Long, val thumbnail: ByteArray?)

/** A conversation of the phone's messages: [title] is the other side's numbers. */
data class PhoneConversation(val threadId: Long, val title: String, val snippet: String, val date: Long, val isUnread: Boolean)

/** The last link the phone sent or suggested. */
data class LinkInfo(val url: String, val title: String)

/** Shrinks pictures before they go to SystemUI: binder transactions are small. */
object Images {
    fun shrink(bytes: ByteArray, maxSide: Int, format: Bitmap.CompressFormat, quality: Int = 85): ByteArray? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val sample = generateSequence(1) { it * 2 }.first { max(bounds.outWidth, bounds.outHeight) / (it * 2) < maxSide }
        val decoded =
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
                ?: return null
        val scale = maxSide.toFloat() / max(decoded.width, decoded.height)
        val scaled =
            if (scale >= 1f) decoded
            else Bitmap.createScaledBitmap(decoded, (decoded.width * scale).toInt().coerceAtLeast(1), (decoded.height * scale).toInt().coerceAtLeast(1), true)
        return ByteArrayOutputStream().use { out ->
            scaled.compress(format, quality, out)
            out.toByteArray()
        }
    }
}
