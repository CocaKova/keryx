package chat.keryx.core

import chat.keryx.core.model.CrewBoard
import chat.keryx.core.model.CrewMember
import chat.keryx.core.model.CrewNames
import chat.keryx.core.model.CrewSeen
import chat.keryx.core.model.CrewStanding
import chat.keryx.core.model.CrewState
import chat.keryx.core.model.Delegation
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CrewBoardTest {
    private val t0 = 1_800_000_000_000L
    private val min = 60_000L

    private fun m(id: String, owner: String = "chat", parent: String = "", tool: String = "read_file", goal: String = id, start: Long = t0) =
        CrewMember(Delegation(key = id, goal = goal, lastTool = tool, startedAtMs = start, parentId = parent), owner, parent)

    private fun crew(vararg m: CrewMember, profile: String? = null) = CrewState(active = m.toList(), profile = profile)

    /** The 12-27 page: two helpers waiting on three each, a third alone, asked of three profiles. */
    private val nine = arrayOf(
        m("a", tool = "delegate_task", start = t0), m("b", tool = "delegate_task", start = t0 + 1), m("c", start = t0 + 2),
        m("a1", "sess-a", "a"), m("a2", "sess-a", "a"), m("a3", "sess-a", "a"),
        m("b1", "sess-b", "b"), m("b2", "sess-b", "b"), m("b3", "sess-b", "b"),
    )

    @Test fun oneRowPerHelperHoweverManyProfilesAnswer() {
        val seen = CrewBoard.fold(emptyMap(), listOf(crew(*nine), crew(*nine, profile = "work"), crew(*nine, profile = "research")), t0)
        val g = CrewBoard.groups(seen).single()
        assertEquals("chat", g.rootSessionId)
        assertEquals(9, g.all().size)
        assertEquals(listOf("a", "b", "c"), g.rows.map { it.id })
        assertEquals(listOf("a1", "a2", "a3"), g.rows[0].children.map { it.id })
        assertEquals(listOf(7, 2), listOf(CrewStanding.WORKING, CrewStanding.WAITING).map { s -> g.all().count { it.standing == s } })
        assertTrue(seen.values.all { CrewBoard.rootOf(it, seen) == "chat" })
    }

    @Test fun aLandedHelperStaysAndKeepsItsTime() {
        var seen = CrewBoard.fold(emptyMap(), listOf(crew(*nine)), t0 + 22 * min)
        seen = CrewBoard.fold(seen, listOf(crew(*nine.filter { it.delegation.key != "c" }.toTypedArray())), t0 + 23 * min)
        val c = CrewBoard.groups(seen).single().rows[2]
        assertEquals(CrewStanding.DONE, c.standing)
        assertEquals(23 * min - 2, c.seen.ranMs)
    }

    @Test fun aLandingThePhoneSleptThroughClaimsNoTime() {
        val seen = CrewBoard.fold(CrewBoard.fold(emptyMap(), listOf(crew(m("a"))), t0), listOf(crew()), t0 + 50 * min)
        assertNull(seen.getValue("a").ranMs)
        assertEquals(CrewStanding.DONE, CrewBoard.groups(seen).single().rows.single().standing)
    }

    @Test fun silenceLandsNobody() {
        val seen = CrewBoard.fold(emptyMap(), listOf(crew(m("a"), profile = "work")), t0)
        assertEquals(seen, CrewBoard.fold(seen, emptyList(), t0 + min))
        // Another profile answered; the one it lives in did not.
        assertTrue(CrewBoard.fold(seen, listOf(crew()), t0 + min).getValue("a").flying)
    }

    @Test fun aParentThatLandsFirstStillHoldsItsHelpers() {
        val both = CrewBoard.fold(emptyMap(), listOf(crew(m("a", tool = "delegate_task"), m("a1", "sess-a", "a"))), t0)
        val seen = CrewBoard.fold(both, listOf(crew(m("a1", "sess-a", "a"))), t0 + min)
        val g = CrewBoard.groups(seen).single()
        assertEquals("chat", g.rootSessionId)
        assertEquals(listOf(CrewStanding.DONE, CrewStanding.WORKING), g.all().map { it.standing })
    }

    @Test fun landedOnesLeaveTogetherOnceTheChatIsQuiet() {
        var seen = CrewBoard.fold(emptyMap(), listOf(crew(m("a"), m("b"))), t0)
        seen = CrewBoard.fold(seen, listOf(crew(m("b"))), t0 + min)
        assertEquals(2, CrewBoard.fold(seen, listOf(crew(m("b"))), t0 + 5 * CrewBoard.KEEP_MS).size)
        seen = CrewBoard.fold(seen, listOf(crew()), t0 + 2 * min)
        assertEquals(2, CrewBoard.fold(seen, listOf(crew()), t0 + 2 * min + CrewBoard.KEEP_MS).size)
        assertEquals(0, CrewBoard.fold(seen, listOf(crew()), t0 + 3 * min + CrewBoard.KEEP_MS).size)
    }

    @Test fun stoppedSaysStoppedAndPickedUpAgainDoesNot() {
        val out = CrewBoard.fold(emptyMap(), listOf(crew(m("a"))), t0).mapValues { it.value.copy(stopped = true) }
        val still = CrewBoard.fold(out, listOf(crew(m("a"))), t0 + 1)
        assertTrue(still.getValue("a").stopped)
        val landed = CrewBoard.fold(still, listOf(crew()), t0 + 2)
        assertEquals(CrewStanding.STOPPED, CrewBoard.groups(landed).single().rows.single().standing)
        assertEquals(CrewStanding.WORKING, CrewBoard.groups(CrewBoard.fold(landed, listOf(crew(m("a"))), t0 + 3)).single().rows.single().standing)
    }

    @Test fun aHelperNamedAsItsOwnParentDoesNotLoop() {
        val seen = mapOf("a" to CrewSeen(m("a", parent = "a")), "b" to CrewSeen(m("b", parent = "c")), "c" to CrewSeen(m("c", parent = "b")))
        CrewBoard.groups(seen); seen.values.forEach { CrewBoard.rootOf(it, seen) }
    }

    @Test fun namesFromRealGoals() {
        val wrong = mutableListOf<String>()
        fun check(goal: String, name: String) { CrewNames.one(goal).let { if (it != name) wrong += "wanted '$name', got '$it'" } }
        check("Read-only audit of exactly two enabled cron scripts: Vesta (job a1b2c3d4e5f6, /home/x/.hermes/scripts/vesta-daily.sh) and Cache auto-fix (b2c3d4e5f6a1, /home/x/cache-fix.py). Do not inspect any other cron job", "Vesta and Cache auto-fix")
        check("Read-only audit of exactly two enabled cron jobs: Weekly Backup Refresh (c3d4e5f6a1b2, local wrapper /home/x/weekly.sh) and Mail run-watch (d4e5f6a1b2c3, /home/x/mail.py). Do not inspect", "Weekly Backup Refresh and Mail run-watch")
        check("Read-only prerequisite audit for cron jobs e5f6a1b2c3d4 Morning To-Do Overview and f6a1b2c3d4e5 PhotoLoop daily drafts on 2026-12-27. Do not edit/save anything", "Morning To-Do Overview and PhotoLoop…")
        check("Audit six enabled agent cron jobs for current failures using full prompts, skills, and read-only dependency probes.", "Audit six enabled agent cron jobs")
        check("Audit the assigned script-only cron jobs read-only and report which would fail if run now, with exact reasons and evidence.", "Audit the assigned script-only cron jobs")
        check("Perform a strictly read-only static audit of the seven script-based cron jobs listed in the context. Return a concise verdict.", "Audit of the seven script-based cron…")
        check("Check whether the site examplesite.com is reachable right now, and report the exact evidence back. Cover: (1) HTTPS", "Check whether the site examplesite.com…")
        check("Review the diff for correctness bugs; report each with a file and line", "Review the diff for correctness bugs")
        check("Подготовь краткий обзор рынка", "Подготовь краткий обзор рынка")
        check("CONTEXT:\n\nTASK:\nFix the login page", "Fix the login page")
        check("  ", "")
        check("Fix it", "Fix it")
        assertEquals(emptyList(), wrong)
    }

    @Test fun twinsAreNumbered() =
        assertEquals(listOf("Fix it · 1", "Read it", "Fix it · 2"), CrewNames.of(listOf("Fix it", "Read it", "Fix it.")))
}
