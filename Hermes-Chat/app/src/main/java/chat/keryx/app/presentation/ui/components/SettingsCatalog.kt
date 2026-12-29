package chat.keryx.app.presentation.ui.components

import androidx.annotation.StringRes
import chat.keryx.app.R

/**
 * Every settings row the app has, by name (2.10) — the catalog behind Settings' own search and
 * the drawer palette's "Settings" hits. The Hermes Desktop builds this from its config schema;
 * Keryx's settings are the app's own, so the list is written here.
 *
 * An enum, not a list of strings, on purpose: a row's anchor on the screen is
 * `SettingsAnchor(SettingsRow.X)` — a name the compiler checks — so a row cannot be anchored
 * without being searchable. The reverse (an entry nobody anchored) is held by
 * SettingsCatalogTest, which reads the screen's source back.
 *
 * An entry names the section it lives in on each door, because a row can exist on one door
 * only (the gateway registry on the direct door, the homeserver on Matrix). A row that only exists on one door
 * carries the other as null and is never offered there — search must not open an empty page.
 */
enum class SettingsRow(
    /** The title as shown, in the app's language. [title] stays English: search reads both. */
    @StringRes val label: Int,
    val title: String,
    /** Words a person might type for it that the title does not contain. */
    val keywords: List<String>,
    val sectionDirect: String?,
    val sectionMatrix: String?,
) {
    ACCOUNT_IDENTITY(R.string.settings_row_account_identity, "Account", listOf("sign out", "logout", "who", "connection", "gateway"), "Connection", "Connection"),
    ACCOUNT_TRANSPORT(R.string.settings_row_account_transport, "Transport", listOf("matrix", "direct", "gateway", "switch door", "connection"), "Connection", "Connection"),
    AGENT_TELEMETRY(R.string.settings_row_agent_telemetry, "Show telemetry", listOf("check-ins", "footer", "cron", "agent"), AGENT_SECTION, AGENT_SECTION),
    AGENT_ALERTS(R.string.settings_row_agent_alerts, "Mission alerts", listOf("notify", "notifications", "alerts", "kanban", "board", "tasks"), "Notifications", "Notifications"),
    AGENT_RESUME(R.string.settings_row_agent_resume, "Reopen last chat on launch", listOf("resume", "start", "fresh", "agent"), AGENT_SECTION, AGENT_SECTION),
    AGENT_STARTERS(R.string.settings_row_agent_starters, "Suggestions in empty chats", listOf("starter", "prompts", "suggestions", "reminders", "fresh page", "ai", "agent"), AGENT_SECTION, AGENT_SECTION),
    AGENT_STICKY_MODEL(R.string.settings_row_agent_sticky_model, "New sessions use the last model picked", listOf("default model", "sticky", "brain", "new session", "agent"), AGENT_SECTION, null),
    COMPANION_PICK(R.string.settings_row_companion_pick, "Mascot", listOf("pet", "companion", "petdex", "appearance"), "Appearance", "Appearance"),
    CONNECTION_GATEWAY(R.string.settings_row_connection_gateway, "Gateways", listOf("url", "host", "dashboard", "connections", "add gateway", "remote", "instances", "switch", "fleet", "primary", "connection", "gateway", "hermes link"), "Connection", null),
    CONNECTION_FLEET_RESUME(R.string.settings_row_connection_fleet_resume, "At startup, return to the last-used gateway", listOf("startup", "primary", "resume", "cold start", "gateway"), "Connection", null),
    CONNECTION_INSECURE(R.string.settings_row_connection_insecure, "Allow self-signed certificates", listOf("tls", "ssl", "https", "cert", "gateway", "connection"), "Connection", "Connection"),
    CONNECTION_HOMESERVER(R.string.settings_row_connection_homeserver, "Homeserver URL", listOf("matrix", "synapse", "connection"), null, "Connection"),
    CONNECTION_HERALDS(R.string.settings_row_connection_heralds, "Hermes Agent Matrix IDs", listOf("heralds", "agents", "council", "colour"), null, "Connection"),
    CONNECTION_PUSH(R.string.settings_row_connection_push, "Push notifications", listOf("ntfy", "unifiedpush", "notify", "notifications", "alerts"), null, "Notifications"),
    CONNECTION_REAUTH(R.string.settings_row_connection_reauth, "Re-authenticate", listOf("login", "password"), null, "Connection"),
    LINK_TOGGLE(R.string.settings_row_link_toggle, "Hermes Link", listOf("streaming", "sse", "side-channel", "api server", "connection", "gateway", "live stream"), "Connection", "Connection"),
    LINK_URL(R.string.settings_row_link_url, "Gateway URL", listOf("8642", "api key", "test link", "hermes link", "gateway", "connection"), "Connection", "Connection"),
    VOICE_STT(R.string.settings_row_voice_stt, "Voice dictation", listOf("mic", "microphone", "stt", "transcribe", "whisper", "parakeet"), "Voice", "Voice"),
    VOICE_TTS(R.string.settings_row_voice_tts, "Voice replies", listOf("tts", "speak", "read aloud", "speech", "call"), "Voice", "Voice"),
    APPEARANCE_THEME(R.string.settings_row_appearance_theme, "Theme", listOf("dark", "light", "system", "mode"), "Appearance", "Appearance"),
    APPEARANCE_BUBBLES(R.string.settings_row_appearance_bubbles, "Bubble style", listOf("gilded", "solid", "gradient", "glass"), "Appearance", "Appearance"),
    APPEARANCE_TEXT(R.string.settings_row_appearance_text, "Text size", listOf("font", "scale", "large", "small"), "Appearance", "Appearance"),
    APPEARANCE_ACCENT(R.string.settings_row_appearance_accent, "Accent colours", listOf("colour", "color", "hue", "accent 2", "gradient"), "Appearance", "Appearance"),
    APPEARANCE_HAPTICS(R.string.settings_row_appearance_haptics, "Haptic feedback", listOf("vibrate", "vibration"), "Appearance", "Appearance"),
    APPEARANCE_LOADING(R.string.settings_row_appearance_loading, "Loading animation", listOf("caduceus", "braille", "dots", "wave", "spinner"), "Appearance", "Appearance"),
    APPEARANCE_TRANSITION(R.string.settings_row_appearance_transition, "Room transition", listOf("transition", "animation", "switch", "dissolve", "passage", "weave", "bloom", "rise", "motion", "speed", "slow", "fast"), "Appearance", "Appearance"),
    APP_LANGUAGE(R.string.p2_settings_language, "Language", listOf("locale", "translate", "translation", "english", "phone language"), "Appearance", "Appearance"),
    PRIVACY_LOCK(R.string.settings_row_privacy_lock, "Biometric app lock", listOf("fingerprint", "face", "pin", "privacy", "lock"), "Privacy & Security", "Privacy & Security"),
    PRIVACY_E2EE(R.string.settings_row_privacy_e2ee, "End-to-end encryption", listOf("e2ee", "encrypt", "keys"), null, "Privacy & Security"),
    PRIVACY_SENSES(R.string.settings_row_privacy_senses, "Phone context", listOf("senses", "battery", "time", "place", "location", "context"), "Phone context", "Phone context"),
    PRIVACY_TEXTS(R.string.texts_settings_title, "Texts", listOf("sms", "text messages", "messages", "send text", "read texts", "contacts", "phone context"), "Phone context", "Phone context"),
    SESSIONS_ARCHIVED(R.string.settings_row_sessions_archived, "Archived sessions", listOf("archive", "hidden", "restore", "advanced"), "Advanced", null),
    // SESSIONS_PRUNE, ABOUT_CRASH and SESSIONS_ARCHIVED live under Advanced since 3.2, the
    // AGENT_* rows on the agent's page, AGENT_ALERTS under Notifications, the ACCOUNT_*, LINK_*
    // and CONNECTION_* rows on the one Connection page, COMPANION_PICK and APP_LANGUAGE under
    // Appearance, and the PRIVACY_SENSES/TEXTS rows under Phone context (3.2 places). Their names
    // stay as they were: the name is the id a palette hit or deep link carries, and renaming it
    // would break those.
    SESSIONS_PRUNE(R.string.settings_row_sessions_prune, "Prune sessions", listOf("delete old", "clean up", "sweep", "advanced"), "Advanced", null),
    ABOUT_TOUR(R.string.settings_row_about_tour, "Take the tour", listOf("tutorial", "help", "guide", "walkthrough", "how", "getting started", "hints", "tips"), "About", "About"),
    ABOUT_CRASH(R.string.settings_row_about_crash, "Crash log", listOf("diagnostics", "bug", "report", "share", "advanced"), "Advanced", "Advanced"),
    ABOUT_VERSION(R.string.settings_row_about_version, "Version", listOf("about", "build", "keryx", "hermes"), "About", "About"),
    ;

    /** Stable — it is what a palette hit and a deep link say. */
    val id: String get() = name

    fun section(direct: Boolean): String? = if (direct) sectionDirect else sectionMatrix
}

