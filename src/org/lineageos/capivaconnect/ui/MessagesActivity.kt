// SPDX-License-Identifier: GPL-3.0-or-later
package org.lineageos.capivaconnect.ui

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.text.format.DateUtils
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.lineageos.capivaconnect.Connect
import org.lineageos.capivaconnect.R
import org.lineageos.capivaconnect.plugin.sms.SmsMessage
import org.lineageos.capivaconnect.plugin.sms.SmsPlugin
import org.lineageos.capivaconnect.plugin.sms.SmsThread

/**
 * The phone's messages in a small window: the conversations at the left, the open one at the
 * right with its messages and a field to reply, and a new message to any number.
 */
class MessagesActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val deviceId = intent.getStringExtra(EXTRA_DEVICE) ?: Connect.hub.state.value.deviceId
        val threadId = intent.getLongExtra(EXTRA_THREAD, NO_THREAD)
        setContent { CapivaConnectTheme { MessagesScreen(deviceId, threadId) } }
    }

    companion object {
        private const val EXTRA_DEVICE = "device"
        private const val EXTRA_THREAD = "thread"
        const val NO_THREAD = -1L
        /** The open conversation is a new one, to a number typed in. */
        private const val NEW_THREAD = -2L

        fun intent(context: Context, deviceId: String, threadId: Long): Intent =
            Intent(context, MessagesActivity::class.java)
                .putExtra(EXTRA_DEVICE, deviceId)
                .putExtra(EXTRA_THREAD, threadId)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)

        internal fun isNew(threadId: Long) = threadId == NEW_THREAD

        internal val newThread = NEW_THREAD
    }
}

@Composable
private fun MessagesScreen(deviceId: String?, initialThread: Long) {
    val sms = Connect.plugins.get<SmsPlugin>()
    val all by sms.threads.state.collectAsState()
    var openThread by remember { mutableLongStateOf(initialThread) }
    LaunchedEffect(deviceId) { deviceId?.let(sms::requestConversations) }
    LaunchedEffect(deviceId, openThread) { if (deviceId != null && openThread >= 0) sms.requestConversation(deviceId, openThread) }
    val threads = deviceId?.let { all[it] }.orEmpty().values.sortedByDescending { it.latest.date }

    Surface(color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxSize()) {
        if (deviceId == null) {
            Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                Text(stringResource(R.string.messages_no_phone), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            return@Surface
        }
        Row(modifier = Modifier.fillMaxSize()) {
            ThreadList(threads, openThread, onOpen = { openThread = it }, modifier = Modifier.width(300.dp).fillMaxHeight())
            Box(modifier = Modifier.width(1.dp).fillMaxHeight().background(MaterialTheme.colorScheme.outlineVariant))
            val thread = threads.firstOrNull { it.threadId == openThread }
            Conversation(deviceId, thread, isNew = MessagesActivity.isNew(openThread), modifier = Modifier.weight(1f).fillMaxHeight())
        }
    }
}

@Composable
private fun ThreadList(threads: List<SmsThread>, openThread: Long, onOpen: (Long) -> Unit, modifier: Modifier) {
    Column(modifier = modifier.background(MaterialTheme.colorScheme.surfaceContainerLow)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 16.dp, bottom = 8.dp)) {
            Text(stringResource(R.string.messages_title), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            TextButton(onClick = { onOpen(MessagesActivity.newThread) }) {
                Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Text(stringResource(R.string.messages_new), modifier = Modifier.padding(start = 6.dp))
            }
        }
        if (threads.isEmpty()) {
            Text(stringResource(R.string.messages_empty), color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(20.dp))
            return@Column
        }
        LazyColumn(modifier = Modifier.fillMaxSize()) {
            items(threads, key = { it.threadId }) { thread -> ThreadRow(thread, isOpen = thread.threadId == openThread, onClick = { onOpen(thread.threadId) }) }
        }
    }
}

