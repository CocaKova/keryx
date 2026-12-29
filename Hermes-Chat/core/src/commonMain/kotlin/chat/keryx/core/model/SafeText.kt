package chat.keryx.core.model

/**
 * The first [n] characters of this string, never half of a surrogate pair: when the cut would
 * land between an emoji's two halves, the cut steps back one so the emoji is left out whole
 * rather than shown as a broken glyph. Like [take], [n] past the end returns the whole string.
 */
fun String.safeTake(n: Int): String {
    require(n >= 0) { "Requested character count $n is less than zero." }
    if (n >= length) return this
    val cut = if (n > 0 && this[n - 1].isHighSurrogate()) n - 1 else n
    return substring(0, cut)
}
