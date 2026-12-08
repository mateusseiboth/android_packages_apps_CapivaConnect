// SPDX-License-Identifier: GPL-3.0-or-later
// Ported from CapivaConnect for Android (formerly Elo) by Mateus Seiboth.
package org.lineageos.capivaconnect.device

import android.content.Context
import android.util.Log
import java.net.InetAddress
import java.security.cert.X509Certificate
import java.util.concurrent.ConcurrentHashMap
import javax.net.ssl.SSLSocket
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.lineageos.capivaconnect.Connect
import org.lineageos.capivaconnect.R
import org.lineageos.capivaconnect.core.PairedDeviceRecord
import org.lineageos.capivaconnect.core.TrustStore
import org.lineageos.capivaconnect.link.DeviceLink
import org.lineageos.capivaconnect.link.IncomingPayload
import org.lineageos.capivaconnect.link.LinkListener
import org.lineageos.capivaconnect.link.LinkSink
import org.lineageos.capivaconnect.plugin.PluginHost
import org.lineageos.capivaconnect.protocol.Identity
import org.lineageos.capivaconnect.protocol.Packet
import org.lineageos.capivaconnect.protocol.PacketTypes
import org.lineageos.capivaconnect.protocol.PairMessage
import org.lineageos.capivaconnect.protocol.PairOutcome
import org.lineageos.capivaconnect.protocol.PairState
import org.lineageos.capivaconnect.protocol.applyPairMessage
import org.lineageos.capivaconnect.protocol.buildPairRequest
import org.lineageos.capivaconnect.protocol.buildPairResponse
import org.lineageos.capivaconnect.protocol.verificationKey

/**
 * Every known device. Gets the ready connections from the LAN, runs the pairing and hands the
 * packets of paired devices to the [PluginHost].
 */
