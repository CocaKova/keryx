package chat.keryx.core.protocol

/**
 * The query string for `GET /api/sessions/{id}/messages`.
 *
 * Transport-neutral on purpose: the Android client builds it with OkHttp and an iOS client
 * will build it with something else, but the *shape* is a protocol fact that neither owns
 * (docs/MULTIPLATFORM.md). Every param here has cost a hydration bug at least once, so the
 * shape lives where a test can hold it rather than inline in a URL concatenation.
 *
 * @param limit rows per page; the server caps at [MAX_PAGE] and clamps past it.
 * @param offset how many rows to skip from the end [order] counts from.
 * @param newestFirst `order=latest` — see the `order` note below.
 */
fun sessionMessagesQuery(
    limit: Int,
    offset: Int = 0,
    newestFirst: Boolean = true,
    /** Hermes 1.0 `before_cursor` (the previous page's `pagination.next_cursor`): the page just
     *  older than that one, by durable row id, stable across compactions. The server refuses it
     *  beside an offset or `order=oldest`, so it forces offset 0 and newest-first. Send it only
     *  to a gateway whose page carried `next_cursor` — an older one ignores it and would answer
     *  the newest page again. */
    beforeCursor: String? = null,
): String =
    "limit=${limit.coerceIn(0, MAX_PAGE)}" +
        (if (beforeCursor != null) "&offset=0&order=latest&before_cursor=${queryEscape(beforeCursor)}" else
        "&offset=$offset" +
        "&order=${if (newestFirst) "latest" else "oldest"}") +
        // ── include_compacted ──────────────────────────────────────────────
        // What makes this a DISPLAY read rather than a context read. In-place
        // compaction marks the rows it summarised away `active=0, compacted=1`:
        // durable display history, not deletions (undo/rewind rows are
        // `active=0, compacted=0` and stay excluded either way). Without the
        // flag the server answers with the live context only, so the transcript
        // stops dead at the compaction boundary and "earlier messages" pages
        // into nothing instead of into the past — measured at 81 of 168 rows on
        // a real session. Gateways predating the flag ignore the unknown query
        // param, so sending it is correct in both directions.
        "&include_compacted=true" +
        // ── inline_images ──────────────────────────────────────────────────
        // The server defaults to sending every stored image part back as a
        // base64 data URI. Keryx only ever draws a placeholder for them, so a
        // photo-heavy session's page ran to megabytes (and was disk-cached).
        // `false` sends "[image]" in its place. Older gateways ignore it.
        "&inline_images=false"

/** The server's hard cap on rows per page; asking for more is clamped, not rejected. */
const val MAX_PAGE: Int = 500

/** Percent-encode everything outside RFC 3986's unreserved set (cursors are url-safe base64, so
 *  this is belt and braces). */
internal fun queryEscape(v: String): String = buildString {
    for (b in v.encodeToByteArray()) {
        val c = b.toInt() and 0xff
        val ch = c.toChar()
        if (ch in 'A'..'Z' || ch in 'a'..'z' || ch in '0'..'9' || ch == '-' || ch == '_' || ch == '.' || ch == '~') append(ch)
        else { append('%'); append("0123456789ABCDEF"[c shr 4]); append("0123456789ABCDEF"[c and 15]) }
    }
}
