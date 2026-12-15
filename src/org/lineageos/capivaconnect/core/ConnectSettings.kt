// SPDX-License-Identifier: GPL-3.0-or-later
package org.lineageos.capivaconnect.core

import android.content.ContentResolver
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.UserHandle
import android.os.UserManager
import android.provider.Settings

/**
 * The main switch, in the person's secure settings so that Settings and SystemUI read the same
 * value. On by default (unset counts as on); a person who switched it off keeps it off. A copy of
 * the key and its default is in SystemUI's PhoneHubContract/PhoneHubRepository and Settings'
 * CapivaConnectPreferenceController. The login screen's user (the headless system user) never
 * runs the link: the person's own user does, and two users cannot hold the same network port.
 */
object ConnectSettings {
    const val KEY_ENABLED = "capiva_connect_enabled"

    fun isEnabled(resolver: ContentResolver): Boolean =
        !isLoginUser() && Settings.Secure.getInt(resolver, KEY_ENABLED, 1) == 1

    private fun isLoginUser(): Boolean =
        UserManager.isHeadlessSystemUserMode() && Process.myUserHandle() == UserHandle.SYSTEM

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
