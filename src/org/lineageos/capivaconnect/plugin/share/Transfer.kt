// SPDX-License-Identifier: GPL-3.0-or-later
package org.lineageos.capivaconnect.plugin.share

import android.app.Notification
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.text.format.Formatter
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import org.lineageos.capivaconnect.R
import org.lineageos.capivaconnect.core.NotificationChannels
import org.lineageos.capivaconnect.core.Notifier

/** The transfers in progress, by notification id, so the Cancel action finds its transfer. */
object Transfers {
    private val running = ConcurrentHashMap<Int, Transfer>()

    fun register(transfer: Transfer) {
        running[transfer.id] = transfer
    }

    fun forget(transfer: Transfer) {
        running.remove(transfer.id)
    }

    fun cancel(id: Int) {
        running[id]?.cancel()
    }
}

/** The Cancel action of a transfer notification. */
class TransferCancelReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Transfers.cancel(intent.getIntExtra(EXTRA_ID, -1))
    }

    companion object {
        const val EXTRA_ID = "transfer_id"
    }
}

/**
 * One ongoing notification for a send or a receive (a whole batch counts as one). Progress is the
 * bytes that went through the socket stream, shown as a percent when the total is known.
 * Cancelling closes the connection: there is no cancel packet in the protocol, the other side sees
 * the transfer end early.
 */
class Transfer(
    private val context: Context,
    private val title: String,
    private val label: String,
    private val total: Long,
) {
    val id = Notifier.newId()
    private val isCancelled = AtomicBoolean(false)
    private var lastUpdate = 0L
    private var lastPercent = -1

    val cancelled: Boolean
        get() = isCancelled.get()

    fun start() {
        Transfers.register(this)
        show(0L)
    }

    fun cancel() {
        isCancelled.set(true)
    }

    /** Throws when the person cancelled: the stream wrapper calls it on every read. */
    fun requireNotCancelled() {
        if (isCancelled.get()) throw IOException("cancelled")
    }

    /** At most every [UPDATE_INTERVAL_MS] and only when the percent moved. */
    fun update(done: Long) {
        val now = System.currentTimeMillis()
        if (now - lastUpdate < UPDATE_INTERVAL_MS) return
        val percent = percentOf(done)
        if (percent == lastPercent && total > 0) return
        lastUpdate = now
        show(done)
    }

    /** Replaces the progress with a closing notification, or just removes it after a cancel. */
    fun finish(text: String, open: Intent? = null) {
        Transfers.forget(this)
        if (cancelled) return Notifier.cancel(context, null, id)
        val builder =
            Notification.Builder(context, NotificationChannels.TRANSFERS)
                .setSmallIcon(R.drawable.ic_phone_link)
                .setContentTitle(text)
                .setAutoCancel(true)
        open?.let { builder.setContentIntent(Notifier.activityIntent(context, id, it)) }
        Notifier.show(context, id, builder.build())
    }

    fun finishFailed(text: String, error: Throwable?) {
        val reason = error?.let { Transfer.reasonOf(context, it) }
        finish(if (reason == null) text else "$text $reason")
    }

    private fun percentOf(done: Long): Int = if (total > 0) (done * 100 / total).toInt().coerceIn(0, 100) else 0

    private fun show(done: Long) {
        val percent = percentOf(done)
        lastPercent = percent
        val detail =
            if (total > 0) {
                context.getString(
                    R.string.transfer_progress,
                    percent,
                    Formatter.formatFileSize(context, done),
                    Formatter.formatFileSize(context, total),
                )
            } else {
                Formatter.formatFileSize(context, done)
            }
        val cancel =
            Notifier.broadcastIntent(
                context,
                id,
                Intent(context, TransferCancelReceiver::class.java).putExtra(TransferCancelReceiver.EXTRA_ID, id),
            )
        val notification =
            Notification.Builder(context, NotificationChannels.TRANSFERS)
                .setSmallIcon(R.drawable.ic_phone_link)
                .setContentTitle(title)
                .setContentText(label)
                .setSubText(detail)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setProgress(100, percent, total <= 0)
                .addAction(Notification.Action.Builder(null, context.getString(R.string.action_cancel), cancel).build())
                .build()
        Notifier.show(context, id, notification)
    }

    companion object {
        private const val UPDATE_INTERVAL_MS = 500L

        /** Plain words for why it stopped; the first rule that matches wins. */
        private val REASONS: List<Pair<(Throwable) -> Boolean, Int>> =
            listOf(
                { error: Throwable -> error.message?.contains("ENOSPC") == true || error.message?.contains("No space") == true } to R.string.transfer_reason_space,
                { error: Throwable -> error is SocketTimeoutException || error is ConnectException } to R.string.transfer_reason_timeout,
                { error: Throwable -> error is IOException } to R.string.transfer_reason_connection,
            )

        fun reasonOf(context: Context, error: Throwable): String =
            context.getString(REASONS.firstOrNull { (matches, _) -> matches(error) }?.second ?: R.string.transfer_reason_unknown)
    }
}

/** Counts what passes through and stops the copy when the transfer is cancelled. */
class TransferInputStream(input: InputStream, private val transfer: Transfer, private val onBytes: (Long) -> Unit) :
    FilterInputStream(input) {
    private var count = 0L

    override fun read(): Int {
        transfer.requireNotCancelled()
        return super.read().also { if (it >= 0) advance(1) }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        transfer.requireNotCancelled()
        return super.read(buffer, offset, length).also { if (it > 0) advance(it.toLong()) }
    }

    private fun advance(bytes: Long) {
        count += bytes
        onBytes(count)
    }
}
