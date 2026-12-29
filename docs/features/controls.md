# Controls

The things you operate from the message box and the top bar: your own buttons, the slash palette, steer,
the model picker, the thinking levels, the share sheet, the assistant doorway, and the hands. For what the
instruments read, see [chat-and-rendering.md](chat-and-rendering.md).

## Your own buttons

A button repeats something the agent did, without the agent. It needs a direct connection to your gateway.

- **Make one.** Hold a message where you asked for something the agent then did, and tap **Button**. The
  agent writes one command that does the job and checks that it worked. You see its name, one sentence about
  what it does, and the command under **Show command**. If it can't be a fixed command, the agent says why.
- **Run one.** Hold the small face next to the model name. Your buttons fan out over it. Slide to one and let
  go. A tap on the face works too: the buttons stay open until you tap one.
- **Keep or change one.** **More** opens all of them, with a search. Hold a button there to keep it on the
  ring, rename it or delete it.

A button for something with two states, like on and off, checks the state first and reads as what a tap will
do. Buttons that delete, shut down or push something ask before every run. There is also a
[Quick Settings tile](home-screen.md#the-button-tile).

## Command palette

Typing `/` in the composer opens the palette over the composer. It filters as you type and sorts by
recency first, then by match. A command with an argument placeholder fills the composer on tap; one
without arguments sends at once.

The palette lists what is installed on the connected gateway, with descriptions and aliases: its built-in
commands, its skills, and any a plugin added. On the direct door the gateway answers this itself. Over
Matrix the list comes from keryx-stream. Until an answer lands, you see a short built-in list:

| Command | Does |
|---|---|
| `/new` | Start a fresh conversation |
| `/compress` | Compress / summarize this thread |
| `/handoff` | Hand off context to a new session |
| `/steer` | Steer the agent mid-task |
| `/think` | Ask for deeper reasoning |
| `/model` | Switch the active model |
| `/reset` | Reset the agent's working state |
| `/help` | List what this agent can do |
| `/status` | Show agent + system status |
| `/memory` | Recall or edit long-term memory |
| `/tools` | List available tools |

## Steer

`/steer <text>` lands a course correction on a turn that is already in flight, without restarting it.
On the direct door it is the `session.steer` RPC; on the Matrix door it travels as a normal command
message. The thinking levels and the model picker use `config.get` / `config.set` and
`model.options` / `prompt.submit` respectively, so most of what feels like typing is one JSON-RPC
request on the same socket the stream rides.

The full method list the direct door speaks is in [architecture.md](../architecture.md).

<p align="center">
  <img src="../img/steer.jpg" alt="The composer in steer mode while a turn runs" width="260">
  <br><sub>Mid-turn: the composer reads <b>Type to steer this turn…</b>, and send becomes stop. (Older screenshot: the top bar shows the work now, not a cloud.)</sub>
</p>

## Model picker

The picker reads the gateway's own catalog (`/api/model/options`), so it shows what *this* gateway can answer for,
not a hardcoded list. The grouping is: this machine first, then cloud logins, then aggregators split
by lab, newest featured with the tail folded. It carries prices and free-tier gating from the catalog,
search, and a recents row.

One setting matters here, **New sessions use the last model picked** (on the direct door). Off, a new
chat opens on the gateway's configured default brain. On, it opens on whatever you last chose.

<p align="center">
  <img src="../img/model-picker.jpg" alt="The model picker sheet" width="260">
  <br><sub>The model picker: the brain in use, recents, then every provider the gateway offers.</sub>
</p>

## Thinking levels

The dial is the `reasoning` config key, read with `config.get` and written with `config.set`, scoped
per session when a `session_id` rides along and global when one does not. With keryx-stream, the app
knows which levels the model really takes and offers those:

- A local brain behind an `enable_thinking` switch answers as `binary`: two positions, shown as
  **Off** and **On**.
- A cloud provider answers as `effort`, with the full scale: `minimal`, `low`, `medium`, `high`,
  `xhigh`, `max`, `ultra`. `none` is a separate state (thinking off), not a level on the scale.
- Neither: `none`.

Without keryx-stream, you get the general scale and Hermes decides what to do with it.

The fallback value when neither the session nor the profile names one is `medium`. The capabilities
probe also reports whose dial it is, `scope: "session"` or `"global"`, so a picker opened from a room
that chose a cloud model does not show the global default's ladder.

An unknown level comes back as RPC error `4002` rather than landing silently.

<p align="center">
  <img src="../img/reasoning-dial.jpg" alt="The reasoning dial opened from the composer" width="260">
  <img src="../img/controls-panel.jpg" alt="The Controls panel: reasoning ladder and gateway settings" width="260">
  <br><sub>The dial from the composer, and the same levels on the agent's page, under Controls.</sub>
</p>

## What each page asks the gateway for

Signed in straight to the gateway, Keryx asks the gateway's own routes for jobs, tasks, sessions, skills,
toolsets, logs and pets. Nothing has to be added for them. keryx-stream is asked first only where it knows
more: a task card's own words, a skill's side files, the toolsets one chat uses, and the thinking levels a
model takes. If it isn't there, the gateway's own answer is used.

These come from keryx-stream alone, and are missing without it:

| What | Routes |
|---|---|
| Gateway settings and the raw config editor | `/keryx/config`, `/keryx/config/raw` |
| Switching between local models | `/keryx/brains`, `/keryx/brain` |
| Deleted skills and a skill's side files | `/keryx/skill-trash/*`, `/keryx/skills/{name}/file` |
| Code | `/keryx/git/*` |
| Which updates Hermes follows | `/keryx/update/channel` |
| Suggestions written for you | `/keryx/suggestions` |
| Alerts for one task, into a chat | `/keryx/kanban/subs` and each card's `subscribe` |
| Texts | `/keryx/phone/respond`, `/keryx/rcs/*` |

The raw config editor notices when the file was changed elsewhere since you opened it, and it asks before
saving something that looks cut short.

## Share sheet

Keryx registers as a share target. Text and links, plus images, video, audio and application files,
arrive as one turn. A note you type rides as an MSC2530 caption on the first attachment, so "what's
this? + image" reaches the agent as a single message rather than two. The share flow has its own
activity, so a share never disturbs the main task stack.

## Assistant doorway

Set Keryx as the device's assist app and a long-press on home summons the agent from any screen, with
the composer ready and the nav stack collapsed to the chat floor. It is a plain `ASSIST` intent
handler; no accessibility service is involved.

## The hands

The agent proposes phone actions inside its text with `⟦keryx:do|…⟧` markers. Each becomes a tile in
the bubble and a button on the notification, and the tile performs its action **on a tap**. The tap is
the consent: nothing runs by itself, nothing runs twice.

The kinds, straight from the parser:

| Kind | Shape |
|---|---|
| `url` | `url|https://…` |
| `dial` | `dial|+15125550100` |
| `sms` | `sms|+1…|body` |
| `email` | `email|to|subject|body` |
| `calendar` | `calendar|title|start|end|where` (ISO date-times, end and where optional) |
| `alarm` | `alarm|HH:MM|label` (24 h) |
| `timer` | `timer|10m|label` (seconds, or `Nh`/`Nm`/`Ns`; `1:30` is m:ss) |
| `navigate` | `navigate|place or address` |
| `search` | `search|query` |
| `play` | `play|song or artist` |
| `open` | `open|App name` |
| `copy` | `copy|text` |
| `torch` | `torch|on` / `torch|off` |
| `share` | `share|text` |

Every kind takes exactly one primary argument; some carry one to three more. Arguments are trimmed,
an empty trailing one is dropped, and each kind validates what it accepts: an alarm at `25:99`, a
timer of `soon`, a torch set to `maybe`, a URL without a scheme, a calendar start that is not an ISO
date-time, all parse to *not an action*, and the marker then stays literal text so you can read what
was asked and see that nothing ran. A message carries at most four tiles.

The hands ride on system intents only: `VIEW`, `DIAL`, `SENDTO`, `WEB_SEARCH`, `SET_ALARM`,
`SET_TIMER`, calendar insert, media play-from-search, and launcher lookup for `open`. A timer's length
is bounded by what the clock's `EXTRA_LENGTH` can hold (`2147483647` seconds); anything longer is not
a duration and does not land.

## Ask and voice

`⟦keryx:ask|A|B|C⟧` becomes one-tap option buttons on the notification and reply chips in the bubble.
They answer the agent's blocking question without opening the app; see the shade in
[notifications-and-hands.md](notifications-and-hands.md).

`⟦keryx:voice⟧` marks a reply as spoken-call text, and the built-in TTS engine reads it. Voice input
is the microphone on the composer (dictation via the gateway's STT); the two are separate switches in
Settings → Voice.