@Composable
private fun ThreadRow(thread: SmsThread, isOpen: Boolean, onClick: () -> Unit) {
    val context = LocalContext.current
    val isUnread = !thread.latest.isRead && !thread.latest.isSent
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier =
            Modifier.fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 2.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(if (isOpen) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
                .clickable(onClick = onClick)
                .padding(12.dp),
    ) {
        Avatar()
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    thread.addresses.joinToString(", "),
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = if (isUnread) FontWeight.Bold else FontWeight.Medium),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(shortTime(context, thread.latest.date), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(thread.latest.body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun Avatar() {
    Box(contentAlignment = Alignment.Center, modifier = Modifier.size(40.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer)) {
        Icon(Icons.Filled.Person, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.size(22.dp))
    }
}

@Composable
private fun Conversation(deviceId: String, thread: SmsThread?, isNew: Boolean, modifier: Modifier) {
    val sms = Connect.plugins.get<SmsPlugin>()
    var number by remember(isNew) { mutableStateOf("") }
    Column(modifier = modifier) {
        if (thread == null && !isNew) {
            Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                Text(stringResource(R.string.messages_pick), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            return@Column
        }
        Box(modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp)) {
            if (isNew) {
                OutlinedTextField(
                    value = number,
                    onValueChange = { number = it },
                    singleLine = true,
                    label = { Text(stringResource(R.string.messages_to)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                    modifier = Modifier.widthIn(max = 360.dp).fillMaxWidth(),
                )
            } else {
                Text(thread?.addresses.orEmpty().joinToString(", "), style = MaterialTheme.typography.titleMedium)
            }
        }
        HorizontalDivider()
        val messages = thread?.messages.orEmpty().ifEmpty { listOfNotNull(thread?.latest) }
        LazyColumn(
            reverseLayout = true,
            verticalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp),
        ) {
            items(messages.asReversed(), key = { "${it.id}-${it.isSent}-${it.date}" }) { Bubble(it) }
        }
        val addresses = if (isNew) listOf(number.trim()).filter { it.isNotEmpty() } else thread?.addresses.orEmpty()
        Composer(isEnabled = addresses.isNotEmpty(), onSend = { text -> sms.send(deviceId, addresses, text, thread?.latest?.subscriptionId ?: -1) })
    }
}

/** Sent at the right in the accent, received at the left. */
@Composable
private fun Bubble(message: SmsMessage) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val background = if (message.isSent) colors.primary else colors.surfaceContainerHigh
    val content = if (message.isSent) colors.onPrimary else colors.onSurface
    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = if (message.isSent) Alignment.CenterEnd else Alignment.CenterStart) {
        Column(
            horizontalAlignment = if (message.isSent) Alignment.End else Alignment.Start,
            modifier = Modifier.widthIn(max = 420.dp).clip(RoundedCornerShape(20.dp)).background(background).padding(horizontal = 14.dp, vertical = 10.dp),
        ) {
            Text(message.body, color = content, style = MaterialTheme.typography.bodyMedium)
            Text(shortTime(context, message.date), color = content.copy(alpha = 0.7f), style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
private fun Composer(isEnabled: Boolean, onSend: (String) -> Unit) {
    var text by remember { mutableStateOf("") }
    val send = {
        if (isEnabled && text.isNotBlank()) {
            onSend(text)
            text = ""
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth().padding(16.dp)) {
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            placeholder = { Text(stringResource(R.string.messages_write)) },
            shape = RoundedCornerShape(24.dp),
            maxLines = 4,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
            keyboardActions = KeyboardActions(onSend = { send() }),
            modifier = Modifier.weight(1f),
        )
        FilledIconButton(onClick = send, enabled = isEnabled && text.isNotBlank(), modifier = Modifier.size(48.dp)) {
            Icon(Icons.AutoMirrored.Filled.Send, contentDescription = stringResource(R.string.messages_send))
        }
    }
}

private fun shortTime(context: Context, time: Long): String =
    if (time <= 0) ""
    else DateUtils.formatSameDayTime(time, System.currentTimeMillis(), java.text.DateFormat.SHORT, java.text.DateFormat.SHORT).toString()
