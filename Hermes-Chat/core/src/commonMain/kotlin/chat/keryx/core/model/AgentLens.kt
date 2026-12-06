package chat.keryx.core.model

/**
 * The drawer's agent picker (3.1): whose sessions the list shows — every agent's, or one.
 *
 * On the direct door a session row names its agent the way 2.17.3 taught it to: a session on
 * ANOTHER profile carries that profile's name as its one herald (the cross-profile page's own
 * `profile` field, stock Hermes), and a row without one is the gateway's own agent — the launch
 * profile, whatever it is called. So the answer is read off the row itself; nothing is asked of
 * the gateway that the session list did not already say.
 *
 * Pure, so the rules the drawer draws by are the ones the tests hold:
 * - the picker exists only when sessions belong to more than one agent;
 * - a saved pick whose agent has no sessions right now reads as "all", and is kept, so it comes
 *   back when they do (the other profiles' rows land on a later refresh than the launch list);
 * - a row wears its agent's badge only in the all-agents view, and never for the gateway's own
 *   agent — the common case stays quiet.
 */
object AgentLens {
    /**
     * The gateway's own agent (the launch profile). Not a profile name: Hermes profile names are
     * lowercase letters, digits, `-` and `_`, so a colon can never collide with one.
     */
    const val HOME = ":home"

    /** Whose session [room] is: the profile it wears, or [HOME]. */
    fun agentOf(room: RoomProfile): String =
        room.heraldIds.firstOrNull()?.trim()?.takeIf { it.isNotEmpty() } ?: HOME

    /**
     * The picker's entries after "All": the gateway's own agent first when it has sessions, then
     * the other agents by name. Not by activity — a chip row that reshuffles while you reach for
     * it is a row you mis-tap.
     */
    fun choices(rooms: List<RoomProfile>): List<String> {
        val agents = rooms.mapTo(HashSet(), ::agentOf)
        val others = (agents - HOME).sorted()
        return if (HOME in agents) listOf(HOME) + others else others
    }

    /** Whether the picker is offered at all: one agent's sessions need no choosing. */
    fun shows(choices: List<String>): Boolean = choices.size > 1

    /** The pick in force: null = all agents. See the class note for why a stale pick is kept. */
    fun effective(saved: String?, choices: List<String>): String? =
        saved?.takeIf { shows(choices) && it in choices }

    /** The rows one pick shows; null shows them all. */
    fun filter(rooms: List<RoomProfile>, pick: String?): List<RoomProfile> =
        if (pick == null) rooms else rooms.filter { agentOf(it) == pick }

    /**
     * The composer picker's Agent tab (3.1): the agents a new chat can start as. The default
     * profile first (the gateway's own), then the rest by what they are called. A profile taken
     * out of the roster (`hidden`) stays out, unless it is the one this chat runs as: the tab
     * always shows where you are. [current] is the chat's agent by profile name, "" = default.
     */
    fun startable(bots: List<BotProfile>, current: String): List<BotProfile> =
        bots.filter { !it.hidden || keyOf(it) == current }
            .sortedWith(compareByDescending<BotProfile> { it.isDefault }.thenBy { it.label.lowercase() })

    /** A bot's key as the new-chat sheet keeps it: "" for the default profile, else its name. */
    fun keyOf(bot: BotProfile): String = if (bot.isDefault) "" else bot.name

    /** The agent a row's badge names, or null for none (see the class note). */
    fun badgeFor(room: RoomProfile, pick: String?): String? =
        if (pick != null) null else agentOf(room).takeIf { it != HOME }
}
