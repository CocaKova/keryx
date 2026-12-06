package chat.keryx.core

import chat.keryx.core.model.AgentLens
import chat.keryx.core.model.AgentLens.HOME
import chat.keryx.core.model.BotProfile
import chat.keryx.core.model.RoomProfile
import chat.keryx.core.model.RoomType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AgentLensTest {

    private fun row(id: String, agent: String? = null, at: Long = 0L) = RoomProfile(
        id = id, name = id, type = RoomType.DIRECT_MESSAGE, timestamp = at,
        heraldIds = listOfNotNull(agent),
    )

    @Test
    fun aRowWithoutAnAgentIsTheGatewaysOwn() {
        assertEquals(HOME, AgentLens.agentOf(row("a")))
        assertEquals(HOME, AgentLens.agentOf(row("b", agent = " ")))
        assertEquals("coder", AgentLens.agentOf(row("c", agent = "coder")))
    }

    @Test
    fun choicesPutHomeFirstThenOthersByNameNotActivity() {
        val rooms = listOf(
            row("1", "research", at = 9),
            row("2", at = 1),
            row("3", "coder", at = 5),
            row("4", "research", at = 2),
        )
        assertEquals(listOf(HOME, "coder", "research"), AgentLens.choices(rooms))
    }

    @Test
    fun choicesLeaveOutHomeWhenItHasNoSessions() {
        assertEquals(listOf("coder"), AgentLens.choices(listOf(row("1", "coder"))))
        assertEquals(emptyList(), AgentLens.choices(emptyList()))
    }

    @Test
    fun hiddenWhenOnlyOneAgentHasSessions() {
        assertFalse(AgentLens.shows(AgentLens.choices(listOf(row("1"), row("2")))))
        assertFalse(AgentLens.shows(AgentLens.choices(listOf(row("1", "coder"), row("2", "coder")))))
        assertFalse(AgentLens.shows(AgentLens.choices(emptyList())))
        assertTrue(AgentLens.shows(AgentLens.choices(listOf(row("1"), row("2", "coder")))))
    }

    @Test
    fun aSavedPickWithoutSessionsReadsAsAll() {
        val choices = listOf(HOME, "coder")
        assertEquals("coder", AgentLens.effective("coder", choices))
        assertEquals(HOME, AgentLens.effective(HOME, choices))
        assertNull(AgentLens.effective("research", choices))
        assertNull(AgentLens.effective(null, choices))
        // One agent left: there is no picker, so no pick is in force either.
        assertNull(AgentLens.effective(HOME, listOf(HOME)))
    }

    @Test
    fun filterKeepsOnlyThePickedAgentsRowsInOrder() {
        val rooms = listOf(row("1"), row("2", "coder"), row("3"), row("4", "coder"))
        assertEquals(rooms, AgentLens.filter(rooms, null))
        assertEquals(listOf("1", "3"), AgentLens.filter(rooms, HOME).map { it.id })
        assertEquals(listOf("2", "4"), AgentLens.filter(rooms, "coder").map { it.id })
        assertEquals(emptyList(), AgentLens.filter(rooms, "research"))
    }

    @Test
    fun onlyOtherAgentsWearABadgeAndOnlyInTheAllView() {
        assertNull(AgentLens.badgeFor(row("1"), null))
        assertEquals("coder", AgentLens.badgeFor(row("2", "coder"), null))
        assertNull(AgentLens.badgeFor(row("2", "coder"), "coder"))
        assertNull(AgentLens.badgeFor(row("2", "coder"), HOME))
    }

    @Test
    fun startablePutsTheDefaultFirstThenByNameAndKeepsHiddenOnlyWhenCurrent() {
        val bots = listOf(
            BotProfile(name = "research"),
            BotProfile(name = "default", isDefault = true),
            BotProfile(name = "business"),
            BotProfile(name = "old", hidden = true),
        )
        assertEquals(listOf("default", "business", "research"), AgentLens.startable(bots, "").map { it.name })
        assertEquals(listOf("default", "business", "old", "research"), AgentLens.startable(bots, "old").map { it.name })
        assertEquals("", AgentLens.keyOf(bots[1]))
        assertEquals("research", AgentLens.keyOf(bots[0]))
    }
}
