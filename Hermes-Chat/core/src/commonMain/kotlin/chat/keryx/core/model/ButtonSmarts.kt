package chat.keryx.core.model

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * What the agent works out about a button besides its script (3.2, "layer 1"): what it acts on
 * ([target]), a line icon ([icon]), and, when the action has a natural opposite and a cheap way
 * to tell, a [Toggle]: the button then reads as what a tap WILL do ("Wake office-pc" while it
 * is asleep), from the latest known state. The agent fills all of it in when it writes the
 * button; nobody types it.
 *
 * It lives on the gateway with the button, in one comment line at the head of the button's own
 * script ([ActionButtons.scriptBody] / [ActionButtons.metaOf]), so a reinstall (or another
 * phone) reads it back. A button without that line is a plain one-way button acting on
 * "Other". Pure Kotlin (KMP rule).
 */
data class ButtonMeta(
    val target: String? = null,
    val icon: ButtonIcon? = null,
    /** One sentence of what a tap does, for the lists. */
    val summary: String = "",
    val toggle: Toggle? = null,
) {
    /**
     * A two-state button. [check] is the file name (in the profile's `scripts/`) of the cheap
     * script that only reports the state; it runs as its own hidden job.
     */
    data class Toggle(
        val states: List<String>,
        val labels: Map<String, String>,
        val icons: Map<String, ButtonIcon> = emptyMap(),
        /** How the check tells, in a few words ("by a ping"). */
        val how: String = "",
        val check: String = "",
    ) {
        /** What a tap does while the target is in [state]; null for a state it doesn't know. */
        fun labelFor(state: String?): String? = state?.let { labels[it] }
        fun iconFor(state: String?): ButtonIcon? = state?.let { icons[it] }
        /** The other state: where a tap in [state] leaves it. */
        fun opposite(state: String): String? = states.firstOrNull { it != state }
    }
}

/** The small fixed set of line icons a button can wear. Keryx draws each one itself. */
enum class ButtonIcon(val key: String) {
    MOON("moon"), SUN("sun"), POWER("power"), RESTART("restart"), LIGHT("light"), LOCK("lock"),
    UNLOCK("unlock"), PLAY("play"), STOP("stop"), DOWNLOAD("download"), UPLOAD("upload"),
    BROOM("broom"), GAUGE("gauge"), TERMINAL("terminal");

    companion object {
        val KEYS: List<String> get() = entries.map { it.key }

        fun of(key: String?): ButtonIcon? {
            val k = key?.trim()?.lowercase() ?: return null
            return entries.firstOrNull { it.key == k }
        }

        private val GUESSES: List<Pair<Regex, ButtonIcon>> = listOf(
            Regex("""\b(sleep|hibernate|suspend|bedtime|night)\b""") to MOON,
            Regex("""\b(wake|morning)\b""") to SUN,
            Regex("""\b(restart|reboot|reload|redeploy)\b""") to RESTART,
            Regex("""\b(light|lights|lamp|bulb)\b""") to LIGHT,
            Regex("""\bunlock\b""") to UNLOCK,
            Regex("""\block\b""") to LOCK,
            Regex("""\b(stop|pause|halt)\b""") to STOP,
            Regex("""\b(start|play|resume|run)\b""") to PLAY,
            Regex("""\b(download|pull|fetch|sync)\b""") to DOWNLOAD,
            Regex("""\b(upload|push|backup|back up)\b""") to UPLOAD,
            Regex("""\b(clean|cleanup|clear|prune|tidy)\b""") to BROOM,
            Regex("""\b(status|check|usage|temp|temperature|load|disk|gpu|health)\b""") to GAUGE,
            Regex("""\b(shut|shutdown|power|off|on)\b""") to POWER,
        )

        /** The agent's pick, else one from the button's name, else the terminal. */
        fun pick(chosen: ButtonIcon?, label: String): ButtonIcon {
            if (chosen != null) return chosen
            val l = label.lowercase()
            return GUESSES.firstOrNull { it.first.containsMatchIn(l) }?.second ?: TERMINAL
        }
    }
}

/** Reading and showing a toggle button's state. */
object ButtonStates {
    /** A state older than this is checked again when the ring, More or the drawer opens. */
    const val STALE_MS = 3 * 60_000L

    /** One state reading: which state, and when it was true. */
    data class Known(val state: String, val atMs: Long)

