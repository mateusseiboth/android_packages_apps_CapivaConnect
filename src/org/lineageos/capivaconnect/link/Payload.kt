// SPDX-License-Identifier: GPL-3.0-or-later
// Ported from CapivaConnect for Android (formerly Elo) by Mateus Seiboth.
package org.lineageos.capivaconnect.link

import java.io.FilterInputStream
import java.io.InputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.security.cert.X509Certificate

/** A payload to send. A size of -1 is a stream without a known size. */
class OutgoingPayload(val size: Long, val open: () -> InputStream)

/** How a payload upload goes. */
interface PayloadListener {
    fun onProgress(sent: Long, total: Long) {}

    fun onFinished() {}

    fun onFailed(error: Throwable) {}
}

/**
 * The payload a received packet announces. It only connects when [open] is called; when nobody
 * opens it, the sender gives up after a few seconds.
 */
class IncomingPayload(
    val size: Long,
    private val address: InetAddress,
    private val port: Int,
    private val tls: Tls,
    private val pinned: X509Certificate,
) {
    /** The receiver is the TLS client, with the paired certificate. */
    fun open(): InputStream {
        val socket = Socket()
        try {
            socket.connect(InetSocketAddress(address, port), CONNECT_TIMEOUT_MS)
            SocketTuning.enableKeepAlive(socket)
            val ssl = tls.wrap(socket, TlsRole.CLIENT, pinned)
            ssl.soTimeout = READ_TIMEOUT_MS
            ssl.startHandshake()
            return SocketInputStream(ssl.inputStream, ssl)
        } catch (error: Exception) {
            socket.closeQuietly()
            throw error
        }
    }

    fun readBytes(): ByteArray = open().use { it.readBytes() }

    private class SocketInputStream(input: InputStream, private val socket: Socket) : FilterInputStream(input) {
        override fun close() {
            socket.closeQuietly()
        }
    }

    private companion object {
        const val CONNECT_TIMEOUT_MS = 10_000
        const val READ_TIMEOUT_MS = 30_000
    }
}
