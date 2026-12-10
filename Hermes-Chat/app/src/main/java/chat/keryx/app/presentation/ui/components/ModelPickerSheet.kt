package chat.keryx.app.presentation.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import chat.keryx.app.data.remote.HermesStreamClient
import chat.keryx.core.model.ModelCatalog
import chat.keryx.core.model.ModelChoice
import chat.keryx.core.model.ModelPicker
import chat.keryx.core.model.ModelPricing
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import chat.keryx.app.R
import kotlinx.coroutines.launch

/**
 * The model picker (2.8.1): a sheet, not a dropdown. The plan is [ModelPicker.plan] — pure and
 * tested — so this file only draws it: the live brain as a card up top, a search field, a rail
 * of section chips that jump the list, then the sections: Recent, then where-it-runs (this
 * machine → cloud logins → aggregators split by lab → virtual routes), each lab's featured few
 * shown and its tail folded behind "N more". The Spire machine roster keeps its own section at
 * the foot ("Machines"): swapping the brain under the gateway is a different verb from routing
 * a session, and the two must never look like one list.
 *
 * 3.1: with [agents] the sheet has two tabs, Agent | Model, and opens on Model as it always did.
 * They are kept apart on purpose: a model is changed in place, for this chat; an agent is not
 * (a Hermes session belongs to one profile for life), so picking another agent starts a new chat
 * with it and leaves this one as it is. The Agent tab says so in one line above the list.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModelPickerSheet(
    catalog: ModelCatalog?,
    loading: Boolean,
    recents: List<String>,
    brains: HermesStreamClient.Brains?,
    onDismiss: () -> Unit,
    /** The pick, and whether it is for every session (`--global`) rather than this one. */
    onPick: (ModelChoice, Boolean) -> Unit,
    onBrainPick: (String) -> Unit,
    onRefresh: () -> Unit,
    /** The Agent tab; null, or a single agent, keeps the sheet the model picker alone. */
    agents: AgentChoice? = null,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val haptics = LocalKeryxHaptics.current
    val scope = rememberCoroutineScope()
    var query by rememberSaveable { mutableStateOf("") }
    // Which folds are open, as one saveable string (a Set has no default saver).
    var expandedKeys by rememberSaveable { mutableStateOf("") }
    val expanded = remember(expandedKeys) { expandedKeys.split(KEY_SEP).filter { it.isNotEmpty() }.toSet() }
    // Scope of a pick, as the reasoning menu has it: this session (the default) or every session
    // (--global, config.yaml). Off on every open, so one scratch pick never rewrites the default.
    var everySession by rememberSaveable { mutableStateOf(false) }
    fun toggle(key: String) {
        expandedKeys = (if (key in expanded) expanded - key else expanded + key).joinToString(KEY_SEP.toString())
    }

    val plan = remember(catalog, recents, query, expanded) { ModelPicker.plan(catalog, recents, query, expanded) }
    val roster = brains?.brains.orEmpty()

    // The list is flat rows with stable keys so folds animate open (animateItem) rather than pop.
    val rows = remember(plan, roster, query) { buildRows(plan, roster, query.isNotBlank()) }
    val listState = rememberLazyListState()
    // The rail follows the list: the chip lit is the section the top row belongs to.
    val sectionAtTop by remember(rows) {
        derivedStateOf { rows.getOrNull(listState.firstVisibleItemIndex)?.section }
    }

    fun pick(m: ModelChoice) {
        haptics.commit()
        onPick(m, everySession)
        onDismiss()
    }

    val tabbed = agents != null && agents.bots.size > 1
    var tab by rememberSaveable { mutableStateOf(TAB_MODEL) }
    KeryxSheet(onDismiss = onDismiss, title = stringResource(R.string.settings_brain_model), sheetState = sheetState) {
        if (tabbed) {
            KeryxSegmented(
                options = listOf(TAB_AGENT to stringResource(R.string.chat_agent), TAB_MODEL to stringResource(R.string.settings_brain_model)),
                selected = tab,
                onSelect = { haptics.press(); tab = it },
                modifier = Modifier.padding(horizontal = 16.dp).padding(top = 2.dp, bottom = 4.dp),
            )
        }
        if (tabbed && tab == TAB_AGENT) {
            AgentTab(agents!!) { bot -> haptics.commit(); onDismiss(); agents.onNewChat(bot) }
            return@KeryxSheet
        }
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            Spacer(Modifier.height(KeryxSpacing.s))
            CurrentBrainCard(plan.current, catalog, loading, onRefresh)
            Spacer(Modifier.height(KeryxSpacing.s))
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                singleLine = true,
                placeholder = { Text(stringResource(R.string.settings_model_search_hint), fontSize = KeryxType.body) },
                leadingIcon = { Icon(KeryxGlyphs.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
                trailingIcon = {
                    AnimatedVisibility(query.isNotEmpty(), enter = keryxPop(), exit = keryxVanish()) {
                        IconButton(onClick = { query = "" }) {
                            Icon(KeryxGlyphs.Close, contentDescription = stringResource(R.string.settings_clear), modifier = Modifier.size(16.dp))
                        }
                    }
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                shape = RoundedCornerShape(KeryxRadius.field),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.6f),
                    unfocusedBorderColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f),
                ),
                textStyle = TextStyle(textDirection = androidx.compose.ui.text.style.TextDirection.Content, fontSize = KeryxType.bodyLarge),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(4.dp))
            ScopeRow(everySession) { everySession = it }
            Spacer(Modifier.height(4.dp))
            // Section rail: one chip per section, in list order; tap = jump.
            val sections = remember(rows) { rows.mapNotNull { it.section }.distinct() }
            AnimatedVisibility(sections.size > 1, enter = keryxReveal(), exit = keryxConceal()) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(KeryxSpacing.s), contentPadding = PaddingValues(vertical = 2.dp)) {
                    items(sections, key = { it.key }) { sec ->
                        SectionChip(
                            title = sec.title,
                            kind = sec.kind,
                            lit = sec.key == sectionAtTop?.key,
                            onClick = {
                                val at = rows.indexOfFirst { it is PickerRow.Head && it.section.key == sec.key }
                                if (at >= 0) scope.launch { listState.animateScrollToItem(at) }
                            },
                        )
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
        }
        val reducedRows by rememberReducedMotion()
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxWidth().heightIn(max = 520.dp),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 28.dp),
        ) {
            if (rows.isEmpty()) item(key = "empty") {
                Text(
                    when {
                        loading && catalog == null -> stringResource(R.string.settings_model_reading_catalog)
                        query.isNotBlank() -> stringResource(R.string.settings_model_no_match, query.trim())
                        else -> stringResource(R.string.settings_model_no_routes)
                    },
                    fontSize = KeryxType.body, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = KeryxSpacing.l),
                )
            }
            items(rows, key = { it.key }, contentType = { it::class }) { row ->
                // Rows make room on KeryxMotion.glide as a search narrows them or a lab unfolds.
                Box(keryxItem(reducedRows)) {
                    when (row) {
                        is PickerRow.Head -> SectionHead(row.section)
                        is PickerRow.Lab -> LabHead(row.title)
                        is PickerRow.Model -> ModelRow(
                            m = row.choice, current = plan.current == row.choice,
                            kind = row.section.kind, onClick = { pick(row.choice) },
                        )
                        is PickerRow.Fold -> FoldRow(row.count) { toggle(row.groupKey) }
                        is PickerRow.MachinesHead -> SectionHead(
                            ModelPicker.Section("machines", stringResource(R.string.settings_model_machines), stringResource(R.string.settings_model_machines_blurb), null, null, emptyList()),
                        )
                        is PickerRow.Machine -> MachineRow(row.entry, active = row.entry.name == brains?.active) {
                            haptics.commit(); onBrainPick(row.entry.name); onDismiss()
                        }
                    }
                }
            }
        }
    }
}

