# Changelog

Newest first. Built from `git tag`, `git log`, and the version headers in the build-plan notes, with
each entry's facts cross-checked against the shipped source. Some versions never got a tag; those are
marked, and their numbers come from the version header in their own plan doc plus the commit that names
them.

## 3.2.1 · versionCode 224

Fixes a crash, and makes the full-screen page viewer safer. That is the one that opens a web page
your agent made. A page has to be on your Hermes, and you have to open it, for the viewer's fixes
to matter.

- Sending a message just as the agent's face hops off the screen no longer closes the app.
- A page that wants to read a note, a text file or another page saved beside it starts over with
  no internet. Before, it could have sent them somewhere. Files it had already loaded from the web,
  such as a chart library, still work; what it saves is gone when it closes.
- Data files named for what they hold, such as credentials or tokens, are never given to a page.
- A page can't submit a form to another address by itself. It could reach machines on your home
  network, and your Hermes, that way.
- A page can't put up a system box that asks you to type something.
- A page that runs out of memory shows an error instead of closing the app.

## 3.2.0 · versionCode 223

Keryx 3.2. The betas below have the detail; this is the whole release in one place.

**Works with today's Hermes**

- **Hermes 1.0.** New chats, sending, stop, steer, answering the agent, switching models, branch,
  undo, compress and moving a chat to a project all work on Hermes 1.0. Older versions keep
  working too.
- **Nothing to add for most places.** Sign in to your Hermes and Schedule, Tasks, sessions, skills,
  tools, logs and pets are there, with no plugin. The keryx-stream plugin is now only for extras:
  Code, phone texts, pairing by QR code, the agent pointing at things in the app, live text over
  Matrix, and a few settings.
- **Errors say what happened** and offer one fix, such as Try again, Compress or Sign in.

**Finding your way**

- **New names.** Runs is Schedule, Missions is Tasks, Archive is Search, Shipyard is Code, and
  Gateway is Connection.
- **The drawer is the map.** Bots, Tasks, Schedule, Projects and Settings sit along the bottom. One
  search field finds chats, messages, files and places.
- **Hold a row for its menu.** Lists are calmer, and what else a row can do is a long press away.
- **Schedule opens on Today:** what runs next, what already ran, and the reports you haven't read.
  Unread reports also show at the top of the drawer.
- **The agent has a page of its own.** Tap its face in the drawer. Settings is now only about the app.

**In the chat**

- **Replies sit on the page,** with no bubble, and the agent's own face shows while it works. Both
  are new defaults. If you had picked a bubble style or a loading animation, it stays; all of them
  are in Settings › Appearance.
- **What the agent makes shows up by itself.** Pictures, video, audio, web pages, PDFs and 3D models
  appear under the reply. STL, OBJ and 3MF files open in a viewer you can turn and zoom.
- **Helpers you can follow.** Helpers the agent sends out show under its reply. Tap one to see its
  work, steer it or ask it more. Crew lists everyone who is out, with a way to stop one or all.
- **Your own buttons.** Hold something you asked for and choose Button, and the agent turns it into
  a button that runs without it. Hold the small face by the message box to reach your buttons.
  There is a Quick Settings tile for them too.
- **Photos sent together form a stack.** Photos, GIFs and videos open from where they sit and close
  with a drag down.
- **A calmer fresh page.** A new chat offers two things to ask and, at most, one reminder. Turn
  them off in Settings if you want it blank.
- **Steadier streaming.** Text arrives at an even pace, finished steps fold into one "Worked for"
  line, and scrolling up reaches the start of long chats.

**Look and feel**

- Pages open from what you tapped and fold back into it. The glows and gradients are gone. The call
  screen is redrawn. Reduce motion stills all of it.

**Fixed since the last beta**

- In a bot's chat on Hermes 1.0, photos, files, steering, the model picker and the chat's settings
  work. They were refused.
- Stopping a helper only says it stopped when it did. If some had already finished, Keryx says how
  many it stopped.
- Run now no longer reports a failure when the job simply takes long.
- Task alerts still arrive after the phone has slept for hours.
- When Hermes can't be reached, Keryx says so instead of "Hermes Link is off".
- A call ends when the sign-in is refused, instead of listening to nothing.
- Notices show during a call, and no longer cover its buttons.
- A call held sideways shows Mute and End.
- The keyboard no longer covers the address you type when you sign in.
- With Hermes down, the first screen says so, and New session tells you instead of waiting.
- A finished answer could stay cut off partway until the app was restarted.
- Steering while the agent writes its last words no longer makes that answer vanish from the chat.
- A file you sent shows as a file when you reopen the chat, not as its raw text.
- New chat from the drawer opens sooner: the drawer closes as you tap, not after Hermes answers.
- Your own message always comes into view when you send it with the keyboard up.
- Sending from the first screen, with no chat open, starts a chat. It used to lose what you typed.
- The top bar no longer stays on "Working · 0:00" after a turn has ended.

## 3.2.0-beta.54 · versionCode 222 (pre-release)

- **A quote or a warning box looks right from its first word.** While it was still being written it
  showed as plain text with its marks, until the next paragraph began.

## 3.2.0-beta.53 · versionCode 221 (pre-release)

- **A finished helper stays in view.** "Worked for" folded helpers away with the other steps, so
  what one found disappeared as soon as the agent summed up. Helpers now sit between that line and
  the answer.
- A note Hermes adds under a helpers' report no longer reads as the last helper's words.

## 3.2.0-beta.52 · versionCode 220 (pre-release)

- **Schedule, Tasks and the rest work on a Hermes with nothing added.** Someone who only signed in
  had no Schedule and several empty pages, because Keryx asked the keryx-stream plugin or Hermes'
  API server for them. It now asks the gateway you signed in to. That covers Schedule, Tasks,
  sessions, skills, tools, logs and pets. Where the plugin knows more, Keryx still asks it first.
- Task alerts follow the sign-in too, and the agent's page shows the address you signed in to.

## 3.2.0-beta.51 · versionCode 219 (pre-release)

- **Crew is easier to read.** It opens on how many helpers there are and how they stand, then one
  short row each under the chat they came from. A helper that sent helpers of its own holds them
  folded.
- **Finished helpers stay for a while.** Tap one to read what it found.
- **Stop all helpers,** at the end of the page. It asks first.
- **Fixes.** On a gateway with several bots, a helper was listed once per bot. Stopping a helper's
  own helper didn't reach it.

## 3.2.0-beta.50 · versionCode 218 (pre-release)

- **Smoother streaming with some models.** Words that just missed a screen update waited for the
  next ones to arrive, so some models drew at half their speed. They now show at the next update.

## 3.2.0-beta.49 · versionCode 217 (pre-release)

- **Thinking no longer shows twice** in a chat the agent is working on from somewhere else.
- **Prices no longer turn a line bold.** Two dollar amounts in one line were read as a formula, and
  the bold marks between them were lost.

## 3.2.0-beta.48 · versionCode 216 (pre-release)

What a walk through every page on an emulator turned up.

- Search says who wrote each message again. On a direct gateway connection the speaker was never
  kept, so every row had an empty circle and its second line began with a stray dot. The first
  search after updating reads your chats once more to fill it in; saved messages are untouched.
- Schedule with Hermes Link off, or in the demo, says what the page is for and offers Connect,
  instead of a red line on an empty page.
- Projects says why it couldn't load. When the first try failed it stayed on "Loading projects…".
- Phone context no longer says it is end-to-end encrypted. It travels inside your messages, so it is
  as private as the connection they use. The note is also dark enough to read now.
- The last text box in a settings group keeps its corners.
- The connection dot under a chat's title has a name for screen readers, and the demo's line there
  is no longer blank.
- At large text sizes the unread counts, the task and schedule tabs and the search faces are no
  longer cut off.

## 3.2.0-beta.47 · versionCode 215 (pre-release)

The last glows are gone. Keryx draws in ink and hairlines, not light.

- The KERYX wordmark is one solid accent, with no sheen.
- The light that swept across arriving messages, task cards and the drawer is now a thin ink line
  that draws itself along the bottom edge and fades.
- An unread pinned chat shows a breathing hairline ring instead of a halo.
- Group lights, bot avatars, the new-task and new-job buttons, and the tool-card border are flat
  colour instead of gradients.
- Schedule's "Next up" card and its dot lost their shadow; the dot gets a hairline ring.
- The sheet handle, the jump-to-latest button and the reasoning menu use plain borders.
- A new theme or palette now spreads over the whole app from what you pressed, not just over the
  Appearance page.
- The call is no longer a separate window. It opens over the whole app from the call button,
  back ends it, and the screen stays on while it shows.

## 3.2.0-beta.46 · versionCode 214 (pre-release)

A bug sweep across the whole app: 77 fixes, no new features.

- **Privacy.** With the app lock on, message text no longer shows on the lock screen, in the
  home-screen widget or in the Recents thumbnail. When the agent drafts a text to a person, a
  group whose name contains that person's name is no longer the default choice.
- **Calls keep listening.** The microphone no longer goes deaf once the screen turns off: the
  screen stays on during a call and the call holds the microphone for its whole length.
- **Messages land where they belong.** Photos staged in one chat no longer send in the next one,
  and a dictation that finishes after you switch chats is dropped instead of landing in the new
  one. Sending while a reply streams can no longer leave a "sent" message that never went out.
  Stopping a turn and quickly sending again no longer cuts the new reply short or shows it twice.
  After a reconnect, a chat can no longer go quiet with its replies stuck out of sight.
- **Gestures settle.** A job row flicked on Schedule springs home instead of sticking. A back swipe
  you change your mind about returns the page to full size. The call screen, photo stack, pairing
  scanner and photo pinch no longer get stuck or lag behind the finger. Swipe to reply works in
  right-to-left languages without taking over the drawer swipe.
- **Smoother chats.** Streaming and typing no longer redraw the whole chat screen on every word
  and keystroke, and a streaming reply is no longer re-read from the top every frame.
- **Remembered.** Light or dark mode survives a restart. A bot chat stays read after you watch the
  reply arrive. Menus in Bots and Projects act on the row you pressed even if the list re-sorts.
  Adding a second gateway no longer switches the app over before sign-in finishes.
- **Schedule tells the truth.** A failed run no longer shows as fine with a separate empty failure
  next to it. A failed pause no longer leaves the switch in the wrong position. Today and the
  drawer's day groups are right on daylight-saving days.
- **Safer buttons.** Commands wrapped in `sudo -u`, `timeout -s`, `nice -n`, `xargs` or
  `find -delete` now count as risky and ask before they run.
- **Smaller things.** Remove animations in Android's settings now counts as Reduce motion.
  Approvals no longer buzz twice, and their other buttons can't be tapped once one is chosen.
  Videos pause when you leave the app. Built-in push stops when you leave the Matrix connection.

## 3.2.0-beta.45 · versionCode 213 (pre-release)

- **New chats get the agent's full formatting again.** Since Hermes 1.0, a chat Keryx started was
  recorded as a terminal chat, so the agent was told markdown doesn't show and files can't be
  sent. It answered in plain text, handed over file paths instead of files, and didn't know about
  Keryx's cards, progress bars or Texts. Keryx now says the chat is a phone chat when it creates
  one. Chats made before this update keep the old setup; start a new one to see the difference.

## 3.2.0-beta.44 · versionCode 212 (pre-release)

- **A helper that fails early says so.** Its line turns red as soon as Hermes reports it, instead of
  when the whole batch is back.
- In a long chat, a helper's sheet finds its conversation even when the message that sent it is far
  up and not loaded yet.

## 3.2.0-beta.43 · versionCode 211 (pre-release)

- The line that helpers hang from ends at the last one, so a single helper reads as one line turning.

## 3.2.0-beta.42 · versionCode 210 (pre-release)

- Helper lines join with no gap. A folded answer previews as plain words, with no stray `**`.

## 3.2.0-beta.41 · versionCode 209 (pre-release)

- A helper's sheet scrolls as one page. A long answer used to push its conversation out of reach.

## 3.2.0-beta.40 · versionCode 208 (pre-release)

- Finished helpers in a reopened chat can be tapped again.

## 3.2.0-beta.39 · versionCode 207 (pre-release)

- Coming back to a chat no longer loses its helpers' own chats. A helper rebuilt from Hermes'
  saved report now finds its real id from the original dispatch, and its sheet opens onto
  what it did, as it did before you left.

## 3.2.0-beta.38 · versionCode 206 (pre-release)

- A helper's sheet renders its answer, its live writing and its conversation the way the chat
  does: markdown, code blocks, tables and links, instead of plain text.

## 3.2.0-beta.37 · versionCode 205 (pre-release)

- **Helpers are threads now.** When the agent sends out helpers, each one hangs off a fine line
  under the reply in its own colour, with no box around it. While it works, a small light travels
  along under its goal and its newest step shows below. When it finishes, the light stops as a knot
  that pops once with a small ring, and its answer appears in its place. The phone buzzes once when
  the whole batch is back, not once per helper. Light and dark look the same; only the colours change.
- **Five or more helpers braid into one strand.** It reads "7 helpers · 3 done", with a dot for
  each: filled when done, breathing while working, red if it failed. Tap to fan them out into
  separate threads, and "Braid them again" to fold them back.
