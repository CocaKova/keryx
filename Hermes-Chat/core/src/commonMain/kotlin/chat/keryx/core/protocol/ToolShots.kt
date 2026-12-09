package chat.keryx.core.protocol

/**
 * The screenshot a tool call took, found in what the call returned — so a screenshot shows
 * up in the chat without the agent doing anything to send it.
 *
 * Hermes' capture tools name their file in the result: the browser harness as
 * `screenshot_path` (top level, or under `meta` for a native-vision result), computer use as
 * `screenshot_path` plus a "shareable screenshot saved to …" line in its summary. A live
 * `tool.complete` also carries the gateway's own `image_path` (agent/terminal_image.py), the
 * same pick the Hermes terminal draws inline.
 *
 * A `vision_analyze` shows the picture it looked at when the agent made that picture itself (a
 * render, a frame, a check of its own work), named by the call's `image_url`. The user's own
 * photos are left out: they are already in the chat, and drawing them here would show the same
 * picture twice. `image_generate` delivers its picture as a MEDIA: file, so it is left out too.
 * Showing a picture is the phone's own fetch from the gateway; nothing reaches the model.
 */
object ToolShots {
    private const val VISION = "vision_analyze"
    private val NOT_SHOTS = setOf(VISION, "image_generate")
    private const val EXT = """\.(?:png|jpe?g|webp)"""
    private val IMAGE_URL = Regex(""""image_url"\s*:\s*"([^"]+)"""")
    private val FAILED = Regex(""""success"\s*:\s*false""")

    // Where the user's own pictures arrive: gateway uploads and the inbound-image cache.
    private val USER_PICTURES = listOf("/.hermes/images/", "/cache/screenshots/", "openclaw-input-", "/cache/images/upload")

    // The key and its value, quotes allowed to arrive escaped: a result that is a JSON string
    // inside a JSON envelope carries `\"screenshot_path\": \"/…\"`.
    private val KEYED = Regex("""\\?"(?:screenshot_path|screenshot_file_path)\\?"\s*:\s*\\?"([^"\\]+$EXT)\\?"""", RegexOption.IGNORE_CASE)
    private val SAVED = Regex("""screenshot saved to ([^\s)"\\]+$EXT)""", RegexOption.IGNORE_CASE)
    private val IMAGE = Regex("""^[^\s]+$EXT$""", RegexOption.IGNORE_CASE)

    /**
     * The screenshot path in [raw] (a result as text, envelope and all), else blank. For a
     * `vision_analyze`, the agent-made picture named in [argsJson] (the call's arguments).
     */
    fun pathOf(toolName: String, raw: String, gatewayImagePath: String? = null, argsJson: String? = null): String {
        if (toolName == VISION) return lookedAt(raw, argsJson)
        if (toolName in NOT_SHOTS) return ""
        gatewayImagePath?.trim()?.takeIf { IMAGE.matches(it) }?.let { return it }
        if (raw.isEmpty() || !raw.contains("screenshot", ignoreCase = true)) return ""
        val m = KEYED.find(raw) ?: SAVED.find(raw) ?: return ""
        return m.groupValues[1]
    }

    /** The picture a `vision_analyze` looked at, when the agent made it; else blank. */
    private fun lookedAt(raw: String, argsJson: String?): String {
        if (argsJson.isNullOrEmpty() || FAILED.containsMatchIn(raw)) return ""
        val path = IMAGE_URL.find(argsJson)?.groupValues?.get(1)?.trim().orEmpty()
        if (!path.startsWith("/") || !IMAGE.matches(path)) return "" // a URL, a relative name or not a picture
        if (USER_PICTURES.any { path.contains(it) }) return ""
        return path
    }

    /**
     * True when the file at [path] is the one capture and nothing writes over it later:
     * Hermes' media cache names each file by a fresh id. The browser harness reuses ONE
     * `shot.png` per page, so a later fetch of that path would show the newest screenshot on
     * every older card. Those are kept by the phone at capture time or not shown at all.
     */
    fun isDurable(path: String): Boolean = path.contains("/.hermes/cache/images/")
}