private const val KEY_SEP = '\u001F'
private const val TAB_AGENT = "agent"
private const val TAB_MODEL = "model"

/**
 * What the Agent tab needs (3.1): the agents a chat can start as ([AgentLens.startable]), the
 * one this chat runs as ("" = the default profile, [AgentLens.keyOf]'s key), each agent's face
 * (drawn by the caller, which holds the avatars), and the new chat itself.
 */
class AgentChoice(
    val bots: List<chat.keryx.core.model.BotProfile>,
    val current: String,
    val face: @Composable (chat.keryx.core.model.BotProfile) -> Unit,
    val onNewChat: (chat.keryx.core.model.BotProfile) -> Unit,
)

/** The Agent tab: one line on what a pick does, then this chat's agent, then the others. */
@Composable
private fun AgentTab(agents: AgentChoice, onNewChat: (chat.keryx.core.model.BotProfile) -> Unit) {
    val here = agents.bots.firstOrNull { chat.keryx.core.model.AgentLens.keyOf(it) == agents.current }
    val others = agents.bots.filter { it !== here }
    LazyColumn(
        modifier = Modifier.fillMaxWidth().heightIn(max = 520.dp),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = KeryxSpacing.s, bottom = 28.dp),
    ) {
        item(key = "blurb") {
            Text(
                stringResource(R.string.chat_agent_tab_blurb),
                fontSize = KeryxType.caption,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = KeryxSpacing.s),
            )
        }
        here?.let { bot -> item(key = "here") { AgentRow(bot, agents.face, here = true, onClick = null) } }
        items(others, key = { "agent/${it.name}" }) { bot ->
            AgentRow(bot, agents.face, here = false) { onNewChat(bot) }
        }
    }
}

