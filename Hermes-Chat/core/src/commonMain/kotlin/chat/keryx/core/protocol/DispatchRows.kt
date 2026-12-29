package chat.keryx.core.protocol

/**
 * Reading a `delegate_task` dispatch result for the helper ids it named.
 *
 * Hermes 1.0 runs a top-level `delegate_task` in the background and answers the call at once
 * with `{"delegation_id": …, "subagent_ids": [...]}`. The report that lands later names only the
 * delegation, so this result is the one place a helper's id can be joined to its report.
 */
object DispatchRows {
    private val DELEGATION = Regex(""""delegation_id"\s*:\s*"([^"]+)"""")
    private val IDS = Regex(""""subagent_ids"\s*:\s*\[([^\]]*)]""")
    private val QUOTED = Regex(""""([^"]+)"""")

    /** The ids [delegationId]'s dispatch named, from the first of [contents] that is it; null
     *  when none is. Read by pattern rather than as JSON so a preview-clipped row still reads. */
    fun helperIds(contents: List<String>, delegationId: String): List<String>? {
        if (delegationId.isBlank()) return null
        for (c in contents) {
            if (!c.contains(delegationId)) continue
            if (DELEGATION.find(c)?.groupValues?.get(1) != delegationId) continue
            val ids = IDS.find(c)?.groupValues?.get(1)?.let { list -> QUOTED.findAll(list).map { it.groupValues[1] }.toList() }
            if (!ids.isNullOrEmpty()) return ids
        }
        return null
    }
}
