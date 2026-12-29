package chat.keryx.app.texts

import android.app.Notification
import android.app.RemoteInput
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.util.Base64
import chat.keryx.core.model.CapturedRules
import chat.keryx.core.model.CapturedText
import chat.keryx.core.model.TextRules
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * RCS chats (3.1), from the texting app's notifications. Google Messages keeps RCS in its own
 * private store, so the only stock way in is the notification each message makes: [capture]
 * copies it the moment it is posted (photo included), so reading the chat or swiping the
 * notification away later loses nothing. Each chat's Reply action is kept too, which sends
 * inside that chat — as RCS when the chat is RCS — exactly as a watch or a car does.
 *
 * Kept on the phone only, in no-backup storage, capped by [CapturedRules]; [clear] and turning
 * the switch off delete everything. Reply actions live in memory: they can't be saved, so a
 * restart forgets them until each chat's next message (the card then offers SMS or Messages).
 */
class RcsStore(private val context: Context, private val scope: CoroutineScope) {

    /** A chat's Reply action, as the texting app built it. */
    class Hook(
        val chat: String,
        val title: String,
        val group: Boolean,
        val numbers: Set<String>,
        val names: Set<String>,
        val action: Notification.Action,
        val input: RemoteInput,
        val app: String,
        val keptAt: Long,
    )

    data class Status(val connected: Boolean, val lastMessageAt: Long?, val count: Int, val hooks: Int)

    private val dir = File(context.noBackupFilesDir, "texts").apply { mkdirs() }
    private val photos = File(dir, "photos").apply { mkdirs() }
    private val file = File(dir, "captured.json")
    private val lock = Mutex()
    private var all: List<CapturedText>? = null
    private val hooks = ConcurrentHashMap<String, Hook>()

    private val _status = MutableStateFlow(Status(false, null, 0, 0))
    val status: StateFlow<Status> = _status.asStateFlow()

    private suspend fun loaded(): List<CapturedText> = all ?: withContext(Dispatchers.IO) {
        (if (file.exists()) CapturedRules.decodeAll(file.readText()) else emptyList()).also { all = it }
    }

    private fun publish(connected: Boolean = _status.value.connected) {
        val list = all.orEmpty()
        _status.value = Status(connected, list.firstOrNull { it.incoming }?.at, list.size, hooks.size)
    }

    fun connected(on: Boolean) { publish(on) }

    // ---- capture (the listener calls this for every texting-app notification) -----------------

