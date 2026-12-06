# How Keryx should feel

Keryx should feel like one object you hold, not a set of screens. It should be fluid,
physical and a little playful. This page is the standard every screen, sheet and card is held
to. Read it before you build anything that moves, opens or responds to a touch.

## The five rules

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

## Signature moments

One per surface. Status: planned, building, shipped.

| Surface | Moment | Status |
|---|---|---|
| Chat: photos | Photos in one message form a stack you flick through. Tap to open full screen, where they grow from the stack, swipe between them, and drag down to put them back. | building |
| Chat: the agent working | The mascot is the working indicator. It leans in while you type, swirls while it thinks, scatters into the reply, and hops when done. | planned |
| Chat: tools | Many tool calls form a deck. The top card is the one running; tap to fan the deck out. | planned |
| Chat: rich blocks | Progress fills, charts draw and numbers count up as they scroll in. | planned |
| Drawer / sessions | Pull past refresh and the mascot stretches out: release for a new chat, pull further for a call. | planned |
| Bots | Mascots react when tapped. Changing a look rebuilds the dots into the new face. | planned |
| Missions | Cards are thrown between lanes and flip over to show their trail. | planned |
| Runs | A running job has a live pulse. Flick a job sideways to pause it. | planned |
| Projects | Opening a project fans its sessions out of the card. | planned |
| Shipyard / Gateway | The gateway's health as a heartbeat, not a status word. | planned |
| Call | The mascot becomes an orb that answers both voices. | planned |
| Agent page | Memory as cards you flip through; skills open from their tile into the editor. | planned |
| Settings | Switches snap; a theme change ripples out from the finger. | planned |
| Archive | Archiving drops a session into the archive; pull it back out. | planned |
| Lock screen | The agent's live progress as a status-bar chip (Android 16 Live Updates). | planned |
| Welcome / pairing | The mascot draws itself while you pair and comes alive when the link completes. | planned |

## The ratchet

`tools/feel_check.py` counts the places that break the rules a machine can see. The ship
gate runs it as the **feel** stage, against `tools/feel-baseline.json`:

- `timed-motion`: a tween or keyframes that is not a loop
- `adhoc-spring`: a spring tuned on the spot instead of one of `KeryxMotion`'s
- `raw-haptic`: a buzz outside `KeryxHaptics`
- `stuck-dialog`: a full-screen Dialog, which can't grow from its source or be dragged away
- `leaves-app`: a file or link handed to another app

A count that rises fails the gate. A count that falls is progress, so lock it in with
`tools/feel_check.py --update`; the baseline only ever goes down. A real exception says why
on the line with `// feel: <reason>` (or on the line above it) and is then not counted.
`--list` prints every counted place.

## Checklist for a screen

- [ ] Every move uses a `KeryxMotion` spring; it redirects when touched mid-way.
- [ ] It opens from what was tapped and closes back into it, and predictive back previews that.
- [ ] Sheets, cards and full-screen views can be dragged away.
- [ ] Pressed surfaces sink; long-press does something useful.
- [ ] Waiting shows life, not a bare spinner.
- [ ] Nothing leaves the app unless leaving is the point.
- [ ] Its one signature moment works, and stills under Reduce motion.
- [ ] `feel` stage green, and the baseline lowered if anything improved.
