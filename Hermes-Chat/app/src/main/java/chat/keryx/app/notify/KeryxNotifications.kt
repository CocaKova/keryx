package chat.keryx.app.notify

import chat.keryx.app.KeryxText
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.Person
import androidx.core.app.RemoteInput
import androidx.core.graphics.drawable.IconCompat
import chat.keryx.app.MainActivity
import chat.keryx.app.R
import chat.keryx.core.model.AgentNotice
import chat.keryx.core.model.Heralds

/**
 * Local notifications for messages that land while you are elsewhere (in another room, or
 * with the app backgrounded). Tapping one opens Keryx straight to that conversation.
 *
 * 2.8 — oriented for an AGENT sending messages. A notification is a conversation now, not
 * a room alert: the speaker is a [Person] (the bot, in its own light; a relayed bot-to-bot
 * message names the bot that sent it), successive lines stack in one conversation instead
 * of replacing each other, the conversation title says whose chat it is, and every one of
 * them is grouped under Keryx so the shade shows one summary instead of a pile. Actions:
 * an inline **Reply** (answer from the lock screen), one button per ⟦keryx:ask⟧ option when
 * the agent is blocking on a decision, and **Mark read** on the direct door (the gateway's
 * own watermark). Actions dispatch through [NotificationActionReceiver].
 *
 * 2.11.6 — the shade is colour-coded and a turn is one thing. Every notice wears a colour that
 * means something before a word is read: a message wears its AGENT's own palette colour (the
 * same one the transcript gives it), the Gate wears amber (stopped, waiting on you), a failed
 * turn wears red. And a running turn no longer alerts per event: it is one silent, ongoing
 * run notice ([notifyRun]/[AgentRunService]) and the alert is the turn's end.
 */
object KeryxNotifications {

    const val CHANNEL_ID = "keryx_messages"
    /**
     * Messages while the app lock is on (3.2). A channel's lock-screen visibility can be set only
     * when it is created, so the lock gets its own channel, created PRIVATE: a secure lock screen
     * then shows every notice's public version (who wrote, not what) even when the phone-wide
     * setting would show sensitive content — the Gate channel's own fix (see [GATE_CHANNEL_ID]).
     */
    const val LOCKED_CHANNEL_ID = "keryx_messages_locked"
    const val GROUP_KEY = "keryx.messages"
    private const val SUMMARY_ID = 0x4B53 // "KS"
    const val EXTRA_ROOM_ID = "keryx.roomId"
    /** Tap-In (2.12): the run notice's tap opens the room already inside the turn. */
    const val EXTRA_TAP_IN = "keryx.tapIn"
    const val EXTRA_ROOM_NAME = "keryx.roomName"
    const val EXTRA_QUICK_TEXT = "keryx.quickText"
    const val KEY_REMOTE_REPLY = "keryx.remoteReply"

    /** Android renders at most 3 action buttons; one is always Reply. */
    private const val MAX_NOTIFICATION_OPTIONS = 2

    /** How many lines one conversation's notification keeps stacked. */
    private const val HISTORY_MAX = 6

    /** The lines shown per conversation, newest last — what MessagingStyle stacks. */
    private val history = java.util.concurrent.ConcurrentHashMap<String, ArrayDeque<NotificationCompat.MessagingStyle.Message>>()

    /**
     * Channel names follow the app's language: a channel that already exists only has its words
     * refreshed (the system keeps everything else the user set on it). True when it existed.
     */
    private fun NotificationManager.refreshWords(id: String, name: String, about: String): Boolean {
        val existing = getNotificationChannel(id) ?: return false
        if (existing.name?.toString() != name || existing.description != about) {
            existing.name = name
            existing.description = about
            createNotificationChannel(existing)
        }
        return true
    }

