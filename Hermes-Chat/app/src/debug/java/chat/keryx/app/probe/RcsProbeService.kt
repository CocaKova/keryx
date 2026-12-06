package chat.keryx.app.probe

import android.app.Notification
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import java.security.MessageDigest

/**
 * DEBUG-ONLY probe (never in release): answers two questions about Google Messages
 * notifications before any RCS feature is built —
 *   1. can a notification listener open the image a photo message points at?
 *   2. does a kept Reply action still send after the notification is gone?
 *
 * It logs STRUCTURE ONLY under the tag "KeryxRcsProbe": counts, mime types, byte sizes,
 * whether a reply action exists, and an 8-char hash of the chat title (so a chat can be
 * named without its name or any message text ever being written down).
 *
 * The reply test is a manual adb broadcast naming a chat hash:
 *   adb shell am broadcast -a chat.keryx.app.debug.PROBE_REPLY -p chat.keryx.app.debug \
 *     --es chat <hash> --es text "<words>"
 */
class RcsProbeService : NotificationListenerService() {

    private class Kept(val action: Notification.Action, val input: RemoteInput, val keptAt: Long, var gone: Long = 0)

    private val kept = HashMap<String, Kept>()

    private val replyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val chat = intent.getStringExtra("chat") ?: return log("reply: no chat hash")
            val text = intent.getStringExtra("text") ?: return log("reply: no text")
            val k = kept[chat] ?: return log("reply: no kept action for $chat (have ${kept.keys})")
            val results = Bundle().apply { putCharSequence(k.input.resultKey, text) }
            val fill = Intent()
            RemoteInput.addResultsToIntent(arrayOf(k.input), fill, results)
            val age = (System.currentTimeMillis() - k.keptAt) / 1000
            val goneFor = if (k.gone > 0) (System.currentTimeMillis() - k.gone) / 1000 else -1
            try {
                k.action.actionIntent.send(this@RcsProbeService, 0, fill)
                log("reply: SENT via kept action chat=$chat kept=${age}s notificationGoneFor=${goneFor}s")
            } catch (e: PendingIntent.CanceledException) {
                log("reply: CANCELED chat=$chat kept=${age}s notificationGoneFor=${goneFor}s")
            } catch (e: Exception) {
                log("reply: FAILED chat=$chat ${e.javaClass.simpleName}")
            }
        }
    }

    override fun onListenerConnected() {
        log("connected; sdk=${Build.VERSION.SDK_INT}")
        val filter = IntentFilter(ACTION_REPLY)
        // Only a sender holding DUMP (adb shell) can fire the reply test; ordinary apps can't.
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(replyReceiver, filter, android.Manifest.permission.DUMP, null, RECEIVER_EXPORTED)
        else @Suppress("UnspecifiedRegisterReceiverFlag") registerReceiver(replyReceiver, filter, android.Manifest.permission.DUMP, null)
        activeNotifications?.filter { it.packageName == MESSAGES }?.forEach { inspect(it, "active") }
    }

    override fun onListenerDisconnected() {
        runCatching { unregisterReceiver(replyReceiver) }
        log("disconnected")
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.packageName == MESSAGES) inspect(sbn, "posted")
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        if (sbn.packageName != MESSAGES) return
        val chat = chatHash(sbn.notification)
        kept[chat]?.gone = System.currentTimeMillis()
        log("removed chat=$chat")
    }

    private fun inspect(sbn: StatusBarNotification, why: String) {
        val n = sbn.notification
        val ex = n.extras
        val chat = chatHash(n)
        val style = ex.getString(Notification.EXTRA_TEMPLATE)?.substringAfterLast('$')
        val msgs = Notification.MessagingStyle.Message.getMessagesFromBundleArray(
            ex.getParcelableArray(Notification.EXTRA_MESSAGES))
        val group = ex.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION)
        val senders = msgs.mapNotNull { it.senderPerson?.name?.toString() }.toSet().size
        val withData = msgs.filter { it.dataUri != null }
        log("$why chat=$chat style=$style group=$group summary=${n.flags and Notification.FLAG_GROUP_SUMMARY != 0} " +
            "msgs=${msgs.size} senders=$senders withData=${withData.size} " +
            "channel=${n.channelId} shortcut=${n.shortcutId != null} picture=${ex.containsKey(Notification.EXTRA_PICTURE)}")
        withData.forEach { m ->
            val size = runCatching {
                contentResolver.openInputStream(m.dataUri!!)?.use { s ->
                    var total = 0L; val buf = ByteArray(16_384)
                    while (true) { val r = s.read(buf); if (r < 0) break; total += r }
                    total
                }
            }
            log("  image mime=${m.dataMimeType} scheme=${m.dataUri?.scheme} authority=${m.dataUri?.authority} " +
                if (size.isSuccess) "READ ${size.getOrNull()} bytes" else "BLOCKED ${size.exceptionOrNull()?.javaClass?.simpleName}")
        }
        n.actions.orEmpty().forEachIndexed { i, a ->
            val inputs = a.remoteInputs.orEmpty()
            log("  action[$i] semantic=${a.semanticAction} inputs=${inputs.size} contextual=${a.isContextual}")
            val input = inputs.firstOrNull { it.allowFreeFormInput }
            if (input != null && a.semanticAction == Notification.Action.SEMANTIC_ACTION_REPLY) {
                kept[chat] = Kept(a, input, System.currentTimeMillis())
            }
        }
        // Wearable extender actions are a second place Messages can put Reply.
        val wear = Notification.WearableExtender(n).actions
        if (wear.isNotEmpty()) log("  wearActions=${wear.size}")
    }

    private fun chatHash(n: Notification): String {
        val title = n.extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)
            ?: n.extras.getCharSequence(Notification.EXTRA_TITLE) ?: ""
        return hash(title.toString())
    }

    private fun log(s: String) { Log.i(TAG, s) }

    companion object {
        const val TAG = "KeryxRcsProbe"
        const val MESSAGES = "com.google.android.apps.messaging"
        const val ACTION_REPLY = "chat.keryx.app.debug.PROBE_REPLY"
        fun hash(s: String): String = MessageDigest.getInstance("SHA-256")
            .digest(s.trim().lowercase().toByteArray()).joinToString("") { "%02x".format(it) }.take(8)
    }
}
