# Chat and rendering

The transcript: what each part of a turn is, and what the markdown engine does with an agent's
output. This is the floor of the app; every other place is pushed on top of it.

## What a turn is made of

One agent turn arrives as a small stack of pieces, each with its own row.

| Piece | Where it comes from | How it renders |
|---|---|---|
| Your message | the composer | right-side bubble |
| Reasoning | the live stream, or the committed text | a collapsed disclosure, tap to open |
| Tool calls | the live stream, or the parsed tool rows in the committed text | one card per call, several grouped on a rail |
| The answer | the live stream, the committed message after | on the page, full width; in a bubble if you choose a bubble style |
| Helpers | the live stream, or Hermes' own record of them | one line each under the reply, in a colour of its own |
| Files the turn made | what the tools wrote on the gateway | pictures, players, page cards and 3D models under the reply |
| Footers and cron check-ins | committed text | low-contrast telemetry rows, never styled as chat |

Once a turn is done, its steps fold into one line above the answer, "Worked for 33 s". Tap it to open them.
Helpers stay in view.

The live and committed halves are the same information. The committed message is the source of truth;
the live stream only draws it earlier and adds what the wire has and the text does not, which is
mostly durations and verdicts.

<p align="center">
  <img src="../img/chat-folded.jpg" alt="A turn, folded" width="260">
  <img src="../img/turn-anatomy.jpg" alt="The same turn with reasoning and tool output unfolded" width="260">
  <br><sub>One turn, folded and unfolded: the <b>Thought</b> disclosure, the tool card, and its output.</sub>
</p>

## The reasoning disclosure

The agent's thinking folds into a single collapsible line above the answer, so a long chain of thought
does not shove the reply off-screen. It follows the gateway's dial, and the dial's shape depends on
what the active brain actually supports:

- A local brain behind an `enable_thinking` switch is a two-position thing: Off, On.
- A cloud model takes the full effort scale, `minimal`, `low`, `medium`, `high`, `xhigh`, `max`,
  `ultra`, with `none` as the separate thinking-off state. The default when neither the session nor
  the profile names one is `medium`.

With the keryx-stream plugin, the menu shows the levels the open chat's model really takes. Without it, you
get the general scale. See [controls.md](controls.md) for the menu itself.

## Tool cards and the theater

While the agent works you see what it is doing rather than a spinner. One row per call: the tool's
glyph, its name in monospace, the argument as a soft subtitle, and a check or a failure verdict. Calls
fired in one turn group on a single rail, so a five-tool turn is one object to scan, not five.

What the row knows depends on whether the turn was watched live:

- From the committed message: the tool name, and its outcome after the parser folds the text.
- From the live stream: duration in ms, the real verdict, the clipped result, and a diff body for a
  `patch` call.

Two wire facts shape the rows, both worth knowing when a card looks odd.

1. A completion frame carries no call id, so starts and ends correlate by **order**: an end closes the
   oldest open row, first-in-first-out. The tool name breaks ties. A model that batches calls (two
   `read_file`s both opening before either closes) therefore reads correctly only because of this rule.
2. A `result` is the display result *after* any `transform_tool_result` plugin ran, clipped in the
   middle, head and tail kept with an elision marker between, because an appended verdict lives at the
   tail. The `result_len` is the unclipped size.

### Helpers

Helpers the agent sends out hang off a line under the reply, each in its own colour, with its goal and its
newest step while it works. Five or more share one strand until you tap to fan them out. A finished one shows
its answer; a failed one turns red and says why.