    fun stale(known: Known?, nowMs: Long): Boolean = known == null || nowMs - known.atMs > STALE_MS

    private val NEGATION = Regex("""(?:\bnot|n't|\bno longer|\bnever)\s+$""")

    /**
     * Which of [states] a printed line says: the whole line when it is just the word (a check
     * prints "asleep"), else the one state word in it ("office-pc is asleep"). Null when it
     * names none, both, or only says what it is NOT ("not running").
     */
    fun read(line: String, states: List<String>): String? {
        val t = line.trim().lowercase().trimEnd('.', '!')
        if (t.isEmpty()) return null
        states.firstOrNull { it.lowercase() == t }?.let { return it }
        val hits = states.filter { s ->
            Regex("""(?<![\w-])${Regex.escape(s.lowercase())}(?![\w-])""").findAll(t).any { m ->
                !NEGATION.containsMatchIn(t.substring(0, m.range.first))
            }
        }
        return hits.singleOrNull()
    }

    /** What the button reads as now: what a tap will do in the known state, else its name. */
    fun faceLabel(name: String, toggle: ButtonMeta.Toggle?, known: Known?): String =
        toggle?.labelFor(known?.state) ?: name

    /** How old a reading is, for "asleep · 2 h ago": [unit] and how many of it. */
    enum class AgeUnit { NOW, MINUTES, HOURS, DAYS }
    data class Age(val unit: AgeUnit, val n: Long)

    fun age(atMs: Long, nowMs: Long): Age {
        val d = (nowMs - atMs).coerceAtLeast(0L)
        val min = d / 60_000L
        return when {
            min < 1 -> Age(AgeUnit.NOW, 0)
            min < 60 -> Age(AgeUnit.MINUTES, min)
            min < 48 * 60 -> Age(AgeUnit.HOURS, min / 60)
            else -> Age(AgeUnit.DAYS, min / (24 * 60))
        }
    }
}

/**
 * Which buttons sit on the mascot's ring (at most [MAX]): the ones you keep there first, in the
 * order you put them, then the ones you used most lately. A tap count decays by half every
 * [HALF_LIFE_MS], so last month's favourite gives way to this week's. The counts are this
 * phone's own convenience, never sent anywhere.
 */
object RingRank {
    const val MAX = 5
    const val HALF_LIFE_MS = 7 * 24 * 3_600_000L

    /** A decayed tap count as of [atMs]. */
    data class Use(val score: Double, val atMs: Long)

    fun decayed(use: Use?, nowMs: Long): Double {
        if (use == null) return 0.0
        val dt = (nowMs - use.atMs).coerceAtLeast(0L).toDouble()
        return use.score * exp(-ln(2.0) * dt / HALF_LIFE_MS)
    }

    /** One more tap at [nowMs]. */
    fun bump(use: Use?, nowMs: Long): Use = Use(decayed(use, nowMs) + 1.0, nowMs)

    /**
     * The ring's buttons from [ids] (the buttons there are, oldest first): pinned ones (in
     * [pinned] order) first, then by recent use; a tie keeps the oldest first. Pins of buttons
     * that are gone are passed over.
     */
    fun pick(ids: List<String>, pinned: List<String>, uses: Map<String, Use>, nowMs: Long, max: Int = MAX): List<String> {
        val here = ids.toSet()
        val pins = pinned.filter { it in here }.distinct()
        val rest = ids.filterNot { it in pins }
            .withIndex()
            .sortedWith(compareByDescending<IndexedValue<String>> { decayed(uses[it.value], nowMs) }.thenBy { it.index })
            .map { it.value }
        return (pins + rest).take(max)
    }
}

/** Buttons filed under what they act on, for the More sheet; and its search. */
object ButtonGroups {
    data class Group<T>(
        /** As the agent first wrote it; null = no target ("Other"). */
        val target: String?,
        val items: List<T>,
    )

