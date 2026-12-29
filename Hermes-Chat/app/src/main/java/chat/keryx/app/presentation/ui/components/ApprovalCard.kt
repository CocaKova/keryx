package chat.keryx.app.presentation.ui.components

import androidx.compose.ui.res.stringResource
import chat.keryx.app.R
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import chat.keryx.core.model.ApprovalKind
import chat.keryx.core.model.ApprovalRequest
import chat.keryx.core.model.BlockingKind
import chat.keryx.core.model.BlockingRequest

/**
 * A pending tool approval, surfaced above the composer: the agent is stopped mid-turn
 * waiting for a human verdict, so this is the loudest thing on screen — a warn border,
 * the (pre-redacted) command in a mono box, one button per gateway-offered choice.
 * Deny reads destructive; everything else stays quiet.
 *
 * Merge dowry (absorption plan §5): it exists because the direct wire carries the event,
 * not because The Gate came back — no movement is built around this card.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ApprovalCard(
    approval: ApprovalRequest,
    /** The choice, and for a denied folder or site card the person's reason (null when none). */
    onChoice: (choice: String, reason: String?) -> Unit,
) {
    val warn = KeryxStatus.warn
    val haptics = LocalKeryxHaptics.current
    var chosen by remember(approval) { mutableStateOf<String?>(null) }
    // A folder or site card (Hermes 1.0) can say why it was denied: the first Deny opens a one-line
    // field, the second sends (with or without words in it).
    var denying by remember(approval) { mutableStateOf(false) }
    var reason by remember(approval) { mutableStateOf("") }
    ForgetChoice(chosen) { chosen = null }
    AskArrival(approval) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(KeryxRadius.chip))
            .background(MaterialTheme.colorScheme.surface.copy(alpha = AskCardFloor.ALPHA))
            .background(warn.copy(alpha = 0.07f))
            .border(1.dp, warn.copy(alpha = 0.45f), RoundedCornerShape(KeryxRadius.chip))
            // Scrolls inside the height ChatScreen leaves it, like the question card below: a
            // long command must not push its own top (or the buttons) out of reach (11-05).
            .verticalScroll(remember(approval) { ScrollState(0) })
            .padding(12.dp),
    ) {
        // The agent has stopped and is waiting on a person: under TalkBack that has to be SAID
        // the moment the card lands, not found by swiping (2.16). Assertive: it interrupts, as
        // the card's place on screen does. The buttons below stay their own stops.
        Column(Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Assertive }) {
        // Pressed like the accent: warn clears AA on bare paper but read 4.47:1 on this card's
        // own warn wash (3.0 accessibility pass).
        KeryxSectionHeader(
            when (approval.kind) {
                ApprovalKind.ACCESS -> stringResource(R.string.h1_approval_access)
                ApprovalKind.NETWORK -> stringResource(R.string.h1_approval_network)
                ApprovalKind.COMMAND -> stringResource(R.string.chat_approval_needed)
            },
            color = keryxAccentInk(warn),
        )
        // What a folder or site card asks, in plain words, then the thing itself.
        if (approval.kind != ApprovalKind.COMMAND) {
            Spacer(Modifier.height(KeryxSpacing.s))
            Text(
                when (approval.kind) {
                    ApprovalKind.ACCESS -> if (approval.access == "read") stringResource(R.string.h1_approval_access_read)
                    else stringResource(R.string.h1_approval_access_read_write)
                    else -> stringResource(R.string.h1_approval_network_body)
                },
                fontSize = KeryxType.body,
                lineHeight = 18.sp,
                color = MaterialTheme.colorScheme.onSurface,
            )
            val siteName = approval.label
            if (approval.kind == ApprovalKind.NETWORK && siteName != null && siteName != approval.host) {
                Spacer(Modifier.height(KeryxSpacing.s))
                Text(siteName, fontSize = KeryxType.body, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
            }
            val target = if (approval.kind == ApprovalKind.ACCESS) approval.path else approval.host
            if (target != null) {
                Spacer(Modifier.height(KeryxSpacing.s))
                ApprovalMono(target)
            }
            approval.risk?.let { risk ->
                Spacer(Modifier.height(KeryxSpacing.s))
                Text(risk, fontSize = KeryxType.caption, lineHeight = 16.sp, color = keryxAccentInk(warn))
            }
        }
        if (approval.description.isNotBlank()) {
            Spacer(Modifier.height(KeryxSpacing.s))
            Text(
                approval.description,
                fontSize = KeryxType.body,
                lineHeight = 18.sp,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
        }
        if (approval.kind == ApprovalKind.COMMAND && approval.command.isNotBlank()) {
            Spacer(Modifier.height(8.dp))
            ApprovalMono(approval.command)
        }
        androidx.compose.animation.AnimatedVisibility(visible = denying, enter = keryxReveal(), exit = keryxConceal()) {
            OutlinedTextField(
                value = reason,
                onValueChange = { reason = it.replace('\n', ' ') },
                singleLine = true,
                textStyle = TextStyle(textDirection = androidx.compose.ui.text.style.TextDirection.Content, fontSize = KeryxType.body),
                shape = RoundedCornerShape(KeryxRadius.field),
                placeholder = { Text(stringResource(R.string.h1_approval_reason_hint), fontSize = KeryxType.body) },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = {
                    if (chosen == null) { chosen = "deny"; haptics.commit(); onChoice("deny", reason) }
                }),
                modifier = Modifier.fillMaxWidth().padding(top = KeryxSpacing.m),
            )
        }
        Spacer(Modifier.height(KeryxSpacing.m))
        // Wrapped, like the clarify choices: in one Row, large text pushed Deny off the card's
        // edge and broke "Always" a syllable a line (200% font, 3.0 accessibility pass). Deny is
        // the one choice that must always be reachable.
        FlowRow {
            approval.choices.forEach { choice ->
                val (label, color) = when (choice) {
                    "once" -> stringResource(R.string.chat_approval_once) to MaterialTheme.colorScheme.onSurface
                    "session" -> stringResource(R.string.chat_approval_session) to MaterialTheme.colorScheme.onSurface
                    "always" -> stringResource(R.string.chat_approval_always) to MaterialTheme.colorScheme.onSurface
                    "deny" -> stringResource(R.string.chat_approval_deny) to MaterialTheme.colorScheme.error
                    else -> choice to MaterialTheme.colorScheme.onSurface
                }
                ApprovalButton(
                    label, color, modifier = Modifier.padding(end = 8.dp, bottom = 8.dp),
                    stamped = chosen == choice,
                    receded = chosen != null && chosen != choice,
                ) {
                    // One answer per card: the others recede while the gateway takes it, and a
                    // second tap in that hold would send a second, contradicting answer.
                    if (chosen != null) {
                        // already answered
                    } else if (choice == "deny" && approval.takesReason && !denying) {
                        haptics.press(); denying = true
                    } else {
                        chosen = choice
                        haptics.commit()
                        onChoice(choice, if (choice == "deny" && approval.takesReason) reason else null)
                    }
                }
            }
        }
    }
    }
}