/**
 * A section's name as shown. The section strings themselves ("Account", "Privacy & Security"…)
 * are the screen's page keys and stay English; this is only their face. Null for an unknown key.
 */
@StringRes
fun settingsSectionLabel(key: String?): Int? = when (settingsSectionHome(key)) {
    "Connection" -> R.string.settings_section_connection
    // The agent's own settings: their page on the agent's place, or Settings' stand-in for it.
    AGENT_SECTION -> R.string.place32_agent_settings
    "Voice" -> R.string.settings_section_voice
    "Appearance" -> R.string.settings_section_appearance
    "Notifications" -> R.string.place32_notifications
    "Phone context" -> R.string.settings_row_privacy_senses
    "Privacy & Security" -> R.string.place32_privacy_lock
    "About" -> R.string.settings_section_about
    // The same word the sign-in screen's "Advanced" uses, already in every language.
    "Advanced" -> R.string.settings_login_advanced
    else -> null
}

object SettingsCatalog {
    val entries: List<SettingsRow> = SettingsRow.entries

    fun byId(id: String): SettingsRow? = entries.firstOrNull { it.id == id }

    /**
     * Entries offered on this door whose title or keywords carry [query]. [shown] gives a row's
     * title in the app's language, so a translated title finds it too; the English title and
     * keywords always do.
     */
    fun search(query: String, direct: Boolean, shown: ((SettingsRow) -> String)? = null): List<SettingsRow> {
        val q = query.trim()
        if (q.length < 2) return emptyList()
        return entries.filter { e ->
            e.section(direct) != null &&
                (e.title.contains(q, ignoreCase = true) ||
                    shown?.invoke(e)?.contains(q, ignoreCase = true) == true ||
                    e.keywords.any { it.contains(q, ignoreCase = true) })
        }
    }
}