    fun capture(pkg: String, n: Notification) {
        // Conversation notifications (MessagingStyle messages, senders as Person) are API 28+.
        if (Build.VERSION.SDK_INT < 28) return
        val ex = n.extras ?: return
        val msgs = Notification.MessagingStyle.Message.getMessagesFromBundleArray(
            ex.getParcelableArray(Notification.EXTRA_MESSAGES),
        )
        if (msgs.isEmpty()) return
        val title = (ex.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE) ?: ex.getCharSequence(Notification.EXTRA_TITLE))
            ?.toString()?.trim().orEmpty()
        val group = ex.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION)
        val chat = n.shortcutId?.takeIf { it.isNotBlank() } ?: "t:$title"
        val me: android.app.Person? = if (Build.VERSION.SDK_INT >= 33) ex.getParcelable(Notification.EXTRA_MESSAGING_PERSON, android.app.Person::class.java)
        else @Suppress("DEPRECATION") ex.getParcelable(Notification.EXTRA_MESSAGING_PERSON)
        val names = HashSet<String>(); val numbers = HashSet<String>()
        val raw = msgs.map { m ->
            val p = m.senderPerson
            val mine = p == null || (me != null && p.key != null && p.key == me.key)
            val number = p?.uri?.let(::numberOf)
            if (!mine) { p?.name?.toString()?.let(names::add); number?.let(numbers::add) }
            Triple(m, if (mine) null else (p?.name?.toString() ?: title), number)
        }
        if (!group && title.isNotEmpty()) names += title
        n.actions.orEmpty().firstOrNull { a ->
            a.semanticAction == Notification.Action.SEMANTIC_ACTION_REPLY && a.remoteInputs.orEmpty().any { it.allowFreeFormInput }
        }?.let { a ->
            hooks[chat] = Hook(chat, title, group, numbers, names, a, a.remoteInputs.first { it.allowFreeFormInput }, pkg, System.currentTimeMillis())
        }
        scope.launch(Dispatchers.IO) {
            val incoming = raw.map { (m, sender, number) ->
                val uri = m.dataUri
                val photo = if (uri != null && m.dataMimeType?.startsWith("image/") == true) keepPhoto(uri) else null
                CapturedText(
                    chat = chat, chatTitle = title, group = group, sender = sender, senderNumber = number,
                    at = m.timestamp, text = m.text?.toString().orEmpty(),
                    photo = photo, photoMissing = uri != null && photo == null,
                )
            }
            lock.withLock {
                val next = CapturedRules.merge(loaded(), incoming, System.currentTimeMillis())
                all = next
                file.writeText(CapturedRules.encodeAll(next))
                prunePhotos(next)
            }
            publish(true)
        }
    }

    /** Remember a reply the user sent from Keryx, so the next read shows both sides. */
    suspend fun noteSent(hook: Hook, text: String) = lock.withLock {
        val m = CapturedText(hook.chat, hook.title, hook.group, null, null, System.currentTimeMillis(), text)
        val next = CapturedRules.merge(loaded(), listOf(m), System.currentTimeMillis())
        all = next
        withContext(Dispatchers.IO) { file.writeText(CapturedRules.encodeAll(next)) }
    }

    private fun numberOf(uri: String): String? = when {
        uri.startsWith("tel:") -> Uri.decode(uri.removePrefix("tel:")).takeIf { TextRules.looksLikeNumber(it) }
        uri.startsWith("content://com.android.contacts") -> runCatching {
            // A contact lookup URI: its first phone number, when Keryx may see contacts.
            val id = context.contentResolver.query(Uri.parse(uri), arrayOf(android.provider.ContactsContract.Contacts._ID), null, null, null)
                ?.use { c -> if (c.moveToFirst()) c.getLong(0) else null } ?: return@runCatching null
            context.contentResolver.query(
                android.provider.ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(android.provider.ContactsContract.CommonDataKinds.Phone.NUMBER),
                "${android.provider.ContactsContract.CommonDataKinds.Phone.CONTACT_ID} = ?", arrayOf(id.toString()), null,
            )?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        }.getOrNull()
        else -> null
    }

    /** The image a message points at, shrunk to a small JPEG in Keryx's storage; null if the app didn't share it. */
    private fun keepPhoto(uri: Uri): String? = runCatching {
        val name = "p" + Integer.toHexString(uri.toString().hashCode()) + ".jpg"
        val out = File(photos, name)
        if (out.exists()) return@runCatching name
        val bmp: Bitmap = if (Build.VERSION.SDK_INT >= 28) {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { d, info, _ ->
                val edge = maxOf(info.size.width, info.size.height)
                if (edge > CapturedRules.PHOTO_EDGE_PX) {
                    val f = CapturedRules.PHOTO_EDGE_PX.toFloat() / edge
                    d.setTargetSize((info.size.width * f).toInt().coerceAtLeast(1), (info.size.height * f).toInt().coerceAtLeast(1))
                }
                d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
        } else {
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) } ?: return@runCatching null
        }
        out.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 75, it) }
        name
    }.getOrNull()

    private fun prunePhotos(kept: List<CapturedText>) {
        val referenced = kept.mapNotNull { it.photo }.toSet()
        val files = photos.listFiles().orEmpty()
        files.filter { it.name !in referenced }.forEach { it.delete() }
        val meta = photos.listFiles().orEmpty().map { it.name to (it.lastModified() to it.length()) }
        CapturedRules.photosToDrop(meta, System.currentTimeMillis()).forEach { File(photos, it).delete() }
    }

    // ---- reading ------------------------------------------------------------------------------

    /** Captured messages for a read: newest first, within [days], filtered like an SMS read. */
    suspend fun find(who: String?, numbers: List<String>, query: String?, days: Int): List<CapturedText> = lock.withLock {
        val since = System.currentTimeMillis() - days * CapturedRules.DAY_MS
        loaded().filter { m ->
            m.at >= since &&
                (who == null || CapturedRules.matches(m, who, numbers)) &&
                (query == null || m.text.contains(query, ignoreCase = true))
        }
    }

    /** A kept photo as a data URL for the model, or null when it is gone. */
    fun photoDataUrl(name: String): String? {
        val f = File(photos, name)
        if (!f.exists()) return null
        return "data:image/jpeg;base64," + Base64.encodeToString(f.readBytes(), Base64.NO_WRAP)
    }

    // ---- replying -----------------------------------------------------------------------------

    fun hookById(chat: String): Hook? = hooks[chat]

    /** The kept Reply for a 1:1 chat with one of [numbers] / named [name], or the group titled [name]. */
    fun hookFor(name: String?, numbers: List<String>): Hook? {
        val n = name?.trim()?.lowercase()
        return hooks.values.filter { h ->
            (!h.group && h.numbers.any { a -> numbers.any { TextRules.sameNumber(it, a) } }) ||
                (n != null && (h.title.lowercase() == n || (!h.group && h.names.any { it.lowercase() == n })))
        }.maxByOrNull { it.keptAt }
    }

    /**
     * Groups a send to [name] may go to, exact title first. A title that only CONTAINS the name
     * ("Sam" in "Sam's birthday crew") counts only when [personMatched] is false: a name that
     * already found a person means that person, and a group is offered only by its exact title.
     */
    fun groupHooks(name: String, personMatched: Boolean = false): List<Hook> =
        TextChoices.groups(name, hooks.values.filter { it.group }.sortedByDescending { it.keptAt }, personMatched) { it.title }

    /**
     * Send [text] through [hook]. A failure means the texting app has withdrawn the action (it
     * does when it rebuilds the chat); the hook is forgotten and the caller offers another way.
     */
    fun reply(hook: Hook, text: String): Result<Unit> = runCatching {
        val fill = Intent()
        RemoteInput.addResultsToIntent(arrayOf(hook.input), fill, Bundle().apply { putCharSequence(hook.input.resultKey, text) })
        hook.action.actionIntent.send(context, 0, fill)
    }.onFailure {
        hooks.remove(hook.chat)
        publish()
    }

    // ---- housekeeping -------------------------------------------------------------------------

    suspend fun clear() = lock.withLock {
        all = emptyList()
        hooks.clear()
        withContext(Dispatchers.IO) {
            file.delete()
            photos.listFiles().orEmpty().forEach { it.delete() }
        }
        publish()
    }

    fun dropHooks() { hooks.clear(); publish() }

    val listener: ComponentName get() = ComponentName(context, RcsListener::class.java)

    /** Whether the user gave Keryx notification access in Android's settings. */
    fun accessGranted(): Boolean {
        val nm = context.getSystemService(android.app.NotificationManager::class.java)
        return if (Build.VERSION.SDK_INT >= 27) nm.isNotificationListenerAccessGranted(listener)
        else Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners")?.contains(listener.flattenToString()) == true
    }

    /** Ask Android to reconnect the listener (after it was stopped, e.g. by a battery saver). */
    fun rebind() {
        if (Build.VERSION.SDK_INT >= 24 && accessGranted() && !_status.value.connected) {
            runCatching { NotificationListenerService.requestRebind(listener) }
        }
    }

    fun accessSettingsIntent(): Intent =
        (if (Build.VERSION.SDK_INT >= 30) Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
            .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, listener.flattenToString())
        else Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    companion object {
        /** Texting apps whose notifications are read. Everything else is ignored unopened. */
        val APPS = setOf("com.google.android.apps.messaging", "com.samsung.android.messaging")
        const val MESSAGES = "com.google.android.apps.messaging"
    }
}
