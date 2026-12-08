// SPDX-License-Identifier: GPL-3.0-or-later
package org.lineageos.capivaconnect.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Laptop
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Smartphone
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.lineageos.capivaconnect.Connect
import org.lineageos.capivaconnect.R
import org.lineageos.capivaconnect.core.ConnectSettings
import org.lineageos.capivaconnect.device.DeviceSnapshot
import org.lineageos.capivaconnect.device.PairingUi
import org.lineageos.capivaconnect.notifications.PcNotificationListener
import org.lineageos.capivaconnect.service.ConnectService

/**
 * CapivaConnect's settings, opened from Settings > Connected devices: the main switch, the phone
 * app's QR code while nothing is paired, the paired and nearby phones, pairing with the code and
 * adding a phone by its address.
 */
class SettingsActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { CapivaConnectTheme { SettingsScreen(onEnabled = ::requestMissingPermissions) } }
    }

    /**
     * Notifications and the local network are granted at first boot (default-permissions); a
     * system updated with this app already set up asks here, when the switch goes on.
     */
    private fun requestMissingPermissions() {
        val missing = RUNTIME_PERMISSIONS.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isNotEmpty()) requestPermissions(missing.toTypedArray(), REQUEST_PERMISSIONS)
    }

    private companion object {
        const val REQUEST_PERMISSIONS = 1
        val RUNTIME_PERMISSIONS = listOf(Manifest.permission.POST_NOTIFICATIONS, "android.permission.ACCESS_LOCAL_NETWORK")
    }
}

@Composable
private fun SettingsScreen(onEnabled: () -> Unit) {
    val context = LocalContext.current
    var isEnabled by remember { mutableStateOf(ConnectSettings.isEnabled(context.contentResolver)) }
    DisposableEffect(context) {
        val stop = ConnectSettings.observe(context.contentResolver) { isEnabled = it }
        onDispose { stop() }
    }
    val devices by Connect.registry.snapshots.collectAsState()

    Surface(color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxSize()) {
        Column(
            verticalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 24.dp),
        ) {
            Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineMedium)
            MainSwitch(
                isEnabled = isEnabled,
                onChange = { isOn ->
                    setEnabled(context, isOn)
                    if (isOn) onEnabled()
                },
            )
            if (!isEnabled) {
                Text(stringResource(R.string.settings_off_hint), color = MaterialTheme.colorScheme.onSurfaceVariant)
                return@Column
            }
            ThisComputer()
            if (devices.none { it.isPaired }) InstallPhoneApp()
            DeviceSection(R.string.settings_paired, devices.filter { it.isPaired })
            DeviceSection(R.string.settings_nearby, devices.filter { !it.isPaired })
            if (devices.any { it.isPaired }) OpenMessages()
            PcNotificationsSection()
            AddByAddress()
        }
    }
}

private fun setEnabled(context: android.content.Context, isOn: Boolean) {
    ConnectSettings.setEnabled(context.contentResolver, isOn)
    val actions: Map<Boolean, (android.content.Context) -> Unit> =
        mapOf(true to { ConnectService.start(it) }, false to { ConnectService.stop(it) })
    actions.getValue(isOn).invoke(context)
}

@Composable
private fun MainSwitch(isEnabled: Boolean, onChange: (Boolean) -> Unit) {
    Card(
        shape = RoundedCornerShape(28.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 24.dp, vertical = 16.dp)) {
            Text(
                stringResource(R.string.settings_main_switch),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.weight(1f),
            )
            Switch(checked = isEnabled, onCheckedChange = onChange)
        }
    }
}

