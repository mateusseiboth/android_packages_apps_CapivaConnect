// SPDX-License-Identifier: GPL-3.0-or-later
// Ported from CapivaConnect for Android (formerly Elo) by Mateus Seiboth.
package org.lineageos.capivaconnect.link

import android.util.Log
import java.io.BufferedInputStream
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.security.cert.X509Certificate
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.SSLSocket
import kotlin.concurrent.thread
import org.lineageos.capivaconnect.protocol.Identity
import org.lineageos.capivaconnect.protocol.Packet
import org.lineageos.capivaconnect.protocol.ProtocolException

/** Who gets what arrives on a [DeviceLink]. */
interface LinkListener {
    fun onPacket(link: DeviceLink, packet: Packet, payload: IncomingPayload?)

    fun onClosed(link: DeviceLink)
}

/** An open TLS connection with another device, after the identity exchange. */
class DeviceLink(
    private val socket: SSLSocket,
    val identity: Identity,
    val peerCertificate: X509Certificate,
    private val tls: Tls,
    private val listener: LinkListener,
) {
    val deviceId: String = identity.deviceId
    val address: InetAddress = socket.inetAddress
    private val writer = Executors.newSingleThreadExecutor { Thread(it, "connect-write-$deviceId").apply { isDaemon = true } }
    private val closed = AtomicBoolean(false)

    val isOpen: Boolean
        get() = !closed.get()

    fun start() {
        thread(name = "connect-link-$deviceId", isDaemon = true) { readLoop() }
    }

    private fun readLoop() {
        try {
            val input = BufferedInputStream(socket.inputStream)
            while (!closed.get()) {
                val line = readNextLine(input) ?: continue
                if (line.isBlank()) continue
                dispatch(line)
            }
        } catch (error: IOException) {
            Log.i(TAG, "connection with $deviceId closed: ${error.message}")
        } finally {
            close()
        }
    }

    private fun readNextLine(input: BufferedInputStream): String? =
        try {
            input.readLineBounded(MAX_PACKET_BYTES)
        } catch (_: LineTooLongException) {
            null
        } catch (_: SocketTimeoutException) {
            null
        }

    private fun dispatch(line: String) {
        val packet =
            try {
                Packet.parse(line)
            } catch (error: ProtocolException) {
                Log.w(TAG, "packet dropped: ${error.message}")
                return
            }
        val payload = packet.payloadPort?.let { port -> IncomingPayload(packet.payloadSize ?: -1, address, port, tls, peerCertificate) }
        runCatching { listener.onPacket(this, packet, payload) }.onFailure { Log.e(TAG, "error handling ${packet.type}", it) }
    }

    /** Writes go through their own queue: callers may be on the main thread. */
    fun send(packet: Packet): Boolean {
        if (closed.get()) return false
        return enqueue { writeNow(packet) }
    }

    private fun writeNow(packet: Packet): Boolean =
        try {
            socket.outputStream.write(packet.toLine())
            socket.outputStream.flush()
            true
        } catch (error: IOException) {
            Log.w(TAG, "could not send ${packet.type}", error)
            close()
            false
        }

    private fun enqueue(task: () -> Unit): Boolean = runCatching { writer.execute(task) }.isSuccess

    /**
     * Sends the packet that announces the payload and serves it on a port between 1739 and 1764.
     * The sender is the TLS server; the other side connects as the client.
     */
    fun sendWithPayload(packet: Packet, payload: OutgoingPayload, listener: PayloadListener): Boolean {
        if (closed.get()) return false
        return enqueue { announcePayload(packet, payload, listener) }
    }

    private fun announcePayload(packet: Packet, payload: OutgoingPayload, listener: PayloadListener) {
        val server =
            try {
                SocketTuning.openServerSocket(PAYLOAD_PORTS)
            } catch (error: IOException) {
                listener.onFailed(error)
                return
            }
        if (!writeNow(packet.withPayload(payload.size, server.localPort))) {
            server.closeQuietly()
            listener.onFailed(IOException("connection closed"))
            return
        }
        thread(name = "connect-payload-$deviceId", isDaemon = true) { servePayload(server, payload, listener) }
    }

    private fun servePayload(server: ServerSocket, payload: OutgoingPayload, listener: PayloadListener) {
        try {
            server.soTimeout = ACCEPT_TIMEOUT_MS
            val raw = server.accept()
            SocketTuning.enableKeepAlive(raw)
            val ssl = tls.wrap(raw, TlsRole.SERVER, peerCertificate)
            ssl.use { copyPayload(it, payload, listener) }
            listener.onFinished()
        } catch (error: Exception) {
            Log.w(TAG, "payload not delivered to $deviceId", error)
            listener.onFailed(error)
        } finally {
            server.closeQuietly()
        }
    }

    private fun copyPayload(ssl: SSLSocket, payload: OutgoingPayload, listener: PayloadListener) {
        ssl.startHandshake()
        val output = ssl.outputStream
        payload.open().use { input ->
            val buffer = ByteArray(BUFFER_BYTES)
            var sent = 0L
            var lastReport = 0L
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                output.write(buffer, 0, read)
                sent += read
                lastReport = reportProgress(listener, sent, payload.size, lastReport)
            }
            output.flush()
        }
    }

    private fun reportProgress(listener: PayloadListener, sent: Long, total: Long, lastReport: Long): Long {
        val now = System.currentTimeMillis()
        if (now - lastReport < PROGRESS_INTERVAL_MS) return lastReport
        listener.onProgress(sent, total)
        return now
    }

    fun close() {
        if (!closed.compareAndSet(false, true)) return
        writer.shutdown()
        // Closing TLS writes to the network; callers may be on the main thread.
        thread(name = "connect-close", isDaemon = true) { socket.closeQuietly() }
        listener.onClosed(this)
    }

    companion object {
        private const val TAG = "CapivaConnect/Link"
        const val MAX_PACKET_BYTES = 32 * 1024 * 1024
        val PAYLOAD_PORTS = 1739..1764
        private const val ACCEPT_TIMEOUT_MS = 10_000
        private const val BUFFER_BYTES = 64 * 1024
        private const val PROGRESS_INTERVAL_MS = 500L
    }
}
