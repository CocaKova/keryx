<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="assets/hero-dark.svg">
    <img alt="Keryx: an Android app that reaches a Hermes gateway directly or through a Matrix homeserver; over Matrix, live text comes from the keryx-stream plugin" src="assets/hero-light.svg" width="100%">
  </picture>
</p>

<p align="center">
  <a href="https://github.com/CocaKova/keryx/actions/workflows/ci.yml"><img alt="CI" src="https://github.com/CocaKova/keryx/actions/workflows/ci.yml/badge.svg"></a>
  <a href="https://github.com/CocaKova/keryx/releases/latest"><img alt="Latest release" src="https://img.shields.io/github/v/release/CocaKova/keryx?label=APK&color=3ddc84"></a>
  <img alt="Android 8.0+" src="https://img.shields.io/badge/Android-8.0%2B%20(minSdk%2026)-3ddc84">
  <img alt="Kotlin 2.4, Compose" src="https://img.shields.io/badge/Kotlin-2.4%20%C2%B7%20Compose-7f52ff">
  <a href="https://github.com/CocaKova/keryx-stream"><img alt="Gateway plugin: keryx-stream" src="https://img.shields.io/badge/gateway%20plugin-keryx--stream-555"></a>
  <a href="LICENSE"><img alt="License: MIT" src="https://img.shields.io/badge/license-MIT-blue"></a>
  <a href="docs/THIRD-PARTY.md"><img alt="Third-party credits" src="https://img.shields.io/badge/credits-THIRD--PARTY.md-555"></a>
</p>