/** The command, folder or site an approval is about, in the card's mono box. */
@Composable
private fun ApprovalMono(text: String) {
    Text(
        text,
        fontSize = KeryxType.caption,
        fontFamily = FontFamily.Monospace,
        lineHeight = 16.sp,
        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.85f),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(KeryxRadius.chip))
            .background(MaterialTheme.colorScheme.onBackground.copy(alpha = 0.06f))
            .padding(horizontal = KeryxSpacing.m, vertical = KeryxSpacing.s),
    )
}

/**
 * The moment the agent needs the person (3.2): an ask arrives with a little more presence than
 * anything else on the page, popping in as itself inside the reveal that makes room for it. Once
 * per [key]. Under reduced motion it is simply there. No tick here: the chat's turn haptics
 * already buzz once when the agent starts waiting, and a tick per composition also fired on every
 * room switch back to a waiting chat.
 */
@Composable
private fun AskArrival(key: Any, content: @Composable () -> Unit) {
    val reduced by rememberReducedMotion()
    val shown = remember(key) { MutableTransitionState(false).apply { targetState = true } }
    AnimatedVisibility(
        visibleState = shown,
        enter = if (reduced) EnterTransition.None else keryxPop(),
        exit = ExitTransition.None,
        label = "askArrival",
    ) { content() }
}

/**
 * A chosen answer is stamped and the others recede while the gateway takes it. If the card is
 * still up a moment later (the answer failed, or expired), the choices come back as they were.
 */
@Composable
private fun ForgetChoice(chosen: String?, forget: () -> Unit) {
    LaunchedEffect(chosen) {
        if (chosen != null) {
            kotlinx.coroutines.delay(CHOICE_HOLD_MS)
            forget()
        }
    }
}

private const val CHOICE_HOLD_MS = 2_400L

/** The stamp key for the free-text Send, which no gateway choice can collide with. */
private const val SENT = "\u0000send"


