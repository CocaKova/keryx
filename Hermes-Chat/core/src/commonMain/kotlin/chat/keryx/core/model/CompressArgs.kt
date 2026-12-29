package chat.keryx.core.model

/**
 * What a typed `/compress …` asks for, in Hermes 1.0's `session.mutate {compress}` terms. The
 * command reads `here [N]` (compress all but the newest N turns) and `--preview` (say what it
 * would do, change nothing); everything else is the focus topic. Sent whole as a focus, the
 * options were summarised as words and a short chat always answered "nothing to compress".
 */
data class CompressArgs(
    val focus: String,
    val preview: Boolean = false,
    /** `here` was given: compress up to the newest [keepLast] turns (Hermes' own default when null). */
    val partial: Boolean = false,
    val keepLast: Int? = null,
) {
    companion object {
        fun parse(text: String): CompressArgs {
            val words = text.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.toMutableList()
            val preview = words.removeAll { it == "--preview" }
            var partial = false
            var keep: Int? = null
            val at = words.indexOfFirst { it.equals("here", ignoreCase = true) }
            if (at >= 0) {
                partial = true
                keep = words.getOrNull(at + 1)?.toIntOrNull()?.takeIf { it >= 1 }
                if (keep != null) words.removeAt(at + 1)
                words.removeAt(at)
            }
            return CompressArgs(words.joinToString(" "), preview, partial, keep)
        }
    }
}
