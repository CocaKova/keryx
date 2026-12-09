package chat.keryx.core

import chat.keryx.core.model.ActionButtons
import chat.keryx.core.model.ActionButtons.Draft
import chat.keryx.core.model.ButtonGroups
import chat.keryx.core.model.ButtonIcon
import chat.keryx.core.model.ButtonMeta
import chat.keryx.core.model.ButtonStates
import chat.keryx.core.model.RingGeometry
import chat.keryx.core.model.RingRank
import chat.keryx.core.model.WaxSeal
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Smarter buttons (3.2 "layer 1"): what a button acts on, a toggle that reads as what a tap
 * will do, and the mascot's ring — which buttons sit on it, where, and how the finger aims.
 */
class ButtonSmartsTest {

    private val sleep = "ssh -o ConnectTimeout=8 office-pc 'systemctl suspend' >/dev/null 2>&1\nsleep 10\n" +
        "if ping -c1 -W2 office-pc >/dev/null; then echo \"office-pc is still awake\"; exit 1; fi\necho \"office-pc is asleep\""
    private val toggleScript = "if ping -c1 -W2 office-pc >/dev/null; then\n  ssh -o ConnectTimeout=8 office-pc 'systemctl suspend'\n" +
        "else\n  wakeonlan aa:bb:cc:dd:ee:ff >/dev/null\nfi\nsleep 15\nping -c1 -W2 office-pc >/dev/null && echo \"office-pc is awake\" || echo \"office-pc is asleep\""
    private val check = "if ping -c1 -W2 office-pc >/dev/null 2>&1; then echo awake; else echo asleep; fi"

    private fun toggle(
        states: List<String> = listOf("awake", "asleep"),
        labels: Map<String, String> = mapOf("awake" to "Sleep office-pc", "asleep" to "Wake office-pc"),
        checkScript: String = check,
        script: String = toggleScript,
    ) = buildJsonObject {
        put("states", JsonArray(states.map { JsonPrimitive(it) }))
        put("labels", JsonObject(labels.mapValues { JsonPrimitive(it.value) }))
        put("icons", buildJsonObject { put("awake", JsonPrimitive("moon")); put("asleep", JsonPrimitive("sun")) })
        put("how", JsonPrimitive("by a ping"))
        put("script", JsonPrimitive(script))
        put("check", JsonPrimitive(checkScript))
    }

    private fun answer(toggle: JsonObject? = toggle(), target: String = "office-pc", icon: String = "moon") = buildJsonObject {
        put("ok", JsonPrimitive(true))
        put("label", JsonPrimitive("Sleep office-pc"))
        put("summary", JsonPrimitive("Puts office-pc to sleep and checks it stopped answering."))
        put("script", JsonPrimitive(sleep))
        put("target", JsonPrimitive(target))
        put("icon", JsonPrimitive(icon))
        if (toggle != null) put("toggle", toggle)
    }.toString()

    // --- The answer --------------------------------------------------------------------------------

    @Test fun thePromptAsksForTargetIconAndAnOptionalToggle() {
        val p = ActionButtons.prompt(ActionButtons.Turn("Please put office-pc to sleep", emptyList()))
        listOf("\"target\"", "\"icon\"", "moon, sun, power", "toggle.check", "toggle.states", "toggle.labels",
            "No side effects at all", "leave \"toggle\" out", "\"toggle\": {\"states\"").forEach { assertTrue(it in p, "missing: $it") }
    }

    @Test fun aToggleAnswerIsReadWhole() {
        val d = assertIs<Draft.Ready>(ActionButtons.parseDraft("```json\n${answer()}\n```"))
        assertEquals("office-pc", d.target)
        assertEquals(ButtonIcon.MOON, d.icon)
        assertEquals(sleep, d.script)
        val t = assertNotNull(d.toggle)
        assertEquals(listOf("awake", "asleep"), t.states)
        assertEquals("Wake office-pc", t.labels["asleep"])
        assertEquals(ButtonIcon.SUN, t.icons["asleep"])
        assertEquals("by a ping", t.how)
        assertEquals(toggleScript, t.script)
        assertEquals(check, t.check)
        assertFalse(t.destructive)
    }

