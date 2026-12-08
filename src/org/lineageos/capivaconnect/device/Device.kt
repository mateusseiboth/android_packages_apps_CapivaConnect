// SPDX-License-Identifier: GPL-3.0-or-later
// Ported from CapivaConnect for Android (formerly Elo) by Mateus Seiboth.
package org.lineageos.capivaconnect.device

import java.security.cert.X509Certificate
import org.lineageos.capivaconnect.link.DeviceLink
import org.lineageos.capivaconnect.link.OutgoingPayload
import org.lineageos.capivaconnect.link.PayloadListener
import org.lineageos.capivaconnect.protocol.DeviceType
import org.lineageos.capivaconnect.protocol.Identity
import org.lineageos.capivaconnect.protocol.Packet
import org.lineageos.capivaconnect.protocol.PacketTypes
import org.lineageos.capivaconnect.protocol.PairState

/** A known device: paired, nearby or both. */
class Device(
    val id: String,
    @Volatile var name: String,
    @Volatile var type: DeviceType,
    @Volatile var protocolVersion: Int,
) {
    @Volatile var identity: Identity? = null
    @Volatile var certificate: X509Certificate? = null
    @Volatile var link: DeviceLink? = null
    @Volatile var pairState: PairState = PairState.NotPaired

    val isPaired: Boolean
        get() = pairState == PairState.Paired

    val isReachable: Boolean
        get() = link?.isOpen == true

    /** The other side said it takes this packet type. */
    fun canReceive(type: String): Boolean = identity?.canReceive(type) ?: false

    /** Only paired devices get packets, and only the types they announced. Pairing always goes. */
    fun send(packet: Packet): Boolean {
        val current = link ?: return false
        if (!isAllowed(packet.type)) return false
        return current.send(packet)
    }

    fun sendWithPayload(packet: Packet, payload: OutgoingPayload, listener: PayloadListener = object : PayloadListener {}): Boolean {
        val current = link ?: return false
        if (!isAllowed(packet.type)) return false
        return current.sendWithPayload(packet, payload, listener)
    }

    private fun isAllowed(type: String): Boolean {
        if (type == PacketTypes.PAIR) return true
        return isPaired && canReceive(type)
    }
}

/** A still picture of a device for the screens. */
data class DeviceSnapshot(
    val id: String,
    val name: String,
    val type: DeviceType,
    val isPaired: Boolean,
    val isReachable: Boolean,
    val pairing: PairingUi,
)

/** The pairing as the screens need it: [code] is the 8 digit code both devices show. */
sealed interface PairingUi {
    data object None : PairingUi

    data class Requested(val code: String?) : PairingUi

    data class RequestedByPeer(val code: String?) : PairingUi
}
