package chat.keryx.app.presentation.ui.components

import androidx.compose.ui.graphics.luminance
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Pets
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Translate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import chat.keryx.app.presentation.ChatViewModel
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import chat.keryx.app.R
import kotlin.math.atan2

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    viewModel: ChatViewModel,
    currentAccentColor: Color,
    onAccentColorChanged: (Color) -> Unit,
    currentAccentColor2: Color,
    onAccentColor2Changed: (Color) -> Unit,
    currentUserId: String?,
    matrixUrl: String,
    onMatrixUrlChanged: (String) -> Unit,
    agentMatrixId: String,
    onAgentMatrixIdChanged: (String) -> Unit,
    matrixToken: String,
    onMatrixTokenChanged: (String) -> Unit,
    allowInsecure: Boolean,
    onAllowInsecureChanged: (Boolean) -> Unit,
    gatewayUrl: String,
    onGatewayUrlChanged: (String) -> Unit,
    gatewayApiKey: String,
    onGatewayApiKeyChanged: (String) -> Unit,
    sideChannelEnabled: Boolean,
    onSideChannelEnabledChanged: (Boolean) -> Unit,
    sttUrl: String,
    onSttUrlChanged: (String) -> Unit,
    sttApiKey: String,
    onSttApiKeyChanged: (String) -> Unit,
    sttModel: String,
    onSttModelChanged: (String) -> Unit,
    ttsAutoSpeak: Boolean,
    onTtsAutoSpeakChanged: (Boolean) -> Unit,
    ttsUrl: String,
    onTtsUrlChanged: (String) -> Unit,
    ttsApiKey: String,
    onTtsApiKeyChanged: (String) -> Unit,
    ttsVoice: String,
    onTtsVoiceChanged: (String) -> Unit,
    ttsModel: String,
    onTtsModelChanged: (String) -> Unit,
    onTestLink: () -> Unit,
    showTelemetry: Boolean,
    onShowTelemetryChanged: (Boolean) -> Unit,
    missionAlertsEnabled: Boolean,
    onMissionAlertsChanged: (Boolean) -> Unit,
    pushEnabled: Boolean,
    onPushEnabledChanged: (Boolean) -> Unit,
    pushGatewayUrl: String,
    onPushGatewayUrlChanged: (String) -> Unit,
    biometricLockEnabled: Boolean,
    onBiometricLockChanged: (Boolean) -> Unit,
    e2eeEnabled: Boolean,
    onE2eeChanged: (Boolean) -> Unit,
    hapticsEnabled: Boolean,
    onHapticsChanged: (Boolean) -> Unit,
    animationStyle: String,
    onAnimationStyleChanged: (String) -> Unit,
    bubbleStyle: String,
    onBubbleStyleChanged: (String) -> Unit,
    messageTextScale: Float,
    onMessageTextScaleChanged: (Float) -> Unit,
    onResetAppearance: () -> Unit,
    onLoginRequested: (String, String, (Boolean, String?) -> Unit) -> Unit,
    onLogout: () -> Unit,
    onDismissRequest: () -> Unit,
    /** Opens the agent's place (3.2 places): a search hit for one of the agent's own settings
     *  lands there. Null keeps such a hit inside Settings, on a page of the same cards. */
    onOpenAgentPage: (() -> Unit)? = null,
) {
    // 2.0 Phase 4: Settings is a place on the nav stack, not a Dialog window — the host owns
    // its window, transition, and back gesture. The internal spoke BackHandler composes later
    // than the host's handler, so back still walks spoke → hub → out of the space.
        run {
            // Hub-and-spoke: null = the section list; a name = that section's page.
            // One long scroll of seven dense cards was the old layout — cluttered.
            var section by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
            BackHandler(enabled = section != null) { section = null }
            val direct = viewModel.transportIsDirect
            // The row to land on (2.10): from the hub's own search, or from the drawer palette
            // by way of the ViewModel. Consumed once the row has been scrolled to and lit.
            var focusId by remember { mutableStateOf<String?>(null) }
            // Where a row is opened (3.2 places): its section here, or, for one of the agent's
            // own settings, the agent's page when the host can open it.
            val openEntry: (SettingsRow, String) -> Unit = { entry, target ->
                if (target == AGENT_SECTION && onOpenAgentPage != null) {
                    AgentPageJump.target.value = entry.id
                    onOpenAgentPage()
                } else {
                    section = target
                    focusId = entry.id
                }
            }
            val jump by viewModel.settingsJump.collectAsState()
            LaunchedEffect(jump) {
                val id = jump ?: return@LaunchedEffect
                val entry = SettingsCatalog.byId(id)
                val target = entry?.section(direct)
                if (entry != null && target != null) openEntry(entry, target)
                viewModel.consumeSettingsJump()
            }
            var query by remember { mutableStateOf("") }

            // 3.0: the same header as every other place, so the way back sits in the same seat
            // and does the same thing: the arrow is up one level (a section → the list), the X
            // leaves Settings.
            // A page saved by an earlier release under a key that has since moved opens at its home.
            val page = settingsSectionHome(section)
            KeryxSpace(
                title = settingsSectionLabel(page)?.let { stringResource(it) } ?: page ?: stringResource(R.string.settings_title),
                onClose = onDismissRequest,
                standalone = false,
                onBack = if (section != null) ({ section = null }) else null,
            ) {

                // Makeover: the hub and its pages slide like places, not swap like tabs — in
                // from the right going deeper, back out to the right coming home, on the app's
                // own springs. Each page keeps its own scroll, so coming back lands where you left.
                // 3.1: a page grows out of the row you pressed and folds back into it.
                val reduced by rememberReducedMotion()
                val pages = rememberGrowPages()
                androidx.compose.animation.AnimatedContent(
                    targetState = page,
                    transitionSpec = { pages.transition(deeper = targetState != null) },
                    label = "settingsPage",
                    modifier = pages.track(Modifier),
                ) { shown ->
                val reveal = pageReveal(pages, isDeeper = shown != null, reduced = reduced, surface = MaterialTheme.colorScheme.background)
                val scrollState = rememberScrollState()
                var contentTop by remember { mutableStateOf(0f) }
                val settingsFocus = remember(focusId, scrollState) {
                    SettingsFocus(target = focusId, scroll = scrollState, contentTop = { contentTop }) { focusId = null }
                }
                // 3.2 feel: a detail page's groups arrive one after another, once; on Appearance,
                // a new theme or palette spreads over the page from what was pressed.
                val arrival = rememberPageArrival()
                // The root reveal covers the whole window; the page keeps its own only as a fallback.
                val rootInk = LocalRootInkReveal.current
                val pageInk = rememberInkReveal()
                val ink = rootInk ?: pageInk
                val pageHaptics = LocalKeryxHaptics.current
                val inkOnPage = if (shown == "Appearance" && rootInk == null) Modifier.inkReveal(pageInk, MaterialTheme.colorScheme.onSurface) else Modifier
                CompositionLocalProvider(
                    LocalSettingsFocus provides settingsFocus,
                    LocalPageArrival provides (if (shown != null) arrival else null),
                    LocalInkReveal provides (if (shown == "Appearance") ink else null),
                ) {
                Column(
                    modifier = reveal
                        .fillMaxSize()
                        .then(inkOnPage)
                        // 3.2: rows slide under the header and the bottom edge instead of being
                        // sliced by them. Applied before the scroll, so it fades the viewport.
                        .keryxEdgeFade(top = KeryxSpacing.m, bottom = KeryxSpacing.xl)
                        .verticalScroll(scrollState)
                        .onGloballyPositioned { contentTop = it.positionInRoot().y - scrollState.value }
                        .padding(horizontal = KeryxSpacing.gutter)
                ) {
                    // Gateway-backed state for the Agent and Companion sections (and their hub
                    // subtitles). Cheap to collect here — both flows are already hot for the
                    // Gateway space and the drawer mascot.
                    val caps by viewModel.hub.reasoningCaps.collectAsState()
                    val hubHealth by viewModel.hub.health.collectAsState()
                    val petInfo by viewModel.pet.petInfo.collectAsState()

                    if (shown == null) {
                        // Clear of the top fade, so the field's outline is never dimmed at rest.
                        Spacer(Modifier.height(KeryxSpacing.m))
                        // Search (2.10): every row in the app, by name or by the words you'd
                        // use for it; a hit opens its section scrolled to the row, lit for a
                        // beat. The Desktop's settings search, without the schema.
                        OutlinedTextField(
                            value = query,
                            onValueChange = { query = it },
                            placeholder = { Text(stringResource(R.string.settings_search_hint)) },
                            leadingIcon = { Icon(KeryxGlyphs.Search, contentDescription = null, modifier = Modifier.size(20.dp)) },
                            trailingIcon = if (query.isNotBlank()) {
                                { TextButton(onClick = { query = "" }) { Text(stringResource(R.string.settings_clear), fontSize = KeryxType.micro) } }
                            } else null,
                            singleLine = true,
                            shape = RoundedCornerShape(KeryxRadius.card),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        val shownTitles = SettingsRow.entries.associateWith { stringResource(it.label) }
                        val hits = remember(query, direct, shownTitles) { SettingsCatalog.search(query, direct) { shownTitles.getValue(it) } }
                        if (query.isNotBlank()) {
                            // 3.2: a hit is the same row as the hub's own, with its section's
                            // glyph, so the result list reads like a slice of the hub rather
                            // than a second kind of list.
                            if (hits.isEmpty()) Text(
                                stringResource(R.string.settings_search_none),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = KeryxType.body,
                                modifier = Modifier.padding(KeryxSpacing.l),
                            ) else KeryxHubGroup {
                                hits.forEachIndexed { i, e ->
                                    if (i > 0) KeryxHubDivider()
                                    val where = e.section(direct)
                                    KeryxHubRow(
                                        settingsSectionIcon(where),
                                        stringResource(e.label),
                                        settingsSectionLabel(where)?.let { stringResource(it) } ?: where.orEmpty(),
                                    ) { query = ""; if (where != null) openEntry(e, where) }
                                }
                            }
                        } else {
                        // 3.2 places: Settings is only the app. One row to the wire, whichever door
                        // is in use; then how the app looks, sounds and speaks up; then the rows for
                        // a bad day. Each subtitle says what is SET, not what the page is about. The
                        // agent's own settings live on its page, and the footer says so.
                        val health by viewModel.linkHealth.collectAsState()
                        KeryxHubGroup {
                            val fleet by viewModel.doors.fleet.collectAsState()
                            val where = if (direct) {
                                fleet.active?.name
                                    ?: viewModel.directGatewayUrl.ifBlank { stringResource(R.string.settings_hub_gateway_blank) }
                                        .removePrefix("https://").removePrefix("http://")
                            } else matrixUrl.removePrefix("https://").removePrefix("http://")
                            SettingsConnectionRow(
                                title = stringResource(R.string.settings_section_connection),
                                subtitle = when {
                                    !direct && where.isBlank() -> stringResource(R.string.settings_hub_connection_blank)
                                    !direct -> stringResource(R.string.place32_connection_matrix, where)
                                    sideChannelEnabled -> stringResource(R.string.settings_hub_gateway_linked, where)
                                    else -> where
                                },
                                health = health,
                                trailing = if (direct && fleet.hasChoice) fleet.size.toString() else null,
                            ) { section = "Connection" }
                        }
                        // Unlabelled groups stand a full group-gap apart (an unlabelled group pads m).
                        Spacer(Modifier.height(KeryxSpacing.m))
                        KeryxHubGroup {
                            KeryxHubRow(Icons.Default.Palette, stringResource(R.string.settings_section_appearance),
                                listOfNotNull(
                                    stringResource(R.string.settings_hub_appearance, bubbleStyle, animationStyle.removeSuffix(" Drift")),
                                    petInfo?.displayName?.takeIf { it.isNotBlank() },
                                ).joinToString(" · ")) { section = "Appearance" }
                            KeryxHubDivider()
                            KeryxHubRow(Icons.Default.Mic, stringResource(R.string.settings_section_voice),
                                listOfNotNull(
                                    if (sttUrl.isNotBlank()) stringResource(R.string.settings_hub_voice_dictation) else null,
                                    if (ttsAutoSpeak) stringResource(R.string.settings_hub_voice_autospeak) else null,
                                // No STT server = no mic, but spoken replies still work on this
                                // phone's own voice — so never just "Off".
                                ).ifEmpty { listOf(stringResource(R.string.settings_hub_voice_default)) }.joinToString(" · ")) { section = "Voice" }
                            KeryxHubDivider()
                            KeryxHubRow(Icons.Default.Notifications, stringResource(R.string.place32_notifications),
                                listOfNotNull(
                                    if (missionAlertsEnabled) stringResource(R.string.settings_row_agent_alerts) else null,
                                    if (pushEnabled && !direct) stringResource(R.string.settings_row_connection_push) else null,
                                ).ifEmpty { listOf(stringResource(R.string.place32_alerts_off)) }.joinToString(" · ")) { section = "Notifications" }
                            KeryxHubDivider()
                            KeryxHubRow(Icons.Default.PhoneAndroid, stringResource(R.string.settings_row_privacy_senses),
                                phoneContextSummary()) { section = "Phone context" }
                        }
                        Spacer(Modifier.height(KeryxSpacing.m))
                        KeryxHubGroup {
                            KeryxHubRow(Icons.Default.Lock, stringResource(R.string.place32_privacy_lock),
                                listOfNotNull(
                                    if (biometricLockEnabled) stringResource(R.string.settings_hub_lock_on) else stringResource(R.string.settings_hub_lock_off),
                                    if (e2eeEnabled && !direct) "E2EE" else null,
                                ).joinToString(" · ")) { section = "Privacy & Security" }
                            KeryxHubDivider()
                            // "The common case first": the crash log, the session sweep and the
                            // archive are for a bad day, so they wait one row away.
                            val archivedCount = if (direct) viewModel.sessions.archivedRooms.collectAsState().value.size else 0
                            KeryxHubRow(Icons.Default.Tune, stringResource(R.string.settings_login_advanced),
                                listOfNotNull(
                                    stringResource(R.string.settings_card_diagnostics),
                                    if (direct) stringResource(R.string.settings_card_pruning) else null,
                                    if (direct) stringResource(R.string.settings_card_archived) else null,
                                ).joinToString(" · "),
                                trailing = archivedCount.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.settings_hub_archived, it, it) }) { section = "Advanced" }
                            KeryxHubDivider()
                            KeryxHubRow(Icons.Default.Info, stringResource(R.string.settings_section_about),
                                "Keryx v${chat.keryx.app.BuildConfig.VERSION_NAME}" +
                                    (hubHealth.data?.version?.takeIf { it.isNotBlank() }?.let { " · hermes $it" } ?: "")) { section = "About" }
                        }
                        SettingsHomeFooter()
                        }
                    }

                    // --- Connection (3.2 places: Gateway, Connection and Hermes Link, one page) ---
                    // The page shows the controls of whichever door is in use: on the direct door
                    // the gateway registry and its switches, on Matrix the homeserver and agents;
                    // Hermes Link and the account follow on both.
                    // Direct door: no homeserver, no agent ids, no push gateway — the gateway IS
                    // the connection. What remains is where it lives (set at sign-in; changed by
                    // signing out) and the one switch that applies to it.
                    // The fleet (2.11): the Desktop's Settings → Gateways registry. One card holds
                    // every gateway the phone can reach; the row that used to say "sign out and
                    // connect again" is now "Add gateway".
                    // 3.2: each gateway is already a tinted tile of its own, so the registry stands on
                    // the page rather than in a group (no card in a card), and the switches that
                    // govern it sit in an unlabelled group just under it.
                    // config.yaml's problems (Hermes 1.0): one row when the gateway found any,
                    // nothing at all when it found none or predates the route.
                    if (shown == "Connection" && direct) ConfigIssuesRow(load = { viewModel.configIssues() })
                    if (shown == "Connection" && direct) SettingsShowcase(anchor = SettingsRow.CONNECTION_GATEWAY) {
                        KeryxSectionHeader(stringResource(R.string.settings_row_connection_gateway),
                            modifier = Modifier.padding(start = KeryxSpacing.l, bottom = KeryxSpacing.s))
                        val settingsContext = androidx.compose.ui.platform.LocalContext.current
                        GatewayRegistry(viewModel, onRelaunch = { relaunchApp(settingsContext) })
                    }
                    if (shown == "Connection" && direct) SettingsCard(null) {
                        val fleet by viewModel.doors.fleet.collectAsState()
                        if (fleet.hasChoice) {
                            SettingsSwitchRow(
                                anchor = SettingsRow.CONNECTION_FLEET_RESUME,
                                title = stringResource(R.string.settings_row_connection_fleet_resume),
                                subtitle = if (fleet.resumeLastGateway) stringResource(R.string.settings_fleet_resume_on)
                                else stringResource(R.string.settings_fleet_resume_off),
                                checked = fleet.resumeLastGateway,
                                onCheckedChange = viewModel.doors::setResumeLastGateway,
                            )
                            SettingsDivider()
                        }
                        SettingsSwitchRow(
                            anchor = SettingsRow.CONNECTION_INSECURE,
                            title = stringResource(R.string.settings_row_connection_insecure),
                            subtitle = stringResource(R.string.settings_insecure_gateways),
                            checked = allowInsecure,
                            onCheckedChange = onAllowInsecureChanged,
                        )
                    }
                    if (shown == "Connection" && !direct) SettingsCard(stringResource(R.string.settings_section_connection), anchor = SettingsRow.CONNECTION_HOMESERVER) {
                        OutlinedTextField(
                            value = matrixUrl,
                            onValueChange = onMatrixUrlChanged,
                            label = { Text(stringResource(R.string.settings_row_connection_homeserver)) },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true
                        )
                        Spacer(Modifier.height(KeryxSpacing.m))
                        OutlinedTextField(
                            value = agentMatrixId,
                            onValueChange = onAgentMatrixIdChanged,
                            label = { Text(stringResource(R.string.settings_row_connection_heralds)) },
                            placeholder = { Text("@hermes:example.com, @scout:example.com") },
                            supportingText = {
                                Text(stringResource(R.string.settings_heralds_help))
                            },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true
                        )
                        SettingsAnchor(SettingsRow.CONNECTION_HERALDS) {
                        HeraldsList(
                            agentMatrixId = agentMatrixId,
                            overrides = viewModel.prefs.heraldAccents.collectAsState().value,
                            onSetAccent = { key, hex -> viewModel.prefs.setHeraldAccent(key, hex) },
                        )
                        }
                        Spacer(Modifier.height(KeryxSpacing.s))
                        SettingsDivider()
                        SettingsSwitchRow(
                            anchor = SettingsRow.CONNECTION_INSECURE,
                            title = stringResource(R.string.settings_row_connection_insecure),
                            subtitle = stringResource(R.string.settings_insecure_servers),
                            checked = allowInsecure,
                            onCheckedChange = onAllowInsecureChanged,
                        )
                        var reauth by remember { mutableStateOf(false) }
                        SettingsDivider()
                        SettingsAnchor(SettingsRow.CONNECTION_REAUTH) {
                        TextButton(onClick = { reauth = !reauth }) {
                            Text(if (reauth) stringResource(R.string.settings_reauth_hide) else stringResource(R.string.settings_row_connection_reauth))
                        }
                        }
                        if (reauth) {
                            var usernameInput by remember { mutableStateOf("") }
                            var passwordInput by remember { mutableStateOf("") }
                            var passwordVisible by remember { mutableStateOf(false) }
                            var testStatus by remember { mutableStateOf("") }
                            val needCreds = stringResource(R.string.settings_login_need_creds)
                            val authenticating = stringResource(R.string.settings_login_authenticating)
                            val loginOk = stringResource(R.string.settings_login_ok)
                            val loginFailed = stringResource(R.string.settings_reauth_failed)
                            OutlinedTextField(
                                value = usernameInput,
                                onValueChange = { usernameInput = it },
                                label = { Text(stringResource(R.string.settings_username)) },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true
                            )
                            Spacer(Modifier.height(KeryxSpacing.m))
                            OutlinedTextField(
                                value = passwordInput,
                                onValueChange = { passwordInput = it },
                                label = { Text(stringResource(R.string.settings_password)) },
                                visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                                trailingIcon = {
                                    TextButton(onClick = { passwordVisible = !passwordVisible }) {
                                        Text(if (passwordVisible) stringResource(R.string.settings_hide) else stringResource(R.string.settings_show), fontSize = KeryxType.caption)
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true
                            )
                            Spacer(Modifier.height(KeryxSpacing.m))
                            Button(
                                onClick = {
                                    if (usernameInput.isBlank() || passwordInput.isBlank()) {
                                        testStatus = needCreds
                                    } else {
                                        testStatus = authenticating
                                        onLoginRequested(usernameInput, passwordInput) { success, msg ->
                                            testStatus = msg ?: if (success) loginOk else loginFailed
                                        }
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                            ) { Text(stringResource(R.string.settings_login)) }
                            if (testStatus.isNotEmpty()) {
                                Text(testStatus, color = MaterialTheme.colorScheme.primary, fontSize = KeryxType.caption, modifier = Modifier.padding(top = KeryxSpacing.s))
                            }
                        }
                    }

                    // --- Hermes Link (side-channel streaming) ---
                    if (shown == "Connection") SettingsCard(stringResource(R.string.place32_link_title), anchor = SettingsRow.LINK_URL) {
                        // The same link serves two jobs by door. On Matrix it is the SSE
                        // side-channel that streams tokens ahead of sync. On the direct door the
                        // websocket already streams; the link is the API server the spaces ride
                        // (Missions, Runs, Shipyard, the Gateway space, the pet).
                        SettingsSwitchRow(
                            anchor = SettingsRow.LINK_TOGGLE,
                            title = if (viewModel.transportIsDirect) stringResource(R.string.place32_link_title) else stringResource(R.string.settings_link_streaming),
                            subtitle = if (viewModel.transportIsDirect)
                                stringResource(R.string.settings_link_direct_sub)
                            else stringResource(R.string.settings_link_matrix_sub),
                            checked = sideChannelEnabled,
                            onCheckedChange = onSideChannelEnabledChanged,
                        )
                        SettingsDivider(Modifier.padding(bottom = KeryxSpacing.m))
                        OutlinedTextField(
                            value = gatewayUrl,
                            onValueChange = onGatewayUrlChanged,
                            label = { Text(stringResource(R.string.settings_row_link_url)) },
                            placeholder = { Text("http://your-gateway-host:8642") },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            enabled = sideChannelEnabled,
                        )
                        Spacer(Modifier.height(KeryxSpacing.m))
                        var keyVisible by remember { mutableStateOf(false) }
                        OutlinedTextField(
                            value = gatewayApiKey,
                            onValueChange = onGatewayApiKeyChanged,
                            label = { Text(stringResource(R.string.settings_gateway_api_key)) },
                            visualTransformation = if (keyVisible) VisualTransformation.None else PasswordVisualTransformation(),
                            trailingIcon = {
                                TextButton(onClick = { keyVisible = !keyVisible }) {
                                    Text(if (keyVisible) stringResource(R.string.settings_hide) else stringResource(R.string.settings_show), fontSize = KeryxType.caption)
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            enabled = sideChannelEnabled,
                        )
                        Spacer(Modifier.height(KeryxSpacing.m))
                        // One-tap sanity check: probes the gateway's /health with the values above
                        // and toasts the result, so "why isn't it streaming" is never a mystery.
                        OutlinedButton(
                            onClick = onTestLink,
                            enabled = sideChannelEnabled,
                            shape = RoundedCornerShape(KeryxRadius.field),
                        ) {
                            Text(stringResource(R.string.settings_test_link), fontSize = KeryxType.body)
                        }
                    }

                    // --- Account: who is signed in, and which door (3.2: on the Connection page) ---
                    // The demo (3.0 first run) has no account and no door to switch: just the way out.
                    if (shown == "Connection" && viewModel.isDemo) SettingsCard(stringResource(R.string.settings_section_account), anchor = SettingsRow.ACCOUNT_IDENTITY) {
                        val demoContext = androidx.compose.ui.platform.LocalContext.current
                        Text(
                            text = stringResource(R.string.settings_demo),
                            color = MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = KeryxType.title,
                        )
                        Text(
                            text = stringResource(R.string.settings_demo_blurb),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = KeryxType.caption,
                        )
                        Spacer(Modifier.height(KeryxSpacing.m))
                        Button(onClick = {
                            viewModel.doors.leaveDemo()
                            relaunchApp(demoContext)
                        }) { Text(stringResource(R.string.settings_demo_connect)) }
                    }
                    if (shown == "Connection" && !viewModel.isDemo) SettingsCard(stringResource(R.string.settings_section_account), anchor = SettingsRow.ACCOUNT_IDENTITY) {
                        Text(
                            text = currentUserId ?: stringResource(R.string.settings_not_signed_in),
                            color = MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = KeryxType.title,
                        )
                        Text(
                            text = if (viewModel.transportIsDirect) viewModel.directGatewayUrl.ifBlank { stringResource(R.string.settings_no_gateway_set) }
                            else matrixUrl.ifBlank { stringResource(R.string.settings_no_homeserver_set) },
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = KeryxType.caption,
                        )
                        Spacer(Modifier.height(KeryxSpacing.m))
                        OutlinedButton(
                            onClick = onLogout,
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                        ) {
                            Icon(Icons.AutoMirrored.Filled.Logout, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(KeryxSpacing.s))
                            Text(stringResource(R.string.settings_sign_out))
                        }
                    }

                    // --- Transport: the two doors, toggleable without touching either session ---
                    // (Phase 4's second door, made a switch: the Matrix session stays in
                    // Trixnity's store, the sealed direct token stays in prefs — flipping the
                    // door just decides which spine the next process life boots.)
                    if (shown == "Connection" && !viewModel.isDemo) SettingsCard(stringResource(R.string.settings_row_account_transport), anchor = SettingsRow.ACCOUNT_TRANSPORT) {
                        val direct = viewModel.transportIsDirect
                        val otherReady =
                            if (direct) viewModel.doors.matrixSessionOnFile else viewModel.doors.directCredentialsOnFile
                        var confirmSwitch by remember { mutableStateOf(false) }
                        val settingsContext = androidx.compose.ui.platform.LocalContext.current
                        Text(
                            text = if (direct) stringResource(R.string.settings_door_direct) else "Matrix",
                            color = MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = KeryxType.title,
                        )
                        Text(
                            text = if (direct) stringResource(R.string.settings_door_direct_blurb) else stringResource(R.string.settings_door_matrix_blurb),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = KeryxType.caption,
                        )
                        Spacer(Modifier.height(KeryxSpacing.s))
                        Text(
                            text = when {
                                direct && otherReady -> stringResource(R.string.settings_switch_matrix_ready)
                                direct -> stringResource(R.string.settings_switch_matrix_fresh)
                                otherReady -> stringResource(R.string.settings_switch_direct_ready)
                                else -> stringResource(R.string.settings_switch_direct_fresh)
                            },
                            color = chat.keryx.app.theme.quietInk(alpha = 0.8f),
                            fontSize = KeryxType.caption,
                        )
                        Spacer(Modifier.height(KeryxSpacing.m))
                        OutlinedButton(onClick = { confirmSwitch = true }) {
                            Text(if (direct) stringResource(R.string.settings_switch_to_matrix) else stringResource(R.string.settings_switch_to_direct))
                        }
                        if (confirmSwitch) {
                            AlertDialog(
                                onDismissRequest = { confirmSwitch = false },
                                title = { Text(if (direct) stringResource(R.string.settings_switch_to_matrix_q) else stringResource(R.string.settings_switch_to_direct_q)) },
                                text = {
                                    Text(stringResource(R.string.settings_switch_body))
                                },
                                confirmButton = {
                                    TextButton(onClick = {
                                        viewModel.doors.switchTransport(if (direct) "matrix" else "direct")
                                        relaunchApp(settingsContext)
                                    }) { Text(stringResource(R.string.settings_switch_restart)) }
                                },
                                dismissButton = {
                                    TextButton(onClick = { confirmSwitch = false }) { Text(stringResource(R.string.mk_cancel)) }
                                },
                            )
                        }
                    }

                    // --- Notifications (3.2 places): every alert the app raises, in one place ---
                    // Mission alerts came from Agent, push (Matrix) from the Connection page.
                    if (shown == "Notifications") SettingsCard(stringResource(R.string.place32_alerts)) {
                        SettingsSwitchRow(
                            anchor = SettingsRow.AGENT_ALERTS,
                            title = stringResource(R.string.settings_row_agent_alerts),
                            subtitle = stringResource(R.string.settings_alerts_sub),
                            checked = missionAlertsEnabled,
                            onCheckedChange = onMissionAlertsChanged,
                        )
                        if (!direct) {
                            SettingsDivider()
                            SettingsSwitchRow(
                                anchor = SettingsRow.CONNECTION_PUSH,
                                title = stringResource(R.string.settings_row_connection_push),
                                subtitle = when {
                                    !pushEnabled -> stringResource(R.string.settings_push_off)
                                    org.unifiedpush.android.connector.UnifiedPush
                                        .getDistributors(androidx.compose.ui.platform.LocalContext.current)
                                        .isNotEmpty() -> stringResource(R.string.settings_push_distributor)
                                    else -> stringResource(R.string.settings_push_builtin)
                                },
                                checked = pushEnabled,
                                onCheckedChange = onPushEnabledChanged,
                            )
                            // Progressive disclosure: the gateway URL only matters while push is on.
                            if (pushEnabled) {
                                Spacer(Modifier.height(KeryxSpacing.xs))
                                OutlinedTextField(
                                    value = pushGatewayUrl,
                                    onValueChange = onPushGatewayUrlChanged,
                                    label = { Text(stringResource(R.string.settings_push_url)) },
                                    placeholder = { Text("https://ntfy.example.com") },
                                    supportingText = {
                                        Text(stringResource(R.string.settings_push_url_help), fontSize = KeryxType.micro)
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                    singleLine = true,
                                )
                            }
                        }
                    }

                    // --- Agent: its own page now (3.2 places) ---
                    // These cards live on the agent's page. Settings keeps a page of them only for
                    // a search hit when its host cannot open the agent's place.
                    if (shown == AGENT_SECTION) AgentSettingsCards(viewModel)

                    // --- Voice dictation ---
                    if (shown == "Voice") SettingsCard(stringResource(R.string.settings_card_dictation), anchor = SettingsRow.VOICE_STT) {
                        Text(
                            stringResource(R.string.settings_stt_blurb),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = KeryxType.caption,
                        )
                        Spacer(Modifier.height(KeryxSpacing.m))
                        OutlinedTextField(
                            value = sttUrl,
                            onValueChange = onSttUrlChanged,
                            label = { Text(stringResource(R.string.settings_stt_url)) },
                            placeholder = { Text("http://your-stt-host:8123") },
                            supportingText = { Text(stringResource(R.string.settings_stt_url_help), fontSize = KeryxType.micro) },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                        )
                        Spacer(Modifier.height(KeryxSpacing.m))
                        var sttKeyVisible by remember { mutableStateOf(false) }
                        OutlinedTextField(
                            value = sttApiKey,
                            onValueChange = onSttApiKeyChanged,
                            label = { Text(stringResource(R.string.settings_api_key_optional)) },
                            visualTransformation = if (sttKeyVisible) VisualTransformation.None else PasswordVisualTransformation(),
                            trailingIcon = {
                                TextButton(onClick = { sttKeyVisible = !sttKeyVisible }) {
                                    Text(if (sttKeyVisible) stringResource(R.string.settings_hide) else stringResource(R.string.settings_show), fontSize = KeryxType.caption)
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                        )
                        Spacer(Modifier.height(KeryxSpacing.m))
                        OutlinedTextField(
                            value = sttModel,
                            onValueChange = onSttModelChanged,
                            label = { Text(stringResource(R.string.settings_model_optional)) },
                            placeholder = { Text(stringResource(R.string.settings_model_hint, "whisper-1")) },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                        )
                    }

                    if (shown == "Voice") SettingsCard(stringResource(R.string.settings_card_replies), anchor = SettingsRow.VOICE_TTS) {
                        Text(
                            stringResource(R.string.settings_tts_blurb),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = KeryxType.caption,
                        )
                        Spacer(Modifier.height(KeryxSpacing.xs))
                        SettingsSwitchRow(
                            title = stringResource(R.string.settings_tts_autospeak),
                            subtitle = stringResource(R.string.settings_tts_autospeak_sub),
                            checked = ttsAutoSpeak,
                            onCheckedChange = onTtsAutoSpeakChanged,
                        )
                        SettingsDivider(Modifier.padding(bottom = KeryxSpacing.m))
                        OutlinedTextField(
                            value = ttsUrl,
                            onValueChange = onTtsUrlChanged,
                            label = { Text(stringResource(R.string.settings_tts_url)) },
                            placeholder = { Text("http://your-tts-host:8880") },
                            supportingText = { Text(stringResource(R.string.settings_tts_url_help), fontSize = KeryxType.micro) },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                        )
                        Spacer(Modifier.height(KeryxSpacing.m))
                        var ttsKeyVisible by remember { mutableStateOf(false) }
                        OutlinedTextField(
                            value = ttsApiKey,
                            onValueChange = onTtsApiKeyChanged,
                            label = { Text(stringResource(R.string.settings_api_key_optional)) },
                            visualTransformation = if (ttsKeyVisible) VisualTransformation.None else PasswordVisualTransformation(),
                            trailingIcon = {
                                TextButton(onClick = { ttsKeyVisible = !ttsKeyVisible }) {
                                    Text(if (ttsKeyVisible) stringResource(R.string.settings_hide) else stringResource(R.string.settings_show), fontSize = KeryxType.caption)
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                        )
                        Spacer(Modifier.height(KeryxSpacing.m))
                        OutlinedTextField(
                            value = ttsVoice,
                            onValueChange = onTtsVoiceChanged,
                            label = { Text(stringResource(R.string.settings_tts_voice)) },
                            placeholder = { Text(stringResource(R.string.settings_example, "alloy / af_sky")) },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                        )
                        Spacer(Modifier.height(KeryxSpacing.m))
                        OutlinedTextField(
                            value = ttsModel,
                            onValueChange = onTtsModelChanged,
                            label = { Text(stringResource(R.string.settings_model_optional)) },
                            placeholder = { Text(stringResource(R.string.settings_model_hint, "tts-1")) },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                        )
                    }

                    // --- Message Appearance ---
                    // 3.2: the two plain choices share one group; the pickers that are grids of
                    // preview cards stand on the page as showcases (a card in a group's ground
                    // would be a card in a card).
                    if (shown == "Appearance") SettingsCard(stringResource(R.string.settings_card_look)) {
                        val isDark by viewModel.prefs.isDarkTheme.collectAsState()
                        SettingsAnchor(SettingsRow.APPEARANCE_THEME) {
                            SettingsChoiceLabel(stringResource(R.string.settings_row_appearance_theme))
                            KeryxSegmented(
                                options = listOf("system" to stringResource(R.string.settings_theme_system), "light" to stringResource(R.string.settings_theme_light), "dark" to stringResource(R.string.settings_theme_dark)),
                                selected = when (isDark) { null -> "system"; true -> "dark"; false -> "light" },
                                onSelect = { pick ->
                                    pageHaptics.commit()
                                    ink.change { viewModel.prefs.toggleTheme(when (pick) { "dark" -> true; "light" -> false; else -> null }) }
                                },
                            )
                        }
                        SettingsDivider(Modifier.padding(vertical = KeryxSpacing.m))
                        SettingsAnchor(SettingsRow.APPEARANCE_TEXT) {
                            SettingsChoiceLabel(stringResource(R.string.settings_row_appearance_text))
                            val sizes = listOf("small" to 0.85f, "default" to 1.0f, "large" to 1.2f)
                            val sizeLabels = mapOf(
                                "small" to stringResource(R.string.settings_text_small),
                                "default" to stringResource(R.string.settings_text_default),
                                "large" to stringResource(R.string.settings_text_large),
                            )
                            KeryxSegmented(
                                options = sizes.map { it.first to sizeLabels.getValue(it.first) },
                                selected = sizes.firstOrNull { kotlin.math.abs(messageTextScale - it.second) < 0.01f }?.first ?: "default",
                                onSelect = { pick -> sizes.firstOrNull { it.first == pick }?.let { onMessageTextScaleChanged(it.second) } },
                            )
                        }
                    }
                    if (shown == "Appearance") SettingsShowcase(anchor = SettingsRow.APPEARANCE_BUBBLES) {
                        SettingsChoiceLabel(stringResource(R.string.settings_bubbles))
                        // Makeover: pick by looking — four little conversations, drawn with
                        // the real bubble look and your accents.
                        BubbleStylePicker(selected = bubbleStyle, onSelect = onBubbleStyleChanged)
                    }
                    // Makeover: palettes first — pairs that already go together, one tap for
                    // both — then each accent's presets, and the full wheel only behind the
                    // rainbow circle. Two 180dp wheels used to open the page.
                    if (shown == "Appearance") SettingsShowcase(anchor = SettingsRow.APPEARANCE_ACCENT) {
                        SettingsChoiceLabel(stringResource(R.string.settings_palette))
                        // Which mode these colours belong to (3.0): each keeps its own.
                        Text(
                            stringResource(
                                if (MaterialTheme.colorScheme.background.luminance() >= 0.5f) R.string.settings_accent_for_light
                                else R.string.settings_accent_for_dark,
                            ),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = KeryxType.micro,
                            modifier = Modifier.padding(start = KeryxSpacing.l, bottom = KeryxSpacing.s),
                        )
                        AccentPalettes(currentAccentColor, currentAccentColor2) { a, b ->
                            onAccentColorChanged(a); onAccentColor2Changed(b)
                        }
                        Spacer(Modifier.height(KeryxSpacing.l))
                        AccentRow(stringResource(R.string.settings_accent), currentAccentColor, onAccentColorChanged, discSize = 180.dp)
                        Spacer(Modifier.height(KeryxSpacing.l))
                        AccentRow(stringResource(R.string.settings_accent_2), currentAccentColor2, onAccentColor2Changed, discSize = 150.dp)
                        Text(
                            stringResource(R.string.settings_accent_2_help),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = KeryxType.micro,
                            modifier = Modifier.padding(top = KeryxSpacing.s),
                        )
                        Spacer(Modifier.height(KeryxSpacing.m))
                        // Live gradient preview: how Accent → Accent 2 will actually blend.
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(KeryxRadius.chip))
                                .background(
                                    androidx.compose.ui.graphics.Brush.horizontalGradient(
                                        listOf(currentAccentColor.copy(alpha = 0.25f), currentAccentColor2.copy(alpha = 0.25f))
                                    )
                                )
                                .padding(horizontal = KeryxSpacing.l, vertical = KeryxSpacing.s)
                                .align(Alignment.CenterHorizontally)
                        ) {
                            Text(stringResource(R.string.settings_accent_preview), color = currentAccentColor2, fontWeight = FontWeight.Bold, fontSize = KeryxType.bodyLarge)
                        }
                        Spacer(Modifier.height(KeryxSpacing.l))
                        OutlinedButton(onClick = onResetAppearance, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                            Text(stringResource(R.string.settings_reset_default))
                        }
                    }

                    // --- Privacy & Security ---
                    if (shown == "Privacy & Security") SettingsCard(stringResource(R.string.place32_privacy_lock), anchor = SettingsRow.PRIVACY_LOCK) {
                        SettingsSwitchRow(
                            anchor = SettingsRow.PRIVACY_LOCK,
                            title = stringResource(R.string.settings_row_privacy_lock),
                            subtitle = stringResource(R.string.settings_lock_sub),
                            checked = biometricLockEnabled,
                            onCheckedChange = onBiometricLockChanged
                        )
                        // E2EE is a Matrix room property; the direct door has no rooms to encrypt.
                        if (!viewModel.transportIsDirect) {
                            SettingsDivider()
                            SettingsSwitchRow(
                                anchor = SettingsRow.PRIVACY_E2EE,
                                title = stringResource(R.string.settings_row_privacy_e2ee),
                                subtitle = stringResource(R.string.settings_e2ee_sub),
                                checked = e2eeEnabled,
                                onCheckedChange = onE2eeChanged
                            )
                        }
                    }

                    // --- Phone context (3.2 places: was Senses, under Privacy) ---
                    // Senses owns its own preferences file and needs nothing from this screen, so
                    // it takes no plumbing. Texts rides with it: both are this phone, shared.
                    if (shown == "Phone context") SettingsAnchor(SettingsRow.PRIVACY_SENSES) { chat.keryx.app.senses.SensesSettingsCard() }
                    // Texts (3.1): the agent reading and sending this phone's text messages, opt-in twice.
                    if (shown == "Phone context") SettingsAnchor(SettingsRow.PRIVACY_TEXTS) { chat.keryx.app.texts.TextsSettingsCard() }

                    // --- Interface ---
                    // 3.2: the switch and the two transition choices are one group; the
                    // transition preview and the loading-animation cards are surfaces of their
                    // own, so they follow it on the page.
                    if (shown == "Appearance") SettingsCard(stringResource(R.string.settings_card_feel)) {
                        SettingsSwitchRow(
                            anchor = SettingsRow.APPEARANCE_HAPTICS,
                            title = stringResource(R.string.settings_row_appearance_haptics),
                            subtitle = stringResource(R.string.settings_haptics_sub),
                            checked = hapticsEnabled,
                            onCheckedChange = onHapticsChanged
                        )
                        SettingsDivider(Modifier.padding(bottom = KeryxSpacing.m))
                        SettingsAnchor(SettingsRow.APPEARANCE_TRANSITION) {
                            val transition by viewModel.prefs.roomTransition.collectAsState()
                            SettingsChoiceLabel(stringResource(R.string.settings_row_appearance_transition))
                            KeryxSegmented(
                                options = RoomTransition.entries.map { it.key to stringResource(it.labelRes) },
                                selected = transition.key,
                                onSelect = { viewModel.prefs.setRoomTransition(RoomTransition.of(it)) },
                            )
                            Spacer(Modifier.height(KeryxSpacing.s))
                            Text(
                                stringResource(R.string.settings_transition_blurb, stringResource(transition.blurbRes)),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = KeryxType.caption,
                            )
                            Spacer(Modifier.height(KeryxSpacing.m))
                            val speed by viewModel.prefs.roomTransitionSpeed.collectAsState()
                            SettingsChoiceLabel(stringResource(R.string.settings_transition_speed))
                            KeryxSegmented(
                                options = RoomTransitionSpeed.entries.map { it.key to stringResource(it.labelRes) },
                                selected = speed.key,
                                onSelect = { viewModel.prefs.setRoomTransitionSpeed(RoomTransitionSpeed.of(it)) },
                            )
                        }
                    }
                    if (shown == "Appearance") SettingsShowcase(top = KeryxSpacing.m) {
                        // Makeover: the crossing itself, playing at the speed above — the
                        // same draw the transcript uses, between two little rooms.
                        val transition by viewModel.prefs.roomTransition.collectAsState()
                        val speed by viewModel.prefs.roomTransitionSpeed.collectAsState()
                        RoomTransitionPreview(style = transition, speed = speed)
                    }
                    if (shown == "Appearance") SettingsShowcase(anchor = SettingsRow.APPEARANCE_LOADING) {
                        SettingsChoiceLabel("Loading animation")
                        // Makeover: each one runs in its own card, so you pick the motion,
                        // not its name.
                        LoadingStylePicker(
                            options = listOf(
                                "Mascot" to "Mascot",
                                "Caduceus" to "Caduceus",
                                "Quill" to "Quill",
                                "Constellation" to "Constellation",
                                "Braille" to "Braille",
                                "Ember Drift" to "Ember",
                            ),
                            selected = animationStyle,
                            onSelect = onAnimationStyleChanged,
                        )
                    }

                    // --- Mascot (the petdex companion; 3.2: a group of Appearance) ---
                    if (shown == "Appearance") SettingsCard(stringResource(R.string.settings_section_companion), anchor = SettingsRow.COMPANION_PICK) {
                        LaunchedEffect(Unit) { viewModel.pet.refreshPet() }
                        var showPetPicker by remember { mutableStateOf(false) }
                        if (showPetPicker) {
                            PetPickerSheet(viewModel = viewModel, onDismiss = { showPetPicker = false })
                        }
                        val pet = petInfo
                        if (pet != null) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                PetSprite(
                                    info = pet,
                                    pose = PetPose.IDLE,
                                    running = true,
                                    modifier = Modifier.height(52.dp).width(48.dp),
                                )
                                Spacer(Modifier.width(KeryxSpacing.m))
                                Column {
                                    Text(pet.displayName.ifBlank { pet.slug },
                                        fontWeight = FontWeight.SemiBold, fontSize = KeryxType.title,
                                        color = MaterialTheme.colorScheme.onSurface)
                                    Text(stringResource(R.string.settings_companion_lives),
                                        fontSize = KeryxType.micro, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        } else {
                            Text(
                                stringResource(R.string.settings_companion_none),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = KeryxType.caption,
                            )
                        }
                        Spacer(Modifier.height(KeryxSpacing.m))
                        OutlinedButton(onClick = { showPetPicker = true }) {
                            Text(if (petInfo != null) stringResource(R.string.settings_companion_change) else stringResource(R.string.settings_companion_choose))
                        }
                    }

                    // --- Archived sessions (direct door; 3.2: under Advanced, with the sweep) ---
                    if (shown == "Advanced" && direct) SettingsCard(stringResource(R.string.settings_card_archived), anchor = SettingsRow.SESSIONS_ARCHIVED) {
                        val archived by viewModel.sessions.archivedRooms.collectAsState()
                        LaunchedEffect(Unit) { viewModel.sessions.loadArchivedSessions() }
                        if (archived.isEmpty()) Text(
                            stringResource(R.string.settings_archived_none),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = KeryxType.caption,
                        )
                        archived.forEachIndexed { i, room ->
                            if (i > 0) SettingsDivider()
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(KeryxRadius.chip))
                                    .clickable {
                                        viewModel.selectRoom(room)
                                        onDismissRequest()
                                    }
                                    .heightIn(min = KeryxSpacing.rowMin)
                                    .padding(vertical = KeryxSpacing.xs),
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(room.name, fontSize = KeryxType.bodyLarge, fontWeight = FontWeight.Medium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                                    if (room.preview.isNotBlank()) Text(room.preview, fontSize = KeryxType.micro,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                                }
                                TextButton(onClick = { viewModel.sessions.unarchiveSession(room.id) }) {
                                    Text(stringResource(R.string.settings_restore), fontSize = KeryxType.caption)
                                }
                            }
                        }
                    }
                    // --- Advanced (3.2): tools for a bad day, one row away from the everyday ones ---
                    // The sweep deletes sessions in bulk; the crash log is for bug reports. Both
                    // stay a search away (their catalog entries point here), just not in the way.
                    if (shown == "Advanced" && direct) SettingsCard(stringResource(R.string.settings_card_pruning), anchor = SettingsRow.SESSIONS_PRUNE) {
                        var pruneOpen by remember { mutableStateOf(false) }
                        Text(
                            stringResource(R.string.settings_prune_blurb),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = KeryxType.caption,
                        )
                        Spacer(Modifier.height(KeryxSpacing.m))
                        OutlinedButton(onClick = { pruneOpen = true }, shape = RoundedCornerShape(KeryxRadius.field)) {
                            Text(stringResource(R.string.settings_prune_button), fontSize = KeryxType.body)
                        }
                        if (pruneOpen) SessionPruneDialog(viewModel = viewModel, onDismiss = { pruneOpen = false })
                    }

                    if (shown == "Appearance") SettingsCard(stringResource(R.string.p2_settings_language), anchor = SettingsRow.APP_LANGUAGE) {
                        LanguageChoices()
                    }

                    if (shown == "About") SettingsCard(stringResource(R.string.settings_card_tour), anchor = SettingsRow.ABOUT_TOUR) {
                        Text(
                            stringResource(R.string.settings_tour_blurb),
                            fontSize = KeryxType.body,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(KeryxSpacing.m))
                        Row(horizontalArrangement = Arrangement.spacedBy(KeryxSpacing.s)) {
                            OutlinedButton(
                                onClick = { viewModel.requestTour(chat.keryx.core.tour.TourPreset.QUICK) },
                                shape = RoundedCornerShape(KeryxRadius.field),
                            ) { Text(stringResource(R.string.settings_tour_quick), fontSize = KeryxType.body) }
                            OutlinedButton(
                                onClick = { viewModel.requestTour(chat.keryx.core.tour.TourPreset.FULL) },
                                shape = RoundedCornerShape(KeryxRadius.field),
                            ) { Text(stringResource(R.string.settings_tour_full), fontSize = KeryxType.body) }
                        }
                        TextButton(onClick = { viewModel.requestWhatsNew() }) {
                            Text(stringResource(R.string.settings_whats_new, chat.keryx.app.presentation.tour.KeryxTour.WHATS_NEW_RELEASE), fontSize = KeryxType.body)
                        }
                        Spacer(Modifier.height(KeryxSpacing.xs))
                        // First-visit hints (3.0): Missions, Runs and the rest explain themselves once.
                        val hintsAgain = stringResource(R.string.settings_hints_again_toast)
                        TextButton(onClick = {
                            viewModel.prefs.showHintsAgain()
                            viewModel.toast(hintsAgain)
                        }) { Text(stringResource(R.string.settings_hints_again), fontSize = KeryxType.body) }
                    }
                    if (shown == "Advanced") SettingsCard(stringResource(R.string.settings_card_diagnostics), anchor = SettingsRow.ABOUT_CRASH) {
                        val diagContext = androidx.compose.ui.platform.LocalContext.current
                        var crashText by remember { mutableStateOf(chat.keryx.app.CrashLog.read(diagContext)) }
                        Text(
                            text = if (crashText.isBlank()) stringResource(R.string.settings_crash_none)
                                else stringResource(R.string.settings_crash_size, crashText.length / 1024),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = KeryxType.body,
                        )
                        Text(
                            text = stringResource(R.string.settings_crash_note),
                            color = chat.keryx.app.theme.quietInk(alpha = 0.6f),
                            fontSize = KeryxType.micro,
                        )
                        Spacer(Modifier.height(KeryxSpacing.m))
                        Row(horizontalArrangement = Arrangement.spacedBy(KeryxSpacing.s)) {
                            OutlinedButton(
                                onClick = { chat.keryx.app.CrashLog.share(diagContext) },
                                enabled = crashText.isNotBlank(),
                                shape = RoundedCornerShape(KeryxRadius.field),
                            ) { Text(stringResource(R.string.settings_share), fontSize = KeryxType.body) }
                            OutlinedButton(
                                onClick = {
                                    chat.keryx.app.CrashLog.clear(diagContext)
                                    crashText = ""
                                },
                                enabled = crashText.isNotBlank(),
                                shape = RoundedCornerShape(KeryxRadius.field),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                            ) { Text(stringResource(R.string.settings_clear), fontSize = KeryxType.body) }
                        }
                    }
                    if (shown == "About") SettingsCard("Keryx", anchor = SettingsRow.ABOUT_VERSION) {
                        val aboutContext = androidx.compose.ui.platform.LocalContext.current
                        val lines = listOfNotNull(
                            stringResource(R.string.settings_about_app) to "Keryx v${chat.keryx.app.BuildConfig.VERSION_NAME} (${chat.keryx.app.BuildConfig.VERSION_CODE})",
                            stringResource(R.string.settings_about_door) to (if (viewModel.transportIsDirect) stringResource(R.string.settings_door_direct) else "Matrix"),
                            hubHealth.data?.version?.takeIf { it.isNotBlank() }?.let { stringResource(R.string.place32_hermes_agent) to "hermes-agent $it" },
                            caps?.model?.takeIf { it.isNotBlank() }?.let { stringResource(R.string.settings_card_brain) to it },
                            "Android" to "${android.os.Build.VERSION.RELEASE} (API ${android.os.Build.VERSION.SDK_INT})",
                        )
                        lines.forEach { (k, v) ->
                            Row(modifier = Modifier.padding(vertical = KeryxSpacing.xs)) {
                                Text(k, fontSize = KeryxType.body, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.width(88.dp))
                                Text(v, fontSize = KeryxType.body, fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurface)
                            }
                        }
                        Spacer(Modifier.height(KeryxSpacing.m))
                        // The Desktop's "Copy error details": versions, door, brain — the lines a
                        // bug report needs and a person never remembers. No secrets ride along.
                        val copied = stringResource(R.string.settings_diagnostics_copied)
                        OutlinedButton(
                            onClick = {
                                val text = lines.joinToString("\n") { (k, v) -> "$k: $v" }
                                aboutContext.getSystemService(android.content.ClipboardManager::class.java)
                                    ?.setPrimaryClip(android.content.ClipData.newPlainText("Keryx diagnostics", text))
                                viewModel.toast(copied)
                            },
                            shape = RoundedCornerShape(KeryxRadius.field),
                        ) { Text(stringResource(R.string.settings_copy_diagnostics), fontSize = KeryxType.body) }
                    }

                    // Room to scroll the last group clear of the bottom fade.
                    Spacer(Modifier.height(KeryxSpacing.xxl + KeryxSpacing.s))
                }
                }
                }
            }
        }
}

/**
 * The glyph a section wears on the hub (3.2), so a search hit carries the same mark as the row
 * it lives under. Kept beside the hub so the two cannot drift far apart.
 */
private fun settingsSectionIcon(section: String?): ImageVector = when (section) {
    "Connection" -> Icons.Default.Dns
    AGENT_SECTION -> KeryxGlyphs.Person
    "Appearance" -> Icons.Default.Palette
    "Voice" -> Icons.Default.Mic
    "Notifications" -> Icons.Default.Notifications
    "Phone context" -> Icons.Default.PhoneAndroid
    "Privacy & Security" -> Icons.Default.Lock
    "Advanced" -> Icons.Default.Tune
    "About" -> Icons.Default.Info
    else -> Icons.Default.Tune
}

/** The page key the agent's own settings answer to in [SettingsRow] (3.2 places). */
internal const val AGENT_SECTION = "Agent"

/**
 * The agent's own settings (3.2 places): what it shows, and how a chat with it starts. They
 * left Settings for the agent's page ([AgentSettingsTab]); they are written here, beside the
 * screen whose search anchors them, so a catalog entry and its anchor stay in one file.
 */
@Composable
internal fun AgentSettingsCards(viewModel: ChatViewModel) {
    val caps by viewModel.hub.reasoningCaps.collectAsState()
    val hubHealth by viewModel.hub.health.collectAsState()
    val showTelemetry by viewModel.prefs.showTelemetry.collectAsState()
    val direct = viewModel.transportIsDirect
    LaunchedEffect(Unit) {
        viewModel.hub.refreshReasoningCaps()
        viewModel.hub.refreshHealth()
    }
    SettingsCard(stringResource(R.string.settings_card_brain)) {
        val rows = listOfNotNull(
            caps?.model?.takeIf { it.isNotBlank() }?.let { stringResource(R.string.settings_brain_model) to it },
            caps?.let {
                stringResource(R.string.settings_brain_reasoning) to chat.keryx.core.model.ReasoningEffort.label(it.current, it.labels).ifBlank { "—" }
            },
            hubHealth.data?.version?.takeIf { it.isNotBlank() }?.let { stringResource(R.string.place32_hermes_agent) to "hermes-agent $it" },
            hubHealth.data?.gatewayState?.takeIf { it.isNotBlank() }?.let { stringResource(R.string.settings_brain_state) to it },
        )
        if (rows.isEmpty()) {
            Text(
                hubHealth.error ?: stringResource(R.string.settings_brain_probing),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = KeryxType.caption,
            )
        } else rows.forEach { (k, v) ->
            Row(modifier = Modifier.padding(vertical = KeryxSpacing.xs)) {
                Text(k, fontSize = KeryxType.body, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.width(88.dp))
                Text(v, fontSize = KeryxType.body, fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface)
            }
        }
        Spacer(Modifier.height(KeryxSpacing.s))
        Text(
            stringResource(R.string.settings_brain_console),
            color = chat.keryx.app.theme.quietInk(alpha = 0.7f),
            fontSize = KeryxType.micro,
        )
    }
    SettingsCard(stringResource(R.string.settings_card_presence)) {
        SettingsSwitchRow(
            anchor = SettingsRow.AGENT_TELEMETRY,
            title = stringResource(R.string.settings_row_agent_telemetry),
            subtitle = stringResource(R.string.settings_telemetry_sub),
            checked = showTelemetry,
            onCheckedChange = { viewModel.prefs.setShowTelemetry(it) },
        )
        SettingsDivider()
        val resume by viewModel.resumeLastRoom.collectAsState()
        SettingsSwitchRow(
            anchor = SettingsRow.AGENT_RESUME,
            title = stringResource(R.string.settings_row_agent_resume),
            subtitle = stringResource(R.string.settings_resume_sub),
            checked = resume,
            onCheckedChange = { viewModel.setResumeLastRoom(it) },
        )
        SettingsDivider()
        val starters by viewModel.starters.starterSuggestions.collectAsState()
        SettingsSwitchRow(
            anchor = SettingsRow.AGENT_STARTERS,
            title = stringResource(R.string.settings_row_agent_starters),
            subtitle = stringResource(R.string.settings_starters_sub),
            checked = starters,
            onCheckedChange = { viewModel.starters.setStarterSuggestions(it) },
        )
        if (starters) {
            val aiStarters by viewModel.starters.starterAiPrompts.collectAsState()
            SettingsDivider()
            SettingsSwitchRow(
                title = stringResource(R.string.settings_starters_ai),
                subtitle = stringResource(R.string.settings_starters_ai_sub),
                checked = aiStarters,
                onCheckedChange = { viewModel.starters.setStarterAiPrompts(it) },
            )
            val reminders by viewModel.starters.starterReminders.collectAsState()
            SettingsDivider()
            SettingsSwitchRow(
                title = stringResource(R.string.settings_starters_reminders),
                subtitle = stringResource(R.string.settings_starters_reminders_sub),
                checked = reminders,
                onCheckedChange = { viewModel.starters.setStarterReminders(it) },
            )
        }
        if (direct) {
            val sticky by viewModel.sessions.stickyModel.collectAsState()
            SettingsDivider()
            SettingsSwitchRow(
                anchor = SettingsRow.AGENT_STICKY_MODEL,
                title = stringResource(R.string.settings_row_agent_sticky_model),
                subtitle = stringResource(R.string.settings_sticky_sub),
                checked = sticky,
                onCheckedChange = { viewModel.sessions.setStickyModel(it) },
            )
        }
    }
}

/**
 * Settings as a place (2.0 Phase 4). Collects everything [SettingsScreen] needs straight from
 * the ViewModel, so the navigation host can open Settings like any other destination and the
 * drawer stops hauling thirty parameters of plumbing it never looked at.
 */
@Composable
fun SettingsPlace(
    viewModel: ChatViewModel,
    onClose: () -> Unit,
    /** Opens the agent's place, for a search hit on one of its own settings (3.2 places). */
    onOpenAgentPage: (() -> Unit)? = null,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val currentUserId by viewModel.currentUserId.collectAsState()
    // The colours being edited are the ones on screen (3.0): light mode's in light, dark's in dark.
    val onLight = MaterialTheme.colorScheme.background.luminance() >= 0.5f
    val darkAccent by viewModel.prefs.accentColor.collectAsState()
    val darkAccent2 by viewModel.prefs.accentColor2.collectAsState()
    val lightAccent by viewModel.prefs.accentLight.collectAsState()
    val lightAccent2 by viewModel.prefs.accent2Light.collectAsState()
    val currentAccent = if (onLight) lightAccent ?: darkAccent else darkAccent
    val currentAccent2 = if (onLight) lightAccent2 ?: darkAccent2 else darkAccent2
    val matrixUrl by viewModel.prefs.matrixUrl.collectAsState()
    val agentMatrixId by viewModel.prefs.agentMatrixId.collectAsState()
    val matrixToken by viewModel.prefs.matrixToken.collectAsState()
    val biometricLockEnabled by viewModel.prefs.biometricLock.collectAsState()
    val e2eeEnabled by viewModel.prefs.e2eeEnabled.collectAsState()
    val hapticsEnabled by viewModel.prefs.hapticsEnabled.collectAsState()
    val animationStyle by viewModel.prefs.animationStyle.collectAsState()
    val bubbleStyle by viewModel.prefs.bubbleStyle.collectAsState()
    val messageTextScale by viewModel.prefs.messageTextScale.collectAsState()
    val allowInsecure by viewModel.allowInsecure.collectAsState()
    val gatewayUrl by viewModel.gatewayUrl.collectAsState()
    val gatewayApiKey by viewModel.gatewayApiKey.collectAsState()
    val sideChannelEnabled by viewModel.sideChannelEnabled.collectAsState()
    val sttUrl by viewModel.voice.sttUrl.collectAsState()
    val sttApiKey by viewModel.voice.sttApiKey.collectAsState()
    val sttModel by viewModel.voice.sttModel.collectAsState()
    val ttsAutoSpeak by viewModel.voice.ttsAutoSpeak.collectAsState()
    val ttsUrl by viewModel.voice.ttsUrl.collectAsState()
    val ttsApiKey by viewModel.voice.ttsApiKey.collectAsState()
    val ttsVoice by viewModel.voice.ttsVoice.collectAsState()
    val ttsModel by viewModel.voice.ttsModel.collectAsState()
    val showTelemetry by viewModel.prefs.showTelemetry.collectAsState()
    val missionAlertsEnabled by viewModel.missions.alertsEnabled.collectAsState()
    val pushEnabled by viewModel.pushEnabled.collectAsState()
    val pushGatewayUrl by viewModel.pushGatewayUrl.collectAsState()

    SettingsScreen(
        viewModel = viewModel,
        currentAccentColor = currentAccent,
        onAccentColorChanged = { viewModel.prefs.setAccentColor(it, light = onLight) },
        currentAccentColor2 = currentAccent2,
        onAccentColor2Changed = { viewModel.prefs.setAccentColor2(it, light = onLight) },
        currentUserId = currentUserId,
        matrixUrl = matrixUrl,
        onMatrixUrlChanged = { viewModel.prefs.setMatrixUrl(it) },
        agentMatrixId = agentMatrixId,
        onAgentMatrixIdChanged = { viewModel.prefs.setAgentMatrixId(it) },
        matrixToken = matrixToken,
        onMatrixTokenChanged = { viewModel.prefs.setMatrixToken(it) },
        allowInsecure = allowInsecure,
        onAllowInsecureChanged = { viewModel.setAllowInsecure(it) },
        gatewayUrl = gatewayUrl,
        onGatewayUrlChanged = { viewModel.setGatewayUrl(it) },
        gatewayApiKey = gatewayApiKey,
        onGatewayApiKeyChanged = { viewModel.setGatewayApiKey(it) },
        sideChannelEnabled = sideChannelEnabled,
        onSideChannelEnabledChanged = { viewModel.setSideChannelEnabled(it) },
        sttUrl = sttUrl,
        onSttUrlChanged = { viewModel.voice.setSttUrl(it) },
        sttApiKey = sttApiKey,
        onSttApiKeyChanged = { viewModel.voice.setSttApiKey(it) },
        sttModel = sttModel,
        onSttModelChanged = { viewModel.voice.setSttModel(it) },
        ttsAutoSpeak = ttsAutoSpeak,
        onTtsAutoSpeakChanged = { viewModel.voice.setTtsAutoSpeak(it) },
        ttsUrl = ttsUrl,
        onTtsUrlChanged = { viewModel.voice.setTtsUrl(it) },
        ttsApiKey = ttsApiKey,
        onTtsApiKeyChanged = { viewModel.voice.setTtsApiKey(it) },
        ttsVoice = ttsVoice,
        onTtsVoiceChanged = { viewModel.voice.setTtsVoice(it) },
        ttsModel = ttsModel,
        onTtsModelChanged = { viewModel.voice.setTtsModel(it) },
        onTestLink = { viewModel.testGatewayLink() },
        showTelemetry = showTelemetry,
        onShowTelemetryChanged = { viewModel.prefs.setShowTelemetry(it) },
        missionAlertsEnabled = missionAlertsEnabled,
        onMissionAlertsChanged = {
            viewModel.missions.setAlertsEnabled(it)
            chat.keryx.app.notify.MissionAlertsWorker.setEnabled(context, it)
        },
        pushEnabled = pushEnabled,
        onPushEnabledChanged = { on ->
            if (on) {
                // Enable BEFORE latching: built-in mode needs pushEnabled=true when the
                // endpoint registration flows back through onNewEndpoint.
                viewModel.setPushEnabled(true)
                when (chat.keryx.app.notify.PushManager.enable(context)) {
                    chat.keryx.app.notify.PushManager.EnableResult.NoGateway -> {
                        // Don't latch a switch that can't deliver — say why instead.
                        viewModel.setPushEnabled(false)
                        viewModel.toast(context.getString(R.string.settings_push_need_url))
                    }
                    chat.keryx.app.notify.PushManager.EnableResult.BuiltinActive ->
                        viewModel.toast(context.getString(R.string.settings_push_builtin_active))
                    chat.keryx.app.notify.PushManager.EnableResult.Requested -> Unit
                }
            } else {
                viewModel.setPushEnabled(false)
                chat.keryx.app.notify.PushManager.disable(context)
            }
        },
        pushGatewayUrl = pushGatewayUrl,
        onPushGatewayUrlChanged = { viewModel.setPushGatewayUrl(it) },
        biometricLockEnabled = biometricLockEnabled,
        onBiometricLockChanged = { viewModel.prefs.setBiometricLock(it) },
        e2eeEnabled = e2eeEnabled,
        onE2eeChanged = { viewModel.prefs.setE2eeEnabled(it) },
        hapticsEnabled = hapticsEnabled,
        onHapticsChanged = { viewModel.prefs.setHapticsEnabled(it) },
        animationStyle = animationStyle,
        onAnimationStyleChanged = { viewModel.prefs.setAnimationStyle(it) },
        bubbleStyle = bubbleStyle,
        onBubbleStyleChanged = { viewModel.prefs.setBubbleStyle(it) },
        messageTextScale = messageTextScale,
        onMessageTextScaleChanged = { viewModel.prefs.setMessageTextScale(it) },
        onResetAppearance = { viewModel.prefs.resetMessageAppearance() },
        onLoginRequested = { user, pass, callback ->
            viewModel.doors.loginToMatrix(user, pass, callback)
        },
        onLogout = {
            onClose()
            // Remove the pusher while the session can still authenticate the request.
            if (pushEnabled) chat.keryx.app.notify.PushManager.disable(context)
            viewModel.setPushEnabled(false)
            viewModel.logout()
        },
        onDismissRequest = onClose,
        onOpenAgentPage = onOpenAgentPage,
    )
}
