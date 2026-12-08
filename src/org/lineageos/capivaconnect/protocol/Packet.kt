// SPDX-License-Identifier: GPL-3.0-or-later
// Ported from CapivaConnect for Android (formerly Elo), protocol module, by Mateus Seiboth:
// kotlinx.serialization replaced by org.json, which the platform already has.
package org.lineageos.capivaconnect.protocol

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

class ProtocolException(message: String) : Exception(message)

/** One packet of the protocol: a line of compact JSON ended by `\n`. */
class Packet(
    val id: Long,
    val type: String,
    val body: JSONObject,
    val payloadSize: Long? = null,
    val payloadTransferInfo: JSONObject? = null,
) {
    fun toLine(): ByteArray = (toJson().toString() + "\n").toByteArray(Charsets.UTF_8)

    fun toJson(): JSONObject =
        JSONObject().apply {
            put("id", id)
            put("type", type)
            put("body", body)
            payloadSize?.let { put("payloadSize", it) }
            payloadTransferInfo?.let { put("payloadTransferInfo", it) }
        }

    fun withPayload(size: Long, port: Int): Packet =
        Packet(id, type, body, size, JSONObject().put("port", port))

    fun withBody(extra: JSONObject.() -> Unit): Packet {
        val merged = JSONObject(body.toString())
        merged.extra()
        return Packet(id, type, merged, payloadSize, payloadTransferInfo)
    }

    val payloadPort: Int?
        get() = payloadTransferInfo?.let { numberOf(it.opt("port")) }?.toInt()?.takeIf { it in 1..65535 }

    fun isType(kind: String): Boolean = type == kind

    fun has(key: String): Boolean = body.has(key) && !body.isNull(key)

    fun string(key: String): String? = body.stringOf(key)

    fun bool(key: String): Boolean? = body.opt(key) as? Boolean

    /** Takes an integer or a number with a point (the protocol only has `Number`). */
    fun long(key: String): Long? = body.longOf(key)

    fun int(key: String): Int? = long(key)?.toInt()

    fun strings(key: String): List<String> = body.stringsOf(key)

    fun objects(key: String): List<JSONObject> = body.objectsOf(key)

    fun obj(key: String): JSONObject? = body.opt(key) as? JSONObject

    companion object {
        private val typePattern = Regex("^kdeconnect(\\.[a-z_]+)+$")

        fun create(type: String, body: JSONObject.() -> Unit = {}): Packet =
            Packet(id = System.currentTimeMillis(), type = type, body = JSONObject().apply(body))

        fun parse(line: String): Packet {
            val root =
                try {
                    JSONObject(line.trimEnd())
                } catch (error: JSONException) {
                    throw ProtocolException("invalid packet: ${error.message}")
                }
            val type = root.stringOf("type") ?: throw ProtocolException("packet without a type")
            if (!isValidType(type)) throw ProtocolException("type out of the pattern: $type")
            val body = root.opt("body") as? JSONObject ?: throw ProtocolException("packet without a body")
            return Packet(
                id = root.longOf("id") ?: 0,
                type = type,
                body = body,
                payloadSize = root.longOf("payloadSize"),
                payloadTransferInfo = root.opt("payloadTransferInfo") as? JSONObject,
            )
        }

        fun isValidType(type: String): Boolean = typePattern.matches(type)
    }
}

private fun numberOf(value: Any?): Long? = (value as? Number)?.toLong()

fun JSONObject.stringOf(key: String): String? = opt(key) as? String

fun JSONObject.longOf(key: String): Long? = numberOf(opt(key))

fun JSONObject.boolOf(key: String): Boolean? = opt(key) as? Boolean

fun JSONObject.stringsOf(key: String): List<String> {
    val array = opt(key) as? JSONArray ?: return emptyList()
    return (0 until array.length()).mapNotNull { array.opt(it) as? String }
}

fun JSONObject.objectsOf(key: String): List<JSONObject> {
    val array = opt(key) as? JSONArray ?: return emptyList()
    return (0 until array.length()).mapNotNull { array.opt(it) as? JSONObject }
}

/** The keys of an object, for maps keyed by id (`signalStrengths`). */
fun JSONObject.entries(): List<Pair<String, Any>> = keys().asSequence().mapNotNull { key -> opt(key)?.let { key to it } }.toList()

fun jsonArrayOf(values: Collection<String>): JSONArray = JSONArray().apply { values.forEach { put(it) } }
