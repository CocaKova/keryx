# Places

The pages you open from the chat. Each one opens over the chat and closes back onto it, so the back
gesture returns exactly where you were. The words for the two ways to connect (direct and Matrix) are in
[concepts.md](../concepts.md).

## What is where

| Place | How to open it | Door | For |
|---|---|---|---|
| Search | the field at the top of the drawer | both | chats, messages, files, places, settings and commands |
| Bots | the drawer's bottom edge | direct | your agent's other profiles |
| Tasks | the drawer's bottom edge | both | longer jobs, as cards on a board |
| Schedule | the drawer's bottom edge | both | jobs on a schedule, and what each run turned up |
| Projects | the drawer's bottom edge, or by searching for it | direct | chats grouped by the folder they work in |
| Settings | the drawer's bottom edge | both | the app itself |
| The agent's page | tap its face at the top of the drawer | both | what it knows, what it can use, how it runs |
| Crew | the drawer while helpers are out, over a chat's helpers, or by searching for it | direct | every helper that is out |
| Code | search for it in the drawer | both | review the agent's changes and push them |
| A page | tap a page card under a reply | both | a web page the agent made |

Over Matrix, Tasks and Schedule need the keryx-stream plugin. Code needs it on both.

If you used an earlier version: Runs is now Schedule, Missions is Tasks, Archive is Search, Shipyard is
Code, and Gateway is Connection. The links other apps use (`keryx://missions`, `keryx://runs` and so on)
kept their old names, so shortcuts still work.

In every list, a long press on a row shows what else you can do with it. Most places have one main
button, in the bar along the bottom edge.

## Search

One field finds chats, messages, files, places, settings and commands. Under it are the filters: Needs
you, Running, Unread and Archived. While you search you can look at Everything, Saved or Media.

Messages come from an index the app keeps on the phone, so search is quick and works with the gateway
down. An encrypted Matrix room can't be searched on the server, because only the phone can read it.
Tap a result to see that moment in the chat. Hold a message anywhere and choose Save to add it to Saved.

**Media grid and calendar**, in the search results, opens the older full page: every photo and file, and
a jump to any day.

## Tasks

Your Hermes' own task board (its kanban), so the agent and the phone see the same cards. Cards sit in
lanes you swipe between, and a card that needs you is in the first one.

Open a card to read what is going on, the one thing to do next, and what happened so far. You can reply
to it, unblock it, start it, hand it to another profile, approve it or send it back, finish it or archive
it. You can also set the model and thinking level its next run uses. Tap **+** to hand out a new task. You
can keep more than one board and switch between them under ⋯.

Keryx tells you when a task finishes, gets stuck or gives up (Settings › Notifications › **Task alerts**).
With keryx-stream, one card can also report into a chat.

<p align="center">
  <img src="../img/missions-new.jpg" alt="The dialog for a new task" width="260">
  <br><sub>A new task: title, brief and who gets it. (Older screenshot, when these were called missions.)</sub>
</p>

## Schedule

It opens on **Today**. "Next up" counts down to the job that runs soonest, with a Run now button. Below it
are the reports you haven't read, then the day in order: what ran, what is running and what is still to
come. A failed run says so and offers **Fix with agent**.

**Jobs** is the second page: every job, what is on and what is off. Each has a switch to pause it. You can
also flick a job sideways to pause or resume it. Hold a job to run it now, edit it, pin it, open its newest
run or delete it.

A report opens as a chat you can read. You can't write in it. **Continue in a new chat** starts a chat that
quotes it. New reports also show at the top of the drawer until you read them. On Hermes 1.0, a report read
on the phone is read on the desktop too.

## Projects

The gateway's own projects. A project is one or more folders on the gateway's machine, and a chat belongs
to the project whose folder it works in. Besides the projects you made, the list shows repositories Hermes
found by itself. Open one to see its chats and start a new one there. Hold a project to archive, hide or
delete it.

## Bots

Each bot is a profile of your Hermes, with its own memory, skills and chat. Tap one to open its chat. Hold
it for its sessions, its look, its routines, pinning, renaming and hiding. **New agent** is in the bar at
the bottom. Group chats with several bots are under ⋯.

<p align="center">
  <img src="../img/bots.jpg" alt="The bot roster" width="260">
  <br><sub>The roster: one row per bot. (Older screenshot.)</sub>
</p>

## Crew

Every helper your agents have sent out. It opens on how many there are and how they stand, then one short
row each, under the chat they came from. Tap a finished one to read what it found. You can stop one helper,
stop all of them, or pause new ones; the running ones then finish their work.

## The agent's page

Tap the face at the top of the drawer. The page shows the agent, what it is doing, and three quick actions:
New chat, Call and Model. The rest is in three groups.

- **What it knows:** Memory, Skills and Soul.
- **What it can use:** Tools, MCP servers and Plugins.
- **How it runs:** Sessions, Jobs, Usage, Status, Update, Controls and Agent settings.

A page your gateway has no answer for is hidden. The page keeps the last answers, so it can be read
offline.

A stock Hermes serves most of this. The keryx-stream plugin adds the gateway settings and the raw config
editor under Controls, a skill's side files, bringing back deleted skills, and choosing which updates
Hermes follows. [Gateway setup](../gateway-setup.md) has the full list.

<p align="center">
  <img src="../img/gateway-panel.jpg" alt="The page as it looked before 3.2" width="260">
  <br><sub>An older screenshot, from when this page was called Gateway.</sub>
</p>

## Code

Review what the agent changed and ship it: the list of repositories, one repository's changed files, and
one file's changes. Stage files one by one or all at once, write the commit message, commit and push. It
needs the keryx-stream plugin, and it is only offered when the gateway allows it.

Two things are left out on purpose. Revert would destroy work git has no copy of. Opening a pull request
would do it as the gateway's user.

<p align="center">
  <img src="../img/shipyard.jpg" alt="One repository: changed files, then stage, commit and push" width="260">
  <br><sub>One repository's changed files. (Older screenshot, when this was called Shipyard.)</sub>
</p>

<a id="artifact"></a>

## A page the agent made

A mock-up, a report or a dashboard your agent wrote opens inside Keryx instead of a browser. When a turn
writes an `.html` file, a page card appears under the reply. Tap it to open the page.

On the direct door, Keryx reads the file from the gateway over your sign-in. It can read what the gateway's
user can read.

The page runs closed off: scripts work, so a chart or a 3D scene still draws, but it can't reach the app or
the phone's files. A link in it opens the browser. You can save the page, share it, open it in another app
or reload it.

## Settings

Settings is only about the app: Connection, Appearance, Voice, Notifications, Phone context, Privacy & lock,
Advanced and About. A setting that exists on one door only is not shown on the other. The full list is in
[configuration.md](../configuration.md).
