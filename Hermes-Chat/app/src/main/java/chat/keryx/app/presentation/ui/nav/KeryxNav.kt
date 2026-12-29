package chat.keryx.app.presentation.ui.nav

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.layout.onGloballyPositioned
import chat.keryx.app.presentation.ui.components.containerReveal
import chat.keryx.app.presentation.ui.components.revealScrim
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import chat.keryx.app.presentation.ui.components.keryxLightSweep
import chat.keryx.app.presentation.ui.components.rememberSweepProgress
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/**
 * Keryx's navigation spine (2.0 "The Dream Rebuild", Phase 1).
 *
 * The chat is the app's permanent floor; everything else — Archive, Missions, Gateway, Workshop —
 * is a *place* pushed onto a real back stack above it. This ~200-line owned layer replaces the
 * scattered `remember { mutableStateOf(false) }` booleans and their full-screen Dialogs, and it
 * exists instead of Navigation Compose for one reason: the back gesture. [KeryxNavHost] renders
 * each place with a progress-driven transition that the predictive-back gesture *scrubs* — the
 * page follows the finger, springs home if released early, and sinks away on commit. Owning the
 * whole path from gesture to pixels is what makes the app feel liquid; a library host would own
 * the middle of it.
 *
 * Deep links ride the same types: every destination has a stable [KeryxDest.route] string that
 * intents (assistant doorway, widgets, notifications) can name and [KeryxDest.fromRoute] can
 * resolve, and the stack survives process recreation by saving those routes.
 */
sealed interface KeryxDest {
    /** Stable name used for state saving and deep links. Never rename casually. */
    val route: String

    data object Archive : KeryxDest { override val route = "archive" }
    data object Missions : KeryxDest { override val route = "missions" }

    /** Sessions grouped by workspace — the gateway's native projects. Direct door only. */
    data object Projects : KeryxDest { override val route = "projects" }

    /** Git review and shipping over the direct door — gated on the gateway's `git` capability. */
    data object Shipyard : KeryxDest { override val route = "shipyard" }

    /** Scheduled work, read: the arrivals rail and one card per job (was the hub's Runs tab). */
    data object Runs : KeryxDest { override val route = "runs" }

    /** Bot Mode (2.8): the roster of profiles, each one tap from its forever-chat. Direct door only. */
    data object Bots : KeryxDest { override val route = "bots" }

    /** Crew (3.2): every helper out right now, by the chat that sent it; pause, stop. */
    data object Crew : KeryxDest { override val route = "crew" }

    /** The machine (2.10): status on the landing, then spokes — controls, jobs, sessions,
     *  skills, tools. Was two doors, Gateway and Workshop, from 2.5 to 2.9. */
    data object Gateway : KeryxDest { override val route = "gateway" }

    data object Settings : KeryxDest { override val route = "settings" }

    /** Tap-In (2.16 moved it here from its own Dialog window): the turn in flight, full screen,
     *  with the nav's predictive back and an arrival that grows out of the working cloud. */
    data object TapIn : KeryxDest { override val route = "tapin" }

    /**
     * A page the agent wrote, open in the viewer (2.13). The first place on the stack that
     * carries arguments, so its route is a query string: `artifact?path=…&name=…&room=…&event=…`,
     * every value URL-encoded. [path] is the file on the gateway host (the direct door reads it
     * over REST); [roomId] + [eventId] name the media message whose bytes already came through
     * the transport (either door), and win when both are present. A restored stack rebuilds the
     * same viewer from the same route, which is the whole reason the arguments ride in it.
     */
    data class Artifact(
        val path: String?,
        val name: String,
        val roomId: String? = null,
        val eventId: String? = null,
    ) : KeryxDest {
        override val route: String
            get() = buildString {
                append(ARTIFACT_ROUTE).append('?')
                append("path=").append(enc(path.orEmpty()))
                append("&name=").append(enc(name))
                append("&room=").append(enc(roomId.orEmpty()))
                append("&event=").append(enc(eventId.orEmpty()))
            }

        companion object {
            internal fun parse(route: String): Artifact? {
                if (!route.startsWith("$ARTIFACT_ROUTE?")) return null
                val q = route.substringAfter('?').split('&').mapNotNull { kv ->
                    val k = kv.substringBefore('=')
                    val v = kv.substringAfter('=', "")
                    if (k.isBlank()) null else k to dec(v)
                }.toMap()
                val path = q["path"].orEmpty().ifBlank { null }
                val room = q["room"].orEmpty().ifBlank { null }
                val event = q["event"].orEmpty().ifBlank { null }
                if (path == null && (room == null || event == null)) return null
                val name = q["name"].orEmpty().ifBlank { path?.substringAfterLast('/') ?: "artifact" }
                return Artifact(path = path, name = name, roomId = room, eventId = event)
            }
        }
    }