/**
 * The agent has stopped mid-turn and is waiting on a person: a clarify question, the host's
 * sudo password, or a credential a skill wants stored. Sibling of [ApprovalCard] and just as
 * loud, because ignoring it doesn't cancel anything — it just runs the gateway's clock down.
 *
 * The three kinds differ only in shape. Clarify offers the gateway's choices as taps plus a
 * free-text field; sudo and secret are single masked fields whose value is sent and then
 * dropped — never logged, never toasted, never kept in a draft.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BlockingRequestCard(
    request: BlockingRequest,
    onAnswer: (String) -> Unit,
) {
    val accent = MaterialTheme.colorScheme.primary
    val onSurface = MaterialTheme.colorScheme.onSurface
    val haptics = LocalKeryxHaptics.current
    // Keyed on the request AND the question: a batch walks several questions under one request
    // id, and the second must never inherit the first one's typing.
    var typed by remember(request.requestId, request.questionId) { mutableStateOf("") }
    var chosen by remember(request.requestId, request.questionId) { mutableStateOf<String?>(null) }
    ForgetChoice(chosen) { chosen = null }

    AskArrival(request.requestId to request.questionId) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(KeryxRadius.chip))
            .background(MaterialTheme.colorScheme.surface.copy(alpha = AskCardFloor.ALPHA))
            .background(accent.copy(alpha = 0.06f))
            .border(1.dp, accent.copy(alpha = 0.40f), RoundedCornerShape(KeryxRadius.chip))
            // The whole card scrolls inside whatever height the screen leaves it: a long question
            // with long choices had its top cut off with no way to reach it (11-05, device). One
            // scroll for the whole card, not just the question, so the field and Send/Skip stay
            // reachable at any height, font scale or keyboard state. Starts at the top, so the
            // question is what shows first. The caller gives it a bounded height (ChatScreen
            // weights it in the composer column); nothing above it scrolls vertically.
            .verticalScroll(remember(request.requestId, request.questionId) { ScrollState(0) })
            .padding(12.dp),
    ) {
        // Same as the approval: said aloud the moment it lands (2.16).
        Column(Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Assertive }) {
        KeryxSectionHeader(
            when (request.kind) {
                // A batch is walked one question at a time; say where in it this one sits.
                BlockingKind.CLARIFY ->
                    if (request.total > 1) stringResource(R.string.chat_asking_batch, request.ordinal, request.total)
                    else stringResource(R.string.chat_asking)
                BlockingKind.SUDO -> stringResource(R.string.chat_sudo_needed)
                BlockingKind.SECRET -> stringResource(R.string.chat_credential_needed)
            },
            // The only explicit accent left on a section header in the app; the default is
            // already the ink form, so this was the one that stayed at 3.26:1 on paper.
            color = keryxAccentInk(accent),
        )
        if (request.prompt.isNotBlank()) {
            Spacer(Modifier.height(KeryxSpacing.s))
            // The sudo prompt is the transport's own English, fixed; say it in the app's language.
            val promptShown = if (request.kind == BlockingKind.SUDO) stringResource(R.string.p2_sudo_prompt) else request.prompt
            Text(promptShown, fontSize = KeryxType.body, lineHeight = 18.sp, color = onSurface)
        }
        if (request.kind == BlockingKind.SUDO && request.command.isNotBlank()) {
            // The password is only half the question: WHAT it's for. Shown whole, in the same
            // mono box as the approval card, inside the spoken block so TalkBack reads it too.
            Spacer(Modifier.height(8.dp))
            Text(
                request.command,
                fontSize = KeryxType.caption,
                fontFamily = FontFamily.Monospace,
                lineHeight = 16.sp,
                color = onSurface.copy(alpha = 0.85f),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(KeryxRadius.chip))
                    .background(MaterialTheme.colorScheme.onBackground.copy(alpha = 0.06f))
                    .padding(horizontal = KeryxSpacing.m, vertical = KeryxSpacing.s),
            )
        }
        }
        if (request.envVar.isNotBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(
                // Say where it lands: this is stored on the gateway, not just used once.
                stringResource(R.string.chat_stored_as, request.envVar),
                fontSize = KeryxType.micro,
                fontFamily = FontFamily.Monospace,
                color = onSurface.copy(alpha = 0.6f),
            )
        }

        if (request.kind == BlockingKind.CLARIFY && request.choices.isNotEmpty()) {
            Spacer(Modifier.height(KeryxSpacing.m))
            // Wrapped rather than a Row: gateway choices are whole phrases, not chips.
            FlowRow {
                request.choices.forEach { choice ->
                    ApprovalButton(
                        label = choice,
                        color = onSurface,
                        modifier = Modifier.padding(end = 8.dp, bottom = 8.dp),
                        stamped = chosen == choice,
                        receded = chosen != null && chosen != choice,
                    ) { if (chosen == null) { chosen = choice; haptics.commit(); onAnswer(choice) } }
                }
            }
            if (request.multiSelect) {
                Text(
                    stringResource(R.string.chat_multi_answers),
                    fontSize = KeryxType.micro,
                    color = onSurface.copy(alpha = 0.55f),
                )
            }
        }

        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = typed,
            onValueChange = { typed = it },
            singleLine = true,
            textStyle = TextStyle(textDirection = androidx.compose.ui.text.style.TextDirection.Content, fontSize = KeryxType.body),
            shape = RoundedCornerShape(KeryxRadius.field),
            placeholder = {
                Text(
                    when (request.kind) {
                        BlockingKind.CLARIFY -> stringResource(R.string.chat_your_answer)
                        BlockingKind.SUDO -> stringResource(R.string.chat_password)
                        BlockingKind.SECRET -> stringResource(R.string.chat_value)
                    },
                    fontSize = KeryxType.body,
                )
            },
            visualTransformation =
                if (request.kind.isSecret) PasswordVisualTransformation() else VisualTransformation.None,
            keyboardOptions = KeyboardOptions(
                keyboardType = if (request.kind.isSecret) KeyboardType.Password else KeyboardType.Text,
                imeAction = ImeAction.Send,
                // A password field must never feed the keyboard's learning dictionary.
                autoCorrectEnabled = !request.kind.isSecret,
            ),
            keyboardActions = KeyboardActions(onSend = { onAnswer(typed) }),
            modifier = Modifier.fillMaxWidth(),
        )

        Spacer(Modifier.height(8.dp))
        Row {
            // Send was painted live whatever the field held — full accent, full border — while
            // `clickable(enabled = typed.isNotBlank())` quietly swallowed the tap. A button that
            // looks pressable and does nothing is worse than no button: it reads as the app
            // being broken. It now dims with its own state.
            ApprovalButton(
                label = stringResource(R.string.chat_send),
                color = keryxAccentInk(accent),
                enabled = typed.isNotBlank(),
                stamped = chosen == SENT,
            ) { if (chosen == null) { chosen = SENT; haptics.commit(); onAnswer(typed) } }
            Spacer(Modifier.width(8.dp))
            // Blank IS the answer the gateway reads as "skipped" — it releases the tool
            // with an empty result rather than leaving the turn parked on the timeout.
            ApprovalButton(label = stringResource(R.string.chat_skip), color = onSurface, weight = FontWeight.Normal) {
                if (chosen == null) { chosen = "\u0000skip"; onAnswer("") }
            }
        }
    }
    }
}

/**
 * The card's one button.
 *
 * Four families of these lived inline — approval choices, clarify choices, Send, Skip — each
 * with its own copy of a 6dp corner and `padding(vertical = 7.dp)`, which round a 12.5sp cap is
 * a **28.6dp** target. This card is the loudest thing on the screen precisely because the agent
 * has stopped and is waiting on a person, and "Always" sat 8dp from "Deny" at 28dp tall. One
 * button, 44dp, on the [KeryxRadius.chip] corner the rest of the app's chips use, with the
 * press-scale 2.8.1 gave every other pressable surface.
 */
