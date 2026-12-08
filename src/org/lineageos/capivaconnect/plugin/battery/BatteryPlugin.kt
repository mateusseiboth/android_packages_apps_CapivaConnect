// SPDX-License-Identifier: GPL-3.0-or-later
package org.lineageos.capivaconnect.plugin.battery

import android.app.Notification
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import org.lineageos.capivaconnect.R
import org.lineageos.capivaconnect.core.NotificationChannels
import org.lineageos.capivaconnect.core.Notifier
import org.lineageos.capivaconnect.core.runQuietly
import org.lineageos.capivaconnect.device.Device
import org.lineageos.capivaconnect.hub.BatteryStatus
import org.lineageos.capivaconnect.plugin.DeviceStates
import org.lineageos.capivaconnect.plugin.PacketHandler
import org.lineageos.capivaconnect.plugin.Plugin
import org.lineageos.capivaconnect.plugin.sendToAll
import org.lineageos.capivaconnect.protocol.Packet
import org.lineageos.capivaconnect.protocol.PacketTypes

/** Shows the phone's battery and, on a laptop, sends this computer's to the phone. */
class BatteryPlugin(private val context: Context) : Plugin() {
    override val key = "battery"
    override val outgoingTypes = setOf(PacketTypes.BATTERY, PacketTypes.BATTERY_REQUEST)
    override val handlers =
        mapOf(
            PacketTypes.BATTERY to PacketHandler { device, packet, _ -> onRemoteBattery(device, packet) },
            PacketTypes.BATTERY_REQUEST to PacketHandler { device, _, _ -> sendLocal(device) },
        )

    val remote = DeviceStates<BatteryStatus>()

    @Volatile private var local: BatteryStatus? = null

    private val receiver =
        object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = onBatteryChanged(intent)
        }

    override fun onStart(context: Context) {
        context.registerReceiver(receiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))?.let(::onBatteryChanged)
    }

    override fun onStop(context: Context) {
        runQuietly { context.unregisterReceiver(receiver) }
    }

    override fun onConnected(device: Device) {
        sendLocal(device)
        device.send(Packet.create(PacketTypes.BATTERY_REQUEST) { put("request", true) })
    }

    override fun onDisconnected(device: Device) = remote.remove(device.id)

    /** A desktop without a battery sends nothing: the phone then shows no battery for it. */
    private fun onBatteryChanged(intent: Intent) {
        if (!intent.getBooleanExtra(BatteryManager.EXTRA_PRESENT, false)) return
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
        val isPlugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
        val status = BatteryStatus(if (level < 0) -1 else level * 100 / scale, isPlugged)
        if (status == local) return
        local = status
        sendToAll(buildPacket(status))
    }

    private fun sendLocal(device: Device) {
        val status = local ?: return
        device.send(buildPacket(status))
    }

    private fun buildPacket(status: BatteryStatus): Packet =
        Packet.create(PacketTypes.BATTERY) {
            put("currentCharge", status.charge)
            put("isCharging", status.isCharging)
            put("thresholdEvent", if (status.charge in 0..LOW_THRESHOLD && !status.isCharging) 1 else 0)
        }

    private fun onRemoteBattery(device: Device, packet: Packet) {
        val charge = packet.int("currentCharge") ?: return
        val status = BatteryStatus(charge, packet.bool("isCharging") ?: false)
        remote[device.id] = status
        if (packet.int("thresholdEvent") == 1 && !status.isCharging) showLowBattery(device, charge)
    }

    private fun showLowBattery(device: Device, charge: Int) {
        val notification =
            Notification.Builder(context, NotificationChannels.PHONE)
                .setSmallIcon(R.drawable.ic_phone_link)
                .setContentTitle(context.getString(R.string.battery_low_title, device.name))
                .setContentText(context.getString(R.string.battery_low_text, charge))
                .setAutoCancel(true)
                .build()
        Notifier.show(context, "battery", device.id.hashCode(), notification)
    }

    private companion object {
        const val LOW_THRESHOLD = 15
    }
}
