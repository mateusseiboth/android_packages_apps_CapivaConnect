// SPDX-License-Identifier: GPL-3.0-or-later
// Ported from CapivaConnect for Android (formerly Elo) by Mateus Seiboth; here the computer's side.
package org.lineageos.capivaconnect.core

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.provider.Settings
import org.lineageos.capivaconnect.protocol.DeviceType
import org.lineageos.capivaconnect.protocol.Identity
import org.lineageos.capivaconnect.protocol.PROTOCOL_VERSION
import org.lineageos.capivaconnect.protocol.generateDeviceId
import org.lineageos.capivaconnect.protocol.isValidDeviceId
import org.lineageos.capivaconnect.protocol.sanitizeDeviceName

/** This computer's identity: a fixed id, its name (the system's device name) and its type. */
class LocalDevice(private val context: Context) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    val deviceId: String = readOrCreateDeviceId()

    val deviceName: String
        get() = sanitizeDeviceName(Settings.Global.getString(context.contentResolver, Settings.Global.DEVICE_NAME) ?: Build.MODEL)

    /** A laptop when it has a battery, else a desktop: the phone picks the icon from it. */
    val deviceType: DeviceType by lazy { if (hasBattery()) DeviceType.LAPTOP else DeviceType.DESKTOP }

    fun buildIdentity(incoming: List<String>, outgoing: List<String>): Identity =
        Identity(
            deviceId = deviceId,
            deviceName = deviceName,
            deviceType = deviceType,
            protocolVersion = PROTOCOL_VERSION,
            incomingCapabilities = incoming,
            outgoingCapabilities = outgoing,
        )

    private fun hasBattery(): Boolean =
        context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            ?.getBooleanExtra(BatteryManager.EXTRA_PRESENT, false) == true

    private fun readOrCreateDeviceId(): String {
        val stored = prefs.getString(KEY_ID, null)
        if (stored != null && isValidDeviceId(stored)) return stored
        return generateDeviceId().also { prefs.edit().putString(KEY_ID, it).apply() }
    }

    private companion object {
        const val PREFS = "local_device"
        const val KEY_ID = "device_id"
    }
}