    /** A group chat (2.18): a hosted room of bots, by room id; [name] titles it until it loads. */
    data class Group(val roomId: String, val name: String) : KeryxDest {
        override val route: String
            get() = "$GROUP_ROUTE?room=${enc(roomId)}&name=${enc(name)}"

        companion object {
            internal fun parse(route: String): Group? {
                if (!route.startsWith("$GROUP_ROUTE?")) return null
                val q = route.substringAfter('?').split('&').associate { kv -> kv.substringBefore('=') to dec(kv.substringAfter('=', "")) }
                val room = q["room"].orEmpty().ifBlank { return null }
                return Group(room, q["name"].orEmpty().ifBlank { "Group chat" })
            }
        }
    }

    companion object {
        private val all = listOf(Archive, Missions, Projects, Shipyard, Runs, Bots, Crew, Gateway, Settings, TapIn)

        /**
         * Legacy route names that must keep resolving. A saved back stack written by 2.4 — or an
         * intent someone pinned — still says "hub"; it lands on the Gateway, which is where the
         * panels you were most likely looking at now live. Entries here are never removed.
         */
        private val aliases = mapOf("hub" to Gateway, "workshop" to Gateway)

        fun fromRoute(route: String): KeryxDest? =
            all.firstOrNull { it.route == route } ?: aliases[route] ?: Artifact.parse(route) ?: Group.parse(route)
    }
}

private const val ARTIFACT_ROUTE = "artifact"
private const val GROUP_ROUTE = "group"
private fun enc(v: String): String = java.net.URLEncoder.encode(v, "UTF-8")
private fun dec(v: String): String = runCatching { java.net.URLDecoder.decode(v, "UTF-8") }.getOrDefault(v)

/**
 * The back stack. [open] brings an already-open place to the front instead of stacking twins.
 *
 * 3.0 continuity: a place that hands you to the chat floor (a bot's chat, a card's session, a
 * run) no longer simply vanishes. [stepAside] lowers the whole stack to the floor and keeps it as
 * the [trail]; the floor shows the way back, and back at the floor walks it ([returnBack]). The
 * places themselves keep what they were showing through [KeryxNavHost]'s saved-state holder, so
 * the way back lands on the same card, tab and scroll. Choosing another chat on purpose ends the
 * trail ([forgetTrail]).
 */
@Stable
class KeryxNavState internal constructor(initial: List<KeryxDest>, trail: List<KeryxDest> = emptyList()) {
    internal val stack = mutableStateListOf<KeryxDest>().apply { addAll(initial) }

    /** The places a [stepAside] lowered, bottom first. Empty = no way back to offer. */
    internal val trail = mutableStateListOf<KeryxDest>().apply { addAll(trail) }

    /** The chat the [trail] handed over is on the floor: the next chat picked is another one.
     *  A restored trail's chat is already open (a cold restore is not a pick). */
    private var handedChatShown = trail.isNotEmpty()

    /** Nothing layered over the floor — the chat is the screen. */
    val atFloor: Boolean get() = stack.isEmpty()

    /** The place on top, or null at the floor. */
    val top: KeryxDest? get() = stack.lastOrNull()

    val current: KeryxDest? get() = stack.lastOrNull()

    /** Where the floor's way back leads (the top of the [trail]), or null when there is none. */
    val returnTarget: KeryxDest? get() = if (stack.isEmpty()) trail.lastOrNull() else null