    fun ensureChannel(context: Context) {
        val mgr = context.getSystemService(NotificationManager::class.java) ?: return
        val name = KeryxText.get(R.string.app_channel_messages)
        val about = KeryxText.get(R.string.app_channel_messages_desc)
        if (mgr.refreshWords(CHANNEL_ID, name, about)) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            name,
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = about
            enableVibration(true)
        }
        mgr.createNotificationChannel(channel)
    }

    /** Whether the app lock is on: what the agent said then stays off a secure lock screen. */
    private fun appLocked(context: Context): Boolean =
        (context.applicationContext as? chat.keryx.app.KeryxApp)?.settingsRepository?.biometricLockEnabled == true

    fun ensureLockedChannel(context: Context) {
        val mgr = context.getSystemService(NotificationManager::class.java) ?: return
        val name = KeryxText.get(R.string.app_channel_messages_locked)
        val about = KeryxText.get(R.string.app_channel_messages_locked_desc)
        if (mgr.refreshWords(LOCKED_CHANNEL_ID, name, about)) return
        // It takes over from the plain channel: whoever quieted that one keeps the quiet.
        val was = mgr.getNotificationChannel(CHANNEL_ID)
        val channel = NotificationChannel(
            LOCKED_CHANNEL_ID,
            name,
            was?.importance ?: NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = about
            enableVibration(was?.shouldVibrate() ?: true)
            if (was != null) setSound(was.sound, was.audioAttributes)
            lockscreenVisibility = android.app.Notification.VISIBILITY_PRIVATE
        }
        mgr.createNotificationChannel(channel)
    }

    /** The channel a message notice goes on: the PRIVATE one while the app lock is on. */
    private fun messagesChannel(context: Context, locked: Boolean): String {
        if (!locked) return CHANNEL_ID
        ensureLockedChannel(context)
        return LOCKED_CHANNEL_ID
    }

    /** The reader — "you" in the conversation, so replies you send from the shade file right. */
    private val me: Person get() = Person.Builder().setName(KeryxText.get(R.string.app_notify_you)).setKey("me").build()

    /**
     * Post (or extend) the notification for [roomId] with [notice]: one conversation per
     * room, lines stacking as they land. [quickActions] adds a one-tap button per agent-
     * offered option (⟦keryx:ask⟧); [markReadable] offers the gateway read mark.
     */
    /** Stopped and waiting on you — the transcript's own warn. */
    val COLOR_GATE: Int get() = chat.keryx.app.presentation.ui.components.KeryxStatus.shadeWarn

    /** A turn that failed — the transcript's own bad. */
    val COLOR_FAILED: Int get() = chat.keryx.app.presentation.ui.components.KeryxStatus.shadeBad

    /** Several agents at once, or none in particular: Keryx's own verdigris. */
    const val COLOR_KERYX = 0xFF1E6F8C.toInt()

    /** The palette slot the transcript gives this speaker ("bot:atlas" hashes as "atlas"). */
    private fun paletteFor(key: String, name: String = ""): Pair<Long, Long> {
        val bare = key.substringAfter(':', key).ifBlank { name }
        return Heralds.PALETTE[Math.floorMod(Heralds.stableHash(bare), Heralds.PALETTE.size)]
    }

    /** The bright tone: tints the icon, the app name and the action labels. */
    fun accentFor(key: String, name: String = ""): Int = paletteFor(key, name).first.toInt()

    /** The deep tone: a colorized notice's whole background, legible under white text. */
    fun deepFor(key: String, name: String = ""): Int = paletteFor(key, name).second.toInt()

    fun notifyMessage(
        context: Context,
        roomId: String,
        notice: AgentNotice,
        /** The turn died rather than answered: red, and said so. */
        failed: Boolean = false,
        quickActions: List<String> = emptyList(),
        markReadable: Boolean = false,
        timestamp: Long = System.currentTimeMillis(),
        /** ⟦keryx:do⟧ actions (2.8.1 hands): a button per Intent-shaped action when no decision
         *  is pending — "Navigate" from the lock screen, with the tap as the consent. */
        hands: List<chat.keryx.core.model.PhoneAction> = emptyList(),
    ) {
        val nm = NotificationManagerCompat.from(context)
        if (!nm.areNotificationsEnabled()) {
            android.util.Log.w("KeryxNotify", "notifications disabled at OS level; skipping $roomId")
            return
        }

        // The shortcut the notification names must exist, or Android has no conversation to
        // put it in (2.16).
        ConversationShortcuts.push(context, roomId, notice.conversation)
        val speaker = personFor(context, notice)
        val line = NotificationCompat.MessagingStyle.Message(notice.line, timestamp, speaker)
        val lines = history.getOrPut(roomId) { ArrayDeque() }
        synchronized(lines) {
            // The same words twice in a row are one line, however they got here twice.
            if (lines.lastOrNull()?.let { it.text?.toString() == notice.line && it.person?.key == speaker.key } != true) {
                lines.addLast(line)
            }
            while (lines.size > HISTORY_MAX) lines.removeFirst()
        }
        val style = NotificationCompat.MessagingStyle(me)
            .setConversationTitle(notice.conversation)
            // A relayed line is a group of voices by definition; a bot's own chat is a 1:1,
            // which the system draws as a plain conversation with the bot's face.
            .setGroupConversation(notice.relayed || synchronized(lines) { lines.map { it.person?.key }.distinct().size > 1 })
        synchronized(lines) { lines.forEach(style::addMessage) }

        // With the app lock on, what the agent said stays off a secure lock screen too: who
        // wrote is shown, the words wait for the unlock (2.19.1). Gate notices already do this.
        val appLocked = appLocked(context)
        val channel = messagesChannel(context, appLocked)
        val builder = NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_stat_keryx)
            .setContentTitle(if (failed) KeryxText.get(R.string.app_notify_title_failed, notice.title) else notice.title)
            .setContentText(notice.line)
            .setStyle(style)
            .setColor(if (failed) COLOR_FAILED else accentFor(notice.speakerKey, notice.speaker))
            .setAutoCancel(true)
            .setCategory(if (failed) NotificationCompat.CATEGORY_ERROR else NotificationCompat.CATEGORY_MESSAGE)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setGroup(GROUP_KEY)
            // One sound per alert, from the conversation — never a second from the summary.
            .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
            .setShortcutId(roomId)
            .setWhen(timestamp)
            .setShowWhen(true)
            .setContentIntent(tapIntent(context, roomId))
        if (appLocked) {
            builder.setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setPublicVersion(
                    NotificationCompat.Builder(context, channel)
                        .setSmallIcon(R.drawable.ic_stat_keryx)
                        .setContentTitle(notice.conversation)
                        .setContentText(KeryxText.get(R.string.app_new_message))
                        .setColor(if (failed) COLOR_FAILED else accentFor(notice.speakerKey, notice.speaker))
                        .setCategory(NotificationCompat.CATEGORY_MESSAGE)
                        .setContentIntent(tapIntent(context, roomId))
                        .build(),
                )
        }

        // Decision buttons first (they're the point when present), then the universal Reply.
        quickActions.take(MAX_NOTIFICATION_OPTIONS).forEach { option ->
            val quick = Intent(context, NotificationActionReceiver::class.java).apply {
                action = NotificationActionReceiver.ACTION_QUICK
                putExtra(EXTRA_ROOM_ID, roomId)
                putExtra(EXTRA_ROOM_NAME, notice.conversation)
                putExtra(EXTRA_QUICK_TEXT, option)
            }
            builder.addAction(
                NotificationCompat.Action.Builder(
                    R.drawable.ic_stat_keryx,
                    option,
                    PendingIntent.getBroadcast(
                        context,
                        "qa:$roomId:$option".hashCode(),
                        quick,
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                    ),
                    // Anything that instructs the agent asks for the unlock first, like Approve.
                ).setAuthenticationRequired(true).build(),
            )
        }
        // Hands next (2.8.1), only when no decision is pending: a decision is the point of its
        // notification, and three buttons is the shade's honest cap.
        if (quickActions.isEmpty()) hands.mapNotNull { a ->
            chat.keryx.app.hands.PhoneHands.intentFor(context, a)?.takeIf { it.component != null || a.kind != chat.keryx.core.model.PhoneAction.Kind.OPEN }?.let { a to it }
        }.take(MAX_NOTIFICATION_OPTIONS).forEach { (a, intent) ->
            builder.addAction(
                NotificationCompat.Action.Builder(
                    R.drawable.ic_stat_keryx,
                    a.label,
                    PendingIntent.getActivity(
                        context,
                        "hand:$roomId:${a.kind.token}:${a.primary}".hashCode(),
                        intent,
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                    ),
                ).setShowsUserInterface(true).build(),
            )
        }
        val replyIntent = Intent(context, NotificationActionReceiver::class.java).apply {
            action = NotificationActionReceiver.ACTION_REPLY
            putExtra(EXTRA_ROOM_ID, roomId)
            putExtra(EXTRA_ROOM_NAME, notice.conversation)
        }
        builder.addAction(
            NotificationCompat.Action.Builder(
                R.drawable.ic_stat_keryx,
                KeryxText.get(R.string.app_notify_reply),
                // FLAG_MUTABLE: the system must write the RemoteInput result into this intent.
                PendingIntent.getBroadcast(
                    context,
                    "reply:$roomId".hashCode(),
                    replyIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
                ),
            )
                .addRemoteInput(RemoteInput.Builder(KEY_REMOTE_REPLY).setLabel(KeryxText.get(R.string.app_notify_reply_to, notice.speaker)).build())
                .setAllowGeneratedReplies(false)
                .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_REPLY)
                .setShowsUserInterface(false)
                .setAuthenticationRequired(true)
                .build(),
        )
        if (markReadable && quickActions.isEmpty()) {
            val readIntent = Intent(context, NotificationActionReceiver::class.java).apply {
                action = NotificationActionReceiver.ACTION_MARK_READ
                putExtra(EXTRA_ROOM_ID, roomId)
                putExtra(EXTRA_ROOM_NAME, notice.conversation)
            }
            builder.addAction(
                NotificationCompat.Action.Builder(
                    R.drawable.ic_stat_keryx,
                    KeryxText.get(R.string.app_notify_mark_read),
                    PendingIntent.getBroadcast(
                        context,
                        "read:$roomId".hashCode(),
                        readIntent,
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                    ),
                )
                    .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_MARK_AS_READ)
                    .setShowsUserInterface(false)
                    .build(),
            )
        }

        // Stable id per room so a room's notification updates in place instead of stacking.
        runCatching { nm.notify(roomId.hashCode(), builder.build()) }
            .onSuccess { android.util.Log.i("KeryxNotify", "posted for $roomId: ${notice.title} — ${notice.line}") }
            .onFailure { android.util.Log.w("KeryxNotify", "notify failed for $roomId: ${it.message}") }
        postSummary(context, nm, channel)
    }

    /** One summary under every conversation, so the shade collapses them into Keryx. */
    private fun postSummary(context: Context, nm: NotificationManagerCompat, channel: String = CHANNEL_ID) {
        val conversations = history.size
        val summary = NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_stat_keryx)
            .setContentTitle("Keryx")
            .setContentText(KeryxText.plural(R.plurals.app_notify_conversations, conversations, conversations))
            .setColor(COLOR_KERYX)
            .setGroup(GROUP_KEY)
            .setGroupSummary(true)
            .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setContentIntent(
                PendingIntent.getActivity(
                    context, SUMMARY_ID, Intent(context, MainActivity::class.java),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                ),
            )
            .build()
        runCatching { nm.notify(SUMMARY_ID, summary) }
    }

    private fun tapIntent(context: Context, roomId: String, tapIn: Boolean = false): PendingIntent {
        val tap = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_ROOM_ID, roomId)
            if (tapIn) putExtra(EXTRA_TAP_IN, true)
        }
        // Its own request code when it taps in: FLAG_UPDATE_CURRENT rewrites the extras of any
        // pending intent with the same code, so sharing the message notice's would make the
        // last notice built decide what BOTH taps do.
        return PendingIntent.getActivity(
            context,
            if (tapIn) roomId.hashCode() xor RUN_NOTIFICATION_ID else roomId.hashCode(),
            tap,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    /** The speaker as a Person: name, a stable key, and the sigil in that agent's light. */
    private fun personFor(context: Context, notice: AgentNotice): Person =
        Person.Builder()
            .setName(notice.speaker)
            .setKey(notice.speakerKey)
            .setBot(true)
            .setIcon(sigilIcon(context, notice.speakerKey, notice.speaker))
            .build()

    private val iconCache = java.util.concurrent.ConcurrentHashMap<String, IconCompat>()

    /**
     * The herald's staff on a disc of its own colour — the same palette slot the transcript
     * gives this sender (stable hash of its key), so the shade and the chat agree on who is
     * who. Drawn once per speaker per process.
     */
    private fun sigilIcon(context: Context, key: String, name: String): IconCompat =
        iconCache.getOrPut(key) {
            val density = context.resources.displayMetrics.density
            val px = (48 * density).toInt().coerceAtLeast(48)
            // "bot:atlas" / "agent:vega" hash as "atlas" / "vega" — the roster's own key — so a
            // bot wears one colour in the shade and in the app.
            val (accent, accent2) = paletteFor(key, name)
            val bmp = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            val disc = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accent2.toInt() }
            canvas.drawCircle(px / 2f, px / 2f, px / 2f, disc)
            val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = accent.toInt(); style = Paint.Style.STROKE; strokeWidth = px * 0.06f
            }
            canvas.drawCircle(px / 2f, px / 2f, px / 2f - ring.strokeWidth / 2f, ring)
            val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = accent.toInt(); textSize = px * 0.58f; textAlign = Paint.Align.CENTER
                typeface = android.graphics.Typeface.DEFAULT_BOLD
            }
            val y = px / 2f - (text.descent() + text.ascent()) / 2f
            canvas.drawText(Heralds.SIGIL, px / 2f, y, text)
            IconCompat.createWithBitmap(bmp)
        }

    /**
     * Repost a room's notification after a notification-action send. Required, not cosmetic: once a
     * RemoteInput action fires, the system pins a spinner on the notification until it is updated
     * with the same id. Quiet (no re-alert); the agent's next message replaces it as usual. The
     * line you sent joins the conversation as you, so the stack reads as the exchange it is.
     */
    fun notifyActionResult(context: Context, roomId: String, title: String, body: String, mine: Boolean = false) {
        val nm = NotificationManagerCompat.from(context)
        if (!nm.areNotificationsEnabled()) return
        val lines = history.getOrPut(roomId) { ArrayDeque() }
        if (mine) synchronized(lines) {
            lines.addLast(NotificationCompat.MessagingStyle.Message(body, System.currentTimeMillis(), me))
            while (lines.size > HISTORY_MAX) lines.removeFirst()
        }
        val style = NotificationCompat.MessagingStyle(me).setConversationTitle(title)
        synchronized(lines) { lines.forEach(style::addMessage) }
        if (!mine) style.addMessage(NotificationCompat.MessagingStyle.Message(body, System.currentTimeMillis(), null as Person?))
        // The same rules as the notice it replaces: the room's conversation (the shortcut keeps it
        // in the conversations section), and with the app lock on, the stack — the agent's words
        // and your reply — stays off a secure lock screen.
        val appLocked = appLocked(context)
        val channel = messagesChannel(context, appLocked)
        val builder = NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_stat_keryx)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(style)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setGroup(GROUP_KEY)
            .setShortcutId(roomId)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setContentIntent(tapIntent(context, roomId))
        if (appLocked) {
            builder.setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setPublicVersion(
                    NotificationCompat.Builder(context, channel)
                        .setSmallIcon(R.drawable.ic_stat_keryx)
                        .setContentTitle(title)
                        .setContentText(KeryxText.get(R.string.app_new_message))
                        .setCategory(NotificationCompat.CATEGORY_MESSAGE)
                        .setContentIntent(tapIntent(context, roomId))
                        .build(),
                )
        }
        runCatching { nm.notify(roomId.hashCode(), builder.build()) }
    }

    fun clear(context: Context, roomId: String) {
        history.remove(roomId)
        runCatching { NotificationManagerCompat.from(context).cancel(roomId.hashCode()) }
        reconcileSummary(context, leaving = roomId.hashCode())
    }

    /**
     * The summary answers to the shade, not to memory (3.0). [history] lives only as long as the
     * process and never hears of a notice swiped away, so "history is empty" both missed and
     * outlived the real children — and a summary Android leaves behind its last child keeps the
     * launcher's badge lit with nothing under it. The shade's own list decides: no conversation
     * notice left in the group, no summary. History forgets every room the shade no longer shows,
     * so a later summary counts what is really there. [leaving] is a notice just cancelled, which
     * the shade may still list for a moment.
     */
    fun reconcileSummary(context: Context, leaving: Int? = null) {
        val mgr = context.getSystemService(NotificationManager::class.java)
        val live = mgr?.let {
            runCatching {
                it.activeNotifications
                    .filter { sbn -> sbn.notification.group == GROUP_KEY && sbn.id != SUMMARY_ID && sbn.id != leaving }
                    .map { sbn -> sbn.id }
                    .toSet()
            }.getOrNull()
        }
        if (live == null) {
            if (history.isEmpty()) runCatching { NotificationManagerCompat.from(context).cancel(SUMMARY_ID) }
            return
        }
        history.keys.removeAll { it.hashCode() !in live }
        if (live.isEmpty()) runCatching { NotificationManagerCompat.from(context).cancel(SUMMARY_ID) }
    }

    /**
     * Mission alerts the board has now shown you (3.0): while the board is on screen, every
     * alert for [gatewayId] is already answered by what you are looking at. An alert that never
     * said its gateway (posted before 3.0) counts as this one's.
     */
    fun clearMissions(context: Context, gatewayId: String) {
        val mgr = context.getSystemService(NotificationManager::class.java) ?: return
        runCatching {
            mgr.activeNotifications
                .filter { it.notification.channelId == MISSIONS_CHANNEL_ID }
                .filter {
                    val of = it.notification.extras.getString(EXTRA_MISSION_GATEWAY).orEmpty()
                    of.isBlank() || of == gatewayId
                }
                .forEach { mgr.cancel(it.tag, it.id) }
        }
    }

    // --- Mission alerts (kanban watcher) --------------------------------------------------------

    // --- The Gate: a stopped agent, answerable from the shade ---------------------------------
    //
    // The decision half of this has been in :core (ShadeNotices) since G16, unit-tested, with
    // nothing on Android reading it. Until now an approval or a question raised while you were
    // in another session — or not in the app at all — made no sound whatsoever: the gateway
    // waited out `approvals.timeout` and failed CLOSED while the phone sat silent, and the only
    // evidence was a turn that had quietly refused to happen.
    //
    // Its own channel, not the messages one: this is the agent stopped and waiting on you, it
    // wants to be able to interrupt, and it must be silenceable on its own if it ever gets noisy.

    /**
     * v2 since 2.16. The first channel ("keryx_gate") let the lock screen show a guarded command
     * whenever the phone-wide setting allowed sensitive content. An app can set a channel's
     * lock-screen visibility only when it creates the channel, so the fix is a new id created
     * PRIVATE (the system then redacts every gate notice on a secure lock screen, whatever the
     * global setting) and the old channel deleted.
     */
    const val GATE_CHANNEL_ID = "keryx_gate_v2"
    private const val GATE_CHANNEL_ID_V1 = "keryx_gate"
    const val EXTRA_GATE_SESSION = "keryx.gate.session"
    const val EXTRA_GATE_KIND = "keryx.gate.kind"
    const val EXTRA_GATE_REQUEST = "keryx.gate.request"
    const val EXTRA_GATE_VALUE = "keryx.gate.value"
    const val KEY_GATE_REPLY = "keryx.gate.reply"

    /** "approval" or a [chat.keryx.core.model.BlockingKind] name — which respond call answers it. */
    const val GATE_KIND_APPROVAL = "approval"

    // A separate id space from the message notification for the same session: the Gate and the
    // conversation are two different things to be told, and one must never replace the other.
    private const val GATE_ID_SALT = 0x6A7E

    fun gateId(sessionId: String): Int = sessionId.hashCode() xor GATE_ID_SALT

    fun ensureGateChannel(context: Context) {
        val mgr = context.getSystemService(NotificationManager::class.java) ?: return
        val name = KeryxText.get(R.string.app_channel_gate)
        val about = KeryxText.get(R.string.app_channel_gate_desc)
        if (mgr.refreshWords(GATE_CHANNEL_ID, name, about)) return
        val channel = NotificationChannel(
            GATE_CHANNEL_ID,
            name,
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = about
            enableVibration(true)
            // The command, the question and the session name stay off a secure lock screen;
            // it shows the notice's public version instead (see notifyGate).
            lockscreenVisibility = android.app.Notification.VISIBILITY_PRIVATE
        }
        mgr.createNotificationChannel(channel)
        runCatching { mgr.deleteNotificationChannel(GATE_CHANNEL_ID_V1) }
    }

    /**
     * Post the shade's view of a stopped agent. [notice] is rendered VERBATIM — which buttons
     * exist, whether free text is offered, and how long the notice stays honest are decisions
     * [chat.keryx.core.model.ShadeNotices] already made and tested; nothing here second-guesses
     * them. In particular the absence of buttons on a sudo/secret notice is a rule, not an
     * oversight: a credential typed into a lock-screen RemoteInput is a password echoed onto
     * the most shoulder-surfable surface the OS has, so those are tap-through to the masked
     * in-app field.
     */
    fun notifyGate(
        context: Context,
        sessionId: String,
        sessionName: String,
        notice: chat.keryx.core.model.ShadeNotice,
        kind: String,
        requestId: String?,
    ) {
        val nm = NotificationManagerCompat.from(context)
        if (!nm.areNotificationsEnabled()) return
        ensureGateChannel(context)

        fun gateIntent(action: String, value: String?): PendingIntent {
            val intent = Intent(context, NotificationActionReceiver::class.java).apply {
                this.action = action
                putExtra(EXTRA_GATE_SESSION, sessionId)
                putExtra(EXTRA_GATE_KIND, kind)
                putExtra(EXTRA_GATE_REQUEST, requestId)
                putExtra(EXTRA_ROOM_NAME, sessionName)
                value?.let { putExtra(EXTRA_GATE_VALUE, it) }
            }
            return PendingIntent.getBroadcast(
                context,
                // Distinct per (session, value) or the system reuses one extras bundle for
                // every button and each of them answers whatever the first one said.
                (sessionId + "|" + action + "|" + (value ?: "")).hashCode(),
                intent,
                // The typed Answer rides in the intent: the system can only write it into a
                // mutable one (an immutable Answer arrived empty and was dropped).
                PendingIntent.FLAG_UPDATE_CURRENT or
                    if (action == NotificationActionReceiver.ACTION_GATE_REPLY) PendingIntent.FLAG_MUTABLE
                    else PendingIntent.FLAG_IMMUTABLE,
            )
        }

        val builder = NotificationCompat.Builder(context, GATE_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_keryx)
            .setContentTitle(notice.title)
            .setContentText(notice.body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(notice.body).setSummaryText(sessionName))
            .setSubText(sessionName)
            .setColor(COLOR_GATE)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(tapIntent(context, sessionId))
            // A notice must die honestly: the gateway fails closed when its wait runs out, and a
            // button that outlives the wait resolves nothing. The system drops the whole notice.
            .setTimeoutAfter(notice.timeoutMs)
            // 2.16: a secure lock screen shows the public version below, never the command. The
            // channel is PRIVATE too, so this holds even when the phone-wide setting would show
            // sensitive content.
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(
                NotificationCompat.Builder(context, GATE_CHANNEL_ID)
                    .setSmallIcon(R.drawable.ic_stat_keryx)
                    .setContentTitle(notice.title)
                    .setContentText(notice.lockScreenBody)
                    .setColor(COLOR_GATE)
                    .setCategory(NotificationCompat.CATEGORY_MESSAGE)
                    .setPriority(NotificationCompat.PRIORITY_HIGH)
                    .setContentIntent(tapIntent(context, sessionId))
                    .setTimeoutAfter(notice.timeoutMs)
                    .build(),
            )

        notice.actions.forEach { act ->
            builder.addAction(
                NotificationCompat.Action.Builder(0, act.label, gateIntent(NotificationActionReceiver.ACTION_GATE_CHOICE, act.wireValue))
                    .setAllowGeneratedReplies(false)
                    // 2.16 (0.6): anyone holding the locked phone could approve a command from
                    // the shade. An approving button now asks for the unlock first (Android 12+;
                    // older versions ignore the flag). Deny never does: refusing is always safe.
                    .setAuthenticationRequired(act.requiresUnlock)
                    .build(),
            )
        }
        if (notice.freeTextReply) {
            val input = RemoteInput.Builder(KEY_GATE_REPLY).setLabel(KeryxText.get(R.string.app_notify_answer)).build()
            builder.addAction(
                NotificationCompat.Action.Builder(0, KeryxText.get(R.string.app_notify_answer), gateIntent(NotificationActionReceiver.ACTION_GATE_REPLY, null))
                    .addRemoteInput(input)
                    .setAllowGeneratedReplies(false)
                    .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_REPLY)
                    .setAuthenticationRequired(true)
                    .build(),
            )
        }
        runCatching { nm.notify(gateId(sessionId), builder.build()) }
    }

    /**
     * Settle the Gate notification into the outcome of an answer sent from the shade. Required,
     * not cosmetic: a fired RemoteInput pins a spinner on the notification until it is updated
     * under the SAME id, so this reuses [gateId]. On success the watcher usually cancels this a
     * moment later (the request left the pending map, which is the real "it landed"); on failure
     * nothing clears it, which is exactly where it should stay.
     */
    fun notifyGateResult(context: Context, sessionId: String, sessionName: String, text: String) {
        val nm = NotificationManagerCompat.from(context)
        if (!nm.areNotificationsEnabled()) return
        ensureGateChannel(context)
        val n = NotificationCompat.Builder(context, GATE_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_keryx)
            .setContentTitle(text)
            .setSubText(sessionName)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setAutoCancel(true)
            .setContentIntent(tapIntent(context, sessionId))
            .build()
        runCatching { nm.notify(gateId(sessionId), n) }
    }

    /** The request is answered, expired, or now on screen — the shade lets it go. */
    fun clearGate(context: Context, sessionId: String) {
        runCatching { NotificationManagerCompat.from(context).cancel(gateId(sessionId)) }
    }

    // --- The run notice: one silent, living line for every turn in flight ----------------------
    //
    // Its own channel at LOW importance: it never sounds, never peeks, and can be switched off in
    // system settings without touching the alerts that matter.

    const val RUN_CHANNEL_ID = "keryx_runs"
    const val RUN_NOTIFICATION_ID = 0x52554E // "RUN"
    const val EXTRA_RUN_SESSION = "keryx.run.session"

    /**
     * Below Android 12 WorkManager runs an expedited job as a foreground service and asks the
     * worker for this notice; the default answer throws, so shade replies, Gate answers and
     * push syncs failed there. Quiet, on the low runs channel, gone when the job ends.
     */
    fun workerForeground(context: Context, text: String): androidx.work.ForegroundInfo {
        ensureRunChannel(context)
        val notice = NotificationCompat.Builder(context, RUN_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_keryx)
            .setContentTitle("Keryx")
            .setContentText(text)
            .setSilent(true)
            .setOngoing(true)
            .build()
        return androidx.work.ForegroundInfo(WORKER_NOTIFICATION_ID, notice)
    }

    private const val WORKER_NOTIFICATION_ID = 0x574B52 // "WKR"

    fun ensureRunChannel(context: Context) {
        val mgr = context.getSystemService(NotificationManager::class.java) ?: return
        val name = KeryxText.get(R.string.app_channel_runs)
        val about = KeryxText.get(R.string.app_channel_runs_desc)
        if (mgr.refreshWords(RUN_CHANNEL_ID, name, about)) return
        val channel = NotificationChannel(
            RUN_CHANNEL_ID,
            name,
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = about
            setShowBadge(false)
        }
        mgr.createNotificationChannel(channel)
    }

    /**
     * The run notice, drawn. [notice] is rendered verbatim — who, what, how far along are
     * [chat.keryx.core.model.RunNotices]' decisions. Colorized: the system honours a full
     * background colour only on a foreground service's notice, which this is, so the working
     * agent's own colour fills it and "whose turn is that" is answered from across the room.
     */
    fun buildRun(context: Context, notice: chat.keryx.core.model.RunNotice): android.app.Notification {
        ensureRunChannel(context)
        val session = notice.sessionId
        val builder = NotificationCompat.Builder(context, RUN_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_keryx)
            .setContentTitle(notice.title)
            .setContentText(notice.text)
            .setSubText(notice.subText.ifBlank { null })
            .setColor(notice.colorKey?.let { deepFor(it) } ?: COLOR_KERYX)
            .setColorized(true)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setWhen(notice.startedAt)
            .setShowWhen(true)
            .setUsesChronometer(true)
            .setProgress(notice.planTotal, notice.planDone, notice.planTotal == 0)
            .setContentIntent(
                if (session != null) tapIntent(context, session, tapIn = true)
                else PendingIntent.getActivity(
                    context, RUN_NOTIFICATION_ID, Intent(context, MainActivity::class.java),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                ),
            )
        // The run notice says what the agent is doing — tool by tool, in its own words. With the
        // app lock on, a secure lock screen shows only who is working.
        if (appLocked(context)) {
            builder.setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setPublicVersion(
                    NotificationCompat.Builder(context, RUN_CHANNEL_ID)
                        .setSmallIcon(R.drawable.ic_stat_keryx)
                        .setContentTitle(notice.title)
                        .setContentText(KeryxText.get(R.string.app_channel_runs))
                        .setColor(notice.colorKey?.let { deepFor(it) } ?: COLOR_KERYX)
                        .setOngoing(true)
                        .setSilent(true)
                        .setWhen(notice.startedAt)
                        .setShowWhen(true)
                        .setUsesChronometer(true)
                        .setCategory(NotificationCompat.CATEGORY_PROGRESS)
                        .build(),
                )
        }
        if (session == null) {
            val inbox = NotificationCompat.InboxStyle()
            notice.lines.forEach(inbox::addLine)
            builder.setStyle(inbox)
        } else {
            if (notice.lines.isNotEmpty()) {
                builder.setStyle(NotificationCompat.BigTextStyle().bigText((listOf(notice.text) + notice.lines).joinToString("\n")))
            }
            val stop = Intent(context, NotificationActionReceiver::class.java).apply {
                action = NotificationActionReceiver.ACTION_STOP_RUN
                putExtra(EXTRA_RUN_SESSION, session)
            }
            builder.addAction(
                NotificationCompat.Action.Builder(
                    0, KeryxText.get(R.string.app_notify_stop),
                    PendingIntent.getBroadcast(
                        context, "stop:$session".hashCode(), stop,
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                    ),
                ).setShowsUserInterface(false).build(),
            )
        }
        // Android 16: ask to be a Live Update, the flight plan as progress segments (2.16).
        return LiveUpdate.promote(
            context, builder.build(), notice.planDone, notice.planTotal,
            accent = notice.colorKey?.let { deepFor(it) } ?: COLOR_KERYX,
        )
    }

    const val MISSIONS_CHANNEL_ID = "keryx_missions"

    /** The card a mission alert is about; its tap opens Missions on that card's sheet (2.14.1). */
    const val EXTRA_MISSION_TASK = "keryx.mission.task"

    /** The gateway that card lives on (2.15); blank on Matrix / a single unscoped gateway. */
    const val EXTRA_MISSION_GATEWAY = "keryx.mission.gateway"

    /**
     * One shade slot (and one PendingIntent) per card PER GATEWAY: two gateways' boards mint
     * task ids independently, so a bare task id could let one gateway's alert replace another's.
     * Blank gateway keeps the pre-2.15 key, so an alert already in the shade is still replaced.
     */
    fun missionKey(gatewayId: String, taskId: String): String =
        if (gatewayId.isBlank()) "mission:$taskId" else "mission:$gatewayId:$taskId"

    fun ensureMissionsChannel(context: Context) {
        val mgr = context.getSystemService(NotificationManager::class.java) ?: return
        val name = KeryxText.get(R.string.app_channel_missions)
        val about = KeryxText.get(R.string.app_channel_missions_desc)
        if (mgr.refreshWords(MISSIONS_CHANNEL_ID, name, about)) return
        val channel = NotificationChannel(
            MISSIONS_CHANNEL_ID,
            name,
            // Default, not high: a finished background task is news, not an interruption.
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = about
        }
        mgr.createNotificationChannel(channel)
    }

    /** Post a mission-transition alert; one per task, replaced as the task moves again. */
    fun notifyMission(
        context: Context,
        taskId: String,
        title: String,
        body: String,
        gatewayId: String = "",
        gatewayLabel: String? = null,
    ) {
        ensureMissionsChannel(context)
        val nm = NotificationManagerCompat.from(context)
        if (!nm.areNotificationsEnabled()) return

        // 2.14.1: the tap lands on the card, not just the app — "Mission blocked — needs you"
        // is a summons, and the answer box is on the card's sheet.
        val tapIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_MISSION_TASK, taskId)
            if (gatewayId.isNotBlank()) putExtra(EXTRA_MISSION_GATEWAY, gatewayId)
        }
        val key = missionKey(gatewayId, taskId)
        val pending = PendingIntent.getActivity(
            context,
            // One PendingIntent per task: a shared request code with UPDATE_CURRENT would
            // rewrite every earlier alert's extra to the newest card. Salted so a task id can
            // never collide with a room tap's code (those hash the bare room id).
            key.hashCode(),
            tapIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, MISSIONS_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_keryx)
            .setContentTitle(title)
            .setContentText(body)
            // 2.15: with more than one gateway on the fleet, say whose board this is.
            .apply { gatewayLabel?.takeIf { it.isNotBlank() }?.let { setSubText(it) } }
            // 2.14: the line carries the worker's reason now — let the shade open it up.
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setContentIntent(pending)
            // Which board it belongs to, readable back off the shade ([clearMissions]).
            .addExtras(android.os.Bundle().apply { putString(EXTRA_MISSION_GATEWAY, gatewayId) })
            .build()
        // Offset from the message-notification id space so a task never clobbers a room.
        runCatching { nm.notify(key.hashCode(), notification) }
    }
}