@Composable
private fun AgentRow(
    bot: chat.keryx.core.model.BotProfile,
    face: @Composable (chat.keryx.core.model.BotProfile) -> Unit,
    here: Boolean,
    onClick: (() -> Unit)?,
) {
    val light = botLightFor(bot.name, bot.label, bot.isDefault)
    val shape = RoundedCornerShape(KeryxRadius.card)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = KeryxSpacing.xs)
            .clip(shape)
            .background(if (here) light.accent.copy(alpha = 0.12f) else Color.Transparent)
            .border(1.dp, if (here) light.accent.copy(alpha = 0.6f) else Color.Transparent, shape)
            .let { m -> if (onClick != null) m.clickable(onClick = onClick) else m }
            .heightIn(min = 52.dp)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        face(bot)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                bot.label,
                fontSize = KeryxType.body,
                fontWeight = if (here) FontWeight.SemiBold else FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (bot.description.isNotBlank()) Text(
                bot.description,
                fontSize = KeryxType.micro,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(8.dp))
        Text(
            if (here) stringResource(R.string.chat_agent_this_chat) else stringResource(R.string.chat_agent_new_chat) + " →",
            fontSize = KeryxType.micro,
            fontFamily = FontFamily.Monospace,
            color = if (here) keryxAccentInk(light.accent) else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
    }
}

// ---- rows ---------------------------------------------------------------------------------------

private sealed interface PickerRow {
    val key: String
    val section: ModelPicker.Section?

    data class Head(override val section: ModelPicker.Section) : PickerRow { override val key = "head/${section.key}" }
    data class Lab(override val section: ModelPicker.Section, val groupKey: String, val title: String) : PickerRow { override val key = "lab/$groupKey" }
    data class Model(override val section: ModelPicker.Section, val choice: ModelChoice) : PickerRow {
        override val key = "m/${section.key}/${choice.provider}|${choice.name}"
    }
    data class Fold(override val section: ModelPicker.Section, val groupKey: String, val count: Int) : PickerRow { override val key = "fold/$groupKey" }
    data object MachinesHead : PickerRow { override val key = "head/machines"; override val section: ModelPicker.Section? = null }
    data class Machine(val entry: HermesStreamClient.BrainEntry) : PickerRow {
        override val key = "machine/${entry.name}"; override val section: ModelPicker.Section? = null
    }
}

private fun buildRows(plan: ModelPicker.Plan, roster: List<HermesStreamClient.BrainEntry>, searching: Boolean): List<PickerRow> {
    val out = ArrayList<PickerRow>()
    for (sec in plan.sections) {
        out += PickerRow.Head(sec)
        for (g in sec.groups) {
            g.title?.let { out += PickerRow.Lab(sec, g.key, it) }
            for (m in g.shown) out += PickerRow.Model(sec, m)
            if (g.folded > 0) out += PickerRow.Fold(sec, g.key, g.folded)
        }
    }
    // Machines never match a model search: they are not models.
    if (roster.isNotEmpty() && !searching) {
        out += PickerRow.MachinesHead
        for (b in roster) out += PickerRow.Machine(b)
    }
    return out
}

