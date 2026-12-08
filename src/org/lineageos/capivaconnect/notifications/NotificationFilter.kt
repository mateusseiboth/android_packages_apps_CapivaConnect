// SPDX-License-Identifier: GPL-3.0-or-later
package org.lineageos.capivaconnect.notifications

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Which of this computer's notifications go to the phone: all of them but the apps turned off. */
class NotificationFilter(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private val _isForwarding = MutableStateFlow(prefs.getBoolean(KEY_FORWARD, true))
    val isForwarding: StateFlow<Boolean> = _isForwarding.asStateFlow()

    private val _blocked = MutableStateFlow(prefs.getStringSet(KEY_BLOCKED, emptySet()).orEmpty().toSet())
    val blocked: StateFlow<Set<String>> = _blocked.asStateFlow()

    fun setForwarding(isOn: Boolean) {
        prefs.edit().putBoolean(KEY_FORWARD, isOn).apply()
        _isForwarding.value = isOn
    }

    fun setAppAllowed(packageName: String, isAllowed: Boolean) {
        val next = if (isAllowed) _blocked.value - packageName else _blocked.value + packageName
        prefs.edit().putStringSet(KEY_BLOCKED, next).apply()
        _blocked.value = next
    }

    fun isAllowed(packageName: String): Boolean = _isForwarding.value && packageName !in _blocked.value

    private companion object {
        const val PREFS = "pc_notifications"
        const val KEY_FORWARD = "forward"
        const val KEY_BLOCKED = "blocked_packages"
    }
}
