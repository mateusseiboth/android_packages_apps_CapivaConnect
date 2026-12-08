// SPDX-License-Identifier: GPL-3.0-or-later
// Ported from CapivaConnect for Android (formerly Elo), protocol module, by Mateus Seiboth.
package org.lineageos.capivaconnect.protocol

import java.security.MessageDigest
import kotlin.math.abs

/** Largest clock difference taken in a pairing request. */
private const val MAX_CLOCK_SKEW_SECONDS = 30L * 60

sealed interface PairState {
    data object NotPaired : PairState

    /** We asked and wait for the answer. */
    data class Requested(val timestamp: Long) : PairState

    /** The other side asked and we wait for the person. */
    data class RequestedByPeer(val timestamp: Long) : PairState

    data object Paired : PairState

    /** Timestamp of the pairing in progress, part of the verification code. */
    val pendingTimestamp: Long?
        get() =
            when (this) {
                is Requested -> timestamp
                is RequestedByPeer -> timestamp
                NotPaired, Paired -> null
            }

    val isPending: Boolean
        get() = pendingTimestamp != null
}

sealed interface PairMessage {
    data class Request(val timestamp: Long) : PairMessage

    data object Accept : PairMessage

    data object Reject : PairMessage

    companion object {
        fun fromPacket(packet: Packet): PairMessage? {
            if (!packet.isType(PacketTypes.PAIR)) return null
            val wantsPair = packet.bool("pair") ?: return null
            if (!wantsPair) return Reject
            return packet.long("timestamp")?.let(::Request) ?: Accept
        }
    }
}

/** What a received pair packet means to the layers above. */
enum class PairOutcome {
    NOTHING,
    INCOMING_REQUEST,

    /** Was paired and the other side asked again: drop the old trust and ask. */
    UNPAIRED_AND_REQUESTED,
    PAIRED,
    REJECTED,
    UNPAIRED,
    CLOCK_SKEW,
}

/** The same transitions as kdeconnect-kde's `PairingHandler`. */
fun applyPairMessage(state: PairState, message: PairMessage, now: Long): Pair<PairState, PairOutcome> =
    when (state) {
        is PairState.Requested ->
            when (message) {
                is PairMessage.Request, PairMessage.Accept -> PairState.Paired to PairOutcome.PAIRED
                PairMessage.Reject -> PairState.NotPaired to PairOutcome.REJECTED
            }
        is PairState.RequestedByPeer ->
            when (message) {
                is PairMessage.Request, PairMessage.Accept -> state to PairOutcome.NOTHING
                PairMessage.Reject -> PairState.NotPaired to PairOutcome.REJECTED
            }
        PairState.Paired ->
            when (message) {
                is PairMessage.Request -> receiveRequestWhilePaired(message.timestamp, now)
                PairMessage.Accept -> state to PairOutcome.NOTHING
                PairMessage.Reject -> PairState.NotPaired to PairOutcome.UNPAIRED
            }
        PairState.NotPaired ->
            when (message) {
                is PairMessage.Request -> receiveRequest(message.timestamp, now)
                PairMessage.Accept, PairMessage.Reject -> state to PairOutcome.NOTHING
            }
    }

private val PAIRED_OUTCOMES =
    mapOf(
        PairOutcome.INCOMING_REQUEST to PairOutcome.UNPAIRED_AND_REQUESTED,
        PairOutcome.CLOCK_SKEW to PairOutcome.UNPAIRED,
    )

private fun receiveRequestWhilePaired(timestamp: Long, now: Long): Pair<PairState, PairOutcome> {
    val (next, outcome) = receiveRequest(timestamp, now)
    return next to (PAIRED_OUTCOMES[outcome] ?: outcome)
}

private fun receiveRequest(timestamp: Long, now: Long): Pair<PairState, PairOutcome> {
    if (!isPairTimestampFresh(timestamp, now)) return PairState.NotPaired to PairOutcome.CLOCK_SKEW
    return PairState.RequestedByPeer(timestamp) to PairOutcome.INCOMING_REQUEST
}

fun isPairTimestampFresh(timestamp: Long, now: Long): Boolean = abs(now - timestamp) <= MAX_CLOCK_SKEW_SECONDS

fun buildPairRequest(timestamp: Long): Packet =
    Packet.create(PacketTypes.PAIR) {
        put("pair", true)
        put("timestamp", timestamp)
    }

fun buildPairResponse(accepted: Boolean): Packet = Packet.create(PacketTypes.PAIR) { put("pair", accepted) }

/**
 * The 8 digit code both devices show while pairing. The keys are SPKI DER (`PublicKey.encoded`);
 * the larger one (unsigned byte comparison) goes first, as in kdeconnect-kde and kdeconnect-android.
 */
fun verificationKey(localPublicKey: ByteArray, remotePublicKey: ByteArray, timestamp: Long): String {
    val isLocalFirst = compareUnsigned(localPublicKey, remotePublicKey) >= 0
    val first = if (isLocalFirst) localPublicKey else remotePublicKey
    val second = if (isLocalFirst) remotePublicKey else localPublicKey
    val digest =
        MessageDigest.getInstance("SHA-256")
            .apply {
                update(first)
                update(second)
                update(timestamp.toString().toByteArray(Charsets.US_ASCII))
            }
            .digest()
    return digest.take(4).joinToString("") { "%02X".format(it.toInt() and 0xFF) }
}

/** Lexicographic order of unsigned bytes; the shorter prefix comes first. */
fun compareUnsigned(a: ByteArray, b: ByteArray): Int {
    val firstDifference = a.indices.firstOrNull { it < b.size && a[it] != b[it] } ?: return a.size.compareTo(b.size)
    return (a[firstDifference].toInt() and 0xFF).compareTo(b[firstDifference].toInt() and 0xFF)
}
