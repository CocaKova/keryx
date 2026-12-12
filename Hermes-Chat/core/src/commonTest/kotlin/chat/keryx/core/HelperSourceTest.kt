package chat.keryx.core

import chat.keryx.core.model.Delegation
import chat.keryx.core.model.DelegationReport
import chat.keryx.core.model.DelegationState
import chat.keryx.core.model.HelperOrigin
import chat.keryx.core.model.HelperSource
import chat.keryx.core.model.HelperSources
import chat.keryx.core.model.HelperTree
import chat.keryx.core.protocol.DelegationFrames
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Who sent a helper out, and how many helpers stay readable. */
class HelperSourceTest {

    private fun d(key: String, goal: String = "do a thing", vararg mods: (Delegation) -> Delegation): Delegation =
        mods.fold(Delegation(key = key, goal = goal)) { acc, f -> f(acc) }

    @Test
    fun review_goals_match_review_engine_exactly() {
        assertTrue(HelperSources.isReviewGoal("Review recent work"))
        assertTrue(HelperSources.isReviewGoal("Review: the transport changes"))
        assertTrue(HelperSources.isReviewGoal("Review: " + "x".repeat(71) + "…"))
        // An agent's own goal that merely mentions reviewing is not /review.
        assertFalse(HelperSources.isReviewGoal("Review the transport changes"))
        assertFalse(HelperSources.isReviewGoal("Review:"))
        assertFalse(HelperSources.isReviewGoal("Code review of parser"))
        assertEquals(HelperSource.REVIEW, HelperSources.classify(d("sa-1", "Review: PR 12")))
    }

    @Test
    fun a_landed_review_report_is_still_a_review() {
        val report = """
            [ASYNC DELEGATION COMPLETE — deleg_3]
            Original goal: Review recent work
            Role: leaf  Model: flash
            Status: completed  API calls: 9  Duration: 41.2s
            --- RESULT ---
            Looks correct.
        """.trimIndent()
        val wing = DelegationReport.parse(report).single()
        assertEquals(HelperSource.REVIEW, HelperSources.classify(wing))
    }

    @Test
    fun the_rules_run_most_specific_first() {
        assertEquals(HelperSource.AGENT, HelperSources.classify(d("sa-1")))
        assertEquals(HelperSource.NESTED, HelperSources.classify(d("sa-2", mods = arrayOf({ it.copy(parentId = "sa-1") }))))
        assertEquals(HelperSource.NESTED, HelperSources.classify(d("sa-3", mods = arrayOf({ it.copy(depth = 1) }))))
        // A nested reviewer is nested first: the tree places it, the goal still reads "Review".
        assertEquals(HelperSource.NESTED, HelperSources.classify(d("sa-4", "Review recent work", { it.copy(parentId = "sa-1") })))
        assertEquals(HelperSource.RESUMED, HelperSources.classify(d("sa-5", mods = arrayOf({ it.copy(resumedTimes = 1) }))))
        assertEquals(
            HelperSource.FOLLOW_UP,
            HelperSources.classify(d("sa-6", mods = arrayOf({ it.copy(resumedTimes = 1, followUps = 1) }))),
        )
        assertEquals(HelperSource.BACKGROUND, HelperSources.classify(d("bg-1", mods = arrayOf({ it.copy(origin = HelperOrigin.BACKGROUND) }))))
        assertEquals(HelperSource.MOA, HelperSources.classify(d("moa-1", mods = arrayOf({ it.copy(origin = HelperOrigin.MOA) }))))
        assertEquals(HelperSource.REFINE, HelperSources.classify(d("refine-1", mods = arrayOf({ it.copy(origin = HelperOrigin.REFINE) }))))
        assertEquals(HelperSource.UNKNOWN, HelperSources.classify(Delegation(key = "${Delegation.FALLBACK_PREFIX}0")))
    }

    @Test
    fun client_started_work_is_never_addressable() {
        assertFalse(d("bg-1", mods = arrayOf({ it.copy(origin = HelperOrigin.BACKGROUND) })).hasGatewayId)
        assertTrue(d("sa-1").hasGatewayId)
    }

    @Test
    fun frames_carry_parent_and_dispatch() {
        val p = Json.parseToJsonElement(
            """{"subagent_id":"sa-9","parent_id":"sa-1","delegation_id":"deleg_2","depth":1,"goal":"dig"}""",
        ).jsonObject
        val folded = DelegationFrames.fold(Delegation(key = "sa-9"), "subagent.start", p, 1L)
        assertEquals("sa-1", folded.parentId)
        assertEquals("deleg_2", folded.delegationId)
        assertEquals(HelperSource.NESTED, HelperSources.classify(folded))
    }

    @Test
    fun helpers_hang_under_the_helper_that_sent_them() {
        val tree = HelperTree.build(
            listOf(
                d("a"),
                d("a1", mods = arrayOf({ it.copy(parentId = "a") })),
                d("a1x", mods = arrayOf({ it.copy(parentId = "a1") })),
                d("b"),
                d("orphan", mods = arrayOf({ it.copy(parentId = "gone") })),
            ),
        )
        assertEquals(listOf("a", "b", "orphan"), tree.map { it.delegation.key })
        assertEquals("a1", tree[0].children.single().delegation.key)
        assertEquals("a1x", tree[0].children.single().children.single().delegation.key)
        assertEquals(3, tree[0].size)
        assertEquals(5, tree.sumOf { it.size })
    }

    @Test
    fun a_cycle_drops_nothing() {
        val tree = HelperTree.build(
            listOf(
                d("x", mods = arrayOf({ it.copy(parentId = "y") })),
                d("y", mods = arrayOf({ it.copy(parentId = "x") })),
            ),
        )
        assertEquals(2, tree.sumOf { it.size })
    }

    @Test
    fun a_big_fan_out_summarizes_and_leads_with_what_matters() {
        val many = (1..20).map { i ->
            d("t$i", mods = arrayOf({
                it.copy(
                    state = when {
                        i % 7 == 0 -> DelegationState.FAILED
                        i % 5 == 0 -> DelegationState.RUNNING
                        else -> DelegationState.DONE
                    },
                )
            }))
        }
        val s = HelperTree.summarize(many)
        assertEquals(20, s.total)
        assertEquals(4, s.running)
        assertEquals(2, s.failed)
        assertEquals(14, s.done)
        assertFalse(s.allLanded)
        val shown = HelperTree.visible(many)
        assertEquals(HelperTree.BIG_FAN_OUT, shown.size)
        assertEquals(listOf("t5", "t10", "t15", "t20", "t7"), shown.map { it.key })
        assertEquals(3, HelperTree.visible(many.take(3)).size)
    }

    @Test
    fun five_helpers_braid_four_do_not() {
        assertEquals(false, HelperTree.braids(4))
        assertEquals(true, HelperTree.braids(5))
        assertEquals(5, HelperTree.BRAID_AT)
    }

    @Test
    fun a_group_of_up_to_six_never_shares_a_colour_and_keeps_it_as_others_join() {
        val keys = listOf("sa-1", "sa-2", "sa-3", "sa-4", "sa-5", "sa-6")
        val slots = HelperTree.hueSlots(keys)
        assertEquals(6, slots.values.toSet().size)
        val firstThree = HelperTree.hueSlots(keys.take(3))
        for (k in keys.take(3)) assertEquals(firstThree[k], slots[k])
    }
}
