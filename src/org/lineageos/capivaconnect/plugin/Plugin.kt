// SPDX-License-Identifier: GPL-3.0-or-later
// Ported from CapivaConnect for Android (formerly Elo) by Mateus Seiboth.
package org.lineageos.capivaconnect.plugin

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.lineageos.capivaconnect.Connect
import org.lineageos.capivaconnect.device.Device
import org.lineageos.capivaconnect.link.IncomingPayload
import org.lineageos.capivaconnect.protocol.Packet

/** The strategy for one packet type. */
fun interface PacketHandler {
    fun handle(device: Device, packet: Packet, payload: IncomingPayload?)
}

/**
 * One function of the link. Declares the types it takes (each with its [PacketHandler]) and the
 * ones it sends; the [PluginHost] joins them in one type to handler map and in the identity's
 * capabilities.
 */
abstract class Plugin {
    abstract val key: String

    open val handlers: Map<String, PacketHandler> = emptyMap()
    open val outgoingTypes: Set<String> = emptySet()

    /** The service started: register system observers. */
    open fun onStart(context: Context) {}

    open fun onStop(context: Context) {}

    /** A paired device connected (or was just paired). */
    open fun onConnected(device: Device) {}

    open fun onDisconnected(device: Device) {}
}

/** A plugin's state per device, observable by the phone panel. */
class DeviceStates<T> {
    private val flow = MutableStateFlow<Map<String, T>>(emptyMap())
    val state: StateFlow<Map<String, T>> = flow.asStateFlow()

    operator fun get(deviceId: String): T? = flow.value[deviceId]

    operator fun set(deviceId: String, value: T) = flow.update { it + (deviceId to value) }

    fun update(deviceId: String, initial: () -> T, change: (T) -> T) = flow.update { it + (deviceId to change(it[deviceId] ?: initial())) }

    fun remove(deviceId: String) = flow.update { it - deviceId }
}

fun sendToAll(packet: Packet) = Connect.registry.connectedPaired().forEach { it.send(packet) }

fun devicesAccepting(type: String): List<Device> = Connect.registry.connectedPaired().filter { it.canReceive(type) }