    fun open(dest: KeryxDest) {
        // Reopening a place the trail holds is taking the way back by another door.
        if (stack.isEmpty() && dest in trail) {
            returnBack()
            if (stack.lastOrNull() == dest) return
        }
        if (stack.lastOrNull() == dest) return
        stack.remove(dest)
        stack.add(dest)
    }

    fun back() {
        if (stack.isNotEmpty()) stack.removeAt(stack.lastIndex)
    }

    /** Straight to the chat floor — the assist gesture's landing. The trail survives it. */
    fun home() {
        stack.clear()
    }

    /** A place handed the user to the chat floor: lower every place, remembered as the trail. */
    fun stepAside() {
        if (stack.isEmpty()) return
        trail.clear()
        trail.addAll(stack)
        stack.clear()
        handedChatShown = false
    }

    /**
     * A chat was put on the floor (any door: the drawer, a notification, a new chat, the cron
     * chat's "continue"). The first one after a [stepAside] is the chat the place handed over;
     * any later one is somewhere else, and the way back belongs to the chat it was laid for.
     */
    fun chatPicked() {
        if (trail.isEmpty()) return
        if (handedChatShown) forgetTrail() else handedChatShown = true
    }

    /** Back along the trail: every place it holds rises again, as it was. */
    fun returnBack() {
        if (trail.isEmpty()) return
        val places = trail.toList()
        trail.clear()
        places.forEach { stack.remove(it); stack.add(it) }
    }

    /** Another chat was chosen on purpose: the way back no longer means anything. */
    fun forgetTrail() {
        trail.clear()
    }
}

/** Separates the stack from the trail in the saved route list. Never a route character. */
private const val TRAIL_MARK = "\u0000trail"

@Composable
fun rememberKeryxNav(): KeryxNavState = rememberSaveable(
    saver = listSaver(
        save = { it.stack.map(KeryxDest::route) + TRAIL_MARK + it.trail.map(KeryxDest::route) },
        restore = { saved ->
            val cut = saved.indexOf(TRAIL_MARK)
            val stack = if (cut < 0) saved else saved.subList(0, cut)
            val trail = if (cut < 0) emptyList() else saved.subList(cut + 1, saved.size)
            KeryxNavState(stack.mapNotNull(KeryxDest::fromRoute), trail.mapNotNull(KeryxDest::fromRoute))
        },
    ),
) { KeryxNavState(emptyList()) }

/** One place on screen: its destination plus the 0..1 arrival it's currently at. */
private class NavLayer(
    val dest: KeryxDest,
    /** The host's width when this place opened (0 = not laid out yet). [from] is in the window
     *  of that moment: a turn of the phone (the activity keeps itself) moves everything. */
    val openedWidth: Int,
) {
    val progress = Animatable(0f)
    var exiting by mutableStateOf(false)

    /** The thing that was pressed to open this place (window coordinates), or null when no
     *  finger opened it. Kept for the layer's life, so back folds the place into it (3.1). */
    val from: androidx.compose.ui.geometry.Rect? = chat.keryx.app.presentation.ui.components.KeryxPress.pressedBounds()
}

private object NavMotion {
    /** Arrival and gesture-release settle; departure. Both from the app's motion vocabulary. */
    val settle = chat.keryx.app.presentation.ui.components.KeryxMotion.settle
    val leave = chat.keryx.app.presentation.ui.components.KeryxMotion.leave

    /** How far a fully backed-out gesture scrubs arrival down before commit finishes it. */
    const val GESTURE_FLOOR = 0.45f
}

/**
 * Renders [root] (the chat floor) with every destination on [nav]'s stack layered above it.
 * Layers arrive by rising out of the void (fade + lift + settle) and leave by sinking back;
 * the system back gesture scrubs the top layer's arrival live.
 */
