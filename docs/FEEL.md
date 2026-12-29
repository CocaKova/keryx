# How Keryx should feel

Keryx should feel like one object you hold, not a set of screens. It should be fluid,
physical, a little playful, and calmly organised. This page is the standard every screen,
sheet and card is held to. Read it before you build anything that moves, opens or responds
to a touch.

## The six rules

1. **Physical.** Things have mass. A move from A to B is a spring from `KeryxMotion`, so a
   second touch mid-way redirects it with momentum instead of restarting it. A timed `tween`
   is only for loops (breathing, blinking) and for colour or alpha-only fades a spring can't
   carry. Motion follows the finger 1:1 while it is down, and the release carries the fling's
   speed.
2. **Continuous.** Everything opens from the thing you tapped (`KeryxPress`, `containerReveal`)
   and closes back into it. A photo grows out of its thumbnail and shrinks back into it. You
   should never wonder where something came from or where it went.
3. **Touchable.** If you can see it, you can move it. Every sheet, card and full-screen view
   leaves by a drag as well as by a button. Lists stretch at their ends. Pressed surfaces sink
   (`keryxPressScale`). Long-press shows what a thing can do.
4. **Alive.** The agent's state shows as life (the mascot, live blocks, motion) rather than as
   spinners and status words. Waiting should look like something is happening, because it is.
5. **Self-contained.** Files, links and media open inside Keryx. You leave the app only when
   leaving is the point: sharing, directions, a sign-in that belongs in the system browser.
6. **Ordered.** Everything lines up, so the app reads as organised before you read a word.
   - **One grid.** Every gap is a multiple of 4 dp, from `KeryxSpacing` (hairlines of 1–2 dp
     aside). One radius scale (`KeryxRadius`), one type scale (`KeryxType`).
   - **One margin.** Content sits `KeryxSpacing.gutter` (16 dp) from the screen's edge on every
     place, sheet and dialog, and icons in the header sit on that same line.
   - **Grouped.** Rows that belong together sit in one inset group under one small label
     (`KeryxHubGroup` + `KeryxSectionHeader`), groups `KeryxSpacing.group` apart. Nine equal
     tiles read as nine equal things; three labelled groups read as a map. No card in a card.
   - **One row.** A row is leading icon or face, title, an optional one-line subtitle, and one
     trailing thing (a value, a switch or a chevron). It is at least `KeryxSpacing.rowMin`
     (48 dp) tall, and the whole row is the target: a switch row flips from anywhere on it.
   - **Chrome lives on the edges.** Bars run the full width of the edge they sit on (the
     drawer's dock, a place's action bar) and content fades as it slides under them, so the
     controls read as part of the app's frame, not as things floating on the page.
   - **The agent writes on the page.** Its words are not in a bubble; only what you said is.
     A turn that arrives in pieces reads as one turn, with one clock under its last piece.
   - **One primary action** per screen, always in the same seat. Everything else goes behind
     a ⋯ menu or a long-press. A row offers one tap; its other actions live on its page.
   - **The common case first.** What most people need most days is on the page; the rest is one
     "Advanced" row away. Chips and badges only where they change what you do next.

**Restraint.** Each surface gets **one** signature moment. Delight that is everywhere stops
being delight. Haptics stay inside the three-tick vocabulary (`KeryxHaptics`: commit, press,
completion), and Reduce motion stills every flourish while keeping the meaning.

## The vocabulary

Use these instead of tuning things on the spot. They live in `KeryxDesign.kt`,
`KeryxPress.kt` and `KeryxHaptics.kt`.

| Need | Use |
|---|---|
| Something arrives, or a gesture is released | `KeryxMotion.settle` (soft, slight overshoot) |
| Something leaves | `KeryxMotion.leave` (quick, no bounce: leaving never feels slower than arriving) |
| Layout makes room | `KeryxMotion.glide` (critically damped) |
| A row or card appears in place | `keryxReveal()` / `keryxConceal()` |
| A chip, badge or tile appears as itself | `keryxPop()` / `keryxVanish()` |
| A pressed surface | `keryxPressScale` |
| A page or place opens | `KeryxPress` + `containerReveal` (grows from what was tapped) |
| A buzz | `LocalKeryxHaptics`: `commit`, `press` or `completion`, nothing else |
| Reduced motion | `rememberReducedMotion()`: still the flourish, keep the state change |
| A gap, margin or row height | `KeryxSpacing` (`gutter`, `group`, `rowPad`, `rowMin`, or a step) |
| A list heading | `KeryxSectionHeader`, the one section voice |
| Rows that belong together | `KeryxHubGroup` with `KeryxHubRow`s and `KeryxHubDivider`s |
| A setting that is on or off | `SettingsSwitchRow` |
| A place's primary action | `KeryxEdgeBar`: a bar along the bottom edge, full width, in the thumb's seat |
| Everything else a screen can do | `KeryxMoreMenu` (the ⋯) |
| A menu from a long-press or a filter | `KeryxMenu` + `KeryxMenuRow`, anchored in a Box with what it opens from |
| A list that slides under a bar | `Modifier.keryxEdgeFade`: it fades at the edge, never sliced |

