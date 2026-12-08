// SPDX-License-Identifier: GPL-3.0-or-later
package org.lineageos.capivaconnect.core

import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.security.PrivateKey
import java.security.PublicKey
import java.security.Signature
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * A self-signed X.509 v3 certificate for an EC P-256 key, signed with SHA256withECDSA, encoded by
 * hand in DER. The platform has no public certificate builder and the tree's BouncyCastle is not
 * visible to apps; KDE Connect peers only read the subject's CN and pin the certificate's bytes.
 */
object SelfSignedCertificate {
    private const val TAG_INTEGER = 0x02
    private const val TAG_BIT_STRING = 0x03
    private const val TAG_OID = 0x06
    private const val TAG_UTF8 = 0x0C
    private const val TAG_UTC_TIME = 0x17
    private const val TAG_GENERALIZED_TIME = 0x18
    private const val TAG_SEQUENCE = 0x30
    private const val TAG_SET = 0x31
    private const val TAG_VERSION = 0xA0

    private val OID_ECDSA_SHA256 = intArrayOf(1, 2, 840, 10045, 4, 3, 2)
    private val OID_CN = intArrayOf(2, 5, 4, 3)
    private val OID_O = intArrayOf(2, 5, 4, 10)
    private val OID_OU = intArrayOf(2, 5, 4, 11)

    /** UTCTime covers the years up to 2049; later ones take GeneralizedTime (RFC 5280). */
    private const val LAST_UTC_TIME_YEAR = 2049

    fun build(
        commonName: String,
        organization: String,
        organizationalUnit: String,
        serial: BigInteger,
        notBefore: Date,
        notAfter: Date,
        publicKey: PublicKey,
        privateKey: PrivateKey,
    ): ByteArray {
        val name =
            sequence(
                rdn(OID_CN, commonName),
                rdn(OID_OU, organizationalUnit),
                rdn(OID_O, organization),
            )
        val algorithm = sequence(oid(OID_ECDSA_SHA256))
        val tbs =
            sequence(
                tagged(TAG_VERSION, integer(BigInteger.valueOf(2))),
                integer(serial),
                algorithm,
                name,
                sequence(time(notBefore), time(notAfter)),
                name,
                publicKey.encoded,
            )
        val signature =
            Signature.getInstance("SHA256withECDSA").run {
                initSign(privateKey)
                update(tbs)
                sign()
            }
        return sequence(tbs, algorithm, bitString(signature))
    }

    private fun rdn(oid: IntArray, value: String): ByteArray =
        tagged(TAG_SET, sequence(oid(oid), tagged(TAG_UTF8, value.toByteArray(Charsets.UTF_8))))

    private fun sequence(vararg parts: ByteArray): ByteArray = tagged(TAG_SEQUENCE, concat(parts))

    private fun integer(value: BigInteger): ByteArray = tagged(TAG_INTEGER, value.toByteArray())

    private fun bitString(bytes: ByteArray): ByteArray = tagged(TAG_BIT_STRING, byteArrayOf(0) + bytes)

    private fun time(date: Date): ByteArray {
        val utc = TimeZone.getTimeZone("UTC")
        val year = java.util.Calendar.getInstance(utc).apply { time = date }.get(java.util.Calendar.YEAR)
        val isUtcTime = year <= LAST_UTC_TIME_YEAR
        val pattern = if (isUtcTime) "yyMMddHHmmss'Z'" else "yyyyMMddHHmmss'Z'"
        // English digits whatever the person's language: the encoding is ASCII.
        val text = SimpleDateFormat(pattern, Locale.US).apply { timeZone = utc }.format(date)
        return tagged(if (isUtcTime) TAG_UTC_TIME else TAG_GENERALIZED_TIME, text.toByteArray(Charsets.US_ASCII))
    }

    private fun oid(arcs: IntArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(arcs[0] * 40 + arcs[1])
        arcs.drop(2).forEach { writeBase128(out, it) }
        return tagged(TAG_OID, out.toByteArray())
    }

    private fun writeBase128(out: ByteArrayOutputStream, value: Int) {
        val groups = generateSequence(value) { (it ushr 7).takeIf { rest -> rest > 0 } }.map { it and 0x7F }.toList()
        groups.asReversed().forEachIndexed { index, group ->
            val isLast = index == groups.size - 1
            out.write(if (isLast) group else group or 0x80)
        }
    }

    private fun tagged(tag: Int, content: ByteArray): ByteArray = byteArrayOf(tag.toByte()) + length(content.size) + content

    /** Short form below 128, else 0x80 + the count of length bytes, big endian. */
    private fun length(size: Int): ByteArray {
        if (size < 0x80) return byteArrayOf(size.toByte())
        val bytes = BigInteger.valueOf(size.toLong()).toByteArray().dropWhile { it == 0.toByte() }.toByteArray()
        return byteArrayOf((0x80 or bytes.size).toByte()) + bytes
    }

    private fun concat(parts: Array<out ByteArray>): ByteArray =
        ByteArrayOutputStream().apply { parts.forEach { write(it) } }.toByteArray()
}
