# AGENTS.md

Notes for coding agents working in this repository.

## Driving the app's UI from the computer

The app shows its whole UI in one WebView (`app/src/main/assets/web`). A
desktop can read that UI as a tree and act on it through **device-link**,
the app's link to a computer over adb. Use it to check a change on the real
phone, or to walk through a feature for the user while they watch.

### Setup (once per session)

1. The phone is on adb (`adb devices`), with the current build installed (`make deploy`).
2. **The user** turns on device-link in the app: Settings › Connections ›
   ADB › start listening. It listens on the phone's 127.0.0.1:18766 only.
   It stays on across app restarts until they stop it.
   The ADB row shows only while Settings › App › Features › ADB is on; if
   the user turned that feature off, device-link does not listen.
3. `scripts/device-ui.py` runs `adb forward tcp:18766 tcp:18766` itself.

Never turn on device-link or any of its switches yourself, whether by
`adb shell input`, by editing the app's SharedPreferences or by any other
route. These switches are the user's consent. If something is off, ask the user.
If device-link closes the connection at once, the app is not running: check
`adb logcat` for a crash.

### Commands

```sh
scripts/device-ui.py tree                    # what is on screen, one line per node
scripts/device-ui.py act <nodeId> click      # act, wait for the UI to settle, print the new tree
scripts/device-ui.py act <nodeId> setText "hello"
scripts/device-ui.py screen back             # screen actions: back, nav:<tab>
scripts/device-ui.py screen nav:talk
scripts/device-ui.py text <nodeId>           # a node's whole text (the tree shortens long text)
scripts/device-ui.py tree --json             # the raw tree
```

`act` waits up to 2 s for the screen to settle; add `--wait 10000` for slow
actions like network calls.

### Reading the tree

- Each line is `id (type) [actions] flags · text`. Ids are named paths such
  as `page/talk-tab/talk-body/talk-conversation[group:…]`, built from
  `data-ui` names (and `data-ui-key` for repeated items).
- **Take ids from a fresh tree before every act.** Ids are resolved against
  the current screen, and they change when the screen changes.
- You may only use the actions a node lists. The `screen actions` line lists
  `back` and `nav:<tab>`; tabs are `chat`, `talk`, `agents`, `files` and `profile` (the Me page; Settings opens from the sidebar).
- `screen` shows the page, title, `busy` and the open layers (`page`,
  `sidebar`, `sheet`, `modal`…). Only the top layer can be acted on; lower
  layers are marked `covered`.
- Features the user turned off (Settings › App › Features: People, Computers,
  SSH, Files, ADB, Serving) are hidden, so they are not in the tree. If you
  need one, ask the user to turn it on.
- The tree is the contract: names and their meaning are listed in `docs/ui.md`.
  When you add a control, give it a `data-ui` name and describe it there.

### Protected and secret controls

- Controls marked `data-ui-protected` show as `protected` with no actions.
  They post, sign, save settings, or switch on phone capabilities.
  Neither device-link nor the in-app UI assistant may press them.
- device-link may press them too: Settings › Connections › ADB ›
  **Let the desktop press protected controls** (`DeviceLinkSettings.pressProtected`)
  is on by default, because device-link listens only on the phone's loopback,
  only after the user starts it, and is reached only over adb. While it is on,
  device-link's tree lists actions on protected nodes and `act` runs them.
  The in-app assistant never can. If the user has turned it off, ask them;
  don't turn it back on yourself.
- Anything that asks for the phone's screen lock (signing with the
  identity key, for example) still asks the person holding the phone.
- `data-ui-secret` fields (passwords, pasted keys) never show their content,
  switch or no switch.

### Example: show the Talk page with a local relay

```sh
# a relay with its welcome bot on this computer, reachable from the phone over USB
go run ~/Projects/network-relay/cmd/network-relay -addr 127.0.0.1:8443 -data /tmp/relay-demo \
  -bot welcome -public-url http://127.0.0.1:8443 &
adb reverse tcp:8443 tcp:8443          # the app accepts http only for 127.0.0.1

scripts/device-ui.py tree               # open the sidebar, then Settings › Relay, by the ids the tree shows
scripts/device-ui.py tree               # then find the relay-url field and relay-save
scripts/device-ui.py act <relay-url id> setText http://127.0.0.1:8443
scripts/device-ui.py act <relay-save id> click --wait 10000   # protected: needs the switch (on by default)
scripts/device-ui.py screen nav:talk
```

## UI style: clear and simple

The user wants a clear, simple UI with short text.

- **Short text.** A label is a few words; a description is one short
  sentence. Cut what the user doesn't need to choose or act. Long
  explanations belong in docs or a help page, not on the screen.
- **Title and description apart.** Never join them in one string
  (`name — description`). Put the title on its own line (bold) and the
  description under it (small, muted, one line, cut with "…").
- **Icons are SVG** from the app's sprite (`#i-…`), never emoji.
- **List rows** look alike: icon left, text in the middle, state
  (check, switch, chevron) right, a thin divider between rows.
- **Text written for the model stays out of the UI.** Agent descriptions
  and tool texts tell the router what an agent is for; show only their
  first sentence.
- **Few hints.** Leave out a hint the control already makes plain; keep
  any you need to one line.

## Other conventions

- Commit directly on `main`; no feature branches.
- Every string the user sees goes through `App.t("中文")` (JS) or
  `tr("中文", "English")` (Kotlin). Add English for new JS strings to
  `app/src/main/assets/web/js/i18n.js`; `I18nTest` and `BackendI18nTest` check this.
- Database changes need a Room migration plus the current schema in `app/schemas/current.json` (synced from Room's build output on compile).
  Old stored data is converted once over adb, never by compatibility code in the app.
- Build: `scripts/build-app.sh`; tests: `./gradlew :app:testDebugUnitTest`
  (run `source /opt/android-toolchain/env.sh` first).