    @Test fun aBadToggleIsDroppedNotTheButton() {
        listOf(
            toggle(states = listOf("awake")),
            toggle(states = listOf("awake", "awake")),
            toggle(states = listOf("awake", "a very long state word here")),
            toggle(states = listOf("awake", "as\nleep")),
            toggle(labels = mapOf("awake" to "Sleep office-pc")),
            toggle(labels = mapOf("awake" to "Same", "asleep" to "Same")),
            toggle(checkScript = ""),
            toggle(checkScript = "# nothing"),
            toggle(script = ""),
            // A check runs every time the ring opens: one that could change anything is refused.
            toggle(checkScript = "ssh office-pc 'sudo reboot'; echo awake"),
        ).forEach { bad ->
            val d = assertIs<Draft.Ready>(ActionButtons.parseDraft(answer(toggle = bad)), "button kept for $bad")
            assertNull(d.toggle, "toggle should drop: $bad")
            assertEquals(sleep, d.script)
        }
        // Labels keyed in another case still line up; states come out lowercase.
        val loose = toggle(states = listOf("On", "Off"), labels = mapOf("ON" to "Lights off", "off" to "Lights on"))
        val t = assertNotNull(assertIs<Draft.Ready>(ActionButtons.parseDraft(answer(toggle = loose))).toggle)
        assertEquals(listOf("on", "off"), t.states)
        assertEquals("Lights off", t.labels["on"])
    }

    @Test fun targetAndIconAreOptionalAndChecked() {
        val d = assertIs<Draft.Ready>(ActionButtons.parseDraft(answer(toggle = null, target = "  ", icon = "rocket")))
        assertNull(d.target)
        assertNull(d.icon)
        assertNull(d.toggle)
        val long = assertIs<Draft.Ready>(ActionButtons.parseDraft(answer(target = "x".repeat(80))))
        assertTrue(long.target!!.length <= ActionButtons.MAX_TARGET)
        // An old-style answer (no new fields) still reads as before.
        val old = """{"ok": true, "label": "Sleep", "summary": "s", "script": "echo hi"}"""
        assertEquals(Draft.Ready("Sleep", "s", "echo hi", false), ActionButtons.parseDraft(old))
    }

    @Test fun iconsComeFromTheSetOrAreGuessed() {
        assertEquals(ButtonIcon.SUN, ButtonIcon.of(" Sun "))
        assertNull(ButtonIcon.of("rocket"))
        assertEquals(ButtonIcon.LIGHT, ButtonIcon.pick(null, "Lights on"))
        assertEquals(ButtonIcon.RESTART, ButtonIcon.pick(null, "Restart media server"))
        assertEquals(ButtonIcon.MOON, ButtonIcon.pick(null, "Sleep office-pc"))
        assertEquals(ButtonIcon.GAUGE, ButtonIcon.pick(null, "GPU status"))
        assertEquals(ButtonIcon.TERMINAL, ButtonIcon.pick(null, "Do the thing"))
        assertEquals(ButtonIcon.STOP, ButtonIcon.pick(ButtonIcon.STOP, "Lights on"))
    }

    // --- On the gateway ----------------------------------------------------------------------------

    private val meta = ButtonMeta(
        target = "office-pc",
        icon = ButtonIcon.MOON,
        summary = "Sleeps or wakes office-pc.\nSecond line",
        toggle = ButtonMeta.Toggle(
            states = listOf("awake", "asleep"),
            labels = mapOf("awake" to "Sleep office-pc", "asleep" to "Wake office-pc"),
            icons = mapOf("awake" to ButtonIcon.MOON, "asleep" to ButtonIcon.SUN),
            how = "by a ping",
            check = "keryx-check-sleep-office-pc-k3x9.sh",
        ),
    )

    @Test fun theMetaRidesInTheScriptAndReadsBack() {
        val body = ActionButtons.scriptBody("Sleep office-pc", toggleScript, meta)
        // One comment line, so bash never runs it and the command still reads back verbatim.
        val line = body.lines().single { it.startsWith("# keryx-meta: ") }
        assertTrue(line.startsWith("#"))
        assertEquals(toggleScript, ActionButtons.commandOf(body))
        assertEquals(meta, ActionButtons.metaOf(body))
        // Old buttons have none: a plain button.
        assertNull(ActionButtons.metaOf(ActionButtons.scriptBody("Sleep", sleep)))
        assertEquals(ButtonMeta(), ActionButtons.metaOf("#!/usr/bin/env bash\n# keryx-meta: {\"v\":1}\nexec bash -lc 'x'\n"))
        assertNull(ActionButtons.metaOf("# keryx-meta: {broken"))
        // A toggle whose check isn't one of ours (a path, another file) is read as no toggle.
        listOf("../../etc/x.sh", "/tmp/keryx-check-x.sh", "other.sh").forEach { bad ->
            val b = ActionButtons.scriptBody("S", "echo", meta.copy(toggle = meta.toggle!!.copy(check = bad)))
            assertNull(ActionButtons.metaOf(b)!!.toggle, bad)
        }
    }

