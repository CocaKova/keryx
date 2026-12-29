package chat.keryx.core.model

/**
 * Work Keryx starts itself and follows like a helper, though Hermes' subagent registry never
 * lists it. Set by the client when it starts the work; [GATEWAY] for every real helper.
 */
enum class HelperOrigin {
    /** A real delegated child, named by the gateway (`subagent.*`, `subagent.list`, a report). */
    GATEWAY,
    /** `/bg <prompt>`: a side agent on a fresh session (`prompt.background`), answered by
     *  `background.complete`. */
    BACKGROUND,
    /** `/moa`: one reference model's answer in a Mixture-of-Agents turn (`moa.reference`). */
    MOA,
    /** `/refine`: the background memory/skills review, answered by `review.summary`. */
    REFINE,
}

/**
 * Who sent a helper out, for the label and the glyph. Hermes puts no "kind" on the wire, so
 * this is read from what it does send: the client's own [Delegation.origin], the helper's
 * history on this phone, `parent_id`/`depth`, and the goal text a command stamps.
 */
enum class HelperSource {
    /** Started by the agent with `delegate_task` — the default for a gateway-named helper. */
    AGENT,
    /** `/review` (`agent/review_engine.py`): an independent reviewer. */
    REVIEW,
    /** Sent out by another helper (`parent_id` set / `depth` ≥ 1). */
    NESTED,
    /** Hermes ran it again after it had landed — a restart or a provider limit. */
    RESUMED,
    /** Keryx asked it a follow-up and it ran again. */
    FOLLOW_UP,
    /** `/bg`. */
    BACKGROUND,
    /** A Mixture-of-Agents reference model. */
    MOA,
    /** `/refine`. */
    REFINE,
    /** Nothing above matched (a frame with no id, an older gateway). */
    UNKNOWN,
}

object HelperSources {

    /**
     * `/review`'s goal, exactly as `build_review_task` writes it: `"Review: <focus>"` (focus
     * whitespace-collapsed, the whole goal cut to 80 chars with `…`), or `"Review recent work"`
     * with no focus. The same text heads its report row (`--- TASK 1/1: Review: … ---` /
     * `Original goal: …`), so a landed review is recognised the same way.
     */
    private val REVIEW_GOAL = Regex("""^(Review: \S.*|Review recent work)$""")

    fun isReviewGoal(goal: String): Boolean = REVIEW_GOAL.matches(goal.trim())

    /** A helper sent out by another helper. `depth` is the gateway's UI depth: 0 = first level. */
    fun isNested(d: Delegation): Boolean = d.parentId.isNotBlank() || d.depth >= 1

    /**
     * The rules, most specific first; the first that holds names the source. Adding a source
     * is one line here (and its enum entry) — nothing else reads the fields.
     */
    private val RULES: List<Pair<HelperSource, (Delegation) -> Boolean>> = listOf(
        HelperSource.BACKGROUND to { it.origin == HelperOrigin.BACKGROUND },
        HelperSource.MOA to { it.origin == HelperOrigin.MOA },
        HelperSource.REFINE to { it.origin == HelperOrigin.REFINE },
        HelperSource.FOLLOW_UP to { it.followUps > 0 },
        HelperSource.RESUMED to { it.resumedTimes > 0 },
        HelperSource.NESTED to ::isNested,
        HelperSource.REVIEW to { isReviewGoal(it.goal) },
        HelperSource.AGENT to { it.hasGatewayId || it.delegationId.isNotBlank() || it.goal.isNotBlank() },
    )

    fun classify(d: Delegation): HelperSource =
        RULES.firstOrNull { (_, holds) -> holds(d) }?.first ?: HelperSource.UNKNOWN
}

/** One helper and the helpers it sent out, for a tree view. */
data class HelperNode(
    val delegation: Delegation,
    val source: HelperSource,
    val children: List<HelperNode> = emptyList(),
) {
    /** This helper and everything under it. */
    val size: Int get() = 1 + children.sumOf { it.size }
}

