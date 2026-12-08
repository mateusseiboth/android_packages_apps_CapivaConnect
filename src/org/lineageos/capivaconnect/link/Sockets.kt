// SPDX-License-Identifier: GPL-3.0-or-later
// Ported from CapivaConnect for Android (formerly Elo) by Mateus Seiboth.
package org.lineageos.capivaconnect.link

import android.os.ParcelFileDescriptor
import android.system.Os
import android.system.OsConstants
import android.util.Log
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.net.ServerSocket
import java.net.Socket
import org.lineageos.capivaconnect.core.runQuietly

class LineTooLongException : IOException("line too long")

/**
 * Reads a line ended by `\n`, at most [maxBytes]. Reads byte by byte: callers pass a
 * `BufferedInputStream` that lives as long as the socket.
 */
fun InputStream.readLineBounded(maxBytes: Int): String {
    val buffer = ByteArrayOutputStream()
    while (true) {
        val byte = read()
        if (byte == -1) throw EOFException("connection closed")
        if (byte == '\n'.code) return buffer.toString(Charsets.UTF_8.name())
        if (buffer.size() >= maxBytes) {
            skipUntilNewline()
            throw LineTooLongException()
        }
        buffer.write(byte)
    }
}

private fun InputStream.skipUntilNewline() {
    while (true) {
        val byte = read()
        if (byte == -1 || byte == '\n'.code) return
    }
}

fun Closeable.closeQuietly() {
    runQuietly { close() }
}

object SocketTuning {
    private const val TAG = "CapivaConnect/Socket"

    // Linux values; not all of them are in OsConstants.
    private const val TCP_KEEPIDLE = 4
    private const val TCP_KEEPINTVL = 5
    private const val TCP_KEEPCNT = 6
    private const val TCP_USER_TIMEOUT = 18

    /** A dead connection is noticed in about 60 s instead of the system's 2 h. */
    fun enableKeepAlive(socket: Socket) {
        runCatching {
                socket.keepAlive = true
                socket.tcpNoDelay = true
                ParcelFileDescriptor.fromSocket(socket).use { pfd ->
                    val fd = pfd.fileDescriptor
                    Os.setsockoptInt(fd, OsConstants.IPPROTO_TCP, TCP_KEEPIDLE, 30)
                    Os.setsockoptInt(fd, OsConstants.IPPROTO_TCP, TCP_KEEPINTVL, 10)
                    Os.setsockoptInt(fd, OsConstants.IPPROTO_TCP, TCP_KEEPCNT, 3)
                    Os.setsockoptInt(fd, OsConstants.IPPROTO_TCP, TCP_USER_TIMEOUT, 60_000)
                }
            }
            .onFailure { Log.w(TAG, "keepalive not set", it) }
    }

    /** The first free port of the range. */
    fun openServerSocket(ports: IntRange): ServerSocket {
        var lastError: IOException? = null
        for (port in ports) {
            try {
                return ServerSocket(port)
            } catch (error: IOException) {
                lastError = error
            }
        }
        throw lastError ?: IOException("no free port in $ports")
    }
}
