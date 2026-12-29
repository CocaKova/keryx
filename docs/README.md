# Keryx docs

Keryx is a native Android chat client for [Hermes](https://github.com/NousResearch/hermes-agent)
agents. You sign in straight to your own Hermes gateway, or reach it through a Matrix homeserver.
It draws the agent's turns as structured cards instead of walls of text. The app is one APK.

Signed in straight to the gateway, a stock Hermes needs nothing added: live text, Schedule, Tasks,
sessions, skills, tools, logs and pets all work. The keryx-stream plugin is for extras, and for live
text over Matrix. [Gateway setup](gateway-setup.md) lists what it adds.

This folder is the user documentation. It describes 3.2. What changed in each release is
in the [changelog](CHANGELOG.md). The screenshots are older than the text (listed at the end).

Places were renamed in 3.2. Runs is Schedule, Missions is Tasks, Archive is Search, Shipyard is Code,
Gateway is Connection, Tap-In is Watch it work, Companion is Mascot and Senses is Phone context.

## Pages

| Page | What it covers |
|---|---|
| [Getting started](getting-started.md) | Install the APK, make the first connection, tell whether it worked |
| [Gateway setup](gateway-setup.md) | The Hermes side: what works with nothing added, what the keryx-stream plugin adds, reaching your gateway from a phone |
| [Concepts](concepts.md) | The two ways to connect, rooms and sessions, streaming over Matrix, following chats that run elsewhere |
| [Chat and rendering](features/chat-and-rendering.md) | The transcript: replies, thinking, tool cards, helpers, files the agent made, tables and code blocks |
| [Streaming](features/streaming.md) | How live text reaches a Matrix room through keryx-stream |
| [Controls](features/controls.md) | Your own buttons, command palette, steer, model picker, thinking levels, share sheet, assistant |
| [Notifications and hands](features/notifications-and-hands.md) | The quiet shade, one-tap answers, the `⟦keryx:…⟧` markers, built-in ntfy push |
| [Watch it work](features/tap-in.md) | The running turn, full screen: what it is thinking, its tools and its helpers; steer it, or steer or stop one helper |
| [Places](features/spaces.md) | Search, Tasks, Schedule, Projects, Bots, Crew, the agent's page, Code, the page viewer |
| [Home screen](features/home-screen.md) | The widget, the note tile and the button tile |
| [Configuration](configuration.md) | Every settings row, the Hermes Link fields, the gateway environment variables |
| [Troubleshooting](troubleshooting.md) | Real failures seen in this app, each with cause and fix |
| [Building](building.md) | Modules, JDK/SDK versions, the ship gate and its three verdicts, signing, CI |
| [Architecture](architecture.md) | The layer map, both transports, the wire protocols, one turn end to end |
| [Changelog](CHANGELOG.md) | Per-version history, newest first |

The build-plan notes in `Hermes-Chat/docs/` are internal design history. They are not required
reading and sometimes differ from what shipped; the pages here are checked against the source.

## Stale screenshots

Every image in `img/` was taken in 3.0 or earlier. 3.2 renamed places, moved the drawer's doors to
the bottom edge, and took the agent's replies out of their bubbles, so all of them look different
now. These are the ones that mislead most and should be retaken first:

| Image | What changed |
|---|---|
| `drawer.jpg` | doors along the bottom edge, one search field, filters under it, places renamed |
| `gateway-panel.jpg` | now the agent's page: its face, three quick actions, three groups |
| `account-transport.jpg`, `gateway-test-link.jpg` | Settings › Connection is one page; Account and Hermes Link are cards on it |
| `missions-new.jpg`, `mission-story.jpg`, `space-hint.jpg` | Missions is Tasks, with new header and bottom bar |
| `shipyard.jpg` | Shipyard is Code; one Commit or Push button in the bottom bar |
| `bots.jpg` | calm rows, a menu on a long press, New agent in the bottom bar |
| `demo-at-work.jpg`, `chat-folded.jpg`, `turn-anatomy.jpg` | replies sit on the page; finished steps fold into "Worked for" |
| `steer.jpg` | the agent's face stands by the composer; the top bar shows the work, not a cloud |
| `controls-panel.jpg`, `context-ring.jpg` | page header and spacing |
| `model-picker.jpg`, `reasoning-dial.jpg` | small changes only |

Missing entirely: Schedule's Today, Crew, helpers under a reply, the ring of buttons, the 3D viewer,
photo stacks, the call screen, the widget and the tiles.