- **You can see how each helper ended.** A failed helper's thread turns red and says why. A
  stopped one ends dashed. One the agent picked up again is dashed amber and says "Picked up
  again". Helpers sent by `/review` carry a small REVIEW label, and a helper's own helpers hang
  one step in under it.
- **The top bar shows helpers too.** While helpers work, the bar's bottom line splits into one
  thin strand per helper, in their colours (one strand if there are five or more), and each strand
  leaves as its helper lands. With no turn running, the bar's second line reads "3 helpers
  working · 1:12".
- **A helper's page is its thread, continued.** Tap a helper to see its goal, steps, time and
  tokens, its steps as beads you can tap to unfold, and its answer on the knot. Its own
  conversation reads like a chat: what it said is on the page, what it was asked is in a bubble.
  The bar at the bottom steers it while it works, and once it's done it asks it a follow-up. The
  page drags away.
- **Follow-ups read as notes.** A follow-up you send a finished helper shows in the chat as
  "Asked <its goal>: <your words>", not as the long instruction Keryx sends the agent.
- **Crew: every helper out, in one place.** Open it from the drawer, or from "Crew ›" over a
  chat's helpers. Helpers are grouped by the chat that sent them, under that agent's face, each
  with a Stop button (it asks first). One switch pauses new helpers on every agent; the running
  ones finish their work. Chats with helpers out show a small thread mark and a count in the
  drawer, and the drawer's top row says how many are working.
- **Helpers come back after a restart.** Close Keryx mid-batch and reopen it: the helpers still
  working are back under their reply, read from Hermes.
- **Every kind of helper shows up.** Helpers from `/review`, `/bg`, `/moa` and `/refine` all
  appear as threads, the same as helpers the agent sends during a turn.
- **Helpers in bot chats go to the right place.** Steering, stopping and following up on a helper
  in a bot's chat now reaches that bot, not the default agent.

## 3.2.0-beta.36 · versionCode 204 (pre-release)

- **Tapping a bot only opens its chat.** A bot with no chat yet got one made and a hello sent in
  your name; now the chat opens empty and nothing is sent. Only a bot you just created says hello.

## 3.2.0-beta.35 · versionCode 203 (pre-release)

- **The working cloud is gone; the top bar does its job.** While the agent works, the bar's second
  line reads what it's doing, the clock and the speed ("Reading files · 0:42 · ≈41 tok/s"), and a
  thin line slides along the bar's bottom edge in the running tool's colour (the compression line,
  now for all work). Tap the bar to open the turn. The chat keeps all its room.