Tap a helper for its own page: its goal, its steps, its time and tokens, its answer and its conversation. The
bar at the bottom steers it while it works and asks it a follow-up once it is done. [Crew](spaces.md#crew)
lists every helper that is out.

The theater is deliberately quiet, and the committed reply renders the same calls a moment later, so a
folded theater row after a turn loses nothing.

Parallelism is *observed*, not announced. A call still open when another opens marks the overlap, but
that is a statement about when calls were announced, not how the runtime ran them. So the row says
"2 in one turn".

One more wrinkle: `diff` bodies ride with 24-bit ANSI colour. The renderer strips the escapes before
classifying lines by their leading character, or every `+`/`-` count reads zero.

## Markdown

The renderer holds up on real agent output rather than on a demo corpus.

- GFM tables become real grids: columns sized to their content, the separator row's alignment
  honoured, inline markdown (links, code, italics, math) inside cells, and a tap on a header sorts a
  table of three rows or more (numbers as numbers). A ` ```csv ` or ` ```tsv ` fence becomes the same
  table.
- Code blocks scroll horizontally and carry a copy button. While a reply streams, highlighting runs
  off the main thread and the last colours stay up meanwhile.
- Unclosed fences are healed: a message that ends inside a ` ``` ` gets a closing one appended, so a
  half-streamed block does not eat the rest of the transcript.
- A trailing half-written marker or fence from a live stream is stripped rather than rendered.
- The paragraph still streaming is formatted as it types: bold, code, links, headings, bullets and
  quotes show styled with their markers hidden, instead of raw until the paragraph completes.
- Bold and strike work in their structured forms, so a link inside bold is still tappable. That last
  one is a 2.11.4 fix; earlier builds dropped the link.
- Quotes, lists, links and inline code take the ink of the text around them. GitHub alerts (`> [!NOTE]`,
  `[!TIP]`, `[!IMPORTANT]`, `[!WARNING]`, `[!CAUTION]`) render as callouts.
- Math: display math (`$$…$$` or `\[…\]` on its own lines, or a ` ```math ` fence) is typeset by a
  pure-Compose engine ported from Kai (see [THIRD-PARTY](../THIRD-PARTY.md)). Inline `$…$` is
  rewritten to Unicode (x², α ≤ β, ℝⁿ, x̂), which keeps money (`$5 and $10`) and shell variables
  alone. A formula the typesetter can't parse falls back to the Unicode form.
- Mermaid `graph`/`flowchart` blocks are drawn as a diagram; other diagram types show as a code
  block.
- A settled thought in the reasoning disclosure reads as light markdown.

### Rich blocks

Fences the app draws natively. Anywhere else they are ordinary code, and a body that doesn't parse
falls back to a code block here too. The keryx-stream plugin teaches the agent this list.

| Fence | Drawn as |
|---|---|
| ` ```chart ` | Bar, horizontal bar, line, area, pie or donut chart from a small JSON spec: `{"type":"bar","title":…,"labels":[…],"series":[{"name":…,"values":[…]}],"unit":…}` |
| ` ```diff ` / ` ```patch ` | Unified diff with added and removed lines tinted, copyable, folded past 45 lines |
| ` ```timeline ` | One event per line (`2026-09-01 · Shipped`), `[x]` marks done |
| ` ```progress ` | `Label: 60%` or `Label: 3/5` bars |
| ` ```swatch ` | Colour chips (`name: #RRGGBB`); a tap copies the hex |
| ` ```card ` | `title:`, `subtitle:`, `body:`, `image:`, `url:` and free `key: value` fields |
| ` ```details ` | First line is the title; the rest is markdown, collapsed |
| ` ```svg ` | The drawing itself (AndroidSVG: no scripts, no fetches); a tap shows the source |

The Hermes desktop app's `::preview{file="…html"}` line reads as the file's name; the page opens
from the artifact chip under the reply.

The highlighter's grammar list and the rich-fence languages are what the on-device corpus walks, so
a grammar, alias or fence added later is covered the day it lands.

## Media

Photos sent together form one stack: flick through it, or tap to open. A photo, GIF or video opens from where
it sits. Swipe between photos, pinch to zoom, and drag down to put it back.

Files a turn makes show up under its reply by themselves: pictures, video, audio, web pages, PDFs and 3D
models. STL, OBJ and 3MF models show a preview with their size. Tap one to turn it, pinch to zoom, and
share it to a slicer. This needs a direct connection to the gateway.

Tapping an image link gives you its address; a GIF's address is the GIF. Copy grabs the bytes rather than
the URL. Files land as one MSC2530-captioned turn when they arrive with a note from the share sheet.