class DeviceRegistry(
    private val context: Context,
    private val trustStore: TrustStore,
    private val plugins: PluginHost,
) : LinkSink, LinkListener {
    private val devices = ConcurrentHashMap<String, Device>()
    private val pairTimers = ConcurrentHashMap<String, Job>()
    private val notifier = PairingNotifier(context)

    private val _snapshots = MutableStateFlow<List<DeviceSnapshot>>(emptyList())
    val snapshots: StateFlow<List<DeviceSnapshot>> = _snapshots.asStateFlow()

    /** What each outcome does after the state changed. */
    private val outcomes: Map<PairOutcome, (Device) -> Unit> =
        mapOf(
            PairOutcome.NOTHING to {},
            PairOutcome.INCOMING_REQUEST to ::onIncomingRequest,
            PairOutcome.UNPAIRED_AND_REQUESTED to { device ->
                forget(device)
                onIncomingRequest(device)
            },
            PairOutcome.PAIRED to ::onPaired,
            PairOutcome.REJECTED to { device -> onPairingEnded(device, R.string.pair_rejected) },
            PairOutcome.UNPAIRED to { device ->
                forget(device)
                onPairingEnded(device, R.string.pair_unpaired_by_peer)
            },
            PairOutcome.CLOCK_SKEW to { device -> onPairingEnded(device, R.string.pair_clock_skew) },
        )

    init {
        trustStore.all().forEach { record ->
            devices[record.deviceId] =
                Device(record.deviceId, record.name, record.deviceType, record.protocolVersion).apply {
                    pairState = PairState.Paired
                    certificate = runCatching { record.x509 }.getOrNull()
                }
        }
        publish()
    }

    fun find(deviceId: String): Device? = devices[deviceId]

    fun connectedPaired(): List<Device> = devices.values.filter { it.isPaired && it.isReachable }

    override fun currentIdentity(): Identity =
        Connect.localDevice.buildIdentity(plugins.incomingCapabilities(), plugins.outgoingCapabilities())

    override fun isConnected(deviceId: String): Boolean = devices[deviceId]?.isReachable == true

    override fun onLinkReady(identity: Identity, certificate: X509Certificate, socket: SSLSocket, address: InetAddress, tcpPort: Int?) {
        val link = DeviceLink(socket, identity, certificate, Connect.links.tls, this)
        val device =
            devices.getOrPut(identity.deviceId) { Device(identity.deviceId, identity.deviceName, identity.deviceType, identity.protocolVersion) }
        val previous =
            synchronized(device) {
                device.identity = identity
                device.name = identity.deviceName
                device.type = identity.deviceType
                device.protocolVersion = identity.protocolVersion
                device.certificate = certificate
                device.link.also { device.link = link }
            }
        previous?.close()
        rememberAddress(device, address, tcpPort)
        link.start()
        publish()
        if (device.isPaired) plugins.onConnected(device)
    }

    private fun rememberAddress(device: Device, address: InetAddress, tcpPort: Int?) {
        if (!device.isPaired) return
        trustStore.update(device.id) {
            it.copy(
                name = device.name,
                type = device.type.wire,
                protocolVersion = device.protocolVersion,
                lastAddress = address.hostAddress,
                lastTcpPort = tcpPort ?: it.lastTcpPort,
            )
        }
    }

    override fun onClosed(link: DeviceLink) {
        val device = devices[link.deviceId] ?: return
        val isCurrent = synchronized(device) { (device.link === link).also { if (it) device.link = null } }
        if (!isCurrent) return
        cancelPairing(device, notifyPeer = false)
        if (device.isPaired) plugins.onDisconnected(device)
        if (!device.isPaired) devices.remove(device.id)
        publish()
    }

    override fun onPacket(link: DeviceLink, packet: Packet, payload: IncomingPayload?) {
        val device = devices[link.deviceId] ?: return
        if (packet.isType(PacketTypes.PAIR)) {
            onPairPacket(device, packet)
            return
        }
        if (!device.isPaired) {
            // The other side still thinks it is paired with us: tell it that it is not.
            link.send(buildPairResponse(false))
            return
        }
        plugins.dispatch(device, packet, payload)
    }

    private fun onPairPacket(device: Device, packet: Packet) {
        val message = PairMessage.fromPacket(packet) ?: return
        val now = System.currentTimeMillis() / 1000
        val outcome =
            synchronized(device) {
                val (next, outcome) = applyPairMessage(device.pairState, message, now)
                device.pairState = next
                outcome
            }
        Log.i(TAG, "pairing with ${device.name}: $outcome")
        outcomes.getValue(outcome).invoke(device)
        publish()
    }

    private fun onIncomingRequest(device: Device) {
        startPairTimer(device)
        notifier.showRequest(device, verificationCodeOf(device))
    }

    fun requestPairing(deviceId: String) {
        val device = devices[deviceId] ?: return
        if (device.pairState is PairState.RequestedByPeer) return acceptPairing(deviceId)
        if (device.isPaired || !device.isReachable) return
        val timestamp = System.currentTimeMillis() / 1000
        device.pairState = PairState.Requested(timestamp)
        if (!device.send(buildPairRequest(timestamp))) {
            onPairingEnded(device, R.string.pair_unreachable)
            return
        }
        startPairTimer(device)
        publish()
    }

    fun acceptPairing(deviceId: String) {
        val device = devices[deviceId] ?: return
        if (device.pairState !is PairState.RequestedByPeer) return
        if (!device.send(buildPairResponse(true))) {
            onPairingEnded(device, R.string.pair_unreachable)
            return
        }
        device.pairState = PairState.Paired
        onPaired(device)
    }

    fun rejectPairing(deviceId: String) {
        val device = devices[deviceId] ?: return
        cancelPairing(device, notifyPeer = true)
        publish()
    }

    fun unpair(deviceId: String) {
        val device = devices[deviceId] ?: return
        device.send(buildPairResponse(false))
        device.pairState = PairState.NotPaired
        forget(device)
        if (!device.isReachable) devices.remove(deviceId)
        publish()
    }

    /** The main switch went off: every connection closes; the paired devices stay paired. */
    fun closeAll() {
        devices.values.mapNotNull { it.link }.forEach { it.close() }
    }

    private fun cancelPairing(device: Device, notifyPeer: Boolean) {
        if (!device.pairState.isPending) return
        pairTimers.remove(device.id)?.cancel()
        notifier.cancel(device.id)
        device.pairState = PairState.NotPaired
        if (notifyPeer) device.send(buildPairResponse(false))
    }

    private fun onPaired(device: Device) {
        pairTimers.remove(device.id)?.cancel()
        notifier.cancel(device.id)
        val certificate = device.certificate ?: return
        trustStore.save(
            PairedDeviceRecord(
                deviceId = device.id,
                name = device.name,
                type = device.type.wire,
                protocolVersion = device.protocolVersion,
                certificate = TrustStore.encodeCertificate(certificate),
                lastAddress = device.link?.address?.hostAddress,
            )
        )
        publish()
        if (device.isReachable) plugins.onConnected(device)
    }

    private fun onPairingEnded(device: Device, message: Int) {
        pairTimers.remove(device.id)?.cancel()
        notifier.cancel(device.id)
        device.pairState = PairState.NotPaired
        notifier.showOutcome(context.getString(message, device.name))
        publish()
    }

    private fun forget(device: Device) {
        trustStore.remove(device.id)
        plugins.onDisconnected(device)
    }

    private fun startPairTimer(device: Device) {
        pairTimers.remove(device.id)?.cancel()
        pairTimers[device.id] =
            Connect.scope.launch {
                delay(PAIR_TIMEOUT_MS)
                if (device.pairState.isPending) onPairingEnded(device, R.string.pair_timeout)
            }
    }

    /** The 8 digit code; both devices show the same one. */
    fun verificationCodeOf(device: Device): String? {
        val timestamp = device.pairState.pendingTimestamp ?: return null
        val remote = device.certificate ?: return null
        return verificationKey(Connect.certificates.publicKeyBytes, remote.publicKey.encoded, timestamp)
    }

    fun publish() {
        _snapshots.value =
            devices.values
                .map(::snapshotOf)
                .sortedWith(compareByDescending<DeviceSnapshot> { it.isPaired }.thenByDescending { it.isReachable }.thenBy { it.name })
    }

    private fun snapshotOf(device: Device): DeviceSnapshot =
        DeviceSnapshot(
            id = device.id,
            name = device.name,
            type = device.type,
            isPaired = device.isPaired,
            isReachable = device.isReachable,
            pairing = pairingUiOf(device),
        )

    private fun pairingUiOf(device: Device): PairingUi =
        when (device.pairState) {
            is PairState.Requested -> PairingUi.Requested(verificationCodeOf(device))
            is PairState.RequestedByPeer -> PairingUi.RequestedByPeer(verificationCodeOf(device))
            PairState.NotPaired, PairState.Paired -> PairingUi.None
        }

    private companion object {
        const val TAG = "CapivaConnect/Registry"
        const val PAIR_TIMEOUT_MS = 30_000L
    }
}