    @Test fun theCheckIsItsOwnHiddenScriptJob() {
        val file = ActionButtons.checkScriptName("Sleep office-pc", "K3x9")
        assertEquals("keryx-check-sleep-office-pc-k3x9.sh", file)
        val body = ActionButtons.checkBody("Sleep office-pc", check)
        assertEquals(check, ActionButtons.commandOf(body))
        val o = Json.parseToJsonElement(ActionButtons.createBody("Sleep office-pc", file, check = true)).jsonObject
        assertEquals("Button check: Sleep office-pc", (o["name"] as JsonPrimitive).content)
        assertEquals("every 36500d", (o["schedule"] as JsonPrimitive).content)
        assertEquals("true", (o["no_agent"] as JsonPrimitive).content)
        // Hidden from every job list, like the button.
        assertTrue(ActionButtons.isButtonJob("Button check: Sleep", "x.sh", noAgent = true))
        assertTrue(ActionButtons.isButtonJob("Renamed", file, noAgent = true))
        assertTrue(ActionButtons.isCheckJob("Renamed", file))
        assertFalse(ActionButtons.isCheckJob("Button: Sleep", "keryx-button-sleep.sh"))
        val list = """[{"id":"c1","name":"Button check: Sleep office-pc","script":"$file","no_agent":true,"profile":"default",
            "hermes_home":"/home/u/.hermes","last_run_at":"2026-12-08T09:00:00-06:00","last_status":"ok"},
            {"id":"b1","name":"Button: Sleep office-pc","script":"keryx-button-sleep-office-pc-k3x9.sh","no_agent":true}]"""
        val jobs = assertNotNull(ActionButtons.jobs(list))
        assertEquals(listOf(true, false), jobs.map { it.isCheck })
        assertEquals("Sleep office-pc", jobs[0].label)
        val r = Json.parseToJsonElement(ActionButtons.renameBody("Nap", check = true)).jsonObject
        assertEquals("""{"name":"Button check: Nap"}""", r["updates"].toString())
    }

    // --- State -------------------------------------------------------------------------------------

    @Test fun aPrintedLineNamesTheState() {
        val s = listOf("awake", "asleep")
        assertEquals("asleep", ButtonStates.read("asleep", s))
        assertEquals("awake", ButtonStates.read("  Awake.  ", s))
        assertEquals("asleep", ButtonStates.read("office-pc is asleep", s))
        assertEquals("awake", ButtonStates.read("office-pc is still awake", s))
        assertNull(ButtonStates.read("ssh: connect timed out", s))
        assertNull(ButtonStates.read("", s))
        assertNull(ButtonStates.read("awake, then asleep", s))
        val r = listOf("running", "stopped")
        assertNull(ButtonStates.read("the server is not running", r))
        assertEquals("stopped", ButtonStates.read("stopped", r))
        // Whole words only: "on" is not in "done" or "one-shot".
        val o = listOf("on", "off")
        assertEquals("off", ButtonStates.read("done, lights off", o))
        assertNull(ButtonStates.read("one-shot done", o))
    }

    @Test fun theFaceSaysWhatATapWillDo() {
        val t = meta.toggle
        assertEquals("Wake office-pc", ButtonStates.faceLabel("Sleep office-pc", t, ButtonStates.Known("asleep", 0)))
        assertEquals("Sleep office-pc", ButtonStates.faceLabel("PC", t, ButtonStates.Known("awake", 0)))
        // Unknown state, or a plain button: its name.
        assertEquals("PC", ButtonStates.faceLabel("PC", t, null))
        assertEquals("PC", ButtonStates.faceLabel("PC", null, ButtonStates.Known("awake", 0)))
        assertEquals("asleep", t!!.opposite("awake"))
    }

    @Test fun aStateGoesStaleAndSaysHowOld() {
        val now = 10_000_000L
        assertTrue(ButtonStates.stale(null, now))
        assertFalse(ButtonStates.stale(ButtonStates.Known("awake", now - 60_000), now))
        assertTrue(ButtonStates.stale(ButtonStates.Known("awake", now - ButtonStates.STALE_MS - 1), now))
        assertEquals(ButtonStates.Age(ButtonStates.AgeUnit.NOW, 0), ButtonStates.age(now - 20_000, now))
        assertEquals(ButtonStates.Age(ButtonStates.AgeUnit.MINUTES, 12), ButtonStates.age(now - 12 * 60_000, now))
        assertEquals(ButtonStates.Age(ButtonStates.AgeUnit.HOURS, 2), ButtonStates.age(now - 125 * 60_000, now))
        assertEquals(ButtonStates.Age(ButtonStates.AgeUnit.DAYS, 3), ButtonStates.age(now - 3L * 24 * 3_600_000, now))
        // A clock that ran backwards is "just now", never negative.
        assertEquals(ButtonStates.AgeUnit.NOW, ButtonStates.age(now + 5_000, now).unit)
    }

    // --- The ring ----------------------------------------------------------------------------------

