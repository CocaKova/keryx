package chat.keryx.core

import chat.keryx.core.model.MediaTags
import chat.keryx.core.model.Message
import chat.keryx.core.model.OutputKind
import chat.keryx.core.model.SenderType
import chat.keryx.core.model.ToolCall
import chat.keryx.core.model.ToolStatus
import chat.keryx.core.protocol.TurnOutputs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** Files a turn's tools wrote, found without the agent handing them over (3.2). */
class TurnOutputsTest {

    private fun call(name: String, args: String, result: String, id: String = "c-$name", status: ToolStatus = ToolStatus.COMPLETED) =
        ToolCall(toolId = id, name = name, argsJson = args, result = result, status = status)

    private fun me(id: String, text: String = "make it") = Message(id, "r", SenderType.ME, text, 1L)
    private fun tools(id: String, vararg calls: ToolCall) = Message(id, "r", SenderType.HERMES, "", 2L, toolCalls = calls.toList())
    private fun reply(id: String, text: String, streaming: Boolean = false) =
        Message(id, "r", SenderType.HERMES, text, 3L, isStreaming = streaming)

    // ---- what one call says it wrote --------------------------------------------------

    @Test
    fun write_file_is_believed_by_its_own_declaration() {
        val c = call(
            "write_file", """{"path": "out/page.html", "content": "<h1>hi</h1>"}""",
            """{"bytes_written": 11, "verified": true, "resolved_path": "/home/u/out/page.html", "files_modified": ["/home/u/out/page.html"]}""",
        )
        assertEquals(listOf("/home/u/out/page.html"), TurnOutputs.pathsOf(c))
    }

    @Test
    fun a_refused_write_and_an_unknown_kind_show_nothing() {
        val refused = call(
            "write_file", """{"path": "/home/u/site/index.html", "content": "x"}""",
            """{"error": "Refusing to overwrite /home/u/site/index.html: read it first"}""",
        )
        assertEquals(emptyList(), TurnOutputs.pathsOf(refused))
        val script = call(
            "write_file", """{"path": "/home/u/cat/build_cat.py", "content": "x"}""",
            """{"bytes_written": 1, "files_modified": ["/home/u/cat/build_cat.py"]}""",
        )
        assertEquals(emptyList(), TurnOutputs.pathsOf(script))
        assertEquals(null, TurnOutputs.kindOf("/a/b.xyz"))
        assertEquals(OutputKind.MODEL, TurnOutputs.kindOf("/a/Cat.STL"))
    }

    @Test
    fun a_terminal_script_that_says_it_wrote_files_counts_relative_names_too() {
        // The shape of the real 3D-print session: a cd, a build, a render; absolute and bare names.
        val c = call(
            "terminal",
            """{"command": "cd ~/workspace/cat-stl && export PYTHONPATH=/x && python3 build_cat.py && python3 shoot_big.py"}""",
            """{"output": "8 lumps\nwrote /home/u/workspace/cat-stl/cat_sleeping.stl  bbox=[101.6, 47.6, 62.0]\nwrote big-hero.png 545", "exit_code": 0, "error": null}""",
        )
        assertEquals(
            listOf("/home/u/workspace/cat-stl/cat_sleeping.stl", "~/workspace/cat-stl/big-hero.png"),
            TurnOutputs.pathsOf(c),
        )
    }

    @Test
    fun execute_code_output_and_its_write_calls_count() {
        val c = call(
            "execute_code",
            """{"code": "from hermes_tools import write_file\nwrite_file(\"/home/u/w/icon.svg\", svg)\nprint('ok')"}""",
            """{"status": "success", "output": "union: 1202 faces\nSaved to /home/u/w/render.png\n", "exit_code": 0}""",
        )
        assertEquals(listOf("/home/u/w/render.png", "/home/u/w/icon.svg"), TurnOutputs.pathsOf(c))
    }

    @Test
    fun a_mentioned_path_is_not_a_written_one() {
        // A listing, a read, a fetch, a search: the path is there, the turn made nothing.
        val ls = call("terminal", """{"command": "ls -la /home/u/cat/*.png"}""",
            """{"output": "-rw-rw-r-- 1 u u 252271 Oct 20 18:11 /home/u/cat/big-hero.png", "exit_code": 0}""")
        val dump = call("terminal", """{"command": "sqlite3 ~/.hermes/state.db \"select content from messages where x like '%a||b%'\""}""",
            """{"output": "wrote /home/u/old/render.png", "exit_code": 0}""")
        val fetch = call("terminal", """{"command": "curl -s -A \"Mozilla/5.0 (X11; Linux)\" https://example.com -o /tmp/site.html"}""",
            """{"output": "", "exit_code": 0}""")
        val grep = call("terminal", """{"command": "grep -o 'x' /tmp/site.html | sort | uniq -c"}""",
            """{"output": "3 x", "exit_code": 0}""")
        listOf(ls, dump, fetch, grep).forEach { assertEquals(emptyList(), TurnOutputs.pathsOf(it), it.argsJson) }
    }

