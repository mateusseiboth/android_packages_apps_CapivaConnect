// SPDX-License-Identifier: GPL-3.0-or-later
package org.lineageos.capivaconnect.core

import android.content.ContentResolver
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings

/**
 * The main switch, in the person's secure settings so that Settings and SystemUI read the same
 * value. Off by default: nothing listens on the network until the person turns it on. A copy of
 * the key is in SystemUI's PhoneHubContract and Settings' CapivaConnectPreferenceController.
 */
object ConnectSettings {
    const val KEY_ENABLED = "capiva_connect_enabled"

    fun isEnabled(resolver: ContentResolver): Boolean = Settings.Secure.getInt(resolver, KEY_ENABLED, 0) == 1

    fun setEnabled(resolver: ContentResolver, isOn: Boolean) {
        Settings.Secure.putInt(resolver, KEY_ENABLED, if (isOn) 1 else 0)
    }

    /** Calls [onChange] on the main thread after every change; returns what stops it. */
    fun observe(resolver: ContentResolver, onChange: (Boolean) -> Unit): () -> Unit {
        val uri: Uri = Settings.Secure.getUriFor(KEY_ENABLED)
        val observer =
            object : ContentObserver(Handler(Looper.getMainLooper())) {
                override fun onChange(selfChange: Boolean) = onChange(isEnabled(resolver))
            }
        resolver.registerContentObserver(uri, false, observer)
        return { resolver.unregisterContentObserver(observer) }
    }
}