    /**
     * Grouped by target (letter case and spaces don't split a group), groups A to Z with the
     * buttons that act on nothing named last; inside a group, the order given.
     */
    fun <T> group(items: List<T>, targetOf: (T) -> String?): List<Group<T>> {
        val byKey = LinkedHashMap<String?, MutableList<T>>()
        val names = HashMap<String?, String?>()
        for (it in items) {
            val raw = targetOf(it)?.replace(Regex("""\s+"""), " ")?.trim()?.ifEmpty { null }
            val key = raw?.lowercase()
            byKey.getOrPut(key) { mutableListOf() }.add(it)
            if (key !in names) names[key] = raw
        }
        return byKey.entries
            .sortedWith(compareBy<Map.Entry<String?, MutableList<T>>> { it.key == null }.thenBy { it.key.orEmpty() })
            .map { Group(names[it.key], it.value) }
    }

    /** Every word of [query] is in one of [fields] (names, target), any case. Blank matches all. */
    fun matches(query: String, fields: List<String?>): Boolean {
        val words = query.lowercase().split(Regex("""\s+""")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return true
        val hay = fields.filterNotNull().map { it.lowercase() }
        return words.all { w -> hay.any { w in it } }
    }
}

/**
 * Where things sit on the mascot's ring: coins along a half circle above the face, left to
 * right, centred over the face, and "More" after a small gap. Angles are in degrees, counter-clockwise from 3 o'clock
 * (180 = straight left, 90 = straight up), so y grows UP here; the screen flips it.
 */
object RingGeometry {
    /** One coin every [STEP]; the whole fan, More included, is centred straight up. */
    const val STEP = 26f
    /** The gap before More reads as a gap, not as one more coin. */
    const val MORE_GAP = 40f
    /** How far from a slot's angle the finger may point and still aim it. */
    const val AIM_SLACK = 18f
    /** Closer to the face than this (in radii) aims nothing: the way to let go of nothing. */
    const val DEAD_ZONE = 0.42f
    /** Below the face's centre by more than this (in radii) aims nothing. */
    const val BELOW = 0.2f

    /** The angles of [coins] coins and then More (the last one). */
    fun slots(coins: Int): List<Float> {
        val n = coins.coerceIn(0, RingRank.MAX)
        if (n == 0) return listOf(90f)
        val first = 90f + (STEP * (n - 1) + MORE_GAP) / 2f
        val coinAngles = (0 until n).map { first - STEP * it }
        return coinAngles + (coinAngles.last() - MORE_GAP)
    }

    /** A slot's centre as (x, y) from the face's centre, screen axes (y down), for [radius]. */
    fun point(angleDeg: Float, radius: Float): Pair<Float, Float> {
        val a = angleDeg * PI / 180.0
        return (kotlin.math.cos(a) * radius).toFloat() to (-kotlin.math.sin(a) * radius).toFloat()
    }

    /**
     * The slot the finger at ([dx], [dy]) from the face's centre (screen axes) points at, or
     * null: too close to the face, below it, or between slots.
     */
    fun aim(dx: Float, dy: Float, radius: Float, slots: List<Float>): Int? {
        if (radius <= 0f || slots.isEmpty()) return null
        val dist = sqrt(dx * dx + dy * dy)
        if (dist < radius * DEAD_ZONE) return null
        if (dy > radius * BELOW) return null
        var angle = (atan2(-dy, dx) * 180.0 / PI).toFloat()
        // Just below straight left reads as straight left (the first coin sits there).
        if (angle < -90f) angle += 360f
        var best: Int? = null
        var bestDiff = Float.MAX_VALUE
        slots.forEachIndexed { i, s ->
            val d = abs(angle - s)
            if (d < bestDiff) { bestDiff = d; best = i }
        }
        return if (bestDiff <= AIM_SLACK) best else null
    }
}

/**
 * The aimed coin's wax seal: a circle with a slightly melted edge. The edge is [points] radii
 * (fractions of the seal's radius) around the circle from 3 o'clock, fixed for a [seed], so a
 * seal keeps its own shape every time it is pressed instead of shimmering.
 */
object WaxSeal {
    const val POINTS = 18
    const val MIN = 0.9f
    const val MAX = 1.04f

    fun edge(seed: Int, points: Int = POINTS): List<Float> {
        val rnd = Random(seed * 7919 + 17)
        val raw = List(points) { MIN + (MAX - MIN) * rnd.nextFloat() }
        // One pass of smoothing: wax runs, it doesn't spike.
        return raw.indices.map { i ->
            val a = raw[(i - 1 + points) % points]
            val b = raw[i]
            val c = raw[(i + 1) % points]
            (a + 2 * b + c) / 4f
        }
    }
}
