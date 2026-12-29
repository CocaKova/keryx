package chat.keryx.core.model

/**
 * An artifact's siblings (2.16). A page opened by path loads under a synthetic origin
 * ([ORIGIN] + its folder), so `<link href="style.css">` and `<img src="img/a.png">` ask for
 * real sibling paths; the viewer answers those from the gateway's file API. Only paths inside
 * the artifact's own folder are answered — a page cannot walk up out of it with `..`.
 */
object ArtifactBase {
    const val HOST = "artifact.keryx.invalid"
    const val ORIGIN = "https://$HOST"

    /** The folder a page at [path] resolves its relative links against, or null at the root. */
    fun folderOf(path: String): String? =
        path.substringBeforeLast('/', missingDelimiterValue = "").takeIf { it.isNotEmpty() }

    /** The base URL to load [path] under: "https://artifact.keryx.invalid/home/me/site/". */
    fun baseUrl(path: String): String? = folderOf(path)?.let { dir ->
        ORIGIN + (if (dir.startsWith("/")) dir else "/$dir") + "/"
    }

    /**
     * The gateway path a request on the synthetic origin asks for, or null when it isn't one, or
     * it leaves [folder]. [requestPath] is the URL's path (percent-decoded).
     */
    fun resolve(folder: String, host: String?, requestPath: String?): String? {
        if (host != HOST || requestPath.isNullOrEmpty()) return null
        val parts = ArrayList<String>()
        for (seg in requestPath.split('/')) {
            when (seg) {
                "", "." -> {}
                ".." -> if (parts.isEmpty()) return null else parts.removeAt(parts.lastIndex)
                // Hidden files and folders are never a page's assets: a page saved in a home
                // folder could otherwise fetch ~/.hermes/.env and post it anywhere (2.19.1).
                else -> if (seg.startsWith('.')) return null else parts += seg
            }
        }
        val resolved = "/" + parts.joinToString("/")
        if (namesSecret(resolved)) return null
        val root = "/" + folder.trim('/')
        // Only the kinds of file a page loads; anything else (a key, a database) stays put.
        if (mimeOf(resolved) == UNKNOWN) return null
        return resolved.takeIf { it.startsWith("$root/") }
    }

    private val SECRET_WORDS = Regex("""(?i)(?:^|[^a-z])(?:credentials?|secrets?|tokens?|passwords?|passwd|api[-_]?keys?|private[-_]?key|id_rsa|auth)(?:[^a-z]|$)""")
    private val DATA = setOf("json", "csv", "txt", "md", "xml")

    /** A data file whose own name says it holds a secret is no page's asset. */
    private fun namesSecret(path: String): Boolean {
        val name = path.substringAfterLast('/')
        return name.substringAfterLast('.', "").lowercase() in DATA && SECRET_WORDS.containsMatchIn(name.substringBeforeLast('.'))
    }

    /**
     * Is this sibling something a person wrote, more than something a page is made of? A page may
     * read it, but not and then talk to the web: a hostile page beside your notes could read them
     * and put them in the address of a picture. Data files a page draws from (JSON, CSV) don't count.
     */
    fun isDocument(path: String): Boolean =
        path.substringAfterLast('.', "").lowercase() in setOf("txt", "md", "xml", "html", "htm")

    /** A content type for a sibling, by extension; the WebView needs one to run CSS and JS. */
    fun mimeOf(path: String): String = when (path.substringAfterLast('.', "").lowercase()) {
        "css" -> "text/css"
        "js", "mjs" -> "text/javascript"
        "json" -> "application/json"
        "html", "htm" -> "text/html"
        "svg" -> "image/svg+xml"
        "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"
        "gif" -> "image/gif"
        "webp" -> "image/webp"
        "woff" -> "font/woff"
        "woff2" -> "font/woff2"
        "ttf" -> "font/ttf"
        "otf" -> "font/otf"
        "ico" -> "image/x-icon"
        "avif" -> "image/avif"
        "txt" -> "text/plain"
        "csv" -> "text/csv"
        "md" -> "text/markdown"
        "xml" -> "application/xml"
        "wasm" -> "application/wasm"
        "mp3" -> "audio/mpeg"
        "wav" -> "audio/wav"
        "ogg" -> "audio/ogg"
        "mp4" -> "video/mp4"
        "webm" -> "video/webm"
        else -> UNKNOWN
    }

    const val UNKNOWN = "application/octet-stream"
}