    @Test fun pinnedFirstThenMostUsedLately() {
        val now = 100 * RingRank.HALF_LIFE_MS
        val ids = listOf("a", "b", "c", "d", "e", "f", "g")
        val uses = mapOf(
            "c" to RingRank.Use(3.0, now),
            "d" to RingRank.Use(10.0, now - 4 * RingRank.HALF_LIFE_MS), // 10 → 0.625 a month on
            "e" to RingRank.Use(1.0, now),
        )
        assertEquals(listOf("g", "b", "c", "e", "d"), RingRank.pick(ids, pinned = listOf("g", "gone", "b"), uses = uses, nowMs = now))
        // Nothing used, nothing pinned: the oldest buttons.
        assertEquals(listOf("a", "b", "c", "d", "e"), RingRank.pick(ids, emptyList(), emptyMap(), now))
        // More pins than seats: the first five pins.
        assertEquals(ids.take(5), RingRank.pick(ids, ids, emptyMap(), now))
        assertEquals(emptyList(), RingRank.pick(emptyList(), listOf("a"), uses, now))
    }

    @Test fun aTapCountHalvesEveryWeek() {
        val t0 = 1_000L
        val one = RingRank.bump(null, t0)
        assertEquals(1.0, one.score)
        val two = RingRank.bump(one, t0 + RingRank.HALF_LIFE_MS)
        assertEquals(1.5, two.score, 1e-9)
        assertEquals(0.75, RingRank.decayed(two, t0 + 2 * RingRank.HALF_LIFE_MS), 1e-9)
        assertEquals(0.0, RingRank.decayed(null, t0))
    }

    @Test fun buttonsFileUnderWhatTheyActOn() {
        data class B(val name: String, val target: String?)
        val list = listOf(B("Sleep", "office-pc"), B("Lights", "Home"), B("Odd", null), B("GPU", "Office-PC "), B("Brain", "node-1"), B("Blank", " "))
        val g = ButtonGroups.group(list) { it.target }
        assertEquals(listOf("Home", "node-1", "office-pc", null), g.map { it.target })
        assertEquals(listOf("Sleep", "GPU"), g[2].items.map { it.name })
        assertEquals(listOf("Odd", "Blank"), g[3].items.map { it.name })
    }

    @Test fun searchMatchesNamesAndTargets() {
        assertTrue(ButtonGroups.matches("", listOf("x")))
        assertTrue(ButtonGroups.matches("sleep", listOf("Sleep office-pc", null)))
        assertTrue(ButtonGroups.matches("OFFICE gpu", listOf("GPU status", "office-pc")))
        assertFalse(ButtonGroups.matches("office lights", listOf("GPU status", "office-pc")))
    }

    @Test fun coinsSitAlongTheArcAndMoreAfterAGap() {
        val five = RingGeometry.slots(5)
        assertEquals(listOf(162f, 136f, 110f, 84f, 58f, 18f), five)
        assertEquals(listOf(110f, 70f), RingGeometry.slots(1))
        // Centred over the face, whatever the count.
        for (n in 1..5) { val s = RingGeometry.slots(n); assertEquals(180f, s.first() + s.last(), 1e-3f) }
        assertEquals(listOf(90f), RingGeometry.slots(0))
        assertEquals(6, RingGeometry.slots(9).size)
        val (x, y) = RingGeometry.point(90f, 100f)
        assertEquals(0f, x, 1e-3f)
        assertEquals(-100f, y, 1e-3f)
    }

    @Test fun theFingerAimsByDirection() {
        val slots = RingGeometry.slots(5)
        val r = 150f
        fun at(angle: Float, dist: Float = r): Int? {
            val (dx, dy) = RingGeometry.point(angle, dist)
            return RingGeometry.aim(dx, dy, r, slots)
        }
        slots.forEachIndexed { i, a -> assertEquals(i, at(a), "slot $i") }
        // Direction, not distance: far past the arc still aims, the line from the face does.
        assertEquals(3, at(84f, 400f))
        assertEquals(2, at(110f + 10f))
        // Near the face, below it, or between More and the last coin: nothing.
        assertNull(at(84f, r * 0.3f))
        assertNull(RingGeometry.aim(0f, r * 0.5f, r, slots))
        assertNull(at(38f))
        // Out past the first coin, toward straight left, still reads as it.
        assertEquals(0, at(175f))
        assertNull(RingGeometry.aim(10f, -100f, 0f, slots))
    }

    @Test fun theSealKeepsItsShape() {
        val a = WaxSeal.edge(42)
        assertEquals(a, WaxSeal.edge(42))
        assertEquals(WaxSeal.POINTS, a.size)
        assertTrue(a.all { it in WaxSeal.MIN..WaxSeal.MAX })
        assertTrue(a != WaxSeal.edge(43))
        // Melted, not a circle: the edge actually wobbles.
        assertTrue(a.max() - a.min() > 0.02f)
    }
}
