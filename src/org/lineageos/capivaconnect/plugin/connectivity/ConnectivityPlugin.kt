// SPDX-License-Identifier: GPL-3.0-or-later
package org.lineageos.capivaconnect.plugin.connectivity

import org.json.JSONObject
import org.lineageos.capivaconnect.device.Device
import org.lineageos.capivaconnect.hub.SignalStatus
import org.lineageos.capivaconnect.plugin.DeviceStates
import org.lineageos.capivaconnect.plugin.PacketHandler
import org.lineageos.capivaconnect.plugin.Plugin
import org.lineageos.capivaconnect.protocol.Packet
import org.lineageos.capivaconnect.protocol.PacketTypes
import org.lineageos.capivaconnect.protocol.entries
import org.lineageos.capivaconnect.protocol.longOf
import org.lineageos.capivaconnect.protocol.stringOf

/**
 * The phone's mobile signal (`connectivity_report`): `signalStrengths` has one entry per SIM, each
 * with `signalStrength` (0 to 4) and `networkType`. The strongest one shows.
 */
class ConnectivityPlugin : Plugin() {
    override val key = "connectivity"
    override val outgoingTypes = setOf(PacketTypes.CONNECTIVITY_REPORT_REQUEST)
    override val handlers = mapOf(PacketTypes.CONNECTIVITY_REPORT to PacketHandler { device, packet, _ -> onReport(device, packet) })

    val signals = DeviceStates<SignalStatus>()

    override fun onConnected(device: Device) {
        device.send(Packet.create(PacketTypes.CONNECTIVITY_REPORT_REQUEST) { put("request", true) })
    }

    override fun onDisconnected(device: Device) = signals.remove(device.id)

    private fun onReport(device: Device, packet: Packet) {
        val sims = packet.obj("signalStrengths")?.entries().orEmpty().mapNotNull { (_, value) -> (value as? JSONObject)?.let(::toSignal) }
        val strongest = sims.maxByOrNull { it.level }
        if (strongest == null) {
            signals.remove(device.id)
            return
        }
        signals[device.id] = strongest
    }

    private fun toSignal(sim: JSONObject): SignalStatus =
        SignalStatus(
            level = sim.longOf("signalStrength")?.toInt()?.coerceIn(0, MAX_LEVEL) ?: 0,
            network = sim.stringOf("networkType").orEmpty().takeUnless { it == "Unknown" }.orEmpty(),
        )

    private companion object {
        const val MAX_LEVEL = 4
    }
}
