# Getting started

This page takes you from no APK to a live agent conversation, and tells you how to tell whether it
worked. It assumes you already have a Hermes gateway running somewhere. Nothing has to be added to it.
The optional plugin is covered in [gateway-setup.md](gateway-setup.md).

## What you need

- An Android phone, Android 8.0 or newer (minSdk is 26).
- A running Hermes that the phone can reach. Its web server listens on port `9119` by default. This is
  the address Hermes Desktop and the web app use.
- A way to sign in to it: its own sign-in page, or its API key if it has no sign-in.

## 1. Install the APK

Grab the newest release from [Releases](https://github.com/CocaKova/keryx/releases) and sideload
it. Every release ships a signed APK. With the phone connected over adb:

```bash
adb install -r keryx-3.2.0.apk      # use the file name of the release you downloaded
```

A release build signs with the debug certificate unless `local.properties` names a keystore, so a
release APK installs over a debug one without an uninstall. Keep that in mind when a build comes
from the command line instead of a release: a *different* keystore produces a signature mismatch.
The fix is still one install of the matching file, not an uninstall, because uninstalling wipes the
app's stored gateways and settings. See [troubleshooting.md](troubleshooting.md).

## 2. Connect

Open the app and tap **Connect your gateway**. (**Look around first** opens a demo instead. It runs
on the phone and needs no gateway.)

**Straight to the gateway.** This is the simple way, and most people want it.

1. Type your gateway's address, for example `http://<gateway-host>:9119` or an `https://` name.
2. If the gateway has a sign-in page, it opens in your browser. Sign in there and you come back to
   Keryx. If it has none, enter its API key.
3. If keryx-stream is installed, you can skip the typing: run `hermes keryx pair` on the gateway and
   tap **Scan a pairing code**.

**Through Matrix.** Pick **Matrix** on the sign-in screen if your agent lives in Matrix rooms. Keryx
joins your homeserver and every row in the list is a room. Several agents can share one room there.

You can change this later in Settings › Connection › **Transport**. See [concepts.md](concepts.md) for
how the two differ.

<p align="center">
  <img src="img/account-transport.jpg" alt="Settings, Account: the signed-in gateway and the Transport switch" width="260">
  <br><sub>The Transport switch. (Older screenshot: these cards are now on Settings › Connection.)</sub>
</p>

## 3. Hermes Link: only if you use the plugin or Matrix

Signed in straight to the gateway, skip this step. Chat, Schedule, Tasks and the rest work without it.

Hermes Link is Keryx's connection to the keryx-stream plugin. Pairing by QR code fills it in for you.
To do it by hand, open Settings › Connection › **Hermes Link (live stream)**:

| Field | Value |
|---|---|
| The switch | on |
| Gateway URL | `http://<gateway-host>:8646`, where keryx-stream listens |
| Gateway API key | the plugin's token, or the gateway's `API_SERVER_KEY` |

Then tap **Test link**. A good answer is short, like `ok · hermes-agent · <version>`. A `401` or `403`
means the key was refused.

If your gateway listens only on its own machine, the phone can't reach it yet.
[gateway-setup.md](gateway-setup.md) shows how to fix that.

## 4. Open a chat and send something

The drawer lists your chats, with the pinned ones on top. Tap the round button to start a new one.
The box you type in sits at the bottom.

What a turn looks like:

1. Your message, in a bubble on the right.
2. The agent's thinking, folded into a line you can open, if the model sends any.
3. The tools it runs, as small cards.
4. The reply, on the page. It arrives as it is written.
5. Files it made, and any helpers it sent out, under the reply.

Once the turn is done, its steps fold into one line, "Worked for 33 s". Tap it to open them.

<p align="center">
  <img src="img/drawer.jpg" alt="The drawer with its session list" width="260">
  <img src="img/chat-folded.jpg" alt="A turn with reasoning and the tool card folded" width="260">
  <br><sub>The drawer, and a finished turn. (Older screenshots.)</sub>
</p>

## 5. Tell whether it worked

1. **The dot.** There is one under the chat's title and one at the top of the drawer. It is steady
   while the connection is good, beats while text is arriving, and turns red when the gateway can't be
   reached. Tap the one in the chat to open Settings › Connection.
2. **A reply.** Send `ping`. One reply comes back.
3. **Live text.** Ask for something long. The words should arrive as they are written. Over Matrix,
   this needs keryx-stream; without it the whole reply lands at once.
4. **Schedule and Tasks.** Open them from the bottom of the drawer. They should load, or say they are
   empty.

If something is off, [troubleshooting.md](troubleshooting.md) starts from the symptom.
