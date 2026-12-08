// SPDX-License-Identifier: GPL-3.0-or-later
package org.lineageos.capivaconnect.hub

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import org.lineageos.capivaconnect.device.DeviceRegistry
import org.lineageos.capivaconnect.device.DeviceSnapshot
import org.lineageos.capivaconnect.plugin.DeviceStates
import org.lineageos.capivaconnect.plugin.PluginHost
import org.lineageos.capivaconnect.plugin.battery.BatteryPlugin
import org.lineageos.capivaconnect.plugin.connectivity.ConnectivityPlugin
import org.lineageos.capivaconnect.plugin.gallery.GalleryPlugin
import org.lineageos.capivaconnect.plugin.media.MediaPlugin
import org.lineageos.capivaconnect.plugin.notifications.NotificationsPlugin
import org.lineageos.capivaconnect.plugin.sms.SmsPlugin
import org.lineageos.capivaconnect.plugin.sms.SmsThread
import org.lineageos.capivaconnect.plugin.telephony.TelephonyPlugin

/** The last link each phone sent or suggested, for the panel's "Open last link". */
object RecentLinks {
    val links = DeviceStates<LinkInfo>()

    fun remember(deviceId: String, link: LinkInfo) {
        links[deviceId] = link
    }
}

/** What the phone panel in the status bar shows: one phone, the paired one in reach first. */
data class HubState(
    val isEnabled: Boolean = false,
    val deviceId: String? = null,
    val name: String = "",
    val isConnected: Boolean = false,
    val battery: BatteryStatus? = null,
    val signal: SignalStatus? = null,
    val player: PhonePlayer? = null,
    val photos: List<PhonePhoto> = emptyList(),
    val notifications: List<PhoneNotification> = emptyList(),
    val call: PhoneCall? = null,
    val link: LinkInfo? = null,
    val conversations: List<PhoneConversation> = emptyList(),
)

/** Joins the registry and the plugins' states into one [HubState] for SystemUI. */
class PhoneHub(private val registry: DeviceRegistry, plugins: PluginHost) {
    private val battery = plugins.get<BatteryPlugin>().remote
    private val signals = plugins.get<ConnectivityPlugin>().signals
    private val media = plugins.get<MediaPlugin>().media
    private val photos = plugins.get<GalleryPlugin>().photos
    private val notifications = plugins.get<NotificationsPlugin>().notifications
    private val calls = plugins.get<TelephonyPlugin>().calls
    private val sms = plugins.get<SmsPlugin>().threads
    private val isEnabled = MutableStateFlow(false)

    private val _state = MutableStateFlow(HubState())
    val state: StateFlow<HubState> = _state.asStateFlow()

    private var job: Job? = null

    @Synchronized
    fun start(scope: CoroutineScope) {
        if (job != null) return
        val sources: List<Flow<Any>> =
            listOf(
                registry.snapshots,
                isEnabled,
                battery.state,
                signals.state,
                media.state,
                photos.state,
                notifications.state,
                calls.state,
                sms.state,
                RecentLinks.links.state,
            )
        job = scope.launch { merge(*sources.map { flow -> flow.map {} }.toTypedArray()).collect { _state.value = snapshot() } }
    }

    fun setEnabled(isOn: Boolean) {
        isEnabled.value = isOn
    }

    /** The state right now, also before the first change was collected. */
    fun snapshot(): HubState {
        val phone = choosePhone(registry.snapshots.value) ?: return HubState(isEnabled = isEnabled.value)
        val id = phone.id
        return HubState(
            isEnabled = isEnabled.value,
            deviceId = id,
            name = phone.name,
            isConnected = phone.isReachable,
            battery = battery[id],
            signal = signals[id],
            player = media[id]?.active,
            photos = photos[id].orEmpty(),
            notifications = notifications[id].orEmpty(),
            call = calls[id],
            link = RecentLinks.links[id],
            conversations = conversationsOf(sms[id].orEmpty()),
        )
    }

    /** The newest conversations first, for the panel's Messages. */
    private fun conversationsOf(threads: Map<Long, SmsThread>): List<PhoneConversation> =
        threads.values
            .sortedByDescending { it.latest.date }
            .take(MAX_CONVERSATIONS)
            .map { PhoneConversation(it.threadId, it.addresses.joinToString(", "), it.latest.body, it.latest.date, !it.latest.isRead && !it.latest.isSent) }

    private companion object {
        const val MAX_CONVERSATIONS = 3
    }

    /** The paired device in reach, a phone before anything else; then any paired one. */
    private fun choosePhone(devices: List<DeviceSnapshot>): DeviceSnapshot? {
        val paired = devices.filter { it.isPaired }
        return paired.firstOrNull { it.isReachable && it.type.isHandheld }
            ?: paired.firstOrNull { it.isReachable }
            ?: paired.firstOrNull { it.type.isHandheld }
            ?: paired.firstOrNull()
    }
}