    @Test
    fun a_command_that_exited_zero_names_its_outputs_by_flag_redirect_or_ffmpeg() {
        val ff = call("terminal",
            """{"command": "cd /home/u/v && ffmpeg -y -i frames/%04d.png -c:v libx264 out/clip.mp4 2>&1 | tail -3"}""",
            """{"output": "done", "exit_code": 0}""")
        assertEquals(listOf("/home/u/v/out/clip.mp4"), TurnOutputs.pathsOf(ff))
        val flag = call("terminal", """{"command": "python3 render.py --out /home/u/r/a.png", "workdir": "/home/u/r"}""",
            """{"output": "", "exit_code": 0}""")
        assertEquals(listOf("/home/u/r/a.png"), TurnOutputs.pathsOf(flag))
        val echo = call("terminal", """{"command": "echo '<svg/>' > /home/u/r/dot.svg"}""", """{"output": "", "exit_code": 0}""")
        assertEquals(listOf("/home/u/r/dot.svg"), TurnOutputs.pathsOf(echo))
        val failed = call("terminal", """{"command": "python3 render.py -o /home/u/r/b.png"}""",
            """{"output": "Traceback", "exit_code": 1}""")
        assertEquals(emptyList(), TurnOutputs.pathsOf(failed))
    }

    @Test
    fun a_media_producer_names_its_file_in_its_field() {
        val c = call("image_generate", """{"prompt": "a cat"}""",
            """{"success": true, "image": "/home/u/.hermes/cache/images/gen_1.png"}""")
        assertEquals(listOf("/home/u/.hermes/cache/images/gen_1.png"), TurnOutputs.pathsOf(c))
    }

    // ---- a turn's outputs row ---------------------------------------------------------

    private val build = call(
        "terminal",
        """{"command": "cd ~/w/cat && python3 build_cat.py"}""",
        """{"output": "wrote /home/u/w/cat/cat.stl\nwrote sheet.png 9\nwrote hero.png 4", "exit_code": 0}""",
        id = "call_build",
    )

    @Test
    fun a_settled_turn_gets_one_outputs_row_after_its_reply_without_the_files_it_handed_over() {
        // The reply hands over sheet.png by MEDIA:, in its absolute form; the shell named it `~/…`.
        val list = MediaTags.expand(
            listOf(
                me("1"),
                tools("2", build),
                reply("3", "Here it is:\nMEDIA:/home/u/w/cat/sheet.png"),
            ),
        )
        val out = TurnOutputs.attach(list)
        val row = out.last()
        assertEquals("2" + TurnOutputs.ID_SUFFIX, row.id)
        assertEquals(listOf("/home/u/w/cat/cat.stl", "/home/u/w/cat/hero.png"), row.outputs.map { it.path })
        assertEquals(listOf(OutputKind.MODEL, OutputKind.IMAGE), row.outputs.map { it.kind })
        assertTrue(row.outputs.all { it.toolId == "call_build" })
        assertEquals("cat.stl", row.outputs.first().name)
        // Attaching again changes nothing.
        assertEquals(out, TurnOutputs.attach(out))
    }

    @Test
    fun a_turn_still_running_gets_nothing_yet_and_each_turn_keeps_its_own() {
        val live = listOf(me("1"), tools("2", build), reply("live", "Rendering", streaming = true))
        assertSame(live, TurnOutputs.attach(live))
        val running = listOf(me("1"), tools("2", build.copy(status = ToolStatus.EXECUTING)))
        assertSame(running, TurnOutputs.attach(running))

        val page = call("write_file", """{"path": "/home/u/p.html", "content": "x"}""",
            """{"files_modified": ["/home/u/p.html"]}""", id = "call_page")
        val two = TurnOutputs.attach(
            listOf(me("1"), tools("2", build), reply("3", "done"), me("4"), tools("5", page), reply("6", "here")),
        )
        assertEquals(listOf("1", "2", "3", "2#outputs", "4", "5", "6", "5#outputs"), two.map { it.id })
        assertEquals(listOf("/home/u/p.html"), two.last().outputs.map { it.path })
    }

    @Test
    fun a_file_rewritten_in_one_turn_shows_once_kept_under_its_last_writer() {
        val again = build.copy(toolId = "call_again")
        val out = TurnOutputs.attach(listOf(me("1"), tools("2", build), tools("3", again), reply("4", "ok")))
        val row = out.last()
        assertEquals(3, row.outputs.size)
        assertTrue(row.outputs.all { it.toolId == "call_again" })
    }

    @Test
    fun a_turn_without_tools_or_outputs_is_left_alone() {
        val plain = listOf(me("1"), reply("2", "hello"))
        assertSame(plain, TurnOutputs.attach(plain))
        val reads = listOf(me("1"), tools("2", call("read_file", """{"path": "/a/b.png"}""", "{}")), reply("3", "ok"))
        assertSame(reads, TurnOutputs.attach(reads))
    }
}
