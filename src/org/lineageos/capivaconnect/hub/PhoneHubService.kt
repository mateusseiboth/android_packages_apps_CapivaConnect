// SPDX-License-Identifier: GPL-3.0-or-later
package org.lineageos.capivaconnect.hub

import android.app.Service
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.RemoteException
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.lineageos.capivaconnect.Connect
import org.lineageos.capivaconnect.core.ConnectSettings
import org.lineageos.capivaconnect.hub.PhoneHubContract as C
import org.lineageos.capivaconnect.plugin.clipboard.ClipboardPlugin
import org.lineageos.capivaconnect.plugin.findmyphone.FindMyPhonePlugin
import org.lineageos.capivaconnect.plugin.gallery.GalleryPlugin
import org.lineageos.capivaconnect.plugin.media.MediaPlugin
import org.lineageos.capivaconnect.plugin.notifications.NotificationsPlugin
import org.lineageos.capivaconnect.plugin.telephony.TelephonyPlugin
import org.lineageos.capivaconnect.service.ConnectService
import org.lineageos.capivaconnect.ui.MessagesActivity
import org.lineageos.capivaconnect.ui.SendFilesActivity
import org.lineageos.capivaconnect.ui.SettingsActivity

/**
 * The phone panel's side in this app: SystemUI binds it in the person's user while CapivaConnect is
 * on, gets the [HubState] as Bundles and sends the panel's clicks back as commands. Main thread only.
 */
class PhoneHubService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val clients = mutableListOf<Messenger>()
    private var sentArt: ByteArray? = null
    private var sentPhotos: List<PhonePhoto>? = null

    private val messenger =
        Messenger(
            object : Handler(Looper.getMainLooper()) {
                override fun handleMessage(msg: Message) {
                    messages[msg.what]?.invoke(msg)
                }
            }
        )

    private val messages: Map<Int, (Message) -> Unit> =
        mapOf(
            C.MSG_REGISTER to ::register,
            C.MSG_UNREGISTER to { msg -> msg.replyTo?.let { clients.remove(it) } },
            C.MSG_COMMAND to { msg -> runCommand(msg.data) },
        )

    /** Every command of the panel; all act on the phone the panel shows. */
    private val commands: Map<String, (String, Bundle) -> Unit> =
        mapOf(
            C.CMD_MEDIA to { id, args -> sendMedia(id, args.getString(C.KEY_ACTION).orEmpty()) },
            C.CMD_SEEK to { id, args -> seek(id, args.getLong(C.KEY_POSITION)) },
            C.CMD_REPLY to { id, args ->
                notifications().sendReply(id, args.getString(C.KEY_ID).orEmpty(), args.getString(C.KEY_REPLY_ID).orEmpty(), args.getString(C.KEY_TEXT).orEmpty())
            },
            C.CMD_NOTIFICATION_ACTION to { id, args -> notifications().sendAction(id, args.getString(C.KEY_ID).orEmpty(), args.getString(C.KEY_ACTION).orEmpty()) },
            C.CMD_DISMISS to { id, args -> notifications().dismiss(id, args.getString(C.KEY_ID).orEmpty()) },
            C.CMD_RING to { id, _ -> Connect.plugins.get<FindMyPhonePlugin>().ring(id) },
            C.CMD_OPEN_PHOTO to { id, args -> Connect.plugins.get<GalleryPlugin>().open(id, args.getString(C.KEY_ID).orEmpty()) },
            C.CMD_SAVE_PHOTO to { id, args -> Connect.plugins.get<GalleryPlugin>().save(id, args.getString(C.KEY_ID).orEmpty()) },
            C.CMD_REFRESH_PHOTOS to { id, _ -> Connect.plugins.get<GalleryPlugin>().refresh(id) },
            C.CMD_SEND_FILES to { id, _ -> startActivity(SendFilesActivity.intent(this, id)) },
            C.CMD_SEND_CLIPBOARD to { _, _ -> Connect.plugins.get<ClipboardPlugin>().readAndSend(isForced = true) },
            C.CMD_OPEN_LINK to { _, _ -> openLastLink() },
            C.CMD_OPEN_MESSAGES to { id, args -> startActivity(MessagesActivity.intent(this, id, args.getLong(C.KEY_THREAD, -1L))) },
            C.CMD_CALL_ACTION to { id, args -> Connect.plugins.get<TelephonyPlugin>().sendAction(id, args.getString(C.KEY_ACTION).orEmpty()) },
        )

    override fun onCreate() {
        super.onCreate()
        if (ConnectSettings.isEnabled(contentResolver)) ConnectService.start(this)
        Connect.hub.start(Connect.scope)
        scope.launch { Connect.hub.state.collect(::publish) }
    }

    override fun onBind(intent: Intent?): IBinder = messenger.binder

    override fun onDestroy() {
        scope.cancel()
        clients.clear()
        super.onDestroy()
    }

    private fun register(msg: Message) {
        val client = msg.replyTo ?: return
        if (client !in clients) clients.add(client)
        val state = Connect.hub.snapshot()
        send(client, C.MSG_STATE, HubBundles.state(state))
        send(client, C.MSG_ART, HubBundles.art(state.player?.art))
        send(client, C.MSG_PHOTOS, HubBundles.photos(state.photos))
    }

    private fun publish(state: HubState) {
        sendToAll(C.MSG_STATE, HubBundles.state(state))
        val art = state.player?.art
        if (art !== sentArt) {
            sentArt = art
            sendToAll(C.MSG_ART, HubBundles.art(art))
        }
        if (state.photos != sentPhotos) {
            sentPhotos = state.photos
            sendToAll(C.MSG_PHOTOS, HubBundles.photos(state.photos))
        }
    }

    private fun sendToAll(what: Int, data: Bundle) = clients.toList().forEach { send(it, what, data) }

    private fun send(client: Messenger, what: Int, data: Bundle) {
        try {
            client.send(Message.obtain(null, what).apply { this.data = data })
        } catch (e: RemoteException) {
            clients.remove(client)
        }
    }

    // The settings open even with no phone; every other command needs one.
    private fun runCommand(args: Bundle) {
        val name = args.getString(C.KEY_COMMAND) ?: return
        if (name == C.CMD_OPEN_SETTINGS) return startActivity(Intent(this, SettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        val deviceId = Connect.hub.state.value.deviceId ?: return
        val command = commands[name]
        if (command == null) {
            Log.w(TAG, "unknown command $name")
            return
        }
        runCatching { command(deviceId, args) }.onFailure { Log.e(TAG, "command $name failed", it) }
    }

    private fun sendMedia(deviceId: String, action: String) {
        val player = Connect.hub.state.value.player ?: return
        Connect.plugins.get<MediaPlugin>().sendAction(deviceId, player.name, action)
    }

    private fun seek(deviceId: String, position: Long) {
        val player = Connect.hub.state.value.player ?: return
        Connect.plugins.get<MediaPlugin>().seekTo(deviceId, player.name, position)
    }

    private fun openLastLink() {
        val link = Connect.hub.state.value.link ?: return
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link.url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    private fun notifications() = Connect.plugins.get<NotificationsPlugin>()

    private companion object {
        const val TAG = "CapivaConnect/Hub"
    }
}