**Keryx is an Android app for watching and steering your own [Hermes](https://github.com/NousResearch/hermes-agent) agent while it works.**

Give your agent a job and put the phone away. While it runs, Keryx keeps a live notice of the
job, and the chat shows its plan (the Flight Plan) ticked off step by step. When it wants to do
something risky it asks first, and you can answer from the lock screen. Longer jobs go on the Tasks board as
cards your agents work through. Scheduled jobs and what each run turned up are under Schedule.
Several agent profiles can share one group chat. Under all of that it reads a turn properly: folded
reasoning, tool cards with their output, then the reply, streamed as it is written.

It talks to a Hermes gateway you run yourself, either straight to the gateway or through a
Matrix homeserver. It isn't tied to one setup: any hermes-agent gateway and any Matrix
homeserver will do.

**Credits.** The math typesetter is ported from [Kai](https://github.com/SimonSchubert/Kai) by
Simon Schubert (Apache-2.0). The KERYX wordmark is set in [Cinzel](https://github.com/NDISCOVER/Cinzel)
by Natanael Gama (OFL-1.1). The tour speaks Hermes' own `gui_tour` protocol, and the media tags,
reasoning-effort scale and tool verbs match Hermes Desktop, by Nous Research (MIT).
[THIRD-PARTY.md](docs/THIRD-PARTY.md) lists everything taken from elsewhere and what changed.

Keryx is a personal project. It is not affiliated with or endorsed by Nous Research.

<p align="center">
  <img src="docs/img/demo-at-work.jpg" align="top" alt="An agent mid-job: its Flight Plan at 2 of 4, a tool card, and an approval for a recursive delete with Allow once, Session, Always and Deny" width="200">
  <img src="docs/img/drawer.jpg" align="top" alt="The drawer: chats with tinted monograms, a ring on the one at work, and the Needs you and Running filters" width="200">
  <img src="docs/img/mission-story.jpg" align="top" alt="A task card opened: what is going on in one line, the task, and what happened" width="200">
  <img src="docs/img/space-hint.jpg" align="top" alt="The first visit to Tasks: a spotlight on the header says what the space is for" width="200">
  <br><sub>The demo, no gateway needed: an agent asking before a risky step · the drawer · a task card · a place explaining itself on the first visit. Taken in 3.0, so some
  names and layouts have changed since.</sub>
</p>

## Try it without a gateway

Install the app and tap **Look around first** on the welcome screen. You get a demo gateway that
runs on the phone: an agent in the middle of a job, its plan, an approval to answer, a page it
wrote, a Tasks board and a few bots, with a short tour over all of it. Nothing leaves your
phone. When you're ready, the tour ends on **Connect your gateway**.

## Install

You need a phone on Android 8.0 or newer.

- **With [Obtainium](https://github.com/ImranR98/Obtainium)** (updates arrive on their own): add
  an app with the source URL `https://github.com/CocaKova/keryx`. Test builds are published as
  pre-releases; turn on Obtainium's "Include prereleases" for Keryx if you want those too.
- **By hand:** download the APK from the
  [latest release](https://github.com/CocaKova/keryx/releases/latest) and install it, or with the
  phone on adb:

  ```bash
  adb install -r keryx-<version>.apk
  ```

Keryx is not on Google Play. Every release is signed with the same certificate (an Android debug
certificate, not a store key), so an update installs over the app you have and keeps your
sign-in. To check that a download came from here,
its signer's SHA-256 is
`6d2e9625e319f6bad6538a98e0a3d8e10ee364a0667974ae1b0435b48c82ad51`
(`apksigner verify --print-certs keryx-<version>.apk`).

## Connect your Hermes

You need a Hermes that is running and that your phone can reach. Nothing has to be added to it.

1. In Keryx, tap **Connect your gateway** and type your Hermes' address: the one Hermes Desktop or
   the web app uses, on port 9119 unless you changed it.
2. If your Hermes has a sign-in page, it opens in your browser. If it doesn't, enter its API key.

That gives you chat with live text, Schedule, Tasks, Projects, bots, sessions, skills, tools, logs
and pets. This was tested on a plain Hermes 1.0; an older Hermes still chats, but may need the
plugin below for some of the rest.

You can also connect through a Matrix homeserver: pick **Matrix** on the sign-in screen.

### Optional: the keryx-stream plugin

[keryx-stream](https://github.com/CocaKova/keryx-stream) is a plugin for your Hermes. It adds:

- pairing by QR code
- live text when you connect over Matrix
- Code (review, commit and push the agent's changes)
- your phone's text messages, if you turn them on
- the agent pointing at things in the app
- suggestions written for you in empty chats
- the exact thinking levels your model takes, and switching between local models
- the gateway settings and raw config editor, a skill's side files and deleted skills
- choosing which updates your Hermes follows, and alerts for one task sent to a chat

To install it on the gateway's machine (hermes-agent 0.21.3 or newer):

```bash
git clone https://github.com/CocaKova/keryx-stream.git
cd keryx-stream
./install.sh
hermes plugins enable keryx-stream
hermes gateway restart
```

Hermes loads a plugin only once it is enabled. Then pair the phone:

```bash
hermes keryx pair
```

In Keryx, tap **Connect your gateway › Scan a pairing code** and scan it, then sign in to your
gateway as usual. If the code was printed on the phone itself (over SSH), use **Use a screenshot**
instead. The phone gets a token of its own; `hermes keryx devices` lists paired phones and
`hermes keryx revoke <id>` unpairs one.

If you connect over Matrix, Tasks and Schedule reach Hermes' own API server through the plugin, and
a fresh Hermes doesn't run one. Set `API_SERVER_ENABLED=true` and an `API_SERVER_KEY` in
`~/.hermes/.env`, then restart the gateway.

The longer walkthrough, including how to reach a gateway that only listens on its own machine, is
in [getting-started.md](docs/getting-started.md) and [gateway-setup.md](docs/gateway-setup.md).

## What it does

- **A tour, and an agent that can point.** A quick or full tour of the app lives in
  Settings › About, and each place explains itself the first time you open it. Connected straight
  to your gateway, with keryx-stream installed, ask your agent "where are my scheduled jobs?" and it can
  highlight the place on the phone.
- **A parser built for agent output.** Folded reasoning, grouped tool runs with verdicts, structured
  JSON as cards, footers and cron check-ins as quiet status lines. Sortable GFM tables, scrollable
  code blocks with copy, repaired code fences, typeset math (ported from Kai, see Credits), Mermaid
  diagrams, and fences the agent can draw with: charts, diffs, timelines, progress, swatches,
  cards, SVG.
- **Live streaming.** Text shows as it is written. Signed in to your gateway, that needs nothing
  extra. Over Matrix, it comes through keryx-stream's
  side-channel while the room itself still gets one final message per turn, so it isn't flooded
  with edits.
- **Notifications you can answer.** Reply inline from the lock screen; approvals and option
  buttons arrive as structured choices, and nothing runs until you tap.
- **What the agent makes shows up by itself.** Pictures, video, audio, web pages, PDFs and 3D models
  appear under the reply. STL, OBJ and 3MF files open in a viewer you can turn and zoom.
- **Places, not tabs.** Bots, Tasks, Schedule, Projects and Settings along the bottom of the drawer,
  and one search over chats, messages and files. It works from an index on the phone, so it answers
  with the gateway down. Code opens from that search, and one phone can hold several gateways.
- **A hand on the running turn.** Open the turn in progress full screen and steer it, or open one
  helper's own page and steer or stop that helper alone. Crew lists every helper that is out.
- **Buttons of your own.** Turn something the agent did into a button that runs again without it.
  Hold the small face by the message box to reach them, or use the Quick Settings tile.
- **Reach it from outside the app.** A home-screen widget, and a tile that sends your agent a note.

<p align="center">
  <img src="docs/img/steer.jpg" align="top" alt="Steering a running turn from the composer" width="200">
  <img src="docs/img/reasoning-dial.jpg" align="top" alt="The reasoning dial" width="200">
  <img src="docs/img/model-picker.jpg" align="top" alt="The model picker" width="200">
  <img src="docs/img/bots.jpg" align="top" alt="The bot roster" width="200">
  <br><sub>Steer a running turn · the reasoning dial · the model picker · the bot roster (older
  screenshots). More in <a href="docs/features/controls.md">controls</a> and <a href="docs/features/spaces.md">spaces</a>.</sub>
</p>

Every feature has a page in the [docs](docs/README.md); [configuration.md](docs/configuration.md)
lists every settings row and the gateway knobs. What changed in each release is in the
[changelog](docs/CHANGELOG.md).

## Privacy

- Keryx talks to the gateway or Matrix homeserver you connect it to. There are no analytics, no
  ads and no crash-reporting service. A crash log is kept on the phone, and you share it yourself
  from Settings › About if you want to report a bug.
- Optional extras send data only where you point them: voice dictation to the speech-to-text
  server you set, spoken replies to the voice server you set (or the phone's own voice), and
  Matrix push notifications through the push server you set.
- Phone context (battery level, local time, a coarse location) is off by default. When you turn one
  on, it rides inside your own message, only when you press send.
- An image the agent puts in a reply is loaded from wherever its link points.
- Pairing reads the QR code on the phone. The camera is used only when you tap Scan, and nothing
  is kept.
- The demo runs entirely on the phone.

## Limitations

- **Android only.** The shared `:core` module is Kotlin Multiplatform and also targets iOS, but there
  is no iOS or desktop app.
- **Tested on a small setup.** It is developed against one self-hosted Hermes gateway and checked on
  a real phone and an emulator. Other homeservers, gateways and phones should
  work but get less exercise. [troubleshooting.md](docs/troubleshooting.md) lists the failures seen
  so far.
- **Most screenshots are older than the app.** The text describes 3.2; the
  [docs index](docs/README.md) lists which pictures have fallen behind.

## Repository layout

| Directory | What it is |
|---|---|
| `Hermes-Chat/` | The Android app: `:app` (Compose + the Trixnity Matrix SDK) and `:core` (Kotlin Multiplatform, no Android imports) |
| `Hermes-Chat/hermes-plugin/keryx-stream/` | An older in-tree copy of the gateway plugin. Install the standalone [keryx-stream](https://github.com/CocaKova/keryx-stream) instead |
| `tools/` | `ship.sh`, the build check. Its contract is in [`tools/README.md`](tools/README.md) |
| `docs/` | User documentation |
| `Hermes-Chat/docs/` | Internal build plans and pass notes (design history, not user docs) |

## Building

JDK 17, Android SDK 36. `tools/ship.sh` runs the unit tests and assembles the APK, and ends in one
of three verdicts (`GREEN`, `RED`, or `AMBER` when a stage couldn't run at all):

```bash
tools/ship.sh              # unit tests + debug APK
tools/ship.sh --smoke      # ... plus the on-device canary (needs a phone on adb)
tools/ship.sh --release    # ... assemble release instead of debug
```

There is no emulator on arm64 Linux, so on an arm64 host the canary needs a real device. CI runs
the `:core` and `:app` unit tests, a debug build, and the in-tree plugin's pytest suite on every
push. [building.md](docs/building.md) covers modules, signing and CI in detail.

The gateway half was first proposed upstream as
[NousResearch/hermes-agent#57091](https://github.com/NousResearch/hermes-agent/pull/57091). Hermes
keeps third-party integrations out of core, so it lives as the standalone plugin, built on the
stream observer hooks Hermes ships.

## License

Keryx is MIT licensed, see [LICENSE](LICENSE). It includes the math typesetter from
[Kai](https://github.com/SimonSchubert/Kai) by Simon Schubert (Apache-2.0) and the
[Cinzel](https://github.com/NDISCOVER/Cinzel) typeface by Natanael Gama (OFL-1.1).
[THIRD-PARTY.md](docs/THIRD-PARTY.md) lists everything taken from elsewhere and what changed.

---

<p align="center">
  <a href="https://x.com/CocaKova">@CocaKova on X</a> · <a href="https://github.com/CocaKova">CocaKova on GitHub</a> ·
  <a href="docs/CHANGELOG.md">Changelog</a>
</p>
