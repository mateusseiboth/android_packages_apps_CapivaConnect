// SPDX-License-Identifier: GPL-3.0-or-later
// Ported from CapivaConnect for Android (formerly Elo) by Mateus Seiboth.
package org.lineageos.capivaconnect.link

import android.content.Context
import android.os.SystemClock
import android.util.Log
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.cert.X509Certificate
import java.util.concurrent.ConcurrentHashMap
import javax.net.ssl.SSLSocket
import kotlin.concurrent.thread
import org.lineageos.capivaconnect.core.CertificateManager
import org.lineageos.capivaconnect.core.LocalDevice
import org.lineageos.capivaconnect.core.TrustStore
import org.lineageos.capivaconnect.protocol.Announcement
import org.lineageos.capivaconnect.protocol.Identity
import org.lineageos.capivaconnect.protocol.PROTOCOL_VERSION
import org.lineageos.capivaconnect.protocol.Packet

/** Who gets the connections once ready (TLS done and identity checked). */
interface LinkSink {
    fun currentIdentity(): Identity

    fun isConnected(deviceId: String): Boolean

    fun onLinkReady(identity: Identity, certificate: X509Certificate, socket: SSLSocket, address: InetAddress, tcpPort: Int?)
}

/**
 * Discovery by UDP 1716 and mDNS, the TCP server on the first free port between 1716 and 1764,
 * and the handshake in both roles.
 *
 * Who gets the UDP identity opens the TCP connection, sends its identity in plain text and is the
 * TLS server. Who accepted the TCP connection reads that identity and is the TLS client. After TLS
 * both send the full identity, which must match the one before.
 */