// ---- pieces -------------------------------------------------------------------------------------

/** The kind's colour: where a model runs, as one dot the eye can sort by. */
@Composable
private fun kindTint(kind: ModelPicker.Kind?): Color = when (kind) {
    ModelPicker.Kind.LOCAL -> KeryxStatus.good
    ModelPicker.Kind.CLOUD -> MaterialTheme.colorScheme.primary
    ModelPicker.Kind.AGGREGATOR -> MaterialTheme.colorScheme.tertiary
    ModelPicker.Kind.VIRTUAL -> KeryxStatus.idle
    null -> MaterialTheme.colorScheme.onSurfaceVariant
}

@androidx.annotation.StringRes
private fun kindWord(kind: ModelPicker.Kind?): Int? = when (kind) {
    ModelPicker.Kind.LOCAL -> R.string.settings_model_kind_local
    ModelPicker.Kind.CLOUD -> R.string.settings_model_kind_cloud
    ModelPicker.Kind.AGGREGATOR -> R.string.settings_model_kind_aggregator
    ModelPicker.Kind.VIRTUAL -> R.string.settings_model_kind_virtual
    null -> null
}

@Composable
private fun CurrentBrainCard(current: ModelChoice?, catalog: ModelCatalog?, loading: Boolean, onRefresh: () -> Unit) {
    val meta = MaterialTheme.colorScheme.onSurfaceVariant
    val provider = catalog?.usable?.firstOrNull { p -> current != null && p.slug == current.provider }
    val kind = provider?.let(ModelPicker::kindOf)
    KeryxCard(breathing = loading) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = KeryxSpacing.l, end = 4.dp, top = KeryxSpacing.s, bottom = KeryxSpacing.s)) {
            Box(Modifier.size(9.dp).clip(CircleShape).background(kindTint(kind).copy(alpha = breathingAlpha(active = current != null, low = 0.5f))))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.settings_model_now).uppercase(), fontSize = KeryxType.micro, letterSpacing = 2.sp, color = MaterialTheme.colorScheme.primary)
                // The name slides up when the brain changes — the card answers the pick.
                AnimatedContent(
                    targetState = current?.shortName ?: catalog?.model?.ifBlank { null } ?: stringResource(R.string.settings_model_none),
                    transitionSpec = {
                        (fadeIn(KeryxMotion.settle) + slideInVertically(KeryxMotion.settleInt) { it / 2 })
                            .togetherWith(fadeOut(KeryxMotion.leave) + slideOutVertically(KeryxMotion.leaveInt) { -it / 2 })
                    },
                    label = "currentModel",
                ) { name ->
                    Text(
                        name, fontSize = KeryxType.title, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                val line = listOfNotNull(
                    provider?.name,
                    kindWord(kind)?.let { stringResource(it) },
                    current?.lab?.takeIf { it.isNotEmpty() }?.let(ModelPicker::labName),
                ).joinToString(" · ")
                if (line.isNotBlank()) Text(line, fontSize = KeryxType.micro, color = meta, maxLines = 1, overflow = TextOverflow.Ellipsis)
                current?.let { MetaLine(it, muted = meta) }
            }
            // Refresh turns while the catalog is being read.
            //
            // It used to be `animateFloatAsState(if (loading) 360f else 0f)`: ONE spring through
            // 360°, then a dead-still glyph for however long the read actually took — and when
            // the answer landed it unwound 360 → 0, spinning BACKWARDS to say "done". A slow
            // gateway showed a frozen icon where the only sign of life was supposed to be. It is
            // a real loop now, and — because this is information, not ornament — under reduced
            // motion the glyph stops but takes the accent, so "busy" is still a thing you can see.
            val reduced by rememberReducedMotion()
            val spin = if (loading && !reduced) {
                rememberInfiniteTransition(label = "catalogSpin").animateFloat(
                    initialValue = 0f,
                    targetValue = 360f,
                    animationSpec = infiniteRepeatable(tween(1100, easing = LinearEasing)),
                    label = "catalogSpinAngle",
                ).value
            } else 0f
            IconButton(onClick = onRefresh, enabled = !loading) {
                Icon(
                    KeryxGlyphs.Refresh,
                    contentDescription = if (loading) stringResource(R.string.settings_model_reading_catalog_cd) else stringResource(R.string.settings_model_reread_catalog),
                    tint = if (loading) MaterialTheme.colorScheme.primary else meta,
                    modifier = Modifier.size(18.dp).graphicsLayer { rotationZ = spin },
                )
            }
        }
    }
}