/** Counts for a fan-out, so twenty helpers read as one line before anyone opens the list. */
data class HelperSummary(
    val total: Int = 0,
    val running: Int = 0,
    val done: Int = 0,
    val failed: Int = 0,
    val interrupted: Int = 0,
) {
    val settled: Int get() = done + failed + interrupted
    val allLanded: Boolean get() = total > 0 && running == 0
}

object HelperTree {

    /** At this many helpers in one batch they braid into one strand with the [summarize] line
     *  (owner, 12-11: "5 or more"); fewer each get their own thread. */
    const val BRAID_AT = 5

    /** How many rows a list leads with when it can't show every helper ([visible]). */
    const val BIG_FAN_OUT = BRAID_AT

    /** Whether a batch of [count] helpers is drawn as one braided strand. */
    fun braids(count: Int): Boolean = count >= BRAID_AT

    /**
     * Each helper's palette slot ([palette] = 6 herald slots), stable and distinct within a group:
     * a helper takes its hashed slot unless one before it already holds it, then the next free
     * one — the herald rule ([Heralds.assignSlots]). Order matters, so a helper keeps its colour
     * as later ones join; the same group (a batch in the chat, a chat's crew) gets the same
     * colours wherever it is drawn. Past [palette] helpers, slots repeat.
     */
    fun hueSlots(keys: List<String>, palette: Int = 6): Map<String, Int> {
        val taken = HashSet<Int>()
        val out = LinkedHashMap<String, Int>()
        for (k in keys) {
            if (k in out) continue
            var slot = Heralds.stableHash(k) % palette
            var tries = 0
            while (slot in taken && tries < palette) { slot = (slot + 1) % palette; tries++ }
            if (taken.size >= palette) taken.clear()
            taken += slot
            out[k] = slot
        }
        return out
    }

    /**
     * Hang each helper under the helper that sent it ([Delegation.parentId]). A helper whose
     * parent isn't in [helpers] (landed and gone, or never heard) is a root, so nothing is
     * dropped. Order is kept within each level; a cycle (never sent, but cheap to refuse) is
     * broken by treating the repeat as a root.
     */
    fun build(helpers: List<Delegation>): List<HelperNode> {
        val byKey = helpers.associateBy { it.key }
        val kids = helpers.filter { it.parentId.isNotBlank() && it.parentId != it.key && it.parentId in byKey }
            .groupBy { it.parentId }
        val placed = HashSet<String>()
        fun node(d: Delegation, path: Set<String>): HelperNode {
            placed += d.key
            val under = kids[d.key].orEmpty().filter { it.key !in path }
                .map { node(it, path + it.key) }
            return HelperNode(d, HelperSources.classify(d), under)
        }
        val roots = helpers.filter { it.parentId.isBlank() || it.parentId == it.key || it.parentId !in byKey }
            .map { node(it, setOf(it.key)) }
        // Anything only reachable through a cycle surfaces at the top rather than vanishing.
        // One at a time: placing one stranded helper places the rest of its loop with it.
        val stranded = ArrayList<HelperNode>()
        for (d in helpers) if (d.key !in placed) stranded += node(d, setOf(d.key))
        return roots + stranded
    }

    /** Every helper in [helpers], however deeply nested, counted by state. */
    fun summarize(helpers: List<Delegation>): HelperSummary {
        var running = 0; var done = 0; var failed = 0; var interrupted = 0
        for (d in helpers) when {
            d.running -> running++
            d.state == DelegationState.FAILED -> failed++
            d.state == DelegationState.INTERRUPTED -> interrupted++
            else -> done++
        }
        return HelperSummary(helpers.size, running, done, failed, interrupted)
    }

    /**
     * The rows worth showing first when there are more than [limit]: running ones, then
     * failures, then the rest, each group in its original order. The caller shows "+N more".
     */
    fun visible(helpers: List<Delegation>, limit: Int = BIG_FAN_OUT): List<Delegation> {
        if (helpers.size <= limit) return helpers
        val rank: (Delegation) -> Int = {
            when {
                it.running -> 0
                it.state == DelegationState.FAILED -> 1
                it.state == DelegationState.INTERRUPTED -> 2
                else -> 3
            }
        }
        return helpers.withIndex().sortedWith(compareBy({ rank(it.value) }, { it.index }))
            .take(limit).map { it.value }
    }
}
