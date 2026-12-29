package chat.keryx.app.transport.demo

import chat.keryx.core.demo.DemoScript
import chat.keryx.core.model.CrewMember
import chat.keryx.core.model.CrewSeen
import chat.keryx.core.model.CrewState
import chat.keryx.core.model.Delegation

/** The demo's helpers: the photo importer's agent has a few out, one waiting on its own, one done. */
object DemoCrew {
    private const val MIN = 60_000L

    val ANSWERS: Map<String, String> = mapOf(
        "demo-h3" to "No problems found.\n\nThe backup from last night opens, and a sample of 40 photos matches the originals.",
    )

    private fun helper(id: String, goal: String, tool: String, steps: Int, started: Long, parent: String = "") = CrewMember(
        Delegation(key = id, goal = goal, lastTool = tool, toolCount = steps, startedAtMs = started, parentId = parent),
        ownerSessionId = if (parent.isBlank()) DemoScript.RUNNING else "demo-$parent",
        parentId = parent,
    )

    private fun members(now: Long): List<CrewMember> {
        val t = now - 31 * MIN
        return listOf(
            helper("demo-h1", "Measure where the photo importer spends its time and report the slowest steps", "delegate_task", 12, t),
            helper("demo-h2", "Write tests for the importer's date handling", "edit_file", 27, t + 1),
            helper("demo-h3", "Check last night's photo backup and return what you find", "terminal", 18, t + 2),
            helper("demo-h4", "Time the thumbnail step on 200 photos", "terminal", 45, t + 4 * MIN, "demo-h1"),
            helper("demo-h5", "Read how the importer opens each file", "read_file", 9, t + 4 * MIN + 1, "demo-h1"),
        )
    }

    fun crews(now: Long): List<CrewState> = listOf(CrewState(active = members(now).filter { it.delegation.key != "demo-h3" }))

    fun seen(now: Long): Map<String, CrewSeen> = members(now).associate { m ->
        val done = m.delegation.key == "demo-h3"
        m.delegation.key to CrewSeen(m, seenAtMs = now - if (done) 8 * MIN else 0L, landedAtMs = if (done) now - 8 * MIN else 0L)
    }
}
