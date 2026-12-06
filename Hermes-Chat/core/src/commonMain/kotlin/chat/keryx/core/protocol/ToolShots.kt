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
 * Only screenshots. A `vision_analyze` looked at a picture that is already in the chat (most
 * often the user's own photo) and `image_generate` delivers its picture as a MEDIA: file;
 * drawing either here would show the same picture twice.
 */
object ToolShots {
    private val NOT_SHOTS = setOf("vision_analyze", "image_generate")
    private const val EXT = """\.(?:png|jpe?g|webp)"""

    // The key and its value, quotes allowed to arrive escaped: a result that is a JSON string
    // inside a JSON envelope carries `\"screenshot_path\": \"/…\"`.
    private val KEYED = Regex("""\\?"(?:screenshot_path|screenshot_file_path)\\?"\s*:\s*\\?"([^"\\]+$EXT)\\?"""", RegexOption.IGNORE_CASE)
    private val SAVED = Regex("""screenshot saved to ([^\s)"\\]+$EXT)""", RegexOption.IGNORE_CASE)
    private val IMAGE = Regex("""^[^\s]+$EXT$""", RegexOption.IGNORE_CASE)

    /** The screenshot path in [raw] (a result as text, envelope and all), else blank. */
    fun pathOf(toolName: String, raw: String, gatewayImagePath: String? = null): String {
        if (toolName in NOT_SHOTS) return ""
        gatewayImagePath?.trim()?.takeIf { IMAGE.matches(it) }?.let { return it }
        if (raw.isEmpty() || !raw.contains("screenshot", ignoreCase = true)) return ""
        val m = KEYED.find(raw) ?: SAVED.find(raw) ?: return ""
        return m.groupValues[1]
    }

    /**
     * True when the file at [path] is the one capture and nothing writes over it later:
     * Hermes' media cache names each file by a fresh id. The browser harness reuses ONE
     * `shot.png` per page, so a later fetch of that path would show the newest screenshot on
     * every older card. Those are kept by the phone at capture time or not shown at all.
     */
    fun isDurable(path: String): Boolean = path.contains("/.hermes/cache/images/")
}