## Signature moments

One per surface. Status says what the code does today: shipped, partly shipped, or planned (not
built).

| Surface | Moment | Status |
|---|---|---|
| Chat: photos | Photos in one message form a stack you flick through. Tap to open full screen, where they grow from the stack, swipe between them, and drag down to put them back. | shipped (3.2.0-beta.1) |
| Chat: the agent working | The chat's own agent lives in the slot under the newest message: it leans in and nods while you type, pops into work when you send, ripples and sways while it thinks, and hops off when the turn shows its first sign of life. | shipped (3.2.0-beta.4) |
| Chat: buttons | Hold the agent's face by the composer: your buttons float up out of it onto a dotted arc. The one you aim at swells into a wax seal and, when you let go, presses like a stamp while a few ink motes drift up. | shipped (3.2.0-beta.13) |
| Chat: tools | Many tool calls form a deck. The top card is the one running; tap to fan the deck out. | planned. For now a finished turn's steps fold into one "Worked for" line (3.2.0-beta.26) |
| Chat: helpers | Each helper hangs off the reply on a line in its own colour, with a small light travelling along it. When it lands, the light becomes a knot that pops once. | shipped (3.2.0-beta.37) |
| Chat: rich blocks | Progress fills, charts draw and numbers count up as they scroll in. | shipped (3.2.0-beta.25) |
| Drawer / sessions | Pull past refresh and the mascot stretches out: release for a new chat, pull further for a call. | planned |
| Bots | Mascots react when tapped. Changing a look rebuilds the dots into the new face. | shipped (3.2.0-beta.25). A new look pops in as a whole face, not dot by dot |
| Tasks | Cards are thrown between lanes and flip over to show their trail. | partly shipped (3.2.0-beta.25): cards are dealt into their lanes and a moved card comes in from its old one. No flip |
| Schedule | A running job has a live pulse. Flick a job sideways to pause it. | shipped (3.2.0-beta.25) |
| Projects | Opening a project fans its sessions out of the card. | shipped (3.2.0-beta.25) |
| Code / Connection | The gateway's health as a heartbeat, not a status word. | shipped on Connection (3.2.0-beta.25). Code has no moment of its own |
| Call | The mascot becomes an orb that answers both voices. | shipped (3.2.0-beta.25) |
| Agent page | Memory as cards you flip through; skills open from their tile into the editor. | planned |
| Settings | Switches snap; a theme change ripples out from the finger. | shipped (3.2.0-beta.25; the whole app since beta.47) |
| Archive | Archiving drops a session into the archive; pull it back out. | planned |
| Lock screen | The agent's live progress as a status-bar chip (Android 16 Live Updates). | shipped (2.16) |
| Welcome / pairing | The mascot draws itself while you pair and comes alive when the link completes. | shipped (3.2.0-beta.25) |

## The ratchet

`tools/feel_check.py` counts the places that break the rules a machine can see. The ship
gate runs it as the **feel** stage, against `tools/feel-baseline.json`:

- `timed-motion`: a tween or keyframes that is not a loop
- `adhoc-spring`: a spring tuned on the spot instead of one of `KeryxMotion`'s
- `raw-haptic`: a buzz outside `KeryxHaptics`
- `stuck-dialog`: a full-screen Dialog, which can't grow from its source or be dragged away
- `leaves-app`: a file or link handed to another app
- `off-grid`: a padding, gap or spacer that is not a multiple of 4 dp
- `adhoc-radius`: a `RoundedCornerShape(n.dp)` instead of a `KeryxRadius` step

A rule added later starts from the count the app had that day, so adding a rule never fails
the gate by itself; from then on it only goes down.

A count that rises fails the gate. A count that falls is progress, so lock it in with
`tools/feel_check.py --update`; the baseline only ever goes down. A real exception says why
on the line with `// feel: <reason>` (or on the line above it) and is then not counted.
`--list` prints every counted place.

## Checklist for a screen

- [ ] Content on the 16 dp gutter; every gap on the 4 dp grid; rows at least 48 dp.
- [ ] Rows grouped under labels; one primary action; extras behind ⋯ or "Advanced".
- [ ] Every move uses a `KeryxMotion` spring; it redirects when touched mid-way.
- [ ] It opens from what was tapped and closes back into it, and predictive back previews that.
- [ ] Sheets, cards and full-screen views can be dragged away.
- [ ] Pressed surfaces sink; long-press does something useful.
- [ ] Waiting shows life, not a bare spinner.
- [ ] Nothing leaves the app unless leaving is the point.
- [ ] Its one signature moment works, and stills under Reduce motion.
- [ ] `feel` stage green, and the baseline lowered if anything improved.
