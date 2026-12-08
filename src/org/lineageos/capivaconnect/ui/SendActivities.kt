// SPDX-License-Identifier: GPL-3.0-or-later
package org.lineageos.capivaconnect.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import org.lineageos.capivaconnect.Connect
import org.lineageos.capivaconnect.R
import org.lineageos.capivaconnect.plugin.share.SharePlugin

/** The phone panel's "Send files": the system's file picker, then the files go to the phone. */
class SendFilesActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) return
        val pick =
            Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("*/*")
                .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        startActivityForResult(pick, REQUEST_PICK)
    }

    @Deprecated("The platform's callback; this activity has nothing else to wait for.")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        val deviceId = intent.getStringExtra(EXTRA_DEVICE)
        val uris = urisOf(data)
        if (resultCode == RESULT_OK && deviceId != null && uris.isNotEmpty()) {
            Connect.plugins.get<SharePlugin>().sendFiles(deviceId, uris)
        }
        finish()
    }

    companion object {
        private const val REQUEST_PICK = 1
        private const val EXTRA_DEVICE = "device"

        fun intent(context: Context, deviceId: String): Intent =
            Intent(context, SendFilesActivity::class.java).putExtra(EXTRA_DEVICE, deviceId).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}

/** "Send to phone" in the share menu of every app: files, links and text. */
class ShareToPhoneActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val state = Connect.hub.state.value
        val deviceId = state.deviceId?.takeIf { state.isConnected }
        if (deviceId == null) {
            Toast.makeText(this, R.string.share_no_phone, Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        val plugin = Connect.plugins.get<SharePlugin>()
        val uris = urisOf(intent)
        val text = intent.getStringExtra(Intent.EXTRA_TEXT)
        if (uris.isNotEmpty()) plugin.sendFiles(deviceId, uris) else text?.let { plugin.sendText(deviceId, it) }
        Toast.makeText(this, getString(R.string.share_sending, state.name), Toast.LENGTH_SHORT).show()
        finish()
    }
}

/** The uris of a share (EXTRA_STREAM) or of a picker's result (data and clip data). */
private fun urisOf(intent: Intent?): List<Uri> {
    if (intent == null) return emptyList()
    val clip = intent.clipData
    val fromClip = clip?.let { (0 until it.itemCount).mapNotNull { index -> it.getItemAt(index).uri } }.orEmpty()
    @Suppress("DEPRECATION")
    val stream = intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
    @Suppress("DEPRECATION")
    val streams = intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty()
    return (fromClip + listOfNotNull(intent.data, stream) + streams).distinct()
}
