// SPDX-License-Identifier: GPL-3.0-or-later
// Ported from CapivaConnect for Android (formerly Elo) by Mateus Seiboth, stored with org.json.
package org.lineageos.capivaconnect.core

import android.content.Context
import android.util.Base64
import java.security.cert.X509Certificate
import org.json.JSONObject
import org.lineageos.capivaconnect.protocol.DeviceType
import org.lineageos.capivaconnect.protocol.longOf
import org.lineageos.capivaconnect.protocol.stringOf

/** A paired device, as stored. */
data class PairedDeviceRecord(
    val deviceId: String,
    val name: String,
    val type: String,
    val protocolVersion: Int,
    val certificate: String,
    val lastAddress: String? = null,
    val lastTcpPort: Int? = null,
) {
    val deviceType: DeviceType
        get() = DeviceType.parse(type)

    val x509: X509Certificate
        get() = CertificateManager.parseCertificate(Base64.decode(certificate, Base64.NO_WRAP))

    fun toJson(): String =
        JSONObject()
            .put("deviceId", deviceId)
            .put("name", name)
            .put("type", type)
            .put("protocolVersion", protocolVersion)
            .put("certificate", certificate)
            .apply {
                lastAddress?.let { put("lastAddress", it) }
                lastTcpPort?.let { put("lastTcpPort", it) }
            }
            .toString()

    companion object {
        fun fromJson(text: String): PairedDeviceRecord? =
            runCatching {
                    val json = JSONObject(text)
                    PairedDeviceRecord(
                        deviceId = json.getString("deviceId"),
                        name = json.getString("name"),
                        type = json.getString("type"),
                        protocolVersion = json.getInt("protocolVersion"),
                        certificate = json.getString("certificate"),
                        lastAddress = json.stringOf("lastAddress"),
                        lastTcpPort = json.longOf("lastTcpPort")?.toInt(),
                    )
                }
                .getOrNull()
    }
}

/** Paired devices and each one's certificate (pinning). */
class TrustStore(context: Context) {
    private val prefs = context.getSharedPreferences("trusted_devices", Context.MODE_PRIVATE)

    fun all(): List<PairedDeviceRecord> =
        prefs.all.values.mapNotNull { value -> (value as? String)?.let(PairedDeviceRecord::fromJson) }

    fun find(deviceId: String): PairedDeviceRecord? =
        prefs.getString(deviceId, null)?.let(PairedDeviceRecord::fromJson)

    fun isTrusted(deviceId: String): Boolean = prefs.contains(deviceId)

    fun certificateOf(deviceId: String): X509Certificate? = find(deviceId)?.let { runCatching { it.x509 }.getOrNull() }

    fun save(record: PairedDeviceRecord) = prefs.edit().putString(record.deviceId, record.toJson()).apply()

    fun update(deviceId: String, change: (PairedDeviceRecord) -> PairedDeviceRecord) {
        val current = find(deviceId) ?: return
        save(change(current))
    }

    fun remove(deviceId: String) = prefs.edit().remove(deviceId).apply()

    companion object {
        fun encodeCertificate(certificate: X509Certificate): String =
            Base64.encodeToString(certificate.encoded, Base64.NO_WRAP)
    }
}
