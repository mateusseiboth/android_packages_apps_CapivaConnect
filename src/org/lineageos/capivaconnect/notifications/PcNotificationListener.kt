// SPDX-License-Identifier: GPL-3.0-or-later
// Adapted from CapivaConnect for Android's (formerly Elo) EloNotificationListener by Mateus Seiboth.
package org.lineageos.capivaconnect.notifications

import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import org.lineageos.capivaconnect.core.runQuietly

/**
 * This computer's notifications, for the phone. CapivaConnect grants itself the access (platform
 * signed, MANAGE_NOTIFICATION_LISTENERS) while it is on and the forwarding is allowed, and takes it
 * back when either goes off.
 */
class PcNotificationListener : NotificationListenerService() {
    override fun onListenerConnected() {
        current = this
        sink?.onListenerReady(this)
    }

    override fun onListenerDisconnected() {
        if (current === this) current = null
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        sink?.onPosted(sbn)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        sink?.onRemoved(sbn)
    }

    /** Who wants the notifications: the plugin, while the link runs. */
    interface Sink {
        fun onListenerReady(listener: PcNotificationListener)

        fun onPosted(sbn: StatusBarNotification)

        fun onRemoved(sbn: StatusBarNotification)
    }

    companion object {
        @Volatile var sink: Sink? = null

        @Volatile var current: PcNotificationListener? = null
            private set

        fun component(context: Context) = ComponentName(context, PcNotificationListener::class.java)

        /** Grants or takes back the access; userSet false: it is the system's default, not the person's choice. */
        fun setAccess(context: Context, isGranted: Boolean) {
            runQuietly {
                context.getSystemService(NotificationManager::class.java).setNotificationListenerAccessGranted(component(context), isGranted, false)
            }
        }
    }
}
