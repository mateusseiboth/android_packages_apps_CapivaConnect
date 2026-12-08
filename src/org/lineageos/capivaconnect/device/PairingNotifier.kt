// SPDX-License-Identifier: GPL-3.0-or-later
// Ported from CapivaConnect for Android (formerly Elo) by Mateus Seiboth.
package org.lineageos.capivaconnect.device

import android.app.Notification
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import org.lineageos.capivaconnect.Connect
import org.lineageos.capivaconnect.R
import org.lineageos.capivaconnect.core.NotificationChannels
import org.lineageos.capivaconnect.core.Notifier
import org.lineageos.capivaconnect.ui.SettingsActivity

/** The pairing request's notification, with the code and the accept and decline buttons. */
class PairingNotifier(private val context: Context) {
    fun showRequest(device: Device, code: String?) {
        val requestCode = device.id.hashCode()
        val open = Notifier.activityIntent(context, requestCode, Intent(context, SettingsActivity::class.java))
        val accept = Notifier.broadcastIntent(context, requestCode + 1, PairingActionReceiver.intent(context, device.id, true))
        val reject = Notifier.broadcastIntent(context, requestCode + 2, PairingActionReceiver.intent(context, device.id, false))
        val text = code?.let { context.getString(R.string.pair_request_code, it) } ?: context.getString(R.string.pair_request_text)
        val notification =
            Notification.Builder(context, NotificationChannels.PAIRING)
                .setSmallIcon(R.drawable.ic_phone_link)
                .setContentTitle(context.getString(R.string.pair_request_title, device.name))
                .setContentText(text)
                .setContentIntent(open)
                .setAutoCancel(true)
                .setTimeoutAfter(TIMEOUT_MS)
                .addAction(Notification.Action.Builder(null, context.getString(R.string.action_accept), accept).build())
                .addAction(Notification.Action.Builder(null, context.getString(R.string.action_decline), reject).build())
                .build()
        Notifier.show(context, TAG, requestCode, notification)
    }

    /** A short note on how a pairing ended (declined, timed out...). */
    fun showOutcome(message: String) {
        val notification =
            Notification.Builder(context, NotificationChannels.PAIRING)
                .setSmallIcon(R.drawable.ic_phone_link)
                .setContentTitle(message)
                .setAutoCancel(true)
                .setTimeoutAfter(OUTCOME_TIMEOUT_MS)
                .build()
        Notifier.show(context, TAG, OUTCOME_ID, notification)
    }

    fun cancel(deviceId: String) = Notifier.cancel(context, TAG, deviceId.hashCode())

    private companion object {
        const val TAG = "pairing"
        const val TIMEOUT_MS = 30_000L
        const val OUTCOME_ID = 1
        const val OUTCOME_TIMEOUT_MS = 10_000L
    }
}

class PairingActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val deviceId = intent.getStringExtra(EXTRA_DEVICE) ?: return
        val answers = mapOf(true to Connect.registry::acceptPairing, false to Connect.registry::rejectPairing)
        answers.getValue(intent.getBooleanExtra(EXTRA_ACCEPT, false)).invoke(deviceId)
    }

    companion object {
        private const val EXTRA_DEVICE = "device"
        private const val EXTRA_ACCEPT = "accept"

        fun intent(context: Context, deviceId: String, accept: Boolean): Intent =
            Intent(context, PairingActionReceiver::class.java).putExtra(EXTRA_DEVICE, deviceId).putExtra(EXTRA_ACCEPT, accept)
    }
}
