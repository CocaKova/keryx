package chat.keryx.core

import chat.keryx.core.protocol.ToolFrames
import chat.keryx.core.protocol.ToolShots
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Screenshots found in what a tool returned, without the agent sending them. */
class ToolShotsTest {

    @Test
    fun a_browser_result_names_its_shot_inside_the_untrusted_envelope() {
        val raw = "<untrusted_tool_result source=\"browser_exec\">\n{\"success\": true, \"exit_code\": 0, " +
            "\"screenshot_path\": \"/home/u/.config/browser-harness/tmp/p-1a/shot.png\"}\n</untrusted_tool_result>"
        assertEquals("/home/u/.config/browser-harness/tmp/p-1a/shot.png", ToolShots.pathOf("browser_exec", raw))
    }

    @Test
    fun computer_use_is_found_by_its_saved_line_and_is_durable() {
        val raw = "{\"summary\": \"capture mode=vision\\n  (shareable screenshot saved to " +
            "/home/u/.hermes/cache/images/computer_use_591e.png)\"}"
        val path = ToolShots.pathOf("computer_use", raw)
        assertEquals("/home/u/.hermes/cache/images/computer_use_591e.png", path)
        assertTrue(ToolShots.isDurable(path))
        assertFalse(ToolShots.isDurable("/home/u/.config/browser-harness/tmp/p-1a/shot.png"))
    }

    @Test
    fun an_escaped_key_inside_a_string_result_still_counts() {
        val raw = "\"{\\\"meta\\\": {\\\"screenshot_path\\\": \\\"/tmp/x/shot.jpg\\\"}}\""
        assertEquals("/tmp/x/shot.jpg", ToolShots.pathOf("browser_exec", raw))
    }

    @Test
    fun pictures_already_in_the_chat_are_not_shown_again() {
        assertEquals("", ToolShots.pathOf("vision_analyze", "", "/home/u/photo.png"))
        assertEquals("", ToolShots.pathOf("image_generate", "{\"screenshot_path\": \"/a/b.png\"}"))
        assertEquals("", ToolShots.pathOf("terminal", "{\"output\": \"ls screenshots/\"}"))
    }

    private val loaded = "Image loaded into your context — you can see it natively now. [screenshot]"
    private fun looked(path: String) = "{\"image_url\": \"$path\", \"question\": \"Any floating objects?\"}"

    @Test
    fun a_picture_the_agent_made_and_looked_at_is_shown() {
        val path = "/home/u/workspace/village/out/stills/r4-07.00.png"
        assertEquals(path, ToolShots.pathOf("vision_analyze", loaded, argsJson = looked(path)))
        assertEquals("/tmp/peek1.png", ToolShots.pathOf("vision_analyze", loaded, argsJson = looked("/tmp/peek1.png")))
    }

    @Test
    fun the_users_own_photos_and_failed_looks_are_not_shown() {
        assertEquals("", ToolShots.pathOf("vision_analyze", loaded, argsJson = looked("/home/u/.hermes/images/upload_rywrhl9m.jpg")))
        assertEquals("", ToolShots.pathOf("vision_analyze", loaded, argsJson = looked("screenshots/openclaw-input-951d06bc.png")))
        assertEquals("", ToolShots.pathOf("vision_analyze", loaded, argsJson = looked("https://example.com/a.png")))
        assertEquals("", ToolShots.pathOf("vision_analyze", loaded, argsJson = looked("/home/u/notes.md")))
        val failed = "{\"error\": \"media file not found\", \"success\": false}"
        assertEquals("", ToolShots.pathOf("vision_analyze", failed, argsJson = looked("/home/u/workspace/a.png")))
        assertEquals("", ToolShots.pathOf("vision_analyze", loaded))
    }

    @Test
    fun a_live_vision_frame_takes_the_picture_from_its_arguments() {
        val call = ToolFrames.completed(buildJsonObject {
            put("tool_id", "call_2")
            put("name", "vision_analyze")
            put("args", buildJsonObject { put("image_url", "/home/u/workspace/village/out/stills/r1-00.50.png") })
            put("result", loaded)
        }, "fallback")
        assertEquals("/home/u/workspace/village/out/stills/r1-00.50.png", call.imagePath)
        assertTrue(call.hasShot)
    }

    @Test
    fun a_live_frame_takes_the_gateways_image_path() {
        val call = ToolFrames.completed(buildJsonObject {
            put("tool_id", "call_1")
            put("name", "computer_use")
            put("image_path", "/home/u/.hermes/cache/images/computer_use_ab.png")
            put("result", buildJsonObject { put("mode", "vision") })
        }, "fallback")
        assertEquals("/home/u/.hermes/cache/images/computer_use_ab.png", call.imagePath)
        assertTrue(call.hasShot)
    }
}
