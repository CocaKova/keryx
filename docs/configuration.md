# Configuration

Every settings row the app has, and the gateway-side environment variables. Names
are copied from `SettingsCatalog.kt` and the settings screen; the row's own on-screen
title is what you will see.

## How the two doors differ

Some rows exist on one door only, and then they are not offered on the other, so a search never opens
an empty page. The table's "Door" column uses this key:

- **both** — on Matrix and on the direct door
- **direct** — direct door only
- **matrix** — Matrix door only

Settings opens on eight rows: Connection, Appearance, Voice, Notifications, Phone context, Privacy &
lock, Advanced and About. Settings is only about the app. What concerns the agent is on the agent's page
(tap its face at the top of the drawer), under **Agent settings**. The search field at the top finds a
row in either place.

## Settings rows

| Row (on-screen title) | Where | Door | What it does |
|---|---|---|---|
| Gateways | Connection | direct | Every gateway this phone can reach, and which one is Primary. Add, switch and remove them here. |
| At startup, return to the last-used gateway | Connection | direct | On (the default), a cold start opens the last-used gateway. Off, it opens Primary. |
| Allow self-signed certificates | Connection | both | Accepts a self-signed certificate on the gateway or homeserver. Off by default. |
| Homeserver URL | Connection | matrix | The Matrix homeserver's address. |
| Hermes Agent Matrix IDs | Connection | matrix | Which Matrix users are agents, so each gets its own colour. |
| Re-authenticate | Connection | matrix | Signs in again to the stored homeserver. |
| Hermes Link (live stream) | Connection | both | The connection to the keryx-stream plugin. Signed in straight to the gateway, it is only needed for the plugin's extras. Over Matrix, it carries live text, Tasks and Schedule. |
| Gateway URL | Connection | both | The plugin's address, `http://<gateway-host>:8646`, with its key and a **Test link** button. |
| Account | Connection | both | Who you are signed in as, and sign out. |
| Transport | Connection | both | Switches between Matrix and the direct gateway. |
| Theme | Appearance | both | Dark, light, or follow the system. |
| Text size | Appearance | both | Small, default or large. |
| Bubble style | Appearance | both | **Open** (the default since 3.2: the agent's words sit on the page, only yours are in a bubble), Gilded, Solid, Gradient or Glass. |
| Accent colours | Appearance | both | The palette, the accent and the second accent. |
| Haptic feedback | Appearance | both | Buzzes on or off. |
| Room transition | Appearance | both | How one chat gives way to the next, and how fast. |
| Loading animation | Appearance | both | What shows while the agent works: **Mascot** (the default since 3.2: the agent's own face), Caduceus, Quill, Constellation, Braille or Ember Drift. |
| Mascot | Appearance | both | A pet from the gateway's gallery for the drawer. |
| Language | Appearance | both | Follow the phone, or one of 31 languages. |
| Voice dictation | Voice | both | The speech-to-text server the microphone uses. |
| Voice replies | Voice | both | The voice server that reads replies aloud, or the phone's own voice. |
| Task alerts | Notifications | both | A notification when a task finishes, gets stuck or gives up. Checked every 15 minutes in the background, and more often while the app is open. It watches every gateway you added; the ones you are not signed in to right now need Hermes Link. |
| Push notifications | Notifications | matrix | The push server for Matrix messages. |
| Phone context | Phone context | both | What the phone may tell the agent: battery, time, place. Each has its own switch and all start off. |
| Texts | Phone context | direct | Lets the agent read and send your text messages. Off until you turn it on. Needs keryx-stream. |
| Biometric app lock | Privacy & lock | both | Fingerprint, face or PIN to open the app. While it is on, message text stays off the lock screen, the widget and the recent apps view. |
| End-to-end encryption | Privacy & lock | matrix | Encryption for the homeserver's rooms. |
| Archived sessions | Advanced | direct | Sessions you put away, and the way to bring them back. |
| Prune sessions | Advanced | direct | Deletes old, ended sessions in one go, after a preview. |
| Crash log | Advanced | both | The crash log kept on the phone, which you can share. |
| Take the tour | About | both | The quick and full tour, what's new, and the first-visit hints. |
| Version | About | both | Keryx's version, plus the gateway's when it is known. |

On the agent's page, under **Agent settings**:

| Row | Door | What it does |
|---|---|---|
| Show telemetry | both | Whether runtime footers and scheduled check-ins show as quiet status lines. |
| Reopen last chat on launch | both | Opens the chat you were in rather than the drawer. |
| Suggestions in empty chats | both | Ideas on a blank chat. The ones written from your own topics need keryx-stream. |
| New sessions use the last model picked | direct | On, a new chat uses the last model you chose. Off, it opens on the gateway's default. |

## How the fleet stores things

Each gateway row keeps its own half of the state, keyed by that row's id, so switching gateways does
not cross-contaminate. Under the active id live the seven direct-door credential keys
(`direct_api_key`, `direct_auth_mode`, `direct_access_token`, `direct_refresh_token`,
`direct_token_expires_at`, `direct_logged_in`) and the per-gateway ledger rows: `last_room_id`,
`temporary_session_ids`, the cron baseline and seen ids, `bot_seen_at`, `pinned_bots`,
`mission_events_cursor`, and Hermes Link's `gateway_url` / `gateway_api_key`. The hub snapshot cache is
keyed per gateway too, since `/api/status` is the same path on every one of them.

Fleet rows themselves follow the desktop's rules: names are unique case-insensitively and at most 64
characters, rows are deduplicated on the normalised URL (trimmed, trailing slashes stripped, scheme and
host lowercased), one row is always Primary, and only one row is active. The active row cannot be
removed; switch first.

The Hermes Link URL has a default. With no stored URL, the app takes the host you signed in to and tries
keryx-stream's port, 8646. If nothing answers there, it uses 8642, the port of Hermes' own API server. A
URL you typed is never changed.

## Phone context

All three are opt-in, all off by default, and their consent lives in its own preferences file so
clearing it does not disturb your account or theme. The throttle is a 30-minute minimum interval between
reports; battery is reported in 20-percent steps; place is the last-known coarse fix only (±1 km), never
a live location request, with a short geocode budget.

## Gateway environment variables

These belong to keryx-stream. Read fresh per request on the keryx-stream side, so a change lands on the next call without a restart.

| Variable | Effect |
|---|---|
| `KERYX_STREAM_FALLBACK_EDITS` | `1`/`true`/`yes`/`on` turns the no-subscriber fallback into throttled `m.replace` edits instead of one final message. Off otherwise. |
| `KERYX_TOOLSETS_LOCKED` | Comma-separated toolset names that cannot be disabled from the app. They report `locked: true`. |
| `KERYX_TOOLSETS_FORBIDDEN` | Comma-separated names that cannot be enabled from the app. |
| `KERYX_CONFIG_LOCKED` | Config knob names the app cannot write; those rows render read-only. |

## The gateway's own config block

The stream shape comes from `config.yaml`, not from the app:

```yaml
streaming:
  enabled: true
  transport: auto
  edit_interval: 1.2
  buffer_threshold: 60
```

Pets are configured in the same file (`display.pet.enabled`, `display.pet.slug`), the same keys the
desktop and TUI read, so every surface shows the same mascot. Everything pet-related fails open: no pet
configured, or any engine hiccup, answers `{"enabled": false}` and the phone draws nothing.

## Build-time properties

`Hermes-Chat/local.properties` is not committed and is read by the app module:

```
keryx.keystore=/absolute/path/to/release.keystore
keryx.keystore.password=…
keryx.key.alias=…
keryx.key.password=…
```

Absent those four, a release build signs with the debug keystore, on purpose. See
[building.md](building.md).