- **Bot chats send again on Hermes 1.0.** Hermes serves each bot's chats on its own lane and only
  answers requests that name the bot; Keryx joined and created bot chats with the name but sent
  without it, so a message (or a new bot's hello) was refused "permission denied" and the chat sat
  "working". Sending a message now names the bot, and a refused hello takes its bubble with it.
  (Photos, files, steering, the model picker and a chat's settings still left the name out; those
  are fixed in 3.2.0.)

## 3.2.0-beta.34 · versionCode 202 (pre-release)

- **A chat whose folder was deleted says so.** Compress, branch, undo and project moves answered
  Hermes' bare "workspace unavailable"; they now say the chat's folder is gone, as a failed turn
  does, and `/compress` answers in the chat instead of a pop-up.

## 3.2.0-beta.33 · versionCode 201 (pre-release)

- **`/compress here 2` and `/compress --preview` work on Hermes 1.0.** They were sent as a focus
  topic, so a short chat always answered "nothing to compress". `here N` now keeps only the
  newest N turns; `--preview` says what would change.
- **A new chat's title follows Hermes.** A chat started inside a project showed its raw id, and
  every new chat kept its placeholder until reopened; the top bar now reads the live title.
- **New project's folder note is quiet, not red**, and the dialog no longer says the folder must
  exist first.

## 3.2.0-beta.32 · versionCode 200 (pre-release)

- **Projects is in the drawer's dock**, beside Schedule and Settings.
- **New project works on Hermes 1.0.** The folder list was empty and every folder read as
  missing (1.0 lists folders only from a chat's workspace). Naming a folder that doesn't exist
  yet now creates it on the machine with the project.
- **Compressing shows a line along the bottom of the top bar** for as long as it runs, also after
  leaving the chat and coming back. Reduce motion shows it still.
- **The way back to Schedule (or Tasks, Projects, Bots) stays with the chat it opened**, and is
  gone once another chat opens.

## 3.2.0-beta.31 · versionCode 199 (pre-release)

- **A message sent from another app shows up in an open chat.** Typed on the desktop app or the
  terminal into a chat Keryx has open, it used to appear only after reopening, with its reply
  marked "unprompted". Hermes 1.0 lists each message it accepts; Keryx now shows one it didn't
  send as soon as its turn starts.
- **Last "gateway" place names renamed to Connection**: the tour and hint titles, the pairing
  note, the sign-in error and the What's new text, in every language.

## 3.2.0-beta.30 · versionCode 198 (pre-release)

Hermes 1.0 removed several requests Keryx used. Each now falls back to the 1.0 way, and an older
Hermes keeps the old one.

- **Branch works again** (from a message, and `/branch`).
- **Undo the last exchange works again.** It takes back your last message and everything after it.
- **Compress works again** (the button and `/compress`). Hermes 1.0 compacts in place, so the chat
  keeps its place in the list.
- **Moving a chat to a project works again.**
- **The token ring updates during a turn again.**
- **A bare `/model` says which model the chat uses** instead of an error.

## 3.2.0-beta.29 · versionCode 197 (pre-release)

- **The model picker works on Hermes 1.0.** Hermes 1.0 refuses the old way of switching a chat's
  model ("Switch refused"). Keryx now switches it the 1.0 way, for that chat only. It asks first
  only when the chat is already long enough that the new model must re-read all of it (past
  Hermes's `model.switch_context_confirm_tokens`); cost notes no longer stop a switch you picked.
  An older Hermes gets the old switch.
- **Typing `/model <name>` or `/model reset` in a chat works on Hermes 1.0 too.** Hermes 1.0 no
  longer runs that command itself, so Keryx switches the chat the same way the picker does.

## 3.2.0-beta.28 · versionCode 196 (pre-release)

- **New chats work on Hermes 1.0.** A chat Keryx made stayed empty with "invalid_params": Hermes 1.0
  refuses two old fields on a new chat, and takes a message into a chat it made only when the
  message carries its own send id. Keryx now sends that id with every message (an older Hermes,
  which refuses it, gets the message again without it) and no longer sends the old fields. This
  fixes plain New chat and "Continue in a new chat".
- **"Continue in a new chat" makes a new chat every time.** On Hermes 1.0 a chat's starting title
  is its identity: the same title handed back the chat already made under it. The chat now starts
  untitled and takes its "Re: …" name after its first message.
- **One explanation in a job's chat.** The refused-message card no longer repeats what the job-chat
  bar already says.
- **Errors name the fields Hermes refused**, so "invalid_params" says which one.

## 3.2.0-beta.27 · versionCode 195 (pre-release)

- **Compacted chats open on their first request again.** On Hermes 1.0, compaction folds the request
  it summarised into the summary row itself (its display text), and the request's own row leaves the
  history. Keryx drew that row only as the "context compacted" divider, so scrolling up to the top
  of a long compacted chat ended on a tool card with your opening message nowhere. It now shows
  your words, as yours, under the divider.
- **Scrolling up no longer stops short in long agent runs.** An older page of tool steps folds into
  the run already on screen and adds no new message, and Keryx took "nothing new appeared" to mean
  "this is the start" and stopped for good. Scrolling back now keeps reading pages until something
  new is drawn, and stops only when Hermes says the history has ended.

## 3.2.0-beta.26 · versionCode 194 (pre-release)

Made for Hermes 1.0. Everything falls back to the old behaviour on an older Hermes.

- **Errors say what happened and offer the fix.** A failed turn now shows a plain sentence and one
  button: Compress, Continue, Try again, New chat, Sign in, Choose a model, or "Try again at 4:12 PM"
  when a limit resets. The codes and the gateway's own words sit under Details, with Copy. A turn
  that may already be queued offers no Try again, so nothing runs twice.
- **Reopened chats show failures as failures.** A failed turn no longer comes back looking like
  something the agent said. A message the safety filter refused is greyed with its notice, and
  steered or withheld messages show the text you actually typed.
- **Scheduled job chats lead somewhere.** Instead of a composer that can't send, a job's chat offers
  "Continue in a new chat", which opens a chat quoting the report, with your note if you add one.
- **"Worked for 33 s".** Once a turn settles, its steps fold into one line above the answer; tap to
  open them.
- **Stop holds the queue.** After Stop, queued messages wait under a "Queued messages paused" bar
  until you tap Resume.
- **New approval kinds.** Requests to read or change a folder, or to reach a site, say so plainly,
  and a Deny can carry a reason.
- **Config problems on Connection.** When the agent's config.yaml has problems, Connection says how
  many and shows each with its hint.
- **Under the hood.** Keryx tells Hermes it is a phone app, reconnects with one call instead of one
  per chat, refreshes only the chats that changed, pages history by cursor, and keeps the compaction
  mark on the context ring on Hermes 1.0.
- **Pages fold back onto their row.** A page closing from Settings or a place now folds all the way
  down onto the row it came from instead of fading out halfway.

## 3.2.0-beta.25 · versionCode 193 (pre-release)

The animation pass. Everything below goes still under Reduce motion.

- **Welcome and pairing.** The mascot inks itself in dot by dot, blinks awake, and takes a seal
  press when the link completes. The QR scanner opens from its button, can be dragged away, and
  its corner ticks close on a code when one is read.
- **Chat.** A new reply rises into place once; history never moves. The send button and mic change
  shape instead of swapping, the composer grows smoothly with the draft, and dividers draw their
  line outward. The long-press menu grows from the message.
- **GIFs and videos open like photos.** They grow out of the thumbnail and leave by a drag down.
  The photo stack now follows the finger exactly.
- **The call screen is redrawn.** The agent's face sits in a dial: your voice lifts the outer
  ticks, the agent's voice reaches inward, and a small star orbits while it thinks. The call now
  follows the app's theme. Dragging the screen down ends the call.
- **What the agent writes.** Charts draw, progress bars fill and totals count up, once, when first
  seen. A tool's tick writes itself when it finishes. A chosen answer presses like a stamp.
  Notices can be flicked away.
- **Drawer, Tasks, Bots, Projects.** Rows glide when the list changes. Task cards are dealt in and
  slide to their new lane. A bot's face hops when pressed.
- **Settings, Schedule, Connection.** Switches spring. On the Appearance page a change of theme,
  palette or accent spreads from your finger. A running job pulses, and a job row flicked sideways
  pauses or resumes it. Link health shows as a heartbeat.
- **Tidier spacing.** Most gaps and corners now sit on the shared scales, so some rows are a few
  pixels taller or shorter. Gradients are gone from decision tiles, citation chips and notices.
- **The button row is gone from the drawer.** Buttons live in the ring by the composer and on the
  Schedule page.

## 3.2.0-beta.24 · versionCode 192 (pre-release)

- **A finished run no longer keeps counting in the notification shade.** If a turn ended while the
  phone still believed one of its tools was running, the "agent running" notice stayed up for good,
  timer counting, Stop button and all. Keryx only checked on quiet runs that had nothing out. It
  now asks the gateway about any run that has been silent for four minutes, and takes the notice
  down when the gateway says that session is idle. A long tool call the gateway still reports as
  working is left alone, as before.

## 3.2.0-beta.23 · versionCode 191 (pre-release)

- **Pages that fill the screen show up.** Some pages the agent builds, like a 3D scene, stayed black
  under their title in Keryx while working in Chrome. The page viewer had no fixed size, so the page
  was told the screen was 0 pixels tall and anything sized to the screen disappeared. The viewer now
  fills its card, and pages see the real screen height.
- A page that fails in its script now leaves its error in the device log (`adb logcat -s KeryxPage`),
  so a blank page can be diagnosed instead of guessed at.

## 3.2.0-beta.22 · versionCode 190 (pre-release)

- **Stop, steer and answering the agent work again on Hermes 1.0.** Hermes 1.0 asks every control
  on a running turn to name that turn, and Keryx did not: Stop failed with "stale generation" and a
  reply to the agent's question failed with "invalid_params", which left a running chat with no way
  to stop it from the phone. Stop, steer, redirect, question replies and command approvals now all
  name the turn, and a question still waiting comes back when you reopen the chat.

(3.2.0-beta.21 was a diagnostic build and was not released.)

## 3.2.0-beta.20 · versionCode 188 (pre-release)

- **3D pages the agent builds open in Keryx.** Some single-file pages, like a three.js scene, came up
  blank in Keryx while working in Chrome: they measured the screen before Keryx had laid the viewer
  out, read a size of zero and drew into nothing. Keryx now loads a page only once the viewer has a
  real size, and tells the page to re-measure when it finishes loading.

## 3.2.0-beta.19 · versionCode 187 (pre-release)

- **Scrolling up reaches the start of long working chats.** In a chat full of tool steps, scrolling
  to the top could stop partway, as if the chat began there, and never load the earlier part or
  your first message. Keryx now keeps loading older history until it reaches the beginning.

## 3.2.0-beta.18 · versionCode 186 (pre-release)

- **Long tasks keep their question.** When a long-running task got compacted partway through, the
  chat could open on a tool step with nothing above it, because the original request was no longer
  in the history the gateway sends. Keryx now shows that request at the top again, as your message,
  under the compaction divider. It never shows the same request twice.

## 3.2.0-beta.17 · versionCode 185 (pre-release)

- **See what the agent is looking at.** When the agent checks a picture it made itself, such as a
  render, a video frame or a test of its own work, that picture now shows in the tool step, the
  same way browser screenshots already do. Your own photos are still left out, since they are
  already in the chat. The phone fetches the picture by itself; nothing extra is sent to the model.

## 3.2.0-beta.16 · versionCode 184 (pre-release)

- **Silky streaming.** Text used to appear the moment it arrived, so whenever the connection
  delivered a burst (often near the end of an answer) a whole block popped in at once. Keryx now
  reveals the answer at the pace it has been arriving and eases any backlog in over about half a
  second, and the finished message carries on from where the live one was instead of dropping
  the rest in at the swap. Live thinking is paced the same way.

## 3.2.0-beta.15 · versionCode 183 (pre-release)

- **A softer ring.** The ring's readout no longer draws two screen-sized stars over the button's
  name. The buttons now fan out centred over the agent's face instead of bunching on the left.
  The ruler ticks are gone: a faint dotted arc and a few twinkling stars take their place, the
  buttons float up out of the face and drift gently while the ring is open, the line to the one
  you aim at is a trail of dots in your accent, and the outlines are lighter.

## 3.2.0-beta.14 · versionCode 182 (pre-release)

- **Thinking shows again on Hermes 1.0.** Hermes 1.0 only streams a chat's thinking when the chat
  asks for it, so Keryx chats showed "Working" with nothing under it while the agent thought. Keryx
  now turns thinking on for every chat it opens (the same as typing /reasoning show), so you see
  it as it's written again.

## 3.2.0-beta.13 · versionCode 181 (pre-release)

- **The button ring.** Long-press the agent's small face next to the model name in a chat and
  your buttons fan out on an ink dial. Slide toward one and let go to run it: it turns into a wax
  seal and stamps. The last slot, More, opens every button, grouped by what it acts on, with
  search. Long-press a button there to keep it on the ring. You can also let go first and tap.
- **Buttons that know the state.** When an action has an opposite, like sleep and wake or on and
  off, the agent makes the button a toggle with a quick status check. It reads as what a tap will
  do ("Wake office-pc") with how old that knowledge is, and checks again before it acts.
- Closing the "Make this a button" sheet no longer stops it: the agent keeps writing, and the
  draft waits in the drawer with Review and Discard.

## 3.2.0-beta.12 · versionCode 180 (pre-release)

- **The agent writes your button.** Making a button no longer asks you to pick shell commands.
  Keryx asks the agent once, in a hidden chat that is deleted afterwards, to turn what it did into
  one script that does the job, checks it worked, and ends with a plain result like "office-pc is
  asleep". You see a name, one sentence of what it does, and the script under Show command. If
  the task can't be a fixed script, the agent says why instead.
- A failed run now shows the script's own last line ("office-pc is still awake") instead of an
  exit code.

## 3.2.0-beta.11 · versionCode 179 (pre-release)

- **What the agent makes shows up by itself.** When a turn writes a picture, a video, a song, a web page,
  a PDF or a 3D model, it appears under the reply without asking. No more "send a screenshot".
  Keryx reads what the tools actually wrote, so it works whatever the model says.
- **3D models you can spin.** STL, OBJ and 3MF files show a preview with their size in millimetres
  and triangle count. Tap to open a full-screen viewer: drag to turn, pinch to zoom, double-tap to
  reset, and share straight to your slicer.
- **Buttons that run without the agent thinking.** Long-press a request the agent has handled and choose Button.
  Keryx saves the exact command the agent ran as a button. Tap it in the drawer, or in the "Run a button"
  quick settings tile, and it runs in a second with no model call. Commands that delete, shut down
  or push ask first, every time.

## 3.2.0-beta.10 · versionCode 178 (pre-release)

- **Reports read on one app are read everywhere.** On Hermes 1.0, a scheduled report's read state
  now comes from the gateway, the same mark the Desktop and Web app use. Open a report on the
  phone and it is read on the desktop. Read it on the desktop and the phone's badge clears at the
  next refresh. Reports the gateway doesn't track (older Hermes, the Link connection, runs nobody
  has opened yet) still use the phone's own record, so new ones keep showing as new.

## 3.2.0-beta.9 · versionCode 177 (pre-release)

- **A chat that kept coming back unread stays read.** Hermes refuses the read mark on a kanban chat
  that was compressed into a second part (it answers 409 `admission_conflict`), so the chat turned
  unread again after every open. When the gateway refuses a read mark, Keryx now keeps it on the
  phone. The chat stays read until something new happens in it.
- **The full name on long press.** A chat's menu now opens with its whole title, up to six lines,
  and you can select and copy it.

## 3.2.0-beta.8 · versionCode 176 (pre-release)

- **Schedule opens on Today.** A "Next up" card counts down to the job that fires soonest (a ring
  that fills as the wait passes, and a Run now button). Below it, unread reports are cards you can
  read without opening: job, time, headline and first line; a failed run says so in red with a Fix
  button. Then today in order on one rail: what already ran (its headline), what is running, and
  what is still due. Jobs is the second pane: what's on, then what's off. The Active / Paused /
  Failing tabs are gone; Jobs carries the failing count.
- **New reports come to you.** The drawer shows "New from your jobs" above your chats while any
  report is unread: up to three, one line each, with See all. Opening one marks it read.
- **Fixes.** Remove from Saved works for a message from any chat. Files in this chat looks through
  the whole chat, not only the newest 600 files. In several languages a scheduled job and the Tasks
  board shared a word; each now has its own, and the door and page names agree.

## 3.2.0-beta.7 · versionCode 175 (pre-release)

- **The filters sit under the search.** Needs you, Running, Unread and Archived are now the first
  row under the drawer's search field. The project chips that sat there are gone: they were the
  gateway's auto-found working folders, which read as unexplained names. Projects and Code are still
  one search away (type their name in the drawer), and the Projects page is unchanged.

## 3.2.0-beta.6 · versionCode 174 (pre-release)

Getting around: one map, plain names, one way into each thing.

- **The drawer is the map.** Your agent's live face, "Chats", the link in one line and a round
  new-chat button at the top; tap the face for the agent's page. The dock holds four doors:
  Bots, Tasks, Schedule, Settings.
- **Search finds everything.** The drawer's search field finds chats, messages and files from
  the on-phone index (the old Archive), with Saved and Media as filters. A hit opens in place.
- **Projects are chips.** All, then each project in its colour, filters your chats; the last
  chip opens Projects itself. A project with a repo shows a Code row.
- **Plain names.** Runs and Jobs are Schedule, Missions are Tasks, Archive is Search, Shipyard is
  Code, Tap-In is Watch it work, Companion is Mascot, Senses is Phone context. Bots and Soul stay.
- **The chat's top bar.** Tap the name line for the agent's page; tap the dot for Connection. ⋯
  holds Find in chat, Watch it work, Call, Files in this chat, Pin, Connection and Delete chat.
- **Settings is the app.** Connection is one page (Gateway, Connection and Hermes Link merged),
  then Appearance (now with the Mascot and Language), Voice, Notifications, Phone context,
  Privacy and lock, Advanced, About. Settings about the agent live on its page.
- **The agent's page.** Its face (tap it, it hops), a status line, New chat / Call / Model, and
  three groups: What it knows, What it can use, How it runs.

## 3.2.0-beta.5 · versionCode 173 (pre-release)

The chat reads like a page.

- **Open, the new default bubble style.** The agent's words sit on the page at full width, with
  no bubble round them; what you said is a soft pill on the right. Files, audio and pictures in
  a reply sit in it as cards of their own instead of each in its own bubble. A reply streams in
  at the width it settles at, so nothing jumps when it finishes. Gilded, Solid, Gradient and
  Glass are still in Appearance.
- **One clock per turn.** A reply that comes in pieces (its words, then two tracks) shows the
  time once, under the last piece, in every bubble style.

## 3.2.0-beta.4 · versionCode 172 (pre-release)

The layout pass, finished: the remaining places get the same edges, and the agent keeps you company.

- **The agent, listening.** With the Mascot style, the chat's own agent sits under the newest
  message while you write, leaning in and nodding as you type. Send, and the same mascot gets to
  work in place; when the turn shows its first sign of life it hops and is gone. Reduce motion
  keeps it there and still, with no lean, nods or hop.
- **Runs.** Active, Paused and Failing are one segmented control in a bar along the bottom edge,
  with counts, beside a round + for a new job. Jobs sit in inset groups (needs attention,
  running, up next); each row is a face in the job's colour, the name, one line saying how it
  went and what's next, and the pause switch. Long-press a job for run now, fix with agent,
  pause, edit, pin, open newest run, details or delete. Search opens from a glyph; "mark read"
  is under ⋯.
- **Projects.** Calm rows in one group with "New project" in a bar on the bottom edge (inside a
  project, "New chat here"). Archive, hide and delete are a long-press away; show hidden is
  under ⋯. A project's sessions are grouped by lane.
- **Archive.** Search, Saved and Media are a segmented control on the bottom edge. Messages are
  grouped by day; jump to date is under ⋯; remove from Saved is a long-press.
- **Shipyard.** Repos are one group of rows. In a repo, Commit (or Push) is the bar's one
  button, Stage all and Refresh are under ⋯, and files are a group with a long-press menu.
- **Under the hood.** KeryxMenu and KeryxMenuRow are the one menu for long-presses and filters.
  The feel ratchet fell to 560 off-grid gaps and 120 ad-hoc radii.

## 3.2.0-beta.3 · versionCode 171 (pre-release)

The layout pass: every main screen reorganised around one idea, chrome lives on the edges.

- **Chat top bar.** It names the conversation, not the app. One quiet line under the name
  says who answers and how the link is, and while a reply is on its way it says what the agent
  is doing. New chat is the one button; find, call, pin and the connection are under ⋯. Older
  messages fade as they slide under the bar.
- **Drawer.** The places are a dock along the bottom edge, under the status line, instead of
  six tiles at the top. Your sessions get the middle. The dock steps aside while you search.
- **Bots.** Calm rows: face, name, one status line, one mark. Everything else a bot can do is
  a long-press away. "New agent" sits in a bar along the bottom edge; new group chat and hidden
  bots are under ⋯.
- **Missions.** One bar along the bottom edge holds the lane switcher and the + for a new
  mission, and becomes the toolbar while you select. Search opens from a glyph, the owner
  filter is one control, and refresh, switch board, select and clear done are under ⋯. Cards
  show a title, one meta line and at most one status; long-press for open, select or archive.
- **Settings.** Detail pages use the same inset groups as the main page, previews stand
  between groups, search results look like the main page's rows, and pruning and the crash
  log moved under a new "Advanced" row. Texts and Senses are groups like the rest.
- **Under the hood.** KeryxEdgeBar, KeryxMoreMenu and keryxEdgeFade (KeryxEdges.kt), and a
  bottom-bar slot on every place. The feel ratchet fell to 641 off-grid gaps and 124 ad-hoc
  radii.

## 3.2.0-beta.2 · versionCode 170 (pre-release)

The feel pass goes on, and takes in layout.

- **The agent is the loading animation.** While a reply is on its way, the chat's own agent
  (its dot mascot, in its colours) pops in and sways as it thinks, instead of a spinner. It is
  the new default; the old animations are still in Settings → Appearance.
- **Everything lines up.** Place headers put the back and close buttons on the same line as
  the content below them. Archive, group chats, New chat and the fleet sheets use the same
  margin as everywhere else. Grouped rows are at least a finger tall, and their labels line
  up with their icons.
- **Switches.** A settings switch now flips from anywhere on its row.
- **One heading style.** The drawer and the pet picker use the same section headings as the
  rest of the app.
- **Under the hood.** docs/FEEL.md gains a sixth rule, Ordered (one grid, one margin, grouped
  rows, one primary action), and the gate counts gaps off the 4 dp grid and corner radii
  picked on the spot.

## 3.2.0-beta.1 · versionCode 169 (pre-release)

The first step of the 3.2 feel pass (docs/FEEL.md).

- **Photo stacks.** Photos sent together become one stack of prints in the chat. Flick the top
  photo either way and it tucks in at the back; the others step forward. Tap to open.
- **A new photo viewer.** A photo grows out of the spot you tapped. Swipe between the photos it
  came with, pinch or double-tap to zoom, and drag down (or swipe back) to put it away: it
  shrinks back into its place. Tap to hide the buttons.
- **Under the hood.** docs/FEEL.md is the standard every screen is held to, and the ship gate
  now counts what breaks it, so the app can only get better at it.

## 3.1.0 · versionCode 168

Keryx 3.1. The betas below have the detail; this is the whole release in one place.

- **Bot looks.** Every bot gets a dot mascot of its own, drawn from its name, that blinks, glances
  about and ripples while it works. Change look builds one from bodies, eyes and a colour, picks a
  pet, or uses a photo, and saves it as the profile's picture so the desktop app shows it too.
- **Texts (opt-in).** Your agent can read your text messages and send texts, each switch off until
  you turn it on. Every send waits on a card for you, with a ten-an-hour cap and an activity list.
  Include RCS chats copies Google Messages notifications so the agent can read and reply in RCS
  chats too. Needs keryx-stream 0.8 or newer.
- **Google Messages from the server.** Texts › Google Messages (RCS) › Connect signs the agent's
  Google Messages bridge in with your Google account, then you tap the matching emoji in Google
  Messages. Your agent then reads every conversation, RCS included, even while the phone is off.
  Needs keryx-stream 0.10 and a bridge on the server.
- **Agents in the drawer.** When sessions belong to more than one agent, a picker shows all of
  them or one agent's, and each row names its agent. The model picker's Agent tab starts a new
  chat with another agent; a chat stays with its own.
- **Screenshots from tools show in the chat** on their own when a browser or computer-use tool
  takes one.
- **Audio plays in the chat**, one track at a time, and keeps playing when its bubble scrolls away.
- **Pages grow out of what you tapped.**
- **Watch chats that run somewhere else, live.** A chat the agent is working on from the terminal,
  a scheduled job or another device shows its state at once, wears the working mark in the
  session list, and (with keryx-stream 0.9 or newer) streams its thinking, words and tools as they
  happen.
- **Runs in tabs.** Active, Paused and Failing tabs with counts, and a pause switch on each job.
- **Missions cards that read as a record.** The ask in the worker's own words, what it handed you,
  a reply box whose button names what it does on the board, complete or archive yourself, and a
  receipt saying what happens next.
- **Lists you can read at a glance.** Drawn bullets, accent numbers, a little more air, upright
  quotes. Applies to chat, Missions and group chat.
- **Update says what is out.** On the stable channel the Update panel names the new release
  instead of "behind by an unknown number of commits" or "up to date".
- **Fixes.** A short flick closes a sheet. Lists stay above the keyboard. A stuck artifact download
  gives up after 90 seconds with Try again. Long ask cards scroll instead of losing their top. The
  context ring stays round. The fix from 3.0.1 (no crash when a day comes back out of order) is in.

## 3.1.0-beta.5 · versionCode 152 (pre-release)

- **Watch a chat that runs somewhere else, live.** When the agent works on a chat you did not
  start from the phone (a terminal command, a scheduled job, another device), the open chat now
  shows its thinking, its words and each tool as they happen, the same way your own chats look
  while they run. When it finishes, the chat settles into the saved messages, with nothing shown
  twice. It only runs while the chat is on screen and the agent is working there. Needs Hermes
  Link (keryx-stream 0.9 or newer); with an older Link the chat updates every few seconds as
  before.

## 3.1.0-beta.4 · versionCode 151 (pre-release)

- **Chats started somewhere else keep up.** Opening a chat the agent is working on from the
  terminal, a scheduled job or another device now shows its state straight away; it used to sit
  still for about ten seconds and look idle. While the agent works there, the working cloud says
  what it is doing (running a tool, reasoning, compacting) instead of nothing, and new messages
  follow within a couple of seconds. A turn you send from the phone still owns the cloud.
- **The session list shows work from other places.** A chat the agent is working on elsewhere
  wears the working mark in the list too, and its message count and place in the list catch up
  when you open it or come back to the app, without any extra checking in the background.

## 3.1.0-beta.1 · versionCode 147 (pre-release)

- **Bot looks.** Every bot gets a dot mascot of its own, drawn from its name: a little cluster of
  dots with two eyes. It blinks and glances about, and its dots ripple while the bot is working.
  Change look (a bot's menu, or tap its face while editing) builds one from eight bodies, six
  eye styles and a colour, picks a pet from the gateway's pet gallery, or uses a photo. What you
  pick is also saved as the profile's picture on the gateway, so the desktop app shows it too.
  Battery Saver holds the faces still.
- **Texts (opt-in).** Settings › Privacy & Security › Texts has two switches, both off until you
  turn them on: let your agent read your text messages, and let it send texts. Every send waits
  on a card in the chat (or a notification with Send / Don't send, which needs the phone
  unlocked); you can change the words or pick another number first, and a draft nobody answers
  lapses after ten minutes. One-time codes stay hidden unless you allow them, a number outside
  your contacts or a short code gets a warning, at most ten texts go out an hour, and an
  activity list shows everything read and sent. SMS only: RCS chats can't be read, and group
  texts are left out. Needs keryx-stream 0.8.
- **Fixes.** A long question from the agent (or a long approval) scrolls inside its card, so its
  top and every choice can be reached; it used to be cut off under the working cloud. The
  context ring stays round when the composer is short of room.

## 3.0.1 · versionCode 150

- **Fix.** Keryx could crash on every launch after a long chat was compacted around midnight. A
  compacted session carries older messages after its summary, so the same day could come back out
  of order and get a second day header, which the chat list does not allow. A day header now goes
  in only for a day later than any already shown.

## 3.0.0 · versionCode 146

Keryx 3.0. The betas 3 to 5 below have the detail; this is the whole release in one place, then
what changed since beta 5.

**In 3.0**
- 31 languages, chosen in Settings or following the phone. Arabic and Hebrew lay out right to left.
- A page of its own for the agent: context, turns and jobs at a glance, then Mind, Reach, Work,
  Self and Machine. Skills (with locks), Memory, Tools, MCP servers, Plugins, Soul and Usage.
- Keryx keeps your place: pages remember where you were, every page has the same header and the
  same way back, and a chip takes you back after a place sends you into a chat.
- The bot lights across the top of the drawer, and Missions as a real board in lanes, with more
  than one board.
- A first-run welcome, a demo gateway to try before you have one, pairing by QR code, a tour,
  and the agent pointing at things on the phone (with keryx-stream).
- A depth pass on the look, sheets that close in one swipe, and light and dark mode with their
  own colours.

**Since beta 5**
- Plugins (Agent › Reach): your plugins with a switch each, the ones Hermes ships folded away, the
  curated catalog, and Install from Git. The list waits for a gateway that is slow to build it.
- MCP servers by URL, signing in with nothing, a Bearer token (kept in the gateway's .env), or
  OAuth in the browser. OAuth servers can sign in again; servers you added can be removed.
- Archive a Missions board (the gateway keeps its cards). Default cannot be archived.
- Projects: Archive and Delete behind a visible menu button, and Hide in Keryx for auto projects,
  which stock Hermes has no way to remove. Show hidden brings them back.

## 3.0.0 · beta 5, versionCode 144 (pre-release)

Keryx keeps your place. Pages remember where you were, every page has the same way back, your
bots sit across the top of the drawer, and Missions becomes a real board.

**Finding your way**
- Places keep their state. Leave the Missions board or Runs and come back, and the
  search, filter and scroll are where you left them.
- When a place sends you into a chat (a card's "Open in chat", for one), a chip at the top of the
  chat takes you back to it, and so does Back.
- Every page wears the same header. The arrow goes up one level (a section to the list, a file to
  its repo, a transcript to the runs) and the X leaves the page from wherever you are. Settings,
  the gateway log and the Archive's moment view now use it too. Back never skips past a
  transcript any more.
- The bot lights: every bot across the top of the drawer, in its own colour. Tap one for its chat,
  hold it to manage it; a breathing ring means it is working. Group chats sit beside them. In a
  bot's chat, tapping its name opens them.
- The drawer's head (agent card, bot lights, search, places) scrolls away, so the session list
  gets the height.

**Missions**
- The board is laid out in lanes you swipe between: Triage, To do, Ready, Running and Done always,
  plus Needs you, Blocked and the rest when they hold cards.
- More than one board. Pick one or make a new one on the Missions page. Keryx keeps its own
  choice per gateway and never moves the board the CLI and the desktop app use.
- Opening a linked card stacks it on the one you were reading, and Back returns to it.

**Look and feel**
- Depth: cards, groups and the drawer's places stand up from the page, lit from above, and search
  wells and board lanes sit into it.
- Sheets close in one swipe. There is no half-open stop, and a downward fling is no longer
  swallowed.
- A long tool log opens smoothly: its title stays where you tapped and the steps unroll below.
- Light and dark mode keep their own accent colours. Pick colours while in a mode to change that
  mode's pair; "Reset appearance" shares one pair again.
- English text in an Arabic or Hebrew app, and the other way round, now runs in its own direction,
  so punctuation and times stay at the end of the line.

**Agent**
- Skill locks (Hermes 0.22.6 or newer): a lock beside each skill's switch. A locked skill cannot be
  changed by the agent; you can still edit it.

**Fixes**
- Runs opens on any stock Hermes gateway, without keryx-stream. A Hermes Link left blank finds
  keryx-stream on its own port.
- The launcher badge no longer outlives the notices you have read, and the board on screen clears
  its gateway's mission alerts.
- The tour has a stop for the bot lights, and What's new shows once more with this beta's changes.

## 3.0.0 · beta 4, versionCode 143 (pre-release)

Keryx speaks 31 languages, and the agent gets a page of its own.

**Languages**
- Settings › App › Language: follow the phone, or pick one of 31 languages, each listed in its own
  name. On Android 13 and newer it is the same switch as the system's per-app language.
- English, Arabic, Bengali, Chinese (Simplified and Traditional), Czech, Danish, Dutch, Finnish,
  French, German, Greek, Hebrew, Hindi, Hungarian, Indonesian, Italian, Japanese, Korean, Norwegian
  Bokmål, Polish, Portuguese (Brazil and Portugal), Romanian, Russian, Spanish, Swedish, Thai,
  Turkish, Ukrainian and Vietnamese.
- The translations were written by AI and have not yet been read by native speakers. The picker
  says so and links to the issue tracker; corrections are welcome.
- Dates, file sizes and weekday names follow your language. Arabic and Hebrew lay out right to
  left: pages slide in from the left, and chevrons and the reply arrow point the other way.
- Still English for now: the per-tool lines in run notices ("Reading file.txt"), the home-screen
  widget, the Tap-In headline, the demo conversation, and messages the gateway itself sends.

**The agent's page** (the Gateway space, redesigned)
- One page for the agent: its name and face, a strip of context, turns and jobs, then grouped
  cards for Mind, Reach, Work, Self and Machine. The drawer's first card opens it.
- MCP: every server with a Test button (tools it offers, or why it could not connect), and the
  stock Hermes catalog to browse and install from, with a field for each key a server needs.
- Skills read A to Z with a switch each; Soul shows the agent's SOUL file.
- Usage: tokens in and out, cost and sessions over 7, 30 or 90 days, a bar per day and a list by
  model, from Hermes' own analytics.

**Settings and feel**
- Settings sits in labelled groups, and its pages slide in and out on springs.
- Appearance: accent palettes before the colour wheel, and live previews of bubble styles, loading
  animations and the room transition, at the speed you chose.
- Runs wears the new look: grouped cards, rows that give when pressed, skeletons while loading.
- The context ring shows its last reading at once when a chat opens, instead of waiting for the
  gateway to recount.

**Fixes**
- The agent's name comes from its Hermes profile (`hermes profile rename`), then the profile's
  id, then the name you gave the gateway, instead of the first heading of its SOUL file.
- What the agent said just before a tool call no longer shows twice in a running turn, once above
  the call and again below it.

## 3.0.0 · beta 3, versionCode 142 (pre-release)

The herald release. A stranger can try Keryx before owning a gateway, pair one with a QR code,
and ask their agent where things are. Under that, a speed pass, a light redesign and an
accessibility pass.

**What the gateway needs.** Chat works against a stock Hermes gateway. Pairing by QR and the
agent pointing at things need [keryx-stream](https://github.com/CocaKova/keryx-stream) 0.6 or
newer on the gateway; the Stable / Edge update switch needs 0.7 or newer. Missions, Runs and the
Hub reach Hermes' own API server through keryx-stream, so that needs `API_SERVER_ENABLED` too.

**First run and the tour**
- A phone that has never connected opens on a welcome: what Keryx is for in three lines,
  "Connect your gateway" and "Look around first". It arrives once, in stages (the mark, the name,
  then the rest), and comes in at once with reduced motion or Battery Saver on.
- Look around first opens a demo gateway that runs on the phone, with no network. Its agent is in
  the middle of a job: a Flight Plan at 2 of 4 and an approval for a recursive delete. Answer it
  and the rest plays out, ending on a page the agent wrote. The demo also has a Missions board, bots
  and an Archive that searches offline. A Demo pill is always one tap from connecting.
- A tour dims the screen, cuts a window around one control and says what it is for. The demo
  arrives with it running; Settings › About › Tour offers a quick tour (what a first chat needs)
  and a full one (the drawer too, ending on your gateway). TalkBack reads only the tour's card.
- The first time Missions, Runs, Bots, the Gateway, Tap-In or a page opens, one spotlight on its
  header says what the space is for, then never again. Settings › About shows them again.
- Connected straight to your gateway, ask your agent "where are my scheduled jobs?" and it can
  point at the place on the phone. Keryx
  answers keryx-stream's `keryx_tour` tool on the same tour engine, speaking Hermes' own
  `gui_tour` protocol, so a tour the agent writes for the desktop app and one it writes for the
  phone are the same call. Off screen, nothing is shown and the agent is told.
- "What's new in 3.0": someone updating from 2.x gets a short look at the new things on the real
  controls, once. It never shows on a fresh install or in the demo, and waits if the app opened
  on an approval. Settings › About replays it.

**Pair by QR**
- Run `hermes keryx pair` on the gateway and tap "Scan a pairing code" on the sign-in screen or in
  Settings › Add gateway. The code holds the gateway's address, its Link's address and a one-time
  code: no key, no password. "Use a screenshot" works for a code printed over SSH on the phone
  itself.
- The code is read on the phone (ZXing, no Google Play services). The camera is asked for only on
  Scan, and nothing is kept. Before anything connects, a banner shows the host, and warns about
  plain http to an internet address. A code whose Link is on a different host than the gateway is
  refused.
- The phone gets a Link token of its own once the gateway sign-in succeeds, and the pairing takes
  without restarting the app.
- Test link says what to turn on when the gateway runs no API server, instead of "HTTP 502".

**Faster**
- Stable message models, the message row split into its own skippable piece, and the chat screen
  reading the transcript only where it draws it. On an emulator trace of a streamed turn, the chat
  screen re-ran 1.35 times a second on 2.19.1 and 0.39 now; the drawer's rows behind the closed
  drawer 6.94 and 0.30; the working cloud 5.67 and 0.18.
- Looping animations (the breathing dot, the working cloud, the running row, the tool run's
  border) repaint instead of recomposing their whole screen every frame.
- Settled markdown in a streaming reply is no longer parsed again on every tick.
- A very long live thought (hundreds of KB of reasoning on one turn) made the chat lag; it now
  lays out only the newest piece as it grows.
- A Baseline Profile ships with the app. On the build emulator the main thread's start-up work
  fell from 353–438 ms to 241–303 ms, about a quarter.
- On the phone, slow UI-thread frames while streaming fell from 10 to 5–6 on comparable turns.
- Off screen, a working agent no longer keeps the full session list re-reading every 90 s (that
  cost 240 KB to 1.8 MB an hour in the background). Idle background traffic measured 70 KB an hour.

**Battery**
- The dark theme's moving sky stops when Keryx leaves the screen. In the background it used to
  wake the app 25 times a second whenever the phone was awake.
- Switching chats with a transition other than Dissolve photographs the chat when the drawer
  opens. A drawer opened and closed without switching now lets that full-screen picture go.
- The Flight Plan's dot pulses only while a step is in progress, not on a plan left half done.
- A tour card or a space hint waiting on "Got it" checks where its control is a few times a
  second instead of on every frame.

**A light redesign**
- The drawer: each chat gets a tinted plate with a Cinzel monogram (the same eight colour families,
  so no chat changes colour), a turning ring on the chats at work, filled filter chips with counts,
  and a filled search well.
- Five room transitions to pick in Settings › Appearance: Dissolve, Passage, Weave, Bloom and Rise.
  Reduced motion skips them.
- Illustrated empty states for Missions, Runs, Bots, Projects and the three Archive tabs, each with
  its one action (Schedule a job, Make the first bot, New project).
- Thinking styles: Quill (a pen writing a line of ink) and Constellation (five stars joined one by
  one) join Caduceus, Braille and Ember, in your accent colours. Dots and the ASCII wave are
  retired. The empty reply bubble says what the turn is doing instead of a random quip.
- Rows of five or more choices wrap into a grid instead of scrolling the last one off screen.
- The composer, the Flight Plan and the approval and question cards stand on solid floors: the
  transcript no longer shows through them.

**A mission card tells you what is going on**
- Tapping a card on the Missions board opens on one plain sentence ("Quill finished and wants
  your OK · 35 min ago", "Scout hit a problem and will try again"), the thing to act on (the
  draft, the question, the error or the task) and one button that fits (Approve, Reply & unblock,
  Watch it work, Start it). It used to open on a status code, a handle and a card id, with
  Approve a screen and a half above the draft it approved.
- "What happened" tells the card's history in words; heartbeats and worker bookkeeping stay in
  the log. Runs, the card id, steering, comments and the event log are all still there, folded
  under Details. Hand over, pause, stop, mark done and archive live in the ⋯ menu.
- A run no longer shows "working…" on a card that is waiting on your review or done.
- The alert switch says where the message goes ("You get a message in “…” when it finishes or
  needs you.") instead of "Lands in … as a real message, no polling".

**Chat memory instead of a context ring**
- The ring stays out of the way until the chat is half way to the point where the agent
  summarizes older messages; from 60% it says about how many replies are left ("~12 left").
- One tap opens "Chat memory": a bar with the summary point marked, a sentence ("Room for about
  40 more replies. Then … summarizes the older messages so the chat can keep going.") and the
  exact figures in small print. "What's using it" opens the old breakdown. The ring had two tap
  targets on one 15 dp mark; now it has one.
- While it happens the banner says "Summarizing older messages so the chat can keep going",
  not "Compressing context (~92k tokens)".

**Accessibility**
- Android's accessibility checker now runs over the screens a stranger meets first, light and
  dark, at normal and 200% text.
- Faded secondary text, the demo pill, the open chat's name in the drawer and a few counts fell
  below 4.5:1 contrast; they are held to it now on both themes.
- The menu badge keeps its number solid and breathes a halo instead of fading its fill.
- The context ring has a spoken name ("Context 84k of 128k tokens, 65 percent…").
- The link dot, attach, mic, back, the shelf rows and the approval buttons are 48 dp tap targets.
  At 200% text the approval buttons wrap instead of pushing Deny off the card.

**Stable or Edge updates**
- Hub → Update has a Stable / Edge switch where the gateway's keryx-stream offers it: tested
  releases, or every change as it lands. Switching to Stable on a build newer than the release
  asks whether to stay on this build until the next release or go back to it now. An update
  that would move back says so in its confirm ("Move back to v0.22.4?").

**Honest speed readouts**
- The live "≈ tok/s" while a reply streams is now characters over time across the last three
  seconds. It used to average the speed of each burst the network delivered, which read about
  three times too high (≈140 for a model measured at ~48 tok/s).
- The speed under a finished reply only shows for a reply that was one model call. A reply that
  used tools counted the tool inputs as tokens but not the time spent writing them, so it read
  high; those replies now show no figure.

**Models**
- The model sheet can switch this session only (the default) or every session, which writes the
  gateway's config.
- When the sticky model can't switch a new chat (the catalog unreadable, the last pick no longer
  served, the switch refused), a message says why instead of failing silently.
- A new chat's model pill shows the model the sticky pick switched to, not the profile default,
  and the reasoning dial offers that model's levels.

**Fixes**
- **Hermes 0.22.4 and newer:** read marks, pin, archive, rename, hide and delete from a direct
  connection were refused by the gateway, so a chat kept its unread dot however often it was
  opened. Keryx now sends the edit fence those versions ask for, the way the official web client
  does. 2.19.1 has this problem on those gateways.
- A stale sign-in ticket or a network blip no longer signs the phone out. Only the gateway
  refusing the sign-in ends it.
- A turn that ends with only a ❌ status line (no error, no reply), as when a local model rejects
  the reasoning level, no longer stays "running" with its notice and busy dot up. After four
  minutes with nothing from the gateway, Keryx asks the gateway whether the session is still
  working, and closes the turn only if it isn't. A turn waiting its turn on a busy model, a tool
  still running or a question waiting on you is never closed.
- Switching chats no longer draws ghost rows from the chat you left or a new session, a chat
  opens at its newest message, and a chat on a slow link no longer looks empty until its first
  page lands.
- What the agent says between its tools stays on screen as its own bubble instead of folding into
  the thought or disappearing on reload.
- The live thought shows only the thinking, not the first lines of what the agent said.
- An old message that was all thought no longer reads as a turn still running, with an empty
  bubble and a "Reasoning" timer, when the app comes back from the background.
- The waiting row before a turn starts uses your thinking style and says what is happening.
- Mermaid labels with `<br>` break the line instead of printing the tag, and the box grows to fit.

**Privacy**
- No personal or install-specific names ship in the app, its tests or its docs. The release APK was
  checked with a strings scan before going public.

## 2.19.2 · versionCode 140

One fix, for gateways on Hermes 0.22.4 or newer.

- Read marks, pin, archive, rename, hide and delete from a direct connection were refused by the
  gateway, so a chat kept its unread dot however often it was opened. Keryx now sends the edit
  fence those Hermes versions ask for, the way the official web client does. Older gateways get
  the same request as before.

## 2.19.1 · versionCode 139

A polish pass: a code audit (transport, speed, release safety) and a walk through every
screen on the emulator. No new features.

**Crashes fixed**
- A login page or captive portal answering instead of Hermes crashed Keryx on every connect.
- Sending while the link was down crashed. It now says "Not sent" and puts your words back.
- A very long message (a pasted log) froze the screen; past 64K characters a bubble shows the
  start and a note, and Copy still takes it all. Deeply nested markdown that crashed the chat
  on every open draws as plain text.
- Answering from notifications failed on Android 8–11; the voice reader and the built-in push
  service could crash on older or background starts.

**Asked for on the device**
- The long-press menu on a message names each action under its icon (Reply, Copy, Save,
  Read aloud, Select, Edit, Retry, Branch, Undo, Delete).
- The "/" menu lists your skills with their descriptions, tagged "skill", for the chat's own
  profile. It reads Hermes' own command catalog (keryx-stream's list has no skills); picking
  a skill fills the composer so you can say what you want done.

**Things that behaved wrong**
- Skill and bundle slash commands do something on stock Hermes (they go through
  `command.dispatch`, as Hermes asks).
- Undo, resync and the "stopped" re-read work in Bot Chats and other profiles (they 404'd).
- Your own turn no longer shows twice when another client adds to the open chat, and a reply
  no longer stays "streaming" after a reconnect.
- The Gate "Answer" text reaches the gateway; a retried shade answer only answers the request
  it showed; answering no longer drops the connection.
- Logging out mid-turn clears the run and Gate notices.
- BACK closes the drawer instead of leaving the app.
- The status dot shows the real connection; panels retry when the link returns, and errors
  read as advice ("needs the keryx-stream plugin", "can't find the gateway") instead of
  "HTTP 404".
- The app lock no longer asks again on rotation; a reopened app doesn't replay its last link.
- Code tool rows say what the code did, not its import line.

**Speed and battery**
- During a live turn only the row still changing redraws, and the chat screen no longer
  redraws on every tok/s tick.
- Photos are read and shrunk off the main thread, sent at most 2560 px, and turned upright.
- Transcript pages skip inline image data; a settings cache that grew with every chat opened
  (and was read at startup) is trimmed.
- Background reconnects back off to 5 minutes; a network change or opening the app reconnects
  at once.

**Privacy and safety**
- Reply and quick answers on notifications ask for the unlock, like Approve.
- With the app lock on, message notifications hide their text on the lock screen.
- Artifact pages can't load hidden files (`.env`) from the gateway; the share sheet only takes
  files other apps share; downloads are capped at 64 MB; release logs carry no call speech.

## 2.19.0 · versionCode 137

Catching up with Hermes, and a tripwire so the next rename can't slip past.

**Hermes changed names; Keryx follows**
- Hermes renamed five tools (`todo` → `todo_list`, `cronjob` → `cronjob_manage`, `process` →
  `process_manage`, `tour` → `gui_tour`, `tip` → `show_tip`). Old and new names now read the
  same, so the cron tool says "Scheduled" again.
- Tools Hermes hides behind its `tool_call` bridge show as the real tool, live and in history
  (Home Assistant, image generation, cron, process and others), instead of "tool call".
- New verbs for kanban, Home Assistant, X search, video and computer-use tools. MCP and connector
  tools show their app's name ("Linear create issue").
- `clarify`, `delegate_task` and `skill_manage` now take lists. Their row previews show the
  first question, task or skill, plus "+N" for the rest, instead of nothing.
- The Flight Plan also follows Hermes' `todo.updated` event, so it no longer depends on a tool name.

**The session list**
- A conversation that compacted shows once, not beside its old self. A pin or notification that
  still holds an old id opens the live conversation.
- Forks sit under the conversation they came from, slightly indented with a fork mark, and move
  through the day shelves together. `/new` resets stay separate conversations.
- On launch, the conversation you last had open reopens even when it isn't on the list's first
  page (a scheduled run, an older chat).

**In the chat**
- A mid-turn steer shows your words, not Hermes' out-of-band wrapper.
- "Operation interrupted: waiting for model response" is no longer shown as the agent speaking.
  A turn that carried on by itself drops the line; one that really stopped shows a quiet
  "interrupted" divider.
- An approval whose turn was stopped disappears instead of waiting forever.
- A reply you stop keeps what it had written, followed by a quiet "stopped" divider, live and in
  history (Hermes flags the row), so the cut-off
  doesn't read as the agent trailing off.
- A run of tools that all did the same thing says what they did ("Listed devices ×2"), not
  "Used 2 tools".
- When Hermes flags a tool's output (a prompt injection, a leaked secret), the tool row says so.
  Live turns only, because Hermes doesn't save the flag.
- With the Hermes desktop app on the same session, the phone no longer cancels its tours and
  previews. It steps aside so Desktop can answer.

**Smaller fixes**
- Bots whose profile name has "_" are greyed out in New group chat, with the reason. Hermes
  rooms can't hold them, and creating the room used to fail with a bare error.
- Starting a fresh Bot Chat twice in one minute no longer fails.
- Searching from the drawer no longer crashes when a compacted conversation matches more than
  once. Hermes can return it twice under its live id, and two rows with the same id crashed the
  list as you scrolled to them.
- Typing `/branch` (or `/fork`, optionally with a name) forks the whole conversation and opens
  the fork. Sent to Hermes as text, it always answered "No conversation to branch".

**Agent Hub → Update**
- The commit count works again. When Hermes' own check only knows "behind, count unknown", the
  count from the gateway's local copy of upstream fills in ("977 commits behind" instead of
  "unknown").
- "Check for updates" refreshes both sources and shows "Checking…" until both have answered.
  Then the card itself says when it last checked, so a repeat answer still looks answered. When
  Hermes knows a newer version exists but not how far behind you are, the card says that plainly.
- The update's live log shows only this run. Hermes appends every update to one log file, so
  the end of an older run used to appear above yours.
- "Last update" only shows real update runs. Hermes' plugin-update check writes a receipt too
  ("Updates-available"), which used to be shown as if it were the last update.
- Update now always runs Hermes' own `hermes update`. An operator wrapper set in config.yaml
  (`keryx.update.command`) is no longer what the button runs, and the operator preflight card
  is gone. The button does the same thing on every install.
- An update in progress shows three steps (Installing → Restarting → Coming back) with a
  moving bar, and a finished update gets a check that springs in. With reduced motion on, the
  bar fills by step instead of sweeping.

**Under the hood**
- `tools/hermes_drift.py` checks every Hermes name Keryx relies on against a live Hermes (tools
  and their arguments, gateway methods, events), and the ship gate runs it on every build. Its
  first run found the three list-shaped tools above.

## 2.18.1 · versionCode 129

- The Flight Plan strip shows again. Hermes renamed its `todo` tool to `todo_list` (the old name
  stays as an alias, and a deferred call arrives through `tool_call`), and Keryx was still
  matching the exact name `todo`, so new sessions never showed their plan. All three names are
  recognised now.

## 2.18.0 · versionCode 128

Group chats, and Bot Chats that read like conversations. Ships together with 2.17.3, which was
never released on its own.

**Group chats**
- Bots has a Group chats section: each room with its members' sigils and newest line, plus New
  group chat (a name and 2 to 6 of your bots). These are the gateway's hosted rooms, so a room
  keeps going with the app closed.
- A room is one conversation. Your words sit on the right; each member's sit on the left in its
  own light, as markdown. Long-press a message to reply in its thread.
- "@vega ..." sends to just the members you name; chips fill in the handles, and @all reaches
  everyone.
- "... is thinking" shows from your message until the room settles, with the chat's thinking
  animation. Stop cancels the room's work. A member's command approval is answered in the room
  (Allow once / Deny), and a turn that ended unclear can be retried.
- Rename, and Disband (asks first).
- The gateway does not push room events, so an open room checks for news every 1.5 s while
  anyone is working and every 5 s when quiet, and not at all once you leave it or Keryx goes to
  the background. No notifications for rooms yet.

**Bot Chats**
- When one bot messages another, the chat shows "Messaged @scout" and the words sent, on the page
  instead of folded into the tool run. The reply comes back as a message from that bot, not as a
  background-process notice. A message still waiting for an answer keeps the gateway's own notice
  instead of posing as a reply.
- Fix: a message relayed from another bot drew an empty bubble on the direct door.
- Fix: a bot's reply came through empty because the delivery printed its session id after the
  answer, not before.

## 2.17.3 · versionCode 125 (not released on its own; ships in 2.18.0)

**Sessions as any agent**
- The top-bar + starts the new session as the agent of the session you are in. Holding + opens
  the sheet with an Agent picker. Long-press a bot in Bots for New side session.
- Sessions an app started on another agent show up in the drawer wearing that agent's sigil.
- Keryx remembers which agent holds each session, so a relaunch reopens it in the right place.
- Fix: a bot's chat that compacted came back empty, because the new tip was read from the wrong
  agent's store.

**Bot Chats**
- /new or /reset in a Bot Chat asks: Compact (same conversation, clean context) or Fresh Bot
  Chat. It used to quietly compact.
- A fresh Bot Chat retires the old one as "Bot Chat · retired <when>". Long-press a bot for
  Sessions to find its past Bot Chats, side sessions and runs.
- A reply that is only a silence marker ([SILENT], NO_REPLY, ...) shows nothing and raises no
  notification when another bot or a background job started the turn. A turn you started always
  shows its answer.

**Empty-chat starters**
- Fix: the starter prompts in an empty chat could not be tapped.
- Reminder chips come first: missions that need you, chats with unread replies, and a routine
  due within 12 hours.
- Optional prompts written from your own recent chats (needs keryx-stream's
  `/keryx/suggestions`). Off by default: on a paid cloud model each refresh is a small billed
  call. Settings > Agent > Suggestions in empty chats.

## 2.17.2 · versionCode 124

- Keryx no longer gets closed out from under you. Android's automatic cloud backup tried to copy
  all of Keryx's storage to Google Drive, hit the 25 MB per-app limit, and then (as Android always
  does when a backup ends) killed the process, even with Keryx open on screen. Seen on the device
  on 10-04: `Transport quota exceeded for package: chat.keryx.app`, then `Killing agent host
  process`, then the window died. Keryx now opts out of cloud backup. Your conversations live on
  the gateway, so nothing is lost, and the gateway login token no longer gets copied to Drive.

## 2.17.1 · versionCode 123

Fixes from the first day on 2.17.0.

- Much less data while Keryx is open. Every "the session store moved" signal re-read fifty
  conversations and a hundred scheduled runs (about a quarter of a megabyte), and a turn running
  anywhere sends one every couple of seconds, so a phone watching the agent work pulled megabytes a
  minute (10–20 MB per two hours on screen, measured on the device). Now a signal reads the top
  eight of each and merges them into the list already held, at most every four seconds; the full
  read runs at most every ninety seconds, which is what still catches deletions and archives.
- Watching a session that moves elsewhere (a run, the desktop, another client) reads only the
  rows that just appeared instead of the whole 120-row page each time it grows.
- The model and reasoning pills come back after the gateway restarts; they used to stay hidden
  until the app was reopened.
- Opening a collapsible block or a thought keeps its header on screen. The chat is anchored to
  the bottom, so a section growing pushed the line you tapped off the top, which read as the tap
  doing nothing. A collapsible block also stays open when it scrolls away and back.
- The context ring sits beside the reasoning pill instead of directly under the send/stop
  button, where reaching for it mid-turn could land on Stop.
- Edge cases from a hostile-input pass, all now in the on-device canary: a half-written
  fraction (`\frac{1}{`) crashed the math layout; it draws an empty denominator. A code fence
  inside a collapsible block closed the block early and swallowed the rest of the message;
  nested fences and longer (````) outer fences work. Chart numbers past ±10¹⁵ read as gaps
  (a chart of nothing else shows as code) and an overflowing axis can no longer throw. A
  palette keeps its good colours when one line is a typo. A slice under half a percent reads
  "<1%". A CSV byte-order mark no longer lands in the first header.

## 2.17.0 · versionCode 122

"Beautiful to be in." A rendering pass: what the chat already drew looks finished, the paragraph
being written no longer arrives raw, and the agent has new things to draw with.

**The renderer**
- The markdown renderer moves from 0.35 to 0.45 (Kotlin 2.4.10, compileSdk 37, AGP 9.3.3, Gradle
  9.7.1; the app module builds on Java 21 because the renderer and the highlighter now ship Java 21
  bytecode). GitHub alerts (`> [!NOTE]` and friends) render as callouts.
- Every markdown slot is themed from the bubble's own ink: quotes, lists, links (leaning toward the
  accent but always legible on the bubble), inline code on a rounded pill, dividers.
- The paragraph still streaming is formatted as it types, with its fade kept: bold, code, links,
  headings, bullets and quotes appear styled and their markers hidden, instead of raw asterisks that
  snapped into place when the paragraph finished.
- Tables size each column to its content, honour `:--:` alignment, keep a pipe inside code or `\|`
  in its cell, carry links, italics, code and inline math, stripe their rows, and sort by a tap on a
  header (numbers as numbers).
- A settled thought reads as light markdown.

**Math**
- Display math is typeset: `$$…$$` or `\[…\]` on its own lines and ` ```math ` fences go through a
  pure-Compose engine ported from Kai (Apache-2.0, see THIRD-PARTY.md): stacked fractions, radicals,
  limits, matrices, `cases`. It replaces the `⟦ … ⟧` paragraph 2.6.2 left behind, which nothing ever
  drew, so readers saw the brackets.
- The inline Unicode transform reads nested braces (`\frac{-b \pm \sqrt{b^2-4ac}}{2a}`),
  `\mathbb`/`\mathcal`, accents, escapes, environments and a wider symbol set, and still leaves
  `$5 and $10` and `$HOME` alone.
- The 2.16 changelog said no light math renderer exists for Compose; that was wrong.

**Rich blocks the agent can write**
- ` ```chart ` (bar, horizontal bar, line, area, pie, donut from a small JSON spec, drawn on Canvas
  with a one-time draw-in), ` ```diff `, ` ```timeline `, ` ```progress `, ` ```swatch `, ` ```card `,
  ` ```details `, ` ```svg `, ` ```csv ` / ` ```tsv `. A body that doesn't parse, or a fence still
  streaming in, shows as a code block. keryx-stream teaches the agent the list in its own prompt
  section.
- The Hermes desktop app's `::preview{file=…}` line reads as the file's name, with the artifact chip
  under the reply.

**Lighter**
- Mermaid lines no longer breathe on an infinite animation that recomposed every visible diagram on
  every frame; a diagram scrolls sideways only when it is wider than the bubble, and a diagram type
  the parser doesn't model shows as a proper code block.
- The markdown annotator is remembered instead of rebuilt on every recomposition; the parse-ahead
  warmer skips bodies it has already warmed; the footer check no longer makes the per-tick parse
  quadratic.
- The skill viewer renders through the chat's own path instead of the async overload that flashed
  an empty box.

## 2.16.1 · versionCode 121

Fixes from the first walk of 2.16.0.

- Tap-In no longer crashes. Its arrival out of the working cloud rode a spring that overshoots,
  and past the end the rounded corner went below zero, which Compose refuses. The grow is
  clamped to 0..1.
- The working cloud is clean again. Its glow, rim and fill are each two dozen overlapping
  circles under a pill, painted translucent one shape at a time, so every overlap stacked: a ring
  of ghost bumps past the rim and a box behind the label. 2.16.0's clearing added two more such
  passes, which is what read as after-effects. Each pass is now painted opaque in its own layer
  and faded as one piece, the gradients run across the whole shape, and the clearing is gone.
- The live rate reads in tokens from the first turn: "≈ N tok/s" through the default 4 chars per
  token until a real count calibrates the ratio, never "chars/s".
- The reasoning menu is smaller: capped at 220 dp wide, the model line on one row, shorter rows,
  so it sits by its pill instead of hanging off the side. X-High's five-block ladder no longer
  wraps a block onto a second line.

## 2.16.0 · versionCode 120

"The herald hears everything." Two rounds of work: everything that moves now reads something
real, and the gateway's unused verbs reach the phone.

**Honest numbers**
- Tokens per second tell the truth. Live, in the working cloud and Tap-In, the character rate is
  read through a chars-per-token ratio measured against the gateway's own output counter on an
  earlier single-call turn, marked "≈", and it falls toward zero while the model stalls. Before
  any real count has calibrated it, the readout stays in chars/s. A finished turn shows its real
  rate beside the clock (the counter's move over the time the text was flowing). The context
  sheet reads the gateway's own average. The "≈ tok/s" under the Matrix live bubble, which was
  characters divided by four, is gone.
- The context sheet reads the run numbers the gateway was already sending: prefix cache, tok/s
  average, compactions, latency per call, the session's token totals; the mid-turn usage tick is
  handled, so the ring moves during a turn.

**The gateway's other hands**
- Goal strip: a session's standing goal rides the instrument rail under the flight plan (turns
  used of the max, gates going green, the verdict stamped) with pause, resume and clear;
  Tap-In shows it above its headline. Needs `session.control.*` (stock Hermes); a gateway
  without it shows nothing.
- Hold Steer while a turn runs: Queue, Ask aside (`prompt.btw`: answered in a framed aside under
  the chat that never enters the history) or Redirect (`session.redirect`: the reply starts over
  with your correction; retired on an agent that cannot).
- Branch from here: any saved line can start a new session holding the history up to it
  (`session.branch`), opened with the room-switch dissolve.
- Edit & resend: your own message goes back in the composer; on your newest message the
  exchange is taken back first.
- A dropped socket replays the frames it missed (`session.events.since`) instead of re-reading
  the transcript, and reloads only when the gateway says the ring was truncated.

**Places**
- Runs makes and changes jobs: a schedule picker instead of a raw cron line, a delivery-targets
  picker instead of a raw `matrix:<room>` string, blueprints, and each job's run history. The
  Hub's Jobs spoke shares the same editor.
- Missions: a new mission takes a priority and goal mode; the board has search and owner chips;
  a card's title, brief, priority and owner can be edited after it is made (where the
  dashboard's kanban plugin answers). Cards whose face changed since you last closed the board
  take one pass of light when it opens.
- The Hub reads what the agent remembers (Memory spoke) and can update Hermes again (Update
  spoke: check, receipt, start behind a confirm, follow the log, the operator's preflight).
- A session can be exported (Markdown or JSON) to the share sheet from the drawer.
- Tap-In is a layer on the nav stack, not its own Dialog window: the back gesture scrubs it
  predictively, and it grows out of the working cloud's bounds. Its rail follows new calls while
  you are at the bottom, and the answer renders as markdown.

**Chat**
- One type scale (`KeryxType`) across the app, with a guard test; its smallest step is 11 sp.
- A model switch is a divider naming the model, not two agent bubbles. A command's exit code is
  a chip beside its output instead of a JSON envelope.
- Up to six photos or files at once, or a shot from the system camera; the direct door sends
  them as one turn. Find in chat. Select text from any message. An empty session offers a few
  ways in. Every reasoning level has one spelling on every surface.
- An artifact opened by path loads its CSS, scripts, images and sibling pages from its own
  folder on the gateway, and nothing outside that folder.
- Themed notices replace system Toasts: they sit above the composer (and Tap-In's steer bar),
  never repeat themselves, and the reversible verbs offer Undo.
- TalkBack hears the streaming reply, the working cloud and an approval waiting on you.
- LaTeX stays the Unicode transform: no light renderer exists for Compose.

**Motion that reads something**
- The sand under a streaming reply pours at the live token rate and stops on a stall.
- The working cloud stands on its own floor and wears the running tool's colour on its rim.
- Three short ticks when an approval, question or sudo prompt lands, distinct from the turn's
  two.
- The context ring is gilded inside while the prefix cache is warm (≥ 80 %), drains toward empty
  over the typical compaction length while one runs, and snaps back with one tick.
- A running session's drawer row breathes in its own light; a row that turns unread takes one
  pass of light.

**Platform**
- The locked phone cannot approve a command from the shade: Approve, Always and This session ask
  for the device unlock (Android 12+); Deny stays one tap.
- `keryx://` links (session, tapped-in session, new chat, composer, Missions or a card, Runs,
  Archive, Projects, Bots), launcher shortcuts (New chat, Missions, Runs), and conversation
  shortcuts for sessions that notify or are opened, so notifications land in the People section.
- Android 16: the run notice asks to be a Live Update and draws the flight plan as progress
  segments (system permitting; the Samsung Now Bar is unverified).
- The widget says how many requests wait on you, and the picker shows a real preview.

**Not in 2.16**
- Switching gateways still restarts the process: the transport, its coroutines and the app's
  notification observers are built once per process; doing it in place needs a scoped transport
  with a shutdown and observer restarts, which needs a device walk to trust.
- The wake word stays on its branch.

## 2.15.0 · versionCode 119

- Mission alerts cross gateways. The background watcher only ever checked the gateway the app
  was standing on, so a mission that finished, blocked or gave up on any other gateway in your
  list stayed silent until you switched to it, and switching away froze the old gateway's place
  in its event feed. The watcher now checks every gateway you have added, each against its own
  feed, at the same 15-minute floor; one gateway being down no longer holds up the rest. With
  more than one gateway the alert names the gateway it came from, and tapping it switches there
  and opens the card. Message notifications still follow the active gateway only: one live
  connection, not one per gateway.
- The same task id on two gateways gets two alerts instead of one replacing the other.
- An event more than a day old is taken as history and consumed without ringing, so a gateway
  picked up from an old place in its feed does not replay last month's completions.

## 2.14.1 · versionCode 118

Hotfix.

- A chat you have read stays read. When a reply streamed in, the read mark was sent as soon as
  the reply started and never again, because the finished reply kept the same message id. The
  gateway then saw the answer land after your last read, and the session showed unread until the
  app was restarted, however many times you opened it. The mark now waits for the reply to
  finish, and opening a session the gateway still calls unread always marks it read.

## 2.14.0 · versionCode 117

Missions becomes a place you can act from, and Runs a place you can fix from. Carries 2.13.11
(compaction) and 2.13.12 (paste images), neither of which was released alone.

- Missions says what it needs. A blocked card used to arrive as a red dot. The board now has a
  pinned "Needs you" lane, and each card shows its ask, whose move it is and a diagnostics badge.
  The sheet opens on "What it needs from you", with the ask and an answer box: Reply & unblock,
  or Approve / Request changes for a card in review. Below that are the runs, the diagnostics
  (the rules `hermes kanban diag` runs), parent/child chips that walk the graph, and a folded
  event log. A mission alert in the shade carries the block reason.
- Your moves. A "Your moves" row under the ask offers what the card's status allows: Start it,
  Unblock (no reply needed), Stop this run, Hand to…, Pause (with a reason the next run reads),
  Mark done, Archive. Anything that ends a run, closes a card or needs a reason or a profile asks
  first. The toast says where the card landed, or the gateway's refusal in its own words.
- Sweep the board: long-press to select several cards, archive them together, or "Clear done".
- A needs-you orb on the drawer door and a badge on the top-bar menu count the cards waiting on
  you. While the app is open, the board and mission alerts are checked every 60 s, not only by
  the 15-minute background worker; a mission notice opens its card.
- A run card opens that worker's transcript, read-only and live, with Open in chat.
- Runs sorts itself: Needs attention, Recent, Quiet, with search, filter chips and a Cards/List
  switch (List once there are more than 12 jobs). Script-only jobs fold into a "Background
  scripts" shelf unless they are failing. A job's sheet shows the whole error with its one-line
  gist, and offers Copy, Ask agent to fix (a new chat with the brief filled in), Run now,
  Pause/Resume, Pin and Delete.
- A stopped turn stands the composer down. After Stop, every later message went out as a steer
  and never landed, because one live-turn sign was never cleared.
- A pasted image becomes the attachment (2.13.12): long-press Paste, the keyboard's clipboard
  strip, a keyboard GIF or sticker, or a drag from another app lands in the same chip as a
  gallery pick.
- The working cloud has its scallops back (2.12's clip cut them off), and the composer shows a
  rim on focus and a shimmer while a turn runs.
- Fixes: a notice clears when you return to its chat; the archive sweep skips sessions the
  gateway no longer has; sheets stop bouncing on a fling.
- Gateway: Missions' ask, verdicts and diagnostics need keryx-stream 0.4.0. Your moves and the
  worker transcript need keryx-stream 0.5.0; on 0.4.0 a move answers "not found".

## 2.13.12 · versionCode 114 (not released alone; shipped in 2.14.0)

- A pasted image becomes the attachment. See 2.14.0.

## 2.13.11 · versionCode 113 (not released alone; shipped in 2.14.0)

- A chat follows its own compaction. Compaction ends a session and continues it under a new
  id, and two gaps kept the phone on the old one:
  - Opening a compacted chat resumed its continuation on the gateway, which says so in the
    reply (`session_key`); Keryx filed it under the old id anyway. The turn streamed into the
    new session while the transcript was read from the old one, so a message you sent vanished
    on the next refresh and came back only when the turn ended.
  - A compaction noticed mid-turn was announced inside the app and nothing listened, so the
    open chat kept the old session. It now moves to the continuation in place, turn and all.
- The context ring measures the way to compaction. It was drawn against the model's whole
  window, so it read about 60% the moment a session compacted. With a gateway that reports its
  trigger (`usage.compact_at`, a local gateway patch), a full ring means the next call compacts,
  and the figure reads "31k to compaction". A stock gateway gets the ring it always had.
- The ring moves during a turn. Its reading arrived only when a turn ended, so a long agent run
  showed its starting number the whole way through. The open chat re-reads it the moment the
  number can have moved: when a model response lands (a tool starts), when a compaction ends,
  and just after you send; every 15 s as a floor.
- After a compaction the ring drops at once. The gateway stops reporting a reading until the next
  model call answers, so the ring held the full reading that triggered the compaction for that
  whole call. The gateway now reports its own estimate of the compacted size in that gap
  (`a patched gateway's post-compaction estimate`).
- The compaction banner says how big the job is and how long it usually takes: "Compressing
  context (~141k tokens) · usually ~41 s". A compaction is one summarizing call with no progress
  of its own, so the phone keeps the last five durations it watched per model and shows the
  median, and says nothing until it has one.
- A compaction leaves a mark. The summary row at the top of a continued session was an agent
  bubble several thousand words long when the gateway stored it as the assistant. It is a
  divider now, "🗜 Context compacted · 09:56", and a tap opens the summary.

## 2.13.10 · versionCode 112

- Quiet in the pocket. Measured on 2.13.9: sitting in the background with no agent running,
  Keryx downloaded about 25 MB an hour, around the clock. Two causes, both gone:
  - The session list was re-downloaded every minute. The gateway's own heartbeat looked like a
    session change; that is fixed on the gateway, and Keryx now folds a burst of change
    notices into one refresh — every 2 s on screen, every 30 s off screen, and the moment you
    come back.
  - The last open chat kept polling every 20 s while the app was off screen, each poll the
    full session record. It pauses off screen and checks the instant you return.
- A reconnect re-reads only the chat you have open (and any whose turn was running). Other
  chats you touched this session reload when you open them, instead of all at once.
- The Runs and Bots places stop their fast polls when the app leaves the screen.
- The command palette sits clear of the text box. Typing `/` put its bottom 8dp inside the
  composer: the composer's height was measured inside its own padding, and the palette never
  added that padding back.

## 2.13.9 · versionCode 111

- A mission alert reports into a conversation, never into machinery. 2.13.8 subscribed
  whatever row was last open; the first alert the owner set bound to the mission's own worker
  transcript, which he had just been reading — a report that would land where nobody looks.
  The gateway door now skips worker, cron, subagent, bot and one-shot rows for the newest
  conversation.
- "Alert when this ends" on the gateway door also arms the phone. A chat subscription only
  reaches the shade while that chat is open; the background mission watcher (Settings ▸
  Mission alerts, every 15 minutes) is what rings with the app closed — and it was off.
  Switching a card's alert on, or creating a mission with notify, turns it on and says so.

## 2.13.8 · versionCode 110

- Mission alerts work on the gateway door. The switch had been off there on the belief that
  no adapter could reach a gateway session; the gateway's own per-session poller can — it
  reads subscriptions keyed `platform=tui, chat_id=<session id>` and hands the event to that
  session as a turn, so the agent reports the mission's end in the chat you last had open
  (at once if it is open, on its next resume if not). The Matrix door is unchanged.
- A pinned cron job and a pinned bot are gateway rows, and now only sit in the gateway
  roster. The hub keeps them across doors, so a pinned job tile ("Bi-Weekly Date Night")
  showed at the top of the Matrix list too, where its tap opened nothing.

## 2.13.7 · versionCode 109

- A photo you sent comes back as a photo. The gateway stores a composer image as the caption
  plus one `@image:<path>` line per file; Keryx lifted only the agent's `MEDIA:` tags into
  media bubbles, so a reloaded session showed your caption with an absolute path under it
  where the picture had been. Those lines are now lifted the same way (thumbnail on your
  side, fetched over `/api/files/download`); a sentence *about* the convention stays prose.
  The live echo bubble was already right; only the reload was wrong.

## 2.13.6 · versionCode 108

- The agent's questions reach the phone again. Since hermes `ebe8cda8` (2026-09-13) a clarify,
  approval, sudo or secret prompt is a JSON-RPC request *from* the gateway — a frame with a
  string id (`srq-…`) that wants a response frame back — and the gateway only sends one to a
  client that has said `client.capabilities {server_requests: true}`. Keryx parsed only integer
  ids, so the frame fell on the floor, and it never advertised, so the gateway did not even wait:
  every clarify came back empty in 20 ms, and the agent read that as "you skipped it" (the agent's 09-24
  session, three times over). The socket now tells the gateway on every `gateway.ready` that it
  answers, routes string-id frames to the cards, answers with response frames, takes a batch of
  questions one card at a time (`clarify.lock` per question, "2 of 4" in the header), honours
  `request.cancel`, and replays the questions still open on reconnect (`session.resume`'s
  `open_requests`). Desktop-only bridges (terminal read, browser preview, vault prompts, the
  tour) are declined at once with `-32601` so the agent is not stalled for the deadline. The
  old `*.request` / `*.respond` pair still works for a gateway older than the change.

## 2.13.5 · versionCode 107

- Stop settles the turn. The gateway's `message.complete` is the end of a turn whatever the
  last row looks like; a stopped turn folds as a thought with no answer, which the message walk
  read as mid-run and held the banner and the thinking disclosure for the whole long quiet
  window. The direct door now settles on the completion itself, and a Stop that gets no
  completion at all (a turn interrupted in its build window) seals the stream locally after 4 s.
- The pill tells the truth about a sticky pick. With sticky model on (the default: a new chat
  opens on the model you picked last), the switch ran a second after the session was made, and
  the pill kept the pre-switch model — "it showed qwen, then used grok". An applied switch now
  writes the session's model at once, and the opening says so: "Opened on grok-4.5 — your last
  pick (sticky model, in Settings)".

## 2.13.4 · versionCode 106

- A reply made of `- key: value` bullets no longer folds into the tool run above it. The
  glyph-less tool line (`terminal: "…"`, Hermes' emoji-less repeat) now needs one quoted span
  matched to its own closing mark and never sits under a bullet; a line such as
  `` - package: `a` → PyPI `b` + engine `c` `` — first and last characters backticks — had passed
  as a fully quoted argument, and one such line made the whole answer a "tool message". A tool
  glyph must also be a real symbol now, so `# note:` and `> quote:` stay prose. Parser bug from
  the Matrix era, surfaced by the shape of one reply; not a 2.13 regression.

## 2.13.3 · versionCode 105

- The Quick Settings note survives its own unlock on Android 8–10. There a PIN or pattern unlock
  is the system's confirm-credential screen, a separate activity; the note was `noHistory`, so
  being covered by it finished the note. It now finishes itself on leaving, except to unlock.
- A `MEDIA:` path may hold an apostrophe (`/home/me/o'brien.png`); only a trailing one is the
  tag's closing quote. 2.13.1's quote fix had cut such paths at the apostrophe.

## 2.13.2 · versionCode 104

- A new session no longer opens on "Compressing context". The agent's turn-1 notice that it had
  lowered the compression threshold ("⚠ Compression model … Auto-lowered …") reaches the phone
  tagged `compacting` by the gateway, and no `ready` follows it. A warning or error is never
  compaction progress now, whatever its tag; a turn ending clears the status line; Tap-In's
  headline takes a compaction only, not any status line that happened to stick.
- Tap-In's Mind region fades its older thought by masking the text, not by painting a
  `surface`-coloured band over the dusk sky — the band read as a bar across the cloud.
- The home-screen widget no longer freezes on a stale frame ("working" after the turn ended):
  Glance recomposes a live session on refresh without re-reading, so the facts now come in
  through a flow the card collects.
- Retry re-sends the newest prompt only when it is plain text, and only when the undo actually
  took a turn back. An uncaptioned image no longer lets an older question stand in for it.
- A helper's steer / stop / tail are bound to the room the sheet was opened from, and the sheet
  closes when the room changes under it. A wing the gateway never named (no `subagent_id`) can
  be watched but not addressed.
- A watched helper's session is let go (`session.close`) once the helper has landed and the last
  reader stops — never while it flies, since closing finalizes the session it is writing to.
- The artifact viewer hands off only links a finger tapped, to `http`, `https` or `mailto`; a
  script or meta-refresh can no longer fire `tel:`, `market:` or an app deep link. It reads the
  gateway client per load, so Reload follows a gateway switch.
- `~/out/page.html` in prose no longer makes a dead `/out/page.html` chip.

## 2.13.1 · versionCode 103

- A `MEDIA:` mention is only a hand-off when its value looks like an address (`/…`, `~/…`, a
  drive, a URL). An agent describing the convention — "`MEDIA:<absolute path>`", "in MEDIA:
  form" — had grown dead file chips under its reply (device, the artifact test).

## 2.13.0 · versionCode 102

- Steer from inside Tap-In: a bar under the space while the turn runs — type to steer, hold to
  queue, empty to stop — the chat composer's grammar, in the view built for watching.
- A helper's mind: tap a flying crew card on the direct door and the sheet opens on the child's
  own session (the gateway's watch window mirrors its thinking, words and tools), with what ran
  before folded above. Under it, a word in that helper's ear (`subagent.steer`) and a square that
  stops that helper alone (`subagent.interrupt`), with a confirm. Before this the card could only
  show tool names — the parent wire drops a child's text on purpose. See
  [features/tap-in.md](features/tap-in.md).
- Home screen: a widget (link, last session and reply, the run in flight; tap → the session, or
  Tap-In while it runs) and a Quick Settings tile that floats a one-line note to the agent over
  whatever you were doing. See [features/home-screen.md](features/home-screen.md).
- Artifact viewer: an `.html` the agent wrote — sent as media, or named by path on the direct door
  — opens in a fenced WebView inside the app, with save, share and open-with. See
  [features/spaces.md](features/spaces.md#artifact).

## 2.12.0 · versionCode 101

- Tap-In: tap the working banner, long-press the newest run, or tap the run notice, and the turn
  in flight opens full screen — headline, mind, crew, rail, instruments. A projection of what the
  transcript already holds; nothing new on the wire. See [features/tap-in.md](features/tap-in.md).
- The crew: every helper a turn sends out is a card — kind, role, model, tools, elapsed, tokens, the
  line it is on while it flies, the summary it lands with — and a door onto its own window.

## 2.11.9 · no tag (versionCode 100)

- The long-press bar copies what the eye saw (markers gone, cite refs as superscripts), stacks into
  two rows so undo and delete stop clipping on narrow phones, and gains Retry beside Undo — the
  Desktop's `/retry`: take the exchange back, say it again. The emoji stagger honours reduced motion.

## 2.11.8 · versionCode 99

- The composer stands on its own floor: a scrolled-up transcript no longer reads through the
  placeholder and the model row. Its ground is held to AA by the same contrast test as the flight plan.
- On the direct door a finished reply no longer fades out beside its own copy. A live turn's rows keep
  one name from first token to the re-read (`LiveTurnIds`), and no longer parse as gateway row ids.
- The documentation section: this `docs/` folder, the screenshots, and a README that leads into them.

## 2.11.7 · no tag (versionCode 98)

- A slash command no longer leaves the room reading `steer`, and the command palette sits on the
  composer.
- The README sends people to the plugin that works, not the patch that stopped applying.
- CI sets up the Android SDK without the package that no longer exists on runners.
- The shade stops shouting: one run notice, one alert per turn, a colour that means something.
- Builds run on a build host, and the signing key travels with them.
- The reasoning dial learns DeepSeek-V4.1: graded local templates share one table.

## 2.11.6 · tag `v2.11.6`

- The review shows with the footer off, and the ring is lit when a room opens.
- A link inside bold opens: structured bold and strike go back to the renderer.
- A new chat opens on a model the gateway still serves, and the GLM dial is real.
- A report you read stays in Runs; a report you answer joins the list.
- A subagent's work is kept, and a room follows a turn it did not start.

## 2.11.0

- **Fleet**, multi-gateway on one phone: a named registry of gateway rows, one Primary, one active,
  dedup on the normalised URL, unique device names, the selector only when there is a choice, and a
  cold-start rule that resumes the last-used gateway by default (the phone's answer to a process the OS
  kills all day). Per-gateway credential and ledger scoping so rows do not cross-contaminate.
- Call-pace work carried from the 2.10 pass.

## 2.10.0 · no tag

The Nous pass. The settings go flat, searchable and fewer; a settings row cannot be anchored without
being searchable. The machine gets one door and the drawer gets a floor. The drawer learns to filter,
archive and jump. The archive reads across sessions on the direct door. Two god files become six. The
numbers the phase asked for were measured. A failed turn says which layer broke, the ring says what
fills it, and the last exchange can be taken back. The Gate speaks: a stopped agent, answerable from
the shade. A call that can be heard. Instruments stop covering each other, and the accent becomes a
light instead of an ink. The palette was split out of `ChatScreen` with zero behaviour change.

## 2.9.x · tags `v2.9.0`, `v2.9.3`

- The roster gets shelves; one ink for every stop of the sunset; the first walk written down.
- Project sessions stay in Projects, the roster reaches back, and a new session knows its model.
- GIF handling settled: tap the picture to get its address, copy the GIF not its address, the address
  of a GIF is a GIF.
- The floor rises to where the code already stood.

## 2.8.x · no tags (2.8.0, 2.8.1, 2.8.2, 2.8.3 known from plan-doc headers and commits)

- **Bots (2.8.0)**: a bot is a profile, each one tap from its forever-chat; the Bots door with an
  active-now strip, activity-ordered roster in each bot's own light, search, pin-to-top tiles, new agent
  with clone-from, routines. The canonical Bot Chat opens by exact title on the bot's own profile. Every
  session call names its profile on the wire. `/new` reroutes to `/compact` inside a forever-chat, and
  `@`-mention chips plus the identification note let a bot hand off.
- **The hands (2.8.1)**: `⟦keryx:do|kind|args⟧` tiles performing phone acts on a tap, in the bubble and on
  the lock-screen notice, through system intents only, the tap as the whole consent model. A self-sorting
  model picker drawn from a pure tested plan (this machine first, cloud logins flat and flagship-first,
  aggregators split by lab with the tail folded, recents, search, prices, free-tier gating). One motion
  pass on shared springs. Two bugs closed: a tapped scheduled run stops double-notifying, and a new
  session from the drawer lands in it.
- **Instruments (2.8.2)**: the flight plan stands on a real floor at 0.94 surface alpha with a hairline
  edge, held to WCAG AA over the worst backdrop each theme can produce; the drawer orders by the newest
  activity the app knows of from either side, with 5 s slack so a token stream never rebuilds the roster;
  the context ring lights on the direct door off the gateway's own usage.
- **2.8.3**: the working banner survives a compaction. The hold is open-ended and re-armed when the
  compaction ends, so quiet is counted from the moment work actually stopped, bounded only so a lost
  `done` cannot strand the banner forever. A mid-stream drop deliberately does not lift the hold.
- Long messages stop lagging on the swipe: a settled body's markdown tree is parsed once, warmed off the
  main thread, and served from a content-keyed cache.

## 2.6.x · tags `v2.6.0`, `v2.6.1` (2.6.2 has no tag)

- The direct door stops speaking Matrix: sessions pin on the gateway, unread is the gateway's read
  watermark, drawer previews stop hydrating fifty live agents, the top-bar plus opens a real session,
  and one `DoorLexicon` per door says room or session everywhere the noun appears.
- The reasoning dial belongs to the session: `/keryx/capabilities` scopes to one brain and reads the
  provider's own effort tables, so a session gets its model's ladder rather than the local brain's.
- The Runs door keeps what you keep: a run pins on the gateway (the desktop's keep flag), a Pinned shelf
  above the arrivals rail, one long-press menu on every row, and the page asks the API server for
  `source=cron` so 150 rows are 150 runs.
- Cron tiles: a scheduled job pins to the top of the session list the way a Quick Room does, with the
  deck as a pure function of cards, ledger and unread.
- The forty-first report says what changed: each job card reads "since last run · +3 new · 1 updated ·
  2 gone", with lines compared by key and near-matches counted as updated. The ambient void's accent
  pools move into the dusk-sky shader so the OLED stops showing a hard edge.
- Code fences stop crashing the app: the highlighted-code composable's second horizontal scroller was
  measured at infinite width, which Compose refuses; the colour is now the tokenizer's spans laid over
  Keryx's own text in Keryx's own scroller (`e1ae954`).

## 2.5.x · tags `v2.5.0` through `v2.5.6`

- The ship gate lands: three verdicts, with AMBER meaning a stage could not run so nothing was learned.
  The on-device canary covers the crash class the JVM cannot see.
- The `Math` unicode pass survives Android's regex engine: ICU rejects a bare `}` the JVM accepts, the
  converter's class-init threw, and every rendered message killed the app with a green test suite
  (`fd8bf29`).
- Compression and payloads: every `end` tool frame carries its result, clipped from the middle, with
  `result_len` the unclipped size. The compaction status mirror gets its own frame kind.
- The design pass, the direct-door pass, and the steer/picker control pass.

## 2.4.0 · tag `v2.4.0`

- **The tool theater**: each tool as it starts, how long it took, what failed and why, calls fired in one
  turn grouped on a rail. Subagents get their own wings (goal, model, tool count, duration, token cost,
  summary). Deliberately quiet, since the committed reply renders the same calls a moment later.

## 2.3.x · no tag

- **The Council**: several agents, one room, each its own light. A stable hue and sigil per agent,
  carried by the bubble rim, the name and the spinner. A relayed agent renders as an attributed notice;
  a turn nobody asked for is an *arrival*.

## 2.1.1 / 2.0 · tag `v2.1.1`, no 2.0 tag

- **The dream rebuild.** A single nav spine over the chat floor with a gesture-scrubbed transition, one
  attention budget for ornaments, the haptic grammar, the assistant doorway, the share target, and the
  local-first crash log.

## 1.x line · tags `v1.15.1` through `v1.26.2`

- Dual-tier streaming: a transient SSE side-channel with one committed Matrix message per turn, and a
  smart-throttled edit fallback.
- The agent-output parser: folded reasoning canvases, grouped tool run cards, Action Output cards, quiet
  telemetry footers.
- Markdown that holds up: GFM grids, scrollable code with copy, healed fences.
- Hermex-native controls: the reasoning menu, the slash palette with recents, steer, the link-health dot.
- Actionable notifications and the hands markers, with the tap as consent.
- The self-sorting model picker, off the gateway's catalog.
- Self-contained push with no distributor app, `event_id_only` payloads.
- The share-sheet target with MSC2530 captions.
- The Archive: a local FTS4 index, date jump, media gallery, live context window.
- The Missions board, the Skill Forge, the session pruner, toolset toggles, the pet endpoints, the Run
  Console, the Gateway/Workshop panels, and the fleet's precursor plumbing.

## Non-version tags

- `pre-rebase/keryx-2.7-wake-word` — the wake-word tree before the rebase; 2.7 itself carries no tag.
- `archive/hub-hermes-update` — the hub's hermes-update panel at its archive point.