@Composable
fun KeryxNavHost(
    nav: KeryxNavState,
    modifier: Modifier = Modifier,
    /** Where a place grows out of (2.16): bounds in the host's coordinates, read as it arrives
     *  and leaves. Null = the usual rise out of the void. Tap-In grows out of the working cloud. */
    originOf: (KeryxDest) -> androidx.compose.ui.geometry.Rect? = { null },
    root: @Composable () -> Unit,
    content: @Composable (KeryxDest) -> Unit,
) {
    val layers = remember { mutableStateListOf<NavLayer>() }
    // The host's width, to tell whether a place's press origin still means anything (see NavLayer).
    // Width, not size: the keyboard changes the height without moving what was pressed sideways.
    var hostWidth by remember { mutableIntStateOf(0) }
    // 3.0 continuity: what each place was showing (its tab, open card, search, scroll) is kept
    // here by route when the place leaves, and handed back when it opens again. Only the saved
    // values stay: the place's composition is released as before, so a closed place costs no
    // memory beyond its few remembered values.
    val saved = androidx.compose.runtime.saveable.rememberSaveableStateHolder()

    // Mirror the stack into layers: new destinations get an entering layer, vanished ones flip
    // to exiting (their layer stays until the departure animation lands), survivors reorder to
    // match stack z-order. Exiting layers sort to the top — they leave *over* what remains.
    val stackNow = nav.stack.toList()
    LaunchedEffect(stackNow) {
        stackNow.forEach { dest ->
            if (layers.none { it.dest == dest && !it.exiting }) {
                // Called back mid-departure: the same layer turns round and rises again. Two
                // layers of one place would also be two owners of its saved state.
                val leaving = layers.firstOrNull { it.dest == dest && it.exiting }
                if (leaving != null) leaving.exiting = false else layers.add(NavLayer(dest, hostWidth))
            }
        }
        layers.forEach { layer ->
            if (!layer.exiting && stackNow.none { it == layer.dest }) layer.exiting = true
        }
        layers.sortBy { layer ->
            if (layer.exiting) Int.MAX_VALUE else stackNow.indexOf(layer.dest)
        }
    }

    // Registered BEFORE the layers compose, so any BackHandler *inside* a place (a viewer, an
    // unsaved-edits guard) is registered later and wins the dispatch.
    val haptics = chat.keryx.app.presentation.ui.components.LocalKeryxHaptics.current
    val top = layers.lastOrNull { !it.exiting }
    PredictiveBackHandler(enabled = top != null) { events ->
        val layer = top ?: return@PredictiveBackHandler
        try {
            events.collect { event ->
                layer.progress.snapTo(1f - (1f - NavMotion.GESTURE_FLOOR) * event.progress)
            }
            // One light tick as the place lets go — the gesture's full stop (2.0 haptic grammar).
            haptics.commit()
            nav.back() // the exit animation picks up from wherever the finger left off
        } catch (e: CancellationException) {
            // The handler's own job is cancelled with the gesture, so the settle back must run
            // outside it: in the cancelled coroutine animateTo throws at once and the place
            // stays half-closed.
            withContext(NonCancellable) { layer.progress.animateTo(1f, NavMotion.settle) }
        }
    }

    val liftPx = with(LocalDensity.current) { 28.dp.toPx() }
    // The host's own place in the window, to turn a pressed thing's bounds into layer coordinates.
    val hostAt = remember { floatArrayOf(0f, 0f) }
    val hostOffset = remember { { androidx.compose.ui.geometry.Offset(hostAt[0], hostAt[1]) } }
    val surface = androidx.compose.material3.MaterialTheme.colorScheme.background
    val revealCorner = with(LocalDensity.current) { 18.dp.toPx() }
    // Reduced motion (Battery Saver, the system's remove-animations) keeps the old arrival.
    val reducedMotion by chat.keryx.app.presentation.ui.components.rememberReducedMotion()
    val sweepAccent = androidx.compose.material3.MaterialTheme.colorScheme.primary
    val sweepAccent2 = androidx.compose.material3.MaterialTheme.colorScheme.tertiary
    val sweepCore = chat.keryx.app.presentation.ui.components.keryxSweepCore()
    Box(
        modifier
            .fillMaxSize()
            .onGloballyPositioned { val p = it.positionInWindow(); hostAt[0] = p.x; hostAt[1] = p.y; hostWidth = it.size.width },
    ) {
        root()
        layers.forEach { layer ->
            key(layer) {
                // Turned since it opened: the pressed thing is somewhere else now, so the place
                // leaves the plain way instead of folding into a stale rectangle.
                val from = layer.from?.takeIf { layer.openedWidth == 0 || layer.openedWidth == hostWidth }
                val reveal = !reducedMotion && from != null && originOf(layer.dest) == null
                LaunchedEffect(layer.exiting) {
                    if (!layer.exiting) {
                        if (reveal && layer.progress.value == 0f) {
                            // Start the clock after the place's first frames: composing a whole
                            // place is the heaviest frame of the open, and a timed animation that
                            // starts under it jumps its first stretch (the lag on arrival).
                            androidx.compose.runtime.withFrameNanos { }
                            androidx.compose.runtime.withFrameNanos { }
                        }
                        layer.progress.animateTo(1f, if (reveal) chat.keryx.app.presentation.ui.components.RevealMotion.open else NavMotion.settle)
                    } else {
                        layer.progress.animateTo(0f, if (reveal) chat.keryx.app.presentation.ui.components.RevealMotion.close else NavMotion.leave)
                        layers.remove(layer)
                    }
                }
                // The floor dims a little as the place comes forward: a layer rising, not a shape stretching.
                if (reveal && from != null) Box(Modifier.fillMaxSize().revealScrim { layer.progress.value })
                Box(
                    if (reveal && from != null) Modifier
                        .fillMaxSize()
                        // 3.1: the place opens out of the thing that was pressed, and back folds
                        // it into that thing. No light sweep or blur on this path: the container
                        // edge IS the motion, and both cost a full-screen pass every frame.
                        .containerReveal({ layer.progress.value }, from, hostOffset, surface, revealCorner)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = {},
                        )
                    else Modifier
                        .fillMaxSize()
                        // Before graphicsLayer on purpose: inside the layer the sweep would be
                        // blurred and alpha-faded along with the arriving page — the light must
                        // ride OVER the transition, not drown in it.
                        .keryxLightSweep(
                            sweepAccent,
                            sweepAccent2,
                            core = sweepCore,
                            progress = rememberSweepProgress { layer.progress.value },
                        )
                        .graphicsLayer {
                            val p = layer.progress.value
                            val origin = originOf(layer.dest)?.takeIf { size.width > 0f && size.height > 0f }
                            if (origin != null) {
                                // The settle spring overshoots past 1, and a corner radius below
                                // zero throws (2.16.0 crashed opening Tap-In): clamp first.
                                val g = p.coerceIn(0f, 1f)
                                // Grows out of (and, on back, folds into) the thing it came from:
                                // scaled from that thing's size about its centre, clipped round.
                                val sx = (origin.width / size.width).coerceIn(0.05f, 1f)
                                val sy = (origin.height / size.height).coerceIn(0.03f, 1f)
                                alpha = (0.35f + 0.65f * g).coerceIn(0f, 1f) * (if (g < 0.02f) g * 50f else 1f)
                                scaleX = sx + (1f - sx) * g
                                scaleY = sy + (1f - sy) * g
                                transformOrigin = androidx.compose.ui.graphics.TransformOrigin(
                                    (origin.center.x / size.width).coerceIn(0f, 1f),
                                    (origin.center.y / size.height).coerceIn(0f, 1f),
                                )
                                clip = true
                                shape = androidx.compose.foundation.shape.RoundedCornerShape(((1f - g) * 48f).dp)
                                return@graphicsLayer
                            }
                            alpha = p
                            translationY = (1f - p) * liftPx
                            val depth = 0.985f + 0.015f * p
                            scaleX = depth
                            scaleY = depth
                            // Mid-transition the place is still *of the void*: unfocused, rising
                            // into clarity (or sinking out of it). RenderEffect needs Android 12.
                            renderEffect = if (android.os.Build.VERSION.SDK_INT >= 31 && p < 0.999f) {
                                val blurPx = ((1f - p) * 14.dp.toPx()).coerceAtLeast(0.05f)
                                androidx.compose.ui.graphics.BlurEffect(
                                    blurPx, blurPx, androidx.compose.ui.graphics.TileMode.Decal,
                                )
                            } else null
                        }
                        // The chat floor stays composed underneath; a place mid-arrival must
                        // not let stray taps fall through to the composer below it.
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = {},
                        ),
                ) { saved.SaveableStateProvider(layer.dest.route) { content(layer.dest) } }
            }
        }
    }
}
