// SPDX-License-Identifier: GPL-3.0-or-later
package org.lineageos.capivaconnect.plugin.findmyphone

import android.app.Notification
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.Ringtone
import android.media.RingtoneManager
import android.os.Handler
import android.os.Looper
import org.lineageos.capivaconnect.Connect
import org.lineageos.capivaconnect.R
import org.lineageos.capivaconnect.core.NotificationChannels
import org.lineageos.capivaconnect.core.Notifier
import org.lineageos.capivaconnect.device.Device
import org.lineageos.capivaconnect.plugin.PacketHandler
import org.lineageos.capivaconnect.plugin.Plugin
import org.lineageos.capivaconnect.protocol.Packet
import org.lineageos.capivaconnect.protocol.PacketTypes

/** "Find my phone" both ways: this computer rings the phone, and the phone can ring this computer. */
class FindMyPhonePlugin(private val context: Context) : Plugin() {
    override val key = "findmyphone"
    override val outgoingTypes = setOf(PacketTypes.FIND_MY_PHONE)
    override val handlers = mapOf(PacketTypes.FIND_MY_PHONE to PacketHandler { device, _, _ -> ringHere(device) })

    private val main = Handler(Looper.getMainLooper())
    private var ringtone: Ringtone? = null
    private val stopLater = Runnable { stop() }

    /** Rings the phone loud until it is found. */
    fun ring(deviceId: String): Boolean = Connect.registry.find(deviceId)?.send(Packet.create(PacketTypes.FIND_MY_PHONE)) == true

    private fun ringHere(device: Device) {
        main.post {
            stop()
            val uri = RingtoneManager.getActualDefaultRingtoneUri(context, RingtoneManager.TYPE_RINGTONE) ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ringtone =
                RingtoneManager.getRingtone(context, uri)?.apply {
                    audioAttributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build()
                    isLooping = true
                    play()
                }
            main.postDelayed(stopLater, MAX_RING_MS)
            showRinging(device)
        }
    }

    fun stop() {
        main.removeCallbacks(stopLater)
        ringtone?.stop()
        ringtone = null
        Notifier.cancel(context, TAG, NOTIFICATION_ID)
    }

    private fun showRinging(device: Device) {
        val stop = Notifier.broadcastIntent(context, NOTIFICATION_ID, Intent(context, StopRingingReceiver::class.java))
        val notification =
            Notification.Builder(context, NotificationChannels.FIND)
                .setSmallIcon(R.drawable.ic_phone_link)
                .setContentTitle(context.getString(R.string.find_ringing_title, device.name))
                .setContentText(context.getString(R.string.find_ringing_text))
                .setOngoing(true)
                .setDeleteIntent(stop)
                .setContentIntent(stop)
                .addAction(Notification.Action.Builder(null, context.getString(R.string.find_stop), stop).build())
                .build()
        Notifier.show(context, TAG, NOTIFICATION_ID, notification)
    }

    private companion object {
        const val TAG = "find"
        const val NOTIFICATION_ID = 1
        const val MAX_RING_MS = 60_000L
    }
}

class StopRingingReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Handler(Looper.getMainLooper()).post { Connect.plugins.get<FindMyPhonePlugin>().stop() }
    }
}
