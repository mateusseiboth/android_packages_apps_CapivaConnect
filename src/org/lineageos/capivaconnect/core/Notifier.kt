// SPDX-License-Identifier: GPL-3.0-or-later
package org.lineageos.capivaconnect.core

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import java.util.concurrent.atomic.AtomicInteger
import org.lineageos.capivaconnect.R

/** The app's notification channels. */
object NotificationChannels {
    const val SERVICE = "service"
    const val PAIRING = "pairing"
    const val PHONE = "phone_notifications"
    const val CALLS = "calls"
    const val TRANSFERS = "transfers"
    const val FIND = "find"
    const val MEDIA = "phone_media"

    private val CHANNELS =
        listOf(
            Triple(SERVICE, R.string.channel_service, NotificationManager.IMPORTANCE_MIN),
            Triple(PAIRING, R.string.channel_pairing, NotificationManager.IMPORTANCE_HIGH),
            Triple(PHONE, R.string.channel_phone, NotificationManager.IMPORTANCE_DEFAULT),
            Triple(CALLS, R.string.channel_calls, NotificationManager.IMPORTANCE_HIGH),
            Triple(TRANSFERS, R.string.channel_transfers, NotificationManager.IMPORTANCE_LOW),
            Triple(FIND, R.string.channel_find, NotificationManager.IMPORTANCE_HIGH),
            Triple(MEDIA, R.string.channel_media, NotificationManager.IMPORTANCE_LOW),
        )

    fun create(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannels(
            CHANNELS.map { (id, name, importance) -> NotificationChannel(id, context.getString(name), importance) }
        )
    }
}

object Notifier {
    private val nextId = AtomicInteger(1000)

    fun newId(): Int = nextId.incrementAndGet()

    fun show(context: Context, id: Int, notification: Notification) = show(context, null, id, notification)

    fun show(context: Context, tag: String?, id: Int, notification: Notification) {
        runQuietly { context.getSystemService(NotificationManager::class.java).notify(tag, id, notification) }
    }

    fun cancel(context: Context, tag: String?, id: Int) {
        context.getSystemService(NotificationManager::class.java).cancel(tag, id)
    }

    fun activityIntent(context: Context, requestCode: Int, intent: Intent): PendingIntent =
        PendingIntent.getActivity(
            context,
            requestCode,
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    /** [isMutable] for a reply action: the system writes the typed text into the intent. */
    fun broadcastIntent(context: Context, requestCode: Int, intent: Intent, isMutable: Boolean = false): PendingIntent {
        val mutability = if (isMutable) PendingIntent.FLAG_MUTABLE else PendingIntent.FLAG_IMMUTABLE
        return PendingIntent.getBroadcast(context, requestCode, intent, PendingIntent.FLAG_UPDATE_CURRENT or mutability)
    }
}

inline fun runQuietly(block: () -> Unit) {
    try {
        block()
    } catch (_: Exception) {
        // Best effort: closing a socket or unregistering twice is not an error worth reporting.
    }
}