class LanLinkProvider(
    context: Context,
    private val localDevice: LocalDevice,
    certificates: CertificateManager,
    private val trustStore: TrustStore,
    private val sink: LinkSink,
) {
    val tls = Tls(certificates)
    private val mdns =
        MdnsDiscovery(context, localDevice.deviceId) { address ->
            thread(name = "connect-mdns", isDaemon = true) { sendIdentityTo(address) }
        }

    @Volatile private var tcpServer: ServerSocket? = null
    @Volatile private var udpServer: DatagramSocket? = null
    @Volatile private var isRunning = false

    private val lastSeenByAddress = ConcurrentHashMap<InetAddress, Long>()

    val tcpPort: Int?
        get() = tcpServer?.localPort

    @Synchronized
    fun start() {
        if (isRunning) return
        isRunning = true
        openTcpServer()
        openUdpServer()
        mdns.start(tcpPort ?: MIN_PORT)
        broadcastIdentity()
    }

    /** Closes every port: nothing listens on the network after this. */
    @Synchronized
    fun stop() {
        isRunning = false
        mdns.stop()
        tcpServer?.closeQuietly()
        udpServer?.closeQuietly()
        tcpServer = null
        udpServer = null
    }

    /** The network changed or the person asked to look again. */
    fun refresh() {
        if (!isRunning) return
        openTcpServer()
        openUdpServer()
        mdns.restartDiscovery()
        broadcastIdentity()
    }

    private fun openTcpServer() {
        if (tcpServer != null) return
        val server =
            runCatching { SocketTuning.openServerSocket(MIN_PORT..MAX_PORT) }
                .onFailure { Log.e(TAG, "no free TCP port", it) }
                .getOrNull() ?: return
        tcpServer = server
        thread(name = "connect-tcp", isDaemon = true) { acceptLoop(server) }
    }

    private fun acceptLoop(server: ServerSocket) {
        while (isRunning && !server.isClosed) {
            val socket = runCatching { server.accept() }.getOrNull() ?: continue
            thread(name = "connect-tcp-in", isDaemon = true) {
                runCatching { onTcpAccepted(socket) }
                    .onFailure {
                        Log.w(TAG, "incoming connection failed", it)
                        socket.closeQuietly()
                    }
            }
        }
    }

    private fun openUdpServer() {
        if (udpServer != null) return
        val server =
            runCatching {
                    DatagramSocket(null).apply {
                        reuseAddress = true
                        broadcast = true
                        bind(InetSocketAddress(UDP_PORT))
                    }
                }
                .onFailure { Log.e(TAG, "UDP port taken: only sending announcements", it) }
                .getOrNull() ?: return
        udpServer = server
        thread(name = "connect-udp", isDaemon = true) { receiveLoop(server) }
    }

    private fun receiveLoop(server: DatagramSocket) {
        while (isRunning && !server.isClosed) {
            val datagram = DatagramPacket(ByteArray(MAX_IDENTITY_BYTES), MAX_IDENTITY_BYTES)
            if (runCatching { server.receive(datagram) }.isFailure) continue
            thread(name = "connect-udp-in", isDaemon = true) {
                runCatching { onUdpReceived(datagram) }.onFailure { Log.w(TAG, "UDP announcement failed", it) }
            }
        }
    }

    /** Our identity to the broadcast address and to where the paired devices were last seen. */
    fun broadcastIdentity() {
        if (!isRunning) return
        thread(name = "connect-broadcast", isDaemon = true) {
            val targets = listOf(InetAddress.getByName("255.255.255.255")) + knownAddresses()
            targets.forEach(::sendIdentityTo)
        }
    }

    /** "Add by address": the phone at [host] gets our identity and connects to us. */
    fun announceTo(host: String) {
        if (!isRunning) return
        thread(name = "connect-announce", isDaemon = true) {
            runCatching { InetAddress.getByName(host) }.getOrNull()?.let(::sendIdentityTo)
        }
    }

    /** Where the paired devices were: helps when the broadcast does not cross the router. */
    private fun knownAddresses(): List<InetAddress> =
        trustStore.all().mapNotNull { record -> record.lastAddress?.let { runCatching { InetAddress.getByName(it) }.getOrNull() } }

    private fun sendIdentityTo(address: InetAddress) {
        val port = tcpPort ?: return
        val bytes = sink.currentIdentity().toDiscoveryPacket(port).toLine()
        runCatching {
                DatagramSocket().use { socket ->
                    socket.broadcast = true
                    socket.send(DatagramPacket(bytes, bytes.size, address, UDP_PORT))
                }
            }
            .onFailure { Log.w(TAG, "announcement to $address failed: ${it.message}") }
    }

    /** Someone announced itself: we open the TCP connection and are the TLS server. */
    private fun onUdpReceived(datagram: DatagramPacket) {
        val address = datagram.address
        val text = String(datagram.data, 0, datagram.length, Charsets.UTF_8)
        val announcement = parseAnnouncement(text) ?: return
        if (announcement.deviceId == localDevice.deviceId) return
        if (sink.isConnected(announcement.deviceId)) return
        if (isRateLimited(address)) return
        val port = announcement.tcpPort ?: MIN_PORT
        if (port !in MIN_PORT..MAX_PORT) return
        connectTo(address, port, announcement)
    }

    private fun connectTo(address: InetAddress, port: Int, announcement: Announcement) {
        val socket = Socket()
        try {
            socket.connect(InetSocketAddress(address, port), CONNECT_TIMEOUT_MS)
            SocketTuning.enableKeepAlive(socket)
            val hello = sink.currentIdentity().toConnectionPacket(announcement.deviceId, announcement.protocolVersion)
            socket.getOutputStream().apply {
                write(hello.toLine())
                flush()
            }
            handshake(socket, announcement, TlsRole.SERVER, port)
        } catch (error: Exception) {
            Log.w(TAG, "connection with ${announcement.deviceName} failed: ${error.message}")
            socket.closeQuietly()
        }
    }

    /** Someone saw our announcement and connected: we read its identity and are the TLS client. */
    private fun onTcpAccepted(socket: Socket) {
        SocketTuning.enableKeepAlive(socket)
        if (isRateLimited(socket.inetAddress)) {
            socket.closeQuietly()
            return
        }
        socket.soTimeout = PLAIN_IDENTITY_TIMEOUT_MS
        val line = socket.getInputStream().readLineBounded(MAX_IDENTITY_BYTES)
        val announcement = parseAnnouncement(line)
        val isForUs = announcement != null && isAddressedToUs(announcement) && announcement.deviceId != localDevice.deviceId
        if (!isForUs) {
            socket.closeQuietly()
            return
        }
        handshake(socket, announcement!!, TlsRole.CLIENT, null)
    }

    private fun isAddressedToUs(announcement: Announcement): Boolean {
        val targetId = announcement.targetDeviceId
        val targetVersion = announcement.targetProtocolVersion
        if (targetId != null && targetId != localDevice.deviceId) return false
        return targetVersion == null || targetVersion == PROTOCOL_VERSION
    }

    private fun handshake(socket: Socket, announcement: Announcement, role: TlsRole, tcpPort: Int?) {
        if (announcement.protocolVersion < PROTOCOL_VERSION) {
            Log.i(TAG, "${announcement.deviceName} speaks protocol ${announcement.protocolVersion}; only 8 is spoken here")
            socket.closeQuietly()
            return
        }
        val pinned = trustStore.certificateOf(announcement.deviceId)
        val ssl = tls.wrap(socket, role, pinned)
        try {
            ssl.soTimeout = HANDSHAKE_TIMEOUT_MS
            ssl.startHandshake()
            val certificate = ssl.session.peerCertificates.first() as X509Certificate
            requireCommonName(certificate, announcement.deviceId)
            val identity = exchangeIdentity(ssl, announcement)
            ssl.soTimeout = 0
            sink.onLinkReady(identity, certificate, ssl, socket.inetAddress, tcpPort)
        } catch (error: Exception) {
            Log.w(TAG, "handshake with ${announcement.deviceName} failed: ${error.message}")
            ssl.closeQuietly()
        }
    }

    private fun requireCommonName(certificate: X509Certificate, deviceId: String) {
        val commonName = CertificateManager.commonName(certificate)
        if (commonName != deviceId) throw IOException("certificate of another device: $commonName")
    }

    /** After TLS each side sends its full identity; it must match the one before. */
    private fun exchangeIdentity(ssl: SSLSocket, announcement: Announcement): Identity {
        ssl.outputStream.apply {
            write(sink.currentIdentity().toPacket().toLine())
            flush()
        }
        ssl.soTimeout = SECURE_IDENTITY_TIMEOUT_MS
        val line = ssl.inputStream.readLineBounded(DeviceLink.MAX_PACKET_BYTES)
        val identity = Identity.fromPacket(Packet.parse(line))
        if (identity.deviceId != announcement.deviceId) throw IOException("deviceId changed during the handshake")
        if (identity.protocolVersion != announcement.protocolVersion) throw IOException("protocolVersion changed during the handshake")
        return identity
    }

    private fun parseAnnouncement(text: String): Announcement? = runCatching { Announcement.fromPacket(Packet.parse(text)) }.getOrNull()

    private fun isRateLimited(address: InetAddress): Boolean {
        val now = SystemClock.elapsedRealtime()
        val last = lastSeenByAddress.put(address, now)
        if (lastSeenByAddress.size > MAX_RATE_ENTRIES) lastSeenByAddress.clear()
        return last != null && now - last < RATE_LIMIT_MS
    }

    companion object {
        private const val TAG = "CapivaConnect/Lan"
        const val UDP_PORT = 1716
        const val MIN_PORT = 1716
        const val MAX_PORT = 1764
        private const val MAX_IDENTITY_BYTES = 8192
        private const val CONNECT_TIMEOUT_MS = 5_000
        private const val PLAIN_IDENTITY_TIMEOUT_MS = 5_000
        private const val HANDSHAKE_TIMEOUT_MS = 10_000
        private const val SECURE_IDENTITY_TIMEOUT_MS = 1_000
        private const val RATE_LIMIT_MS = 1_000L
        private const val MAX_RATE_ENTRIES = 255
    }
}