/** "This session only" / "Every session" — the subtitle says who else a global pick moves. */
@Composable
private fun ScopeRow(everySession: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(KeryxRadius.field))
            .keryxPressable(onClick = { onChange(!everySession) })
            .padding(start = 4.dp, top = 2.dp, bottom = 2.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                if (everySession) stringResource(R.string.settings_model_scope_every) else stringResource(R.string.settings_model_scope_this),
                fontSize = KeryxType.body, fontWeight = FontWeight.Medium,
                color = if (everySession) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            )
            Text(
                if (everySession) stringResource(R.string.settings_model_scope_every_sub)
                else stringResource(R.string.settings_model_scope_this_sub),
                fontSize = KeryxType.micro, color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
            )
        }
        androidx.compose.material3.Switch(checked = everySession, onCheckedChange = onChange)
    }
}

@Composable
private fun SectionChip(title: String, kind: ModelPicker.Kind?, lit: Boolean, onClick: () -> Unit) {
    val tint = kindTint(kind)
    val fill by animateColorAsState(
        if (lit) tint.copy(alpha = 0.16f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
        label = "chipFill",
    )
    val edge by animateColorAsState(
        if (lit) tint.copy(alpha = 0.55f) else MaterialTheme.colorScheme.outline.copy(alpha = 0.25f),
        label = "chipEdge",
    )
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .clip(RoundedCornerShape(KeryxRadius.chip))
            .background(fill)
            .border(1.dp, edge, RoundedCornerShape(KeryxRadius.chip))
            .keryxPressable(onClick = onClick)
            .padding(horizontal = KeryxSpacing.m, vertical = KeryxSpacing.s),
    ) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(tint))
        Spacer(Modifier.width(KeryxSpacing.s))
        Text(
            title, fontSize = KeryxType.micro, letterSpacing = 0.4.sp,
            color = if (lit) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
    }
}

@Composable
private fun SectionHead(section: ModelPicker.Section) {
    Column(Modifier.padding(top = KeryxSpacing.l, bottom = 4.dp)) {
        KeryxSectionHeader(
            section.title,
            dotColor = section.kind?.let { kindTint(it) },
            count = section.count.takeIf { it > 0 && section.kind != null },
        )
        if (section.subtitle.isNotBlank()) Text(
            section.subtitle, fontSize = KeryxType.micro, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = if (section.kind != null) 16.dp else 0.dp, top = 1.dp),
        )
    }
}

@Composable
private fun LabHead(title: String) {
    Text(
        title, fontSize = KeryxType.micro, letterSpacing = 1.2.sp, fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 16.dp, top = 8.dp, bottom = 2.dp),
    )
}

