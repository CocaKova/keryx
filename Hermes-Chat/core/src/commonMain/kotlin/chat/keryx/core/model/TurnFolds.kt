package chat.keryx.core.model

/**
 * "Worked for 33 s" (3.2): per settled turn, how long it ran and which rows were the work before
 * the final answer, so the timeline can fold the steps under one quiet line above the answer.
 *
 * Built from what the transcript already holds, no new wire: a turn opens at your message and
 * settles at the agent's last prose reply before your next message. Everything between the two
 * — tool groups, thoughts, interim prose, delegation wings — is a step. Dividers ([Message.mark])
 * and system rows stay outside the fold: they narrate the chat, not this turn's work.
 *
 * Pure Kotlin (KMP rule).
 */
data class TurnFold(
    /** The message the turn answered (your message). */
    val promptId: String,
    /** The final answer the fold line sits above. */
    val answerId: String,
    /** The rows before the answer that fold away, in timeline order. Never empty. */
    val stepIds: List<String>,
    /** From your message to the answer, in ms; null when either timestamp is missing/odd. */
    val durationMs: Long?,
) {
    /** Whole seconds for the label ("Worked for 33 s"); null when unmeasured. */
    val seconds: Long? get() = durationMs?.let { (it + 500) / 1000 }
}

object TurnFolds {

    /**
     * The folds in [messages] (timeline order, oldest first). A turn with no steps (a plain
     * answer) gets none; a turn still streaming, or one that ended without a prose answer
     * (failed, stopped mid-tool), gets none — there is no settled answer to sit above.
     */
    fun of(messages: List<Message>): List<TurnFold> {
        val out = ArrayList<TurnFold>()
        var i = 0
        while (i < messages.size) {
            if (messages[i].sender != SenderType.ME || messages[i].mark != null) { i++; continue }
            val prompt = messages[i]
            var j = i + 1
            while (j < messages.size && !(messages[j].sender == SenderType.ME && messages[j].mark == null)) j++
            // messages[i+1 until j] is this turn.
            val turn = messages.subList(i + 1, j)
            val answerIdx = turn.indexOfLast { isAnswer(it) }
            if (answerIdx > 0 && turn.none { it.isStreaming }) {
                val answer = turn[answerIdx]
                val steps = turn.subList(0, answerIdx).filter { isStep(it) }
                if (steps.isNotEmpty()) {
                    val d = answer.timestamp - prompt.timestamp
                    out += TurnFold(
                        promptId = prompt.id,
                        answerId = answer.id,
                        stepIds = steps.map { it.id },
                        durationMs = d.takeIf { prompt.timestamp > 0 && answer.timestamp > 0 && it >= 0 },
                    )
                }
            }
            i = j
        }
        return out
    }

    /** The agent's prose reply: what the fold line sits above. */
    private fun isAnswer(m: Message): Boolean =
        m.sender == SenderType.HERMES && m.content.isNotBlank() && m.toolCalls.isEmpty() &&
            m.delegations.isEmpty() && m.failure == null && m.mark == null

    /** Work done on the way: tools, thoughts, interim prose, wings. */
    private fun isStep(m: Message): Boolean =
        m.sender == SenderType.HERMES && m.mark == null && m.failure == null &&
            (m.toolCalls.isNotEmpty() || m.delegations.isNotEmpty() || !m.reasoning.isNullOrBlank() || m.content.isNotBlank())
}

/**
 * "Continue in a new chat" for a scheduled job's run (3.2). A cron run's chat only runs its job
 * (`cron_session_read_only`), so the composer has nowhere to go; the way on is a fresh chat whose
 * first message quotes the run's report.
 */
object CronContinuation {

    /** The source Hermes stamps on a scheduled job's sessions. */
    const val CRON_SOURCE = "cron"

    fun isCronSource(source: String?): Boolean = source?.trim()?.lowercase() == CRON_SOURCE

    /** The run's final report: the last prose the agent wrote (not a failure, not a divider). */
    fun finalReport(messages: List<Message>): String? =
        messages.lastOrNull {
            it.sender == SenderType.HERMES && it.content.isNotBlank() && it.failure == null &&
                it.mark == null && it.toolCalls.isEmpty()
        }?.content?.trim()

    /**
     * The new chat's first message: a short lead naming the job, then the report quoted as a
     * Markdown block quote (each line prefixed, blank lines kept as `>`), capped at [maxChars] so
     * a huge report can't blow the first prompt; then the user's own [note], if any.
     */
    fun firstMessage(report: String, jobName: String? = null, note: String? = null, maxChars: Int = 6_000): String {
        val body = report.trim().let { if (it.length <= maxChars) it else it.take(maxChars).trimEnd() + "\n…" }
        val lead = jobName?.trim()?.takeIf { it.isNotEmpty() }
            ?.let { "Following up on the scheduled job \"$it\". Its report:" }
            ?: "Following up on a scheduled job's report:"
        val quoted = body.lines().joinToString("\n") { if (it.isBlank()) ">" else "> $it" }
        val tail = note?.trim()?.takeIf { it.isNotEmpty() }?.let { "\n\n$it" }.orEmpty()
        return "$lead\n\n$quoted$tail"
    }
}
