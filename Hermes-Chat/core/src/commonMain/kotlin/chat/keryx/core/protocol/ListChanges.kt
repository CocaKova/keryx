package chat.keryx.core.protocol

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull

/**
 * Hermes 1.0's precise list broadcasts (`change_watcher._sessions_changed_payload`,
 * `_projects_changed_payload`): which profiles moved, a monotonic per-profile `seq`, and for
 * sessions the changed and deleted ids. An empty `{}` (older gateways, or rows the watcher could
 * not attribute) means "refresh everything", exactly what Keryx always did.
 */
data class ListChange(
    /** Re-read the whole list: legacy `{}`, an explicit `full_refresh`, or a profile without ids. */
    val fullRefresh: Boolean,
    /** Sessions whose rows changed (title, activity, count, …). */
    val changed: Set<String>,
    /** Sessions that are gone. */
    val deleted: Set<String>,
    /** profile → its `seq` in this broadcast. */
    val seqs: Map<String, Long>,
) {
    /** Nothing named and nothing to re-read: a pure delete, handled without a fetch. */
    val deletesOnly: Boolean get() = !fullRefresh && changed.isEmpty() && deleted.isNotEmpty()
}

object ListChanges {

    fun sessions(payload: JsonObject?): ListChange {
        val changes = (payload?.get("changes") as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
        if (changes.isEmpty()) return ListChange(fullRefresh = true, emptySet(), emptySet(), emptyMap())
        var full = payload.bool("full_refresh")
        val changed = LinkedHashSet<String>()
        val deleted = LinkedHashSet<String>()
        val seqs = HashMap<String, Long>()
        for (c in changes) {
            val profile = c.str("profile") ?: continue
            (c["seq"] as? JsonPrimitive)?.longOrNull?.let { seqs[profile] = it }
            val ids = c.ids("session_ids")
            val gone = c.ids("deleted_ids")
            if (c.bool("full_refresh") || (ids == null && gone == null)) full = true
            ids?.let(changed::addAll)
            gone?.let(deleted::addAll)
        }
        return ListChange(full, changed, deleted, seqs)
    }

    /** `projects.changed`: only profiles and seqs (`profile_seqs`); always a re-read of those. */
    fun projects(payload: JsonObject?): ListChange {
        val seqs = (payload?.get("profile_seqs") as? JsonObject)?.mapNotNull { (k, v) ->
            (v as? JsonPrimitive)?.longOrNull?.let { k to it }
        }?.toMap().orEmpty()
        return ListChange(fullRefresh = true, emptySet(), emptySet(), seqs)
    }

    /**
     * Remembers the newest `seq` seen per profile, so a broadcast heard twice (two sockets, a
     * replay) is skipped. A broadcast with no seqs is always new (older gateways). A gateway
     * restart counts from 1 again: call [reset] on every fresh socket.
     */
    class SeqWatch {
        private val last = HashMap<String, Long>()

        /** True when [change] carries anything newer than what was seen; records it. */
        fun isNew(change: ListChange): Boolean {
            if (change.seqs.isEmpty()) return true
            var fresh = false
            for ((profile, seq) in change.seqs) {
                val prev = last[profile]
                if (prev == null || seq > prev) { fresh = true; last[profile] = seq }
            }
            return fresh
        }

        fun reset() = last.clear()
    }

    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
    private fun JsonObject?.bool(key: String): Boolean = ((this?.get(key) as? JsonPrimitive)?.booleanOrNull) == true
    private fun JsonObject.ids(key: String): List<String>? =
        (this[key] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.takeIf { s -> s.isNotBlank() } }
}
