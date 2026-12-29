package chat.keryx.app.texts

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import chat.keryx.app.KeryxApp
import chat.keryx.app.KeryxText
import chat.keryx.app.R
import chat.keryx.app.domain.repository.SettingsRepository
import chat.keryx.app.notify.KeryxNotifications
import chat.keryx.app.notify.NotificationActionReceiver
import chat.keryx.core.model.CapturedRules
import chat.keryx.core.model.CapturedText
import chat.keryx.core.model.TextActivity
import chat.keryx.core.model.TextCall
import chat.keryx.core.model.TextRules
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject

/**
 * Texts (3.1): answers the agent's `keryx_read_texts` / `keryx_send_text` calls, for the whole
 * process (a send waits for a person, who may be on the lock screen, so this can't live with a
 * screen). A read runs only with its switch on and the permission granted. A send runs only
 * after a tap: the draft goes on the chat as a card, and into the shade with Send / Don't send
 * when Keryx isn't showing that chat; unanswered, it expires and the agent is told nothing went.
 */
class TextsCoordinator(
    private val app: KeryxApp,
    private val scope: CoroutineScope,
    private val settings: SettingsRepository,
    private val respond: suspend (sessionId: String, callId: String, result: JsonObject) -> Result<Unit>,
) {
    val sms = SmsAccess(app)
    private val rcs: RcsStore get() = app.rcs

    /** A send waiting for the user. [choices] are the numbers [TextCall.Send.to] could mean, best first. */
    data class Draft(
        val call: TextCall.Send,
        val choices: List<SmsAccess.Recipient>,
        val expiresAt: Long,
    ) {
        val sessionId: String get() = call.sessionId
        val callId: String get() = call.callId
    }

    private val _drafts = MutableStateFlow<List<Draft>>(emptyList())
    val drafts: StateFlow<List<Draft>> = _drafts.asStateFlow()

    private val _log = MutableStateFlow(settings.textsLog.mapNotNull(TextActivity::decode))
    val log: StateFlow<List<TextActivity>> = _log.asStateFlow()

    private val _sending = MutableStateFlow<Set<String>>(emptySet())
    /** Drafts the user tapped Send on, while the radio works: the card shows them sending. */
    val sending: StateFlow<Set<String>> = _sending.asStateFlow()

    private val timers = java.util.concurrent.ConcurrentHashMap<String, Job>()
    /** Send times this process has seen, for the hourly cap (the log carries the rest). */
    private fun recentSends(): List<Long> = _log.value.filter { it.kind == TextActivity.Kind.SENT }.map { it.at }

    fun start(calls: Flow<TextCall>, isOpen: (String) -> Boolean) {
        scope.launch {
            calls.collect { call ->
                // A reconnect's catch-up replays a finished call: it was answered already.
                if (!isOpen(call.callId)) return@collect
                when (call) {
                    is TextCall.Read -> read(call)
                    is TextCall.Send -> draft(call)
                }
            }
        }
    }

    private fun note(kind: TextActivity.Kind, who: String, count: Int, sessionId: String) {
        val next = (listOf(TextActivity(System.currentTimeMillis(), kind, who, count, sessionId)) + _log.value).take(TextActivity.KEEP)
        _log.value = next
        settings.textsLog = next.map { it.encode() }
    }

    fun clearLog() {
        _log.value = emptyList()
        settings.textsLog = emptyList()
    }

    private fun refused(message: String) = buildJsonObject {
        put("success", JsonPrimitive(false))
        put("error", JsonPrimitive(message))
    }

    private suspend fun answer(sessionId: String, callId: String, result: JsonObject) {
        respond(sessionId, callId, result).onFailure {
            android.util.Log.w("KeryxTexts", "answer for $callId failed: ${it.message}")
        }
    }

    // ---- reading ------------------------------------------------------------------------------

    private suspend fun read(call: TextCall.Read) {
        val result = when {
            !settings.textsRead -> refused(READ_OFF)
            !sms.canRead -> refused(NO_PERMISSION)
            else -> runCatching { gather(call) }.fold(
                onSuccess = { it },
                onFailure = { refused("Couldn't read texts: ${it.message?.take(120)}") },
            )
        }
        answer(call.sessionId, call.callId, result)
    }

    /** SMS from the phone's store, plus (with "Include RCS chats" on) what Keryx copied from Messages. */
    private suspend fun gather(call: TextCall.Read): JsonObject {
        val allowCodes = call.includeCodes && settings.textsCodes
        val found = sms.find(call, allowCodes)
        val rows = ArrayList<Triple<Long, Map<String, String>, String?>>()
        found.messages.forEachIndexed { i, m -> rows += Triple(found.stamps.getOrNull(i)?.first ?: 0L, m, null) }
        var hidden = found.hiddenCodes
        val notes = ArrayList<String>()
        val rcsOn = settings.textsRcs
        if (rcsOn) {
            val numbers = call.contact?.let { sms.resolve(it).map { r -> r.number } }.orEmpty()
            val captured = rcs.find(call.contact, numbers, call.query, call.days)
                .filterNot { CapturedRules.inSms(it, found.stamps) }
            for (m in captured) {
                if (!allowCodes && TextRules.looksLikeCode(m.text)) { hidden++; continue }
                rows += Triple(m.at, capturedRow(m), m.photo)
            }
            val st = rcs.status.value
            if (!rcs.accessGranted()) notes += "RCS chats aren't included right now: Android's notification access for Keryx is off. The user can turn it back on in Keryx's Texts settings."
            else if (!st.connected) { rcs.rebind(); notes += "Keryx's RCS copying was paused by Android and is reconnecting; RCS messages from the pause may be missing." }
            notes += "RCS messages are copied as they arrive, from when the user turned this on; older RCS history and messages the user typed in their texting app itself aren't included."
        } else {
            notes += "RCS chats aren't included (the user hasn't turned on \"Include RCS chats\" in Keryx)."
        }
        val picked = rows.sortedByDescending { it.first }.take(call.limit)
        val photos = if (call.includePhotos) picked.mapNotNull { it.third }.distinct().take(CapturedRules.PHOTOS_PER_READ) else emptyList()
        val who = call.contact ?: call.query?.let { "“$it”" } ?: KeryxText.get(R.string.texts_log_all)
        note(TextActivity.Kind.READ, who, picked.size, call.sessionId)
        if (call.contact != null && picked.isEmpty() && sms.resolve(call.contact!!).isEmpty()) {
            notes += "No contact on the phone matches '${call.contact}'."
        }
        if (call.includeCodes && !settings.textsCodes && hidden > 0) {
            notes += "One-time codes stay hidden: the user hasn't allowed codes in Keryx's Texts settings."
        }
        return buildJsonObject {
            put("messages", JsonArray(picked.map { (_, m, _) -> JsonObject(m.mapValues { JsonPrimitive(it.value) }) }))
            if (hidden > 0) put("hidden_codes", JsonPrimitive(hidden))
            if (notes.isNotEmpty()) put("note", JsonPrimitive(notes.joinToString(" ")))
            if (photos.isNotEmpty()) put("photos", JsonArray(photos.mapNotNull { name ->
                rcs.photoDataUrl(name)?.let { url -> buildJsonObject { put("id", JsonPrimitive(name.removeSuffix(".jpg"))); put("data_url", JsonPrimitive(url)) } }
            }))
        }
    }

    private val stamp = java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(java.time.ZoneId.systemDefault())

    private fun capturedRow(m: CapturedText): Map<String, String> = buildMap {
        if (m.incoming) put("from", m.sender ?: m.chatTitle) else put("to", m.chatTitle)
        m.senderNumber?.let { put("number", it) }
        if (m.group) put("group", m.chatTitle)
        put("direction", if (m.incoming) "received" else "sent")
        put("time", stamp.format(java.time.Instant.ofEpochMilli(m.at)))
        put("body", m.text)
        put("chat", "messages_app")
        val photo = m.photo
        when {
            photo != null -> put("photo", photo.removeSuffix(".jpg"))
            m.photoMissing -> put("photo", "unavailable")
        }
    }

    // ---- sending ------------------------------------------------------------------------------

    private suspend fun draft(call: TextCall.Send) {
        val seenId = call.callId + "#seen"
        val problem = when {
            !settings.textsSend -> SEND_OFF
            TextRules.sendsLeft(System.currentTimeMillis(), recentSends()) == 0 ->
                "The hourly limit of ${TextRules.SENDS_PER_HOUR} texts from Keryx is reached. Nothing was sent."
            else -> null
        }
        if (problem != null) return answer(call.sessionId, seenId, refused(problem))
        val choices = recipients(call.to)
        if (choices.isEmpty()) {
            val why = if (!sms.canSeeContacts) "Keryx can't see contacts, so send to a phone number instead of a name."
            else "No contact on the phone matches '${call.to}'. Ask the user for the number."
            return answer(call.sessionId, seenId, refused(why))
        }
        if (!sms.canSend && choices.none { it.viaChat }) return answer(call.sessionId, seenId, refused(NO_PERMISSION))
        val d = Draft(call, choices, System.currentTimeMillis() + TextRules.DRAFT_TTL_MS)
        _drafts.update { it.filterNot { o -> o.callId == call.callId } + d }
        answer(call.sessionId, seenId, buildJsonObject { put("phase", JsonPrimitive("shown")) })
        if (!(app.isForeground && app.openRoomId == call.sessionId)) notify(d)
        arm(d)
    }

    /**
     * Who [to] can mean, best first. With "Include RCS chats" on, a person whose chat left a
     * Reply comes first as a texting-app reply (RCS when that chat is RCS); a group's title
     * matches its chat. Each person also keeps a plain-SMS choice, so a stale reply has a fallback.
     */
    private fun recipients(to: String): List<SmsAccess.Recipient> {
        val people = sms.resolve(to)
        if (!settings.textsRcs) return people
        // Choice 0 is what one-tap Send uses, so a person the name matched must lead: a group
        // whose title merely contains "Sam" once took the default and texted the whole group.
        val groups = rcs.groupHooks(to, personMatched = people.isNotEmpty()).map { h ->
            SmsAccess.Recipient(h.title, "", saved = true, label = KeryxText.get(R.string.texts_card_group), rcsChat = h.chat, group = true)
        }
        val seen = groups.mapNotNullTo(HashSet()) { it.rcsChat }
        val persons = ArrayList<SmsAccess.Recipient>()
        for (p in people) {
            val h = rcs.hookFor(p.name, listOf(p.number))
            if (h != null && !h.group && seen.add(h.chat)) persons += p.copy(rcsChat = h.chat)
        }
        if (people.isEmpty()) rcs.hookFor(to, emptyList())?.takeIf { !it.group && seen.add(it.chat) }?.let { h ->
            persons += SmsAccess.Recipient(h.title, h.numbers.firstOrNull().orEmpty(), saved = false, rcsChat = h.chat)
        }
        if (sms.canSend) persons += people
        return TextChoices.ordered(groups, persons, personMatched = people.isNotEmpty())
    }

    private fun arm(d: Draft) {
        timers.remove(d.callId)?.cancel()
        timers[d.callId] = scope.launch {
            delay((d.expiresAt - System.currentTimeMillis()).coerceAtLeast(0))
            settle(d, TextActivity.Kind.EXPIRED, buildJsonObject {
                put("success", JsonPrimitive(false))
                put("status", JsonPrimitive("expired"))
                put("error", JsonPrimitive("The user didn't answer within 10 minutes. Nothing was sent."))
            }, d.choices.first().display)
        }
    }

    fun draft(callId: String): Draft? = _drafts.value.firstOrNull { it.callId == callId }

    /** Take the draft off the board and answer the agent; false if it was already settled. */
    private suspend fun settle(d: Draft, kind: TextActivity.Kind, result: JsonObject, who: String): Boolean {
        var mine = false
        _drafts.update { list -> if (list.any { it.callId == d.callId }) { mine = true; list.filterNot { it.callId == d.callId } } else list }
        if (!mine) return false
        timers.remove(d.callId)?.cancel()
        NotificationManagerCompat.from(app).cancel(notificationId(d.callId))
        note(kind, who, if (kind == TextActivity.Kind.SENT || kind == TextActivity.Kind.HANDED_OFF) 1 else 0, d.sessionId)
        answer(d.sessionId, d.callId, result)
        return true
    }

    /** The user tapped Send: [body] as they left it, to the [choice]-th recipient. */
    fun approve(callId: String, body: String, choice: Int = 0, onDone: (String?) -> Unit = {}) {
        val d = draft(callId) ?: return onDone(null)
        val to = d.choices.getOrElse(choice) { d.choices.first() }
        val text = body.trim().take(TextRules.BODY_MAX)
        if (text.isEmpty()) return onDone(KeryxText.get(R.string.texts_card_empty))
        // One send per draft: the card and the shade can both be tapped.
        var first = false
        _sending.update { if (callId in it) it else { first = true; it + callId } }
        if (!first) return onDone(null)
        timers.remove(callId)?.cancel() // they answered; the clock stops
        scope.launch {
            // Google Messages on the server first (RCS when the person has it, as if typed in
            // Messages). Only a send that certainly didn't go falls through to the old ways.
            if (!to.group && to.number.isNotBlank()) {
                val since = System.currentTimeMillis()
                when (val r = RcsBridgeClient.of(app)?.send(d.sessionId, d.callId, to.number, text)) {
                    is RcsSend.Sent -> {
                        delay(1_500) // Messages files an SMS in the phone's store a beat after
                        val channel = when (sms.sentAsSms(to.number, text, since)) {
                            true -> "sms"
                            false -> "rcs"
                            null -> null
                        }
                        settle(d, TextActivity.Kind.SENT, buildJsonObject {
                            put("success", JsonPrimitive(true))
                            put("status", JsonPrimitive("sent"))
                            put("to", JsonPrimitive(to.display))
                            put("number", JsonPrimitive(to.number))
                            put("via", JsonPrimitive("google_messages"))
                            channel?.let { put("channel", JsonPrimitive(it)) }
                            put("body", JsonPrimitive(text))
                            if (text != d.call.body) put("edited_by_user", JsonPrimitive(true))
                        }, to.display)
                        _sending.update { it - callId }
                        return@launch onDone(null)
                    }
                    RcsSend.Unconfirmed -> {
                        settle(d, TextActivity.Kind.SENT, buildJsonObject {
                            put("success", JsonPrimitive(true))
                            put("status", JsonPrimitive("unconfirmed"))
                            put("to", JsonPrimitive(to.display))
                            put("number", JsonPrimitive(to.number))
                            put("via", JsonPrimitive("google_messages"))
                            put("body", JsonPrimitive(text))
                            put("note", JsonPrimitive("Handed to Google Messages, but it didn't confirm in time. It most likely went; check Messages before sending again."))
                        }, to.display)
                        _sending.update { it - callId }
                        return@launch onDone(null)
                    }
                    is RcsSend.NotSent -> android.util.Log.i("KeryxTexts", "Google Messages send didn't go (${r.why}); sending the old way")
                    null -> Unit
                }
            }
            val sent: Result<Unit> = if (to.viaChat) {
                val hook = rcs.hookById(to.rcsChat!!)
                val r = hook?.let { rcs.reply(it, text) } ?: Result.failure(IllegalStateException("gone"))
                if (r.isFailure) {
                    // The texting app withdrew that chat's Reply. Nothing went: keep the draft,
                    // drop the stale choice, and let the user pick SMS or Messages instead.
                    val rest = d.choices.filterNot { it.rcsChat == to.rcsChat }
                    _sending.update { it - callId }
                    if (rest.isEmpty() && to.number.isBlank()) {
                        settle(d, TextActivity.Kind.FAILED, buildJsonObject {
                            put("success", JsonPrimitive(false))
                            put("status", JsonPrimitive("failed"))
                            put("error", JsonPrimitive("That group chat's reply link expired, so nothing was sent. It comes back with the group's next message."))
                        }, to.display)
                    } else {
                        val next = d.copy(choices = rest.ifEmpty { listOf(to.copy(rcsChat = null)) })
                        _drafts.update { list -> list.map { if (it.callId == callId) next else it } }
                        arm(next)
                    }
                    return@launch onDone(KeryxText.get(R.string.texts_card_chat_expired))
                }
                hook!!.let { rcs.noteSent(it, text) }
                r
            } else sms.send(to.number, text)
            if (sent.isSuccess) {
                settle(d, TextActivity.Kind.SENT, buildJsonObject {
                    put("success", JsonPrimitive(true))
                    put("status", JsonPrimitive("sent"))
                    put("to", JsonPrimitive(to.display))
                    if (to.number.isNotBlank()) put("number", JsonPrimitive(to.number))
                    put("via", JsonPrimitive(if (to.viaChat) "messages_app_reply" else "sms"))
                    put("body", JsonPrimitive(text))
                    if (text != d.call.body) put("edited_by_user", JsonPrimitive(true))
                }, to.display)
                onDone(null)
            } else {
                val why = sent.exceptionOrNull()?.message ?: "send failed"
                settle(d, TextActivity.Kind.FAILED, buildJsonObject {
                    put("success", JsonPrimitive(false))
                    put("status", JsonPrimitive("failed"))
                    put("error", JsonPrimitive("The phone couldn't send it: $why"))
                }, to.display)
                onDone(why)
            }
            _sending.update { it - callId }
        }
    }

    /**
     * The user chose to finish in their texting app: it opens on that person with the words
     * filled in, and they press send there (RCS when that chat is RCS). Keryx can't see whether
     * they did, and says so to the agent.
     */
    fun openInMessages(callId: String, body: String, choice: Int = 0): Boolean {
        val d = draft(callId) ?: return false
        val to = d.choices.getOrElse(choice) { d.choices.first() }
        if (to.number.isBlank() || callId in _sending.value) return false
        val text = body.trim().take(TextRules.BODY_MAX)
        val intent = Intent(Intent.ACTION_SENDTO, android.net.Uri.parse("smsto:" + android.net.Uri.encode(to.number)))
            .putExtra("sms_body", text)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (runCatching { app.startActivity(intent) }.isFailure) return false
        scope.launch {
            settle(d, TextActivity.Kind.HANDED_OFF, buildJsonObject {
                put("success", JsonPrimitive(true))
                put("status", JsonPrimitive("opened_in_messages"))
                put("to", JsonPrimitive(to.display))
                put("number", JsonPrimitive(to.number))
                put("body", JsonPrimitive(text))
                put("note", JsonPrimitive("The user's texting app opened with these words filled in; they send it there. Keryx can't see whether they did."))
            }, to.display)
        }
        return true
    }

    fun decline(callId: String) {
        val d = draft(callId) ?: return
        if (callId in _sending.value) return // already on its way
        scope.launch {
            settle(d, TextActivity.Kind.DECLINED, buildJsonObject {
                put("success", JsonPrimitive(false))
                put("status", JsonPrimitive("declined"))
                put("error", JsonPrimitive("The user chose not to send it. Nothing was sent."))
            }, d.choices.first().display)
        }
    }

    // ---- the shade ----------------------------------------------------------------------------


    private fun notify(d: Draft) {
        val nm = NotificationManagerCompat.from(app)
        if (!nm.areNotificationsEnabled()) return
        KeryxNotifications.ensureGateChannel(app)
        val to = d.choices.first()
        fun action(act: String): PendingIntent = PendingIntent.getBroadcast(
            app, (d.callId + act).hashCode(),
            Intent(app, NotificationActionReceiver::class.java).setAction(act)
                .putExtra(EXTRA_CALL, d.callId).putExtra(EXTRA_TO, to.display),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val open = PendingIntent.getActivity(
            app, d.callId.hashCode() xor 0x7E47,
            Intent(app, chat.keryx.app.MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                .putExtra(KeryxNotifications.EXTRA_ROOM_ID, d.sessionId),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val title = KeryxText.get(R.string.texts_notify_title, to.display)
        val send = NotificationCompat.Action.Builder(0, KeryxText.get(R.string.texts_card_send), action(NotificationActionReceiver.ACTION_TEXT_SEND))
            // The phone must be unlocked to send from the shade: the lock screen can only say no.
            .setAuthenticationRequired(true)
            .build()
        val deny = NotificationCompat.Action.Builder(0, KeryxText.get(R.string.texts_card_decline), action(NotificationActionReceiver.ACTION_TEXT_DENY)).build()
        val n = NotificationCompat.Builder(app, KeryxNotifications.GATE_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_keryx)
            .setContentTitle(title)
            .setContentText(d.call.body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(d.call.body).setSummaryText(to.number))
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(
                NotificationCompat.Builder(app, KeryxNotifications.GATE_CHANNEL_ID)
                    .setSmallIcon(R.drawable.ic_stat_keryx)
                    .setContentTitle(KeryxText.get(R.string.texts_notify_public))
                    .build(),
            )
            .setContentIntent(open)
            .setTimeoutAfter(TextRules.DRAFT_TTL_MS)
            .setOngoing(false)
            .addAction(send)
            .addAction(deny)
            .build()
        if (Build.VERSION.SDK_INT < 33 || sms.has(android.Manifest.permission.POST_NOTIFICATIONS)) {
            runCatching { nm.notify(notificationId(d.callId), n) }
        }
    }

    companion object {
        const val EXTRA_CALL = "keryx.text.call"
        /** Who the shade's draft was to, so a tap that outlived its draft can still say so. */
        const val EXTRA_TO = "keryx.text.to"

        private fun notificationId(callId: String) = callId.hashCode() xor 0x5E4D

        /**
         * A Send / Don't send tapped on a draft this process no longer holds (drafts live in
         * memory; the process died, or the draft was settled). Nothing can be sent from here, so
         * the buttons go and the notice says the draft is over — instead of a tap that does
         * nothing. [who] is blank on a notice posted before it carried the name: then it just goes.
         */
        fun draftGone(context: Context, callId: String, who: String?) {
            val nm = NotificationManagerCompat.from(context)
            val id = notificationId(callId)
            runCatching { nm.cancel(id) }
            if (who.isNullOrBlank() || !nm.areNotificationsEnabled()) return
            KeryxNotifications.ensureGateChannel(context)
            val n = NotificationCompat.Builder(context, KeryxNotifications.GATE_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_keryx)
                .setContentTitle(KeryxText.get(R.string.texts_log_expired, who))
                .setCategory(NotificationCompat.CATEGORY_STATUS)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setOnlyAlertOnce(true)
                .setSilent(true)
                .setAutoCancel(true)
                .setTimeoutAfter(DRAFT_GONE_SHOWN_MS)
                .build()
            runCatching { nm.notify(id, n) }
        }

        private const val DRAFT_GONE_SHOWN_MS = 60_000L

        // What the agent is told (always English: it is the model's input, not the user's screen).
        private const val READ_OFF = "Reading texts is off in Keryx. The user can turn it on in Keryx: Settings → Privacy & Security → Texts."
        private const val SEND_OFF = "Sending texts is off in Keryx. The user can turn it on in Keryx: Settings → Privacy & Security → Texts. Nothing was sent."
        private const val NO_PERMISSION = "Android hasn't given Keryx the SMS permission. The user can allow it from Keryx's Texts settings."

        fun of(context: Context): TextsCoordinator? = (context.applicationContext as? KeryxApp)?.texts
    }
}

/**
 * Which chats a send's `to` may mean, and in what order (3.2) — pure, so the rule is pinned by a
 * JVM test. The first choice is what a one-tap Send (the shade's, or the card's) goes to.
 */
internal object TextChoices {
    /**
     * The groups among [all] (already in preference order) that [to] may name: an equal title
     * always, exact ones first; a title that only contains [to] only when no person matched.
     */
    fun <T> groups(to: String, all: List<T>, personMatched: Boolean, title: (T) -> String): List<T> {
        val n = to.trim().lowercase()
        if (n.isEmpty()) return emptyList()
        val exact = all.filter { title(it).trim().lowercase() == n }
        if (personMatched) return exact
        return exact + all.filter { it !in exact && title(it).lowercase().contains(n) }
    }

    /** A matched person leads and groups follow; only with no person does a group lead. */
    fun <T> ordered(groups: List<T>, persons: List<T>, personMatched: Boolean): List<T> =
        if (personMatched) persons + groups else groups + persons
}
