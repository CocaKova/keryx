package chat.keryx.core.protocol

/**
 * A quote or a `> [!WARNING]` box that is still being typed.
 *
 * Other live paragraphs are plain text with marks ([StreamTailStyle]). A quote's look is a bar down
 * its side, and a warning's is a bar, an icon and a title: neither is something marks on text can
 * say, so a box showed its raw `[!WARNING]` until it was finished. This hands back markdown the
 * settled renderer can draw at every length, so the box is there from its first word and nothing
 * changes when it is done.
 */
object LiveQuote {

    /** Null: [tail] is not a quote. Blank: it is, with nothing worth drawing yet. */
    fun source(tail: String): String? {
        val lines = tail.trimEnd().lines()
        val first = lines.firstOrNull { it.isNotBlank() } ?: return null
        if (!QUOTE.containsMatchIn(first)) return null
        // The header alone, whole or half typed: `>`, `> [!WARN`, `> [!WARNING]`.
        val body = lines.map { it.replaceFirst(QUOTE, "").trim() }.filter { it.isNotEmpty() && it != ">" }
        if (body.isEmpty() || (body.size == 1 && HEADER_SO_FAR.matches(body[0]))) return ""
        val kept = lines.dropLastWhile { it.replaceFirst(QUOTE, "").isBlank() }
        return (kept.dropLast(1) + closeMarks(kept.last())).joinToString("\n")
    }

    /** [line] with what is still open at its end closed, so it reads bold (or code) as it types. */
    private fun closeMarks(line: String): String {
        // A link whose address is still coming reads as its label.
        val s = line.replace(HALF_LINK, "$1")
        var code = false
        var bold = -1
        var i = 0
        while (i < s.length) {
            when {
                s[i] == '\\' -> i += 2
                s[i] == '`' -> { code = !code; i++ }
                !code && s.startsWith("**", i) -> { bold = if (bold < 0) i else -1; i += 2 }
                else -> i++
            }
        }
        if (code) return if (s.endsWith('`')) s.dropLast(1).trimEnd() + closeBold(s.dropLast(1), bold) else "$s`" + if (bold >= 0) "**" else ""
        if (bold < 0) return s
        // `**words*`: the first star of the closing pair.
        val cut = (if (s.endsWith('*') && !s.endsWith("**")) s.dropLast(1) else s).trimEnd()
        // Nothing after the opening pair yet.
        if (cut.length <= bold + 2) return s.substring(0, bold).trimEnd()
        return "$cut**"
    }

    private fun closeBold(s: String, bold: Int): String =
        if (bold >= 0 && s.trimEnd().length > bold + 2) "**" else ""

    private val QUOTE = Regex("""^ {0,3}> ?""")
    private val HEADER_SO_FAR = Regex("""\[(![A-Za-z]*\]?)?""")
    private val HALF_LINK = Regex("""\[([^\[\]]*)\]\([^)]*$""")
}