@Composable
private fun ThisComputer() {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        DeviceIcon(Icons.Filled.Laptop)
        Column(modifier = Modifier.weight(1f)) {
            Text(stringResource(R.string.settings_this_computer), style = MaterialTheme.typography.titleSmall)
            Text(stringResource(R.string.settings_visible_as, Connect.localDevice.deviceName), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        val context = LocalContext.current
        IconButton(onClick = { ConnectService.refresh(context) }) {
            Icon(Icons.Filled.Refresh, contentDescription = stringResource(R.string.settings_search_again))
        }
    }
}

/** The phone app's store page as a QR code: the first step when no phone is paired. */
@Composable
fun InstallPhoneApp(modifier: Modifier = Modifier) {
    val qr = remember { PhoneApp.buildQrCode(PhoneApp.STORE_URL, QR_PIXELS).asImageBitmap() }
    Card(shape = RoundedCornerShape(24.dp), modifier = modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(20.dp), modifier = Modifier.padding(20.dp)) {
            Image(bitmap = qr, contentDescription = stringResource(R.string.install_qr_description), modifier = Modifier.size(148.dp).clip(RoundedCornerShape(12.dp)))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.install_title), style = MaterialTheme.typography.titleMedium)
                Text(stringResource(R.string.install_text), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

private const val QR_PIXELS = 360

@Composable
private fun DeviceSection(title: Int, devices: List<DeviceSnapshot>) {
    if (devices.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(title), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        devices.forEach { DeviceRow(it) }
    }
}

@Composable
private fun DeviceRow(device: DeviceSnapshot) {
    Card(shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                DeviceIcon(Icons.Filled.Smartphone)
                Column(modifier = Modifier.weight(1f)) {
                    Text(device.name, style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(statusOf(device)), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                DeviceButton(device)
            }
            PairingCode(device)
        }
    }
}

private fun statusOf(device: DeviceSnapshot): Int =
    when {
        device.isPaired && device.isReachable -> R.string.status_connected
        device.isPaired -> R.string.status_out_of_reach
        else -> R.string.status_available
    }

@Composable
private fun DeviceButton(device: DeviceSnapshot) {
    if (device.pairing != PairingUi.None) return
    val registry = Connect.registry
    if (device.isPaired) {
        TextButton(onClick = { registry.unpair(device.id) }) { Text(stringResource(R.string.action_unpair)) }
        return
    }
    Button(onClick = { registry.requestPairing(device.id) }) { Text(stringResource(R.string.action_pair)) }
}

/** The code both devices show while pairing, with the answer to an incoming request. */
@Composable
private fun PairingCode(device: DeviceSnapshot) {
    val pairing = device.pairing
    val code =
        when (pairing) {
            is PairingUi.Requested -> pairing.code
            is PairingUi.RequestedByPeer -> pairing.code
            PairingUi.None -> return
        }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.pair_check_code), color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            code.orEmpty(),
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
            fontSize = 28.sp,
            letterSpacing = 4.sp,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val registry = Connect.registry
            if (pairing is PairingUi.RequestedByPeer) {
                Button(onClick = { registry.acceptPairing(device.id) }) { Text(stringResource(R.string.action_accept)) }
            }
            OutlinedButton(onClick = { registry.rejectPairing(device.id) }) { Text(stringResource(R.string.action_cancel)) }
        }
    }
}

@Composable
private fun AddByAddress() {
    var address by remember { mutableStateOf("") }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.settings_add_by_address), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = address,
                onValueChange = { address = it.trim() },
                singleLine = true,
                label = { Text(stringResource(R.string.settings_address_hint)) },
                modifier = Modifier.widthIn(max = 320.dp).weight(1f),
            )
            Spacer(Modifier.width(4.dp))
            OutlinedButton(enabled = address.isNotEmpty(), onClick = { Connect.links.announceTo(address) }) {
                Text(stringResource(R.string.action_add))
            }
        }
    }
}

@Composable
private fun DeviceIcon(icon: ImageVector) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier.size(44.dp).clip(CircleShape).background(MaterialTheme.colorScheme.secondaryContainer),
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSecondaryContainer)
    }
}

@Composable
private fun OpenMessages() {
    val context = LocalContext.current
    OutlinedButton(
        onClick = {
            val phone = Connect.hub.state.value.deviceId ?: return@OutlinedButton
            context.startActivity(MessagesActivity.intent(context, phone, MessagesActivity.NO_THREAD))
        }
    ) {
        Text(stringResource(R.string.settings_open_messages))
    }
}

/** This computer's notifications on the phone: on or off, and app by app. */
@Composable
private fun PcNotificationsSection() {
    val context = LocalContext.current
    val filter = Connect.notificationFilter
    val isForwarding by filter.isForwarding.collectAsState()
    val blocked by filter.blocked.collectAsState()
    var isListOpen by remember { mutableStateOf(false) }
    val apps = remember(isListOpen) { if (isListOpen) findLauncherApps(context) else emptyList() }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.settings_pc_notifications), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        Card(shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.settings_pc_notifications_switch), style = MaterialTheme.typography.titleMedium)
                        Text(stringResource(R.string.settings_pc_notifications_hint), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(
                        checked = isForwarding,
                        onCheckedChange = { isOn ->
                            filter.setForwarding(isOn)
                            PcNotificationListener.setAccess(context, isOn)
                        },
                    )
                }
                if (isForwarding) {
                    TextButton(onClick = { isListOpen = !isListOpen }) {
                        Text(stringResource(if (isListOpen) R.string.settings_hide_apps else R.string.settings_choose_apps))
                    }
                }
                if (isForwarding && isListOpen) {
                    apps.forEach { (packageName, label) ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(label, modifier = Modifier.weight(1f))
                            Switch(checked = packageName !in blocked, onCheckedChange = { filter.setAppAllowed(packageName, it) })
                        }
                    }
                }
            }
        }
    }
}

/** The apps with a launcher icon, by name: the ones whose notifications a person knows. */
private fun findLauncherApps(context: android.content.Context): List<Pair<String, String>> {
    val pm = context.packageManager
    val launcher = android.content.Intent(android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_LAUNCHER)
    return pm.queryIntentActivities(launcher, 0)
        .map { it.activityInfo.packageName to it.loadLabel(pm).toString() }
        .filter { (packageName, _) -> packageName != context.packageName }
        .distinctBy { it.first }
        .sortedBy { it.second.lowercase() }
}
