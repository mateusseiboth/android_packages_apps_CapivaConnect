// SPDX-License-Identifier: GPL-3.0-or-later
// Ported from CapivaConnect for Android (formerly Elo) by Mateus Seiboth; the certificate is built by
// SelfSignedCertificate instead of BouncyCastle.
package org.lineageos.capivaconnect.core

import android.content.Context
import java.io.File
import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import java.security.spec.PKCS8EncodedKeySpec
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Date
import javax.security.auth.x500.X500Principal

/**
 * This computer's EC P-256 key and self-signed certificate, `CN=<deviceId>, O=KDE, OU=KDE Connect`,
 * valid from a year before to ten years after it was made. The key is PKCS#8 in a private file:
 * the TLS key manager is built by hand and AndroidKeyStore keys do not go into it.
 */
class CertificateManager(context: Context, private val deviceId: String) {
    private val keyFile = File(context.filesDir, "private_key.der")
    private val certificateFile = File(context.filesDir, "certificate.der")

    val privateKey: PrivateKey
    val certificate: X509Certificate

    init {
        val (key, cert) = readStored() ?: generate()
        privateKey = key
        certificate = cert
    }

    val publicKeyBytes: ByteArray
        get() = certificate.publicKey.encoded

    private fun readStored(): Pair<PrivateKey, X509Certificate>? =
        runCatching {
                if (!keyFile.exists() || !certificateFile.exists()) return null
                val key = KeyFactory.getInstance("EC").generatePrivate(PKCS8EncodedKeySpec(keyFile.readBytes()))
                val cert = parseCertificate(certificateFile.readBytes())
                cert.takeIf(::isUsable)?.let { key to it }
            }
            .getOrNull()

    private fun isUsable(cert: X509Certificate): Boolean {
        val now = Date()
        return commonName(cert) == deviceId && cert.notAfter.after(now) && cert.notBefore.before(now)
    }

    private fun generate(): Pair<PrivateKey, X509Certificate> {
        val pair =
            KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
        val today = LocalDate.now(ZoneOffset.UTC)
        val bytes =
            SelfSignedCertificate.build(
                commonName = deviceId,
                organization = "KDE",
                organizationalUnit = "KDE Connect",
                serial = BigInteger(64, SecureRandom()).add(BigInteger.ONE),
                notBefore = Date.from(today.minusYears(1).atStartOfDay(ZoneOffset.UTC).toInstant()),
                notAfter = Date.from(today.plusYears(10).atStartOfDay(ZoneOffset.UTC).toInstant()),
                publicKey = pair.public,
                privateKey = pair.private,
            )
        keyFile.writeBytes(pair.private.encoded)
        certificateFile.writeBytes(bytes)
        return pair.private to parseCertificate(bytes)
    }

    companion object {
        private val factory: CertificateFactory = CertificateFactory.getInstance("X.509")

        fun parseCertificate(bytes: ByteArray): X509Certificate =
            factory.generateCertificate(bytes.inputStream()) as X509Certificate

        /** The subject's CN. Device ids and "KDE Connect" have no commas, so a plain split is enough. */
        fun commonName(cert: X509Certificate): String? =
            cert.subjectX500Principal
                .getName(X500Principal.RFC2253)
                .split(',')
                .map { it.trim() }
                .firstOrNull { it.startsWith("CN=") }
                ?.removePrefix("CN=")
    }
}