@Composable
private fun ModelRow(m: ModelChoice, current: Boolean, kind: ModelPicker.Kind?, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(KeryxRadius.field)
    val fill by animateColorAsState(
        if (current) MaterialTheme.colorScheme.primary.copy(alpha = 0.12f) else Color.Transparent,
        label = "rowFill",
    )
    val enabled = !m.unavailable
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 1.dp)
            .clip(shape)
            .background(fill)
            .keryxPressScale(source)
            .clickable(interactionSource = source, indication = ripple(), enabled = enabled && !current, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .graphicsLayer { alpha = if (enabled) 1f else 0.45f },
    ) {
        Box(
            Modifier.size(7.dp).clip(CircleShape).background(
                if (current) MaterialTheme.colorScheme.primary.copy(alpha = breathingAlpha(active = true, low = 0.45f))
                else kindTint(kind).copy(alpha = 0.35f),
            ),
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                m.shortName, fontSize = KeryxType.body, fontFamily = FontFamily.Monospace,
                fontWeight = if (current) FontWeight.SemiBold else FontWeight.Normal,
                color = if (current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            MetaLine(m, muted = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (m.featured) Icon(
            KeryxGlyphs.Star, contentDescription = stringResource(R.string.settings_model_featured), tint = MaterialTheme.colorScheme.tertiary.copy(alpha = 0.8f),
            modifier = Modifier.size(12.dp),
        )
        // The current mark arrives as itself when a pick lands, and leaves the same way.
        AnimatedVisibility(current, enter = keryxPop(), exit = keryxVanish()) {
            Row {
                Spacer(Modifier.width(8.dp))
                Icon(KeryxGlyphs.Check, contentDescription = stringResource(R.string.settings_model_current), tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(14.dp))
            }
        }
    }
}

/** Tags and price on one quiet line: `fast · thinks · $3 / $15 · free · −30%`. */
@Composable
private fun MetaLine(m: ModelChoice, muted: Color) {
    val parts = ArrayList<Pair<String, Color?>>()
    if (m.fast) parts += stringResource(R.string.settings_model_tag_fast) to null
    if (m.reasoning) parts += stringResource(R.string.settings_model_tag_thinks) to null
    if (m.canDisableReasoning == false) parts += stringResource(R.string.settings_model_tag_always_thinks) to null
    m.pricing?.let { p ->
        when {
            p.free -> parts += stringResource(R.string.settings_model_tag_free) to KeryxStatus.good
            p.input.isNotBlank() || p.output.isNotBlank() ->
                parts += "${ModelPricing.compact(p.input)} / ${ModelPricing.compact(p.output)}" to null
        }
        p.discountPercent?.takeIf { it > 0 && !p.free }?.let { parts += "−$it%" to KeryxStatus.good }
    }
    if (m.unavailable) parts += stringResource(R.string.settings_model_tag_paid) to KeryxStatus.warn
    if (parts.isEmpty()) return
    Row(verticalAlignment = Alignment.CenterVertically) {
        parts.forEachIndexed { i, (text, tint) ->
            if (i > 0) Text(" · ", fontSize = KeryxType.micro, color = muted.copy(alpha = 0.6f), fontFamily = FontFamily.Monospace)
            Text(text, fontSize = KeryxType.micro, color = tint ?: muted, fontFamily = FontFamily.Monospace, maxLines = 1)
        }
    }
}

@Composable
private fun FoldRow(count: Int, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(KeryxRadius.field))
            .keryxPressable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = KeryxSpacing.s),
    ) {
        Spacer(Modifier.width(19.dp)) // feel: lines the words up with the model names (7 dp dot + 12 dp gap)
        Text(
            pluralStringResource(R.plurals.settings_model_more, count, count), fontSize = KeryxType.caption, color = MaterialTheme.colorScheme.primary.copy(alpha = 0.85f),
            fontFamily = FontFamily.Monospace,
        )
        Spacer(Modifier.width(KeryxSpacing.s))
        Icon(
            KeryxGlyphs.ChevronDown, contentDescription = null, tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.7f),
            modifier = Modifier.size(12.dp),
        )
    }
}

@Composable
private fun MachineRow(b: HermesStreamClient.BrainEntry, active: Boolean, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 1.dp)
            .clip(RoundedCornerShape(KeryxRadius.field))
            .background(if (active) MaterialTheme.colorScheme.primary.copy(alpha = 0.12f) else Color.Transparent)
            .keryxPressScale(source)
            .clickable(interactionSource = source, indication = ripple(), enabled = !active, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Box(
            Modifier.size(7.dp).clip(CircleShape).background(
                if (active) KeryxStatus.good.copy(alpha = breathingAlpha(active = true, low = 0.45f)) else KeryxStatus.idle.copy(alpha = 0.5f),
            ),
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                b.name, fontSize = KeryxType.body, fontFamily = FontFamily.Monospace,
                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            )
            if (b.description.isNotBlank()) Text(
                b.description, fontSize = KeryxType.micro, color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        AnimatedVisibility(active, enter = keryxPop(), exit = keryxVanish()) {
            Icon(KeryxGlyphs.Check, contentDescription = stringResource(R.string.settings_model_serving), tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(14.dp))
        }
    }
}
