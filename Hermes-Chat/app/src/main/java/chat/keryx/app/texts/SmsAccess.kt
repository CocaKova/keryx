package chat.keryx.app.texts

import android.Manifest
import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.ContactsContract
import android.provider.Telephony
import android.telephony.SmsManager
import androidx.core.content.ContextCompat
import chat.keryx.core.model.TextCall
import chat.keryx.core.model.TextRules
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.coroutines.resume

/**
 * The phone's own text messages (3.1): the SMS store, the contacts that name its numbers, and
 * [SmsManager] for a send the user approved. Nothing here decides anything — the coordinator
 * checks the switches and waits for the tap first. RCS chats live in the Messages app's own
 * store, not here: [RcsStore] copies them from notifications instead. Group (MMS) threads in
 * the SMS store are left out in this version.
 */
class SmsAccess(private val context: Context) {

    fun has(permission: String): Boolean =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    val canRead: Boolean get() = has(Manifest.permission.READ_SMS)
    val canSend: Boolean get() = has(Manifest.permission.SEND_SMS)
    val canSeeContacts: Boolean get() = has(Manifest.permission.READ_CONTACTS)

    /** A person or number a text can go to. [saved] = it came from the contacts. */
    data class Recipient(
        val name: String?,
        val number: String,
        val saved: Boolean,
        val label: String? = null,
        /** Send through this texting-app chat's Reply (RCS when the chat is RCS) instead of SMS. */
        val rcsChat: String? = null,
        val group: Boolean = false,
    ) {
        val display: String get() = name ?: number
        val viaChat: Boolean get() = rcsChat != null
    }

    data class Found(
        val messages: List<Map<String, String>>,
        val hiddenCodes: Int,
        /** Each message's time and words, aligned with [messages], for merging with captured chats. */
        val stamps: List<Pair<Long, String>> = emptyList(),
    )