@Composable
private fun ApprovalButton(
    label: String,
    color: androidx.compose.ui.graphics.Color,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    weight: FontWeight = FontWeight.SemiBold,
    /** This is the answer given: it presses once like a stamp and its ink fills in. */
    stamped: Boolean = false,
    /** Another answer was given: this one steps back while the gateway takes it. */
    receded: Boolean = false,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(KeryxRadius.chip)
    val ink = if (enabled) color else color.copy(alpha = 0.38f)
    val presence = animateFloatAsState(
        targetValue = if (receded) RECEDED_ALPHA else 1f,
        animationSpec = if (receded) KeryxMotion.leave else KeryxMotion.settle,
        label = "askChoice",
    )
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .graphicsLayer { alpha = presence.value.coerceIn(0f, 1f) }
            // 48dp, a tap target's floor (3.0 accessibility pass; was 44).
            .defaultMinSize(minHeight = 48.dp)
            .clip(shape)
            .stampPress(stamped, ink, shape)
            .border(1.dp, ink.copy(alpha = if (enabled) 0.35f else 0.18f), shape)
            .keryxPressable(enabled = enabled, onClick = onClick)
            .padding(horizontal = KeryxSpacing.l, vertical = KeryxSpacing.s),
    ) {
        Text(label, fontSize = KeryxType.body, fontWeight = weight, color = ink)
    }
}

/** How far the answers not given step back: still legible, plainly not the one chosen. */
private const val RECEDED_ALPHA = 0.3f

/**
 * The floor under the approval and question cards (3.0). They stand over the foot of the
 * transcript, above the composer, and were a bare 6-7% tint: the newest bubble's words read
 * straight through "Approval needed" (10-16, caught taking screenshots). Solid, like the
 * composer's floor, so nothing passing under them shows.
 */
object AskCardFloor {
    const val ALPHA = 1f
}
