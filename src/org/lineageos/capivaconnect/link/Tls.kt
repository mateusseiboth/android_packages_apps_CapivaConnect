// SPDX-License-Identifier: GPL-3.0-or-later
// Ported from CapivaConnect for Android (formerly Elo) by Mateus Seiboth.
package org.lineageos.capivaconnect.link

import java.net.Socket
import java.security.KeyStore
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.KeyManager
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager
import org.lineageos.capivaconnect.core.CertificateManager

/** Role in TLS. Who opened the TCP connection is the server; who accepted it is the client. */
enum class TlsRole {
    SERVER,
    CLIENT,
}

/**
 * The protocol's TLS. Certificates are self-signed: before pairing any one is taken (trust on
 * first use), after it only the stored one.
 */
class Tls(private val certificates: CertificateManager) {
    private val keyManagers: Array<KeyManager> by lazy {
        val keyStore =
            KeyStore.getInstance(KeyStore.getDefaultType()).apply {
                load(null, null)
                setKeyEntry("capivaconnect", certificates.privateKey, CharArray(0), arrayOf(certificates.certificate))
            }
        KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
            .apply { init(keyStore, CharArray(0)) }
            .keyManagers
    }

    /** A null [pinned] is a device not paired yet: any certificate is taken. */
    fun wrap(socket: Socket, role: TlsRole, pinned: X509Certificate?): SSLSocket {
        // TLS 1.2, like kdeconnect-android: 1.3 fails on some phones.
        val context = SSLContext.getInstance("TLSv1.2").apply { init(keyManagers, arrayOf(PinningTrustManager(pinned)), SecureRandom()) }
        val host = socket.inetAddress.hostAddress
        val ssl = context.socketFactory.createSocket(socket, host, socket.port, true) as SSLSocket
        ssl.useClientMode = role == TlsRole.CLIENT
        if (role == TlsRole.SERVER) applyClientAuth(ssl, pinned)
        return ssl
    }

    private fun applyClientAuth(ssl: SSLSocket, pinned: X509Certificate?) {
        if (pinned != null) {
            ssl.needClientAuth = true
            return
        }
        ssl.wantClientAuth = true
    }
}

/** Checks the other side's certificate against the stored one, byte by byte. */
private class PinningTrustManager(private val pinned: X509Certificate?) : X509TrustManager {
    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = check(chain)

    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = check(chain)

    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()

    private fun check(chain: Array<out X509Certificate>?) {
        val presented = chain?.firstOrNull() ?: throw CertificateException("no certificate")
        val expected = pinned ?: return
        if (!presented.encoded.contentEquals(expected.encoded)) throw CertificateException("not the paired certificate")
    }
}