    /** The contact a number belongs to, if the contacts know it. */
    fun nameFor(number: String): String? {
        if (!canSeeContacts || number.isBlank()) return null
        val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number))
        return runCatching {
            context.contentResolver.query(uri, arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull()
    }

    /**
     * Who [to] is: a number as written (named when the contacts know it), or the contacts whose
     * name contains it — every number they have, mobile first, so the card can offer a choice.
     */
    fun resolve(to: String): List<Recipient> {
        val t = to.trim()
        if (TextRules.looksLikeNumber(t)) {
            val name = nameFor(t)
            return listOf(Recipient(name, t, saved = name != null))
        }
        if (!canSeeContacts) return emptyList()
        val out = ArrayList<Pair<Recipient, Boolean>>()
        val cols = arrayOf(
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER,
            ContactsContract.CommonDataKinds.Phone.TYPE,
            ContactsContract.CommonDataKinds.Phone.LABEL,
        )
        runCatching {
            context.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI, cols,
                "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ?", arrayOf("%$t%"),
                "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} ASC",
            )?.use { c ->
                while (c.moveToNext() && out.size < 12) {
                    val name = c.getString(0) ?: continue
                    val number = c.getString(1) ?: continue
                    if (out.any { (r, _) -> r.name == name && TextRules.sameNumber(r.number, number) }) continue
                    val type = c.getInt(2)
                    val label = ContactsContract.CommonDataKinds.Phone.getTypeLabel(context.resources, type, c.getString(3)).toString()
                    out += Recipient(name, number, saved = true, label = label) to (type == ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE)
                }
            }
        }
        // An exact name first ("Mom" beats "Mom's work"), then mobile numbers before landlines.
        return out.sortedWith(
            compareByDescending<Pair<Recipient, Boolean>> { it.first.name.equals(t, ignoreCase = true) }.thenByDescending { it.second },
        ).map { it.first }
    }

    /** What a read asked for, newest first. Codes are counted and left out unless [allowCodes]. */
    suspend fun find(call: TextCall.Read, allowCodes: Boolean): Found = withContext(Dispatchers.IO) {
        val since = System.currentTimeMillis() - call.days * 86_400_000L
        val numbers: List<String>? = call.contact?.let { who ->
            resolve(who).map { it.number }.ifEmpty { if (TextRules.looksLikeNumber(who)) listOf(who) else emptyList() }
        }
        if (numbers != null && numbers.isEmpty()) return@withContext Found(emptyList(), 0)
        val args = ArrayList<String>()
        val where = StringBuilder("${Telephony.Sms.DATE} >= ?")
        args += since.toString()
        call.query?.let { where.append(" AND ${Telephony.Sms.BODY} LIKE ?"); args += "%$it%" }
        // Inbox and sent only: drafts, outbox and failed rows are not conversation.
        where.append(" AND ${Telephony.Sms.TYPE} IN (${Telephony.Sms.MESSAGE_TYPE_INBOX}, ${Telephony.Sms.MESSAGE_TYPE_SENT})")
        val names = HashMap<String, String?>()
        val out = ArrayList<Map<String, String>>()
        val stamps = ArrayList<Pair<Long, String>>()
        var hidden = 0
        val fmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault())
        context.contentResolver.query(
            Telephony.Sms.CONTENT_URI,
            arrayOf(Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.DATE, Telephony.Sms.TYPE),
            where.toString(), args.toTypedArray(), "${Telephony.Sms.DATE} DESC",
        )?.use { c ->
            // Numbers are matched here, not in SQL: the store keeps them as the carrier spelled them.
            while (c.moveToNext() && out.size < call.limit) {
                val address = c.getString(0) ?: continue
                if (numbers != null && numbers.none { TextRules.sameNumber(it, address) }) continue
                val body = c.getString(1).orEmpty()
                if (!allowCodes && TextRules.looksLikeCode(body)) { hidden++; continue }
                val incoming = c.getInt(3) == Telephony.Sms.MESSAGE_TYPE_INBOX
                val name = names.getOrPut(address) { nameFor(address) }
                out += buildMap {
                    put(if (incoming) "from" else "to", name ?: address)
                    if (name != null) put("number", address)
                    put("direction", if (incoming) "received" else "sent")
                    put("time", fmt.format(Instant.ofEpochMilli(c.getLong(2))))
                    put("body", body)
                }
                stamps += c.getLong(2) to body
            }
        }
        Found(out, hidden, stamps)
    }

    /**
     * Send [body] to [number] and wait for the radio's verdict (up to a minute). The system
     * files a non-default app's sent text in the Messages history itself, so it shows there.
     */
    @SuppressLint("UnspecifiedRegisterReceiverFlag")
    suspend fun send(number: String, body: String): Result<Unit> = withContext(Dispatchers.Main) {
        if (!canSend) return@withContext Result.failure(IllegalStateException("no SEND_SMS permission"))
        val sms: SmsManager = if (Build.VERSION.SDK_INT >= 31) context.getSystemService(SmsManager::class.java)
        else @Suppress("DEPRECATION") SmsManager.getDefault()
        val parts = sms.divideMessage(body)
        val action = "chat.keryx.app.TEXT_SENT." + System.nanoTime()
        val verdict = withTimeoutOrNull(60_000) {
            suspendCancellableCoroutine<Result<Unit>> { cont ->
                var left = parts.size
                var failed: Int? = null
                val receiver = object : BroadcastReceiver() {
                    override fun onReceive(c: Context?, i: Intent?) {
                        if (resultCode != android.app.Activity.RESULT_OK) failed = resultCode
                        if (--left <= 0 && cont.isActive) {
                            runCatching { context.unregisterReceiver(this) }
                            cont.resume(failed?.let { Result.failure(IllegalStateException(sendError(it))) } ?: Result.success(Unit))
                        }
                    }
                }
                if (Build.VERSION.SDK_INT >= 33) context.registerReceiver(receiver, IntentFilter(action), Context.RECEIVER_NOT_EXPORTED)
                else context.registerReceiver(receiver, IntentFilter(action))
                cont.invokeOnCancellation { runCatching { context.unregisterReceiver(receiver) } }
                val sent = ArrayList(parts.indices.map {
                    PendingIntent.getBroadcast(
                        context, it, Intent(action).setPackage(context.packageName),
                        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_ONE_SHOT,
                    )
                })
                runCatching {
                    if (parts.size == 1) sms.sendTextMessage(number, null, body, sent[0], null)
                    else sms.sendMultipartTextMessage(number, null, parts, sent, null)
                }.onFailure { e ->
                    runCatching { context.unregisterReceiver(receiver) }
                    if (cont.isActive) cont.resume(Result.failure(e))
                }
            }
        }
        verdict ?: Result.failure(IllegalStateException("the phone didn't confirm the send within a minute"))
    }

    /**
     * Whether a text Google Messages just sent to [number] went as SMS: it files SMS in the
     * phone's store and keeps RCS in its own. Null when Keryx can't read the store to tell.
     */
    suspend fun sentAsSms(number: String, body: String, since: Long): Boolean? = withContext(Dispatchers.IO) {
        if (!canRead) return@withContext null
        runCatching {
            context.contentResolver.query(
                Telephony.Sms.CONTENT_URI,
                arrayOf(Telephony.Sms.ADDRESS),
                "${Telephony.Sms.TYPE} IN (${Telephony.Sms.MESSAGE_TYPE_SENT}, ${Telephony.Sms.MESSAGE_TYPE_OUTBOX}) AND ${Telephony.Sms.DATE} >= ? AND ${Telephony.Sms.BODY} = ?",
                arrayOf((since - 5_000).toString(), body),
                null,
            )?.use { c ->
                var hit = false
                while (c.moveToNext()) {
                    if (TextRules.sameNumber(c.getString(0) ?: "", number)) { hit = true; break }
                }
                hit
            } ?: false
        }.getOrNull()
    }

    private fun sendError(code: Int): String = when (code) {
        SmsManager.RESULT_ERROR_NO_SERVICE -> "no mobile service"
        SmsManager.RESULT_ERROR_RADIO_OFF -> "the phone's radio is off (airplane mode?)"
        SmsManager.RESULT_ERROR_NULL_PDU, SmsManager.RESULT_ERROR_GENERIC_FAILURE -> "the carrier refused the message"
        else -> "send failed (code $code)"
    }
}
