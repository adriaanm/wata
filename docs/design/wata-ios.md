# wata-ios — the iOS client (simulator-first)

wata-ios is wata-mac's architecture with UIKit under it (plan 0044):
Sgola bodies over a facade on generated UIKit bindings
(`go-pkgs/appleptt/uikit`), a thin Go shell owning the platform entry
point (`go-pkgs/iosshell`), glue for what a facade cannot say
(`go-pkgs/iosui`), and the same wataui dep. **Read
[wata-mac.md](wata-mac.md) first** — every mechanism described there
(the retained interpreter's element table and patch walk, the threading
rule, the flat-patch-list frame handoff, the purity rule, the pump's
frame shape and its one-drain rule) holds here unchanged; this doc
records only what UIKit changes. The module holds the retained
interpreter (`iosstage.scala`) with its `interptest` argv mode, and
wata-fb's screen bodies on it (plan 0044 stage 4): `applets.scala`,
`display.scala`, `input.scala`, `netstatus.scala`, `paint.scala` and
`syscall.scala` are COPIES of wata-fb's files (honest duplication per
the plan's out-of-scope ruling — wata-mac symlinks them, wata-ios does
not; a re-copy that stops compiling against `stubs.scala` is the
tripwire keeping the duplicate in step), and `main.scala` is wata-mac's
pump with the mac-only seams swapped.

## Native screen boundary (plan 0079)

The contacts screen is native. `PhoneContacts` consumes `Present.cards` from
wataclient and lays out palette-coloured cards in a persistent `UIScrollView`.
System fonts scale through `UIFontMetrics`; wrapped-label measurements determine
card heights and scroll extent. The shell's safe-area container bounds the root.
The native root covers the keypad while contacts are visible. Boot and setup still use the retained stage and keypad described below.

The frame worker publishes immutable data; a registered main-queue trampoline
owns UIKit composition and reads. Cards expose accessible names, state/unheard
values and a button role. A recognizer tap and accessibility activation reach the
same Sgola callback. The pump resolves the selected conversation's key against
the current snapshot, acknowledges its outbox markers and opens it without
posting a read receipt. Seeing a row does not mean hearing a message.

`iosui` supplies reusable target/action runtime adapters and subclass casts;
screen layout, identity and navigation policy stay in Sgola. Native views retain
their children; allocation ownership is released after attachment. The root and
callback target live for the process. UIScrollView adds private indicator views:
retain Wata's row handles independently rather than indexing UIKit's subviews
for actions. The generic action view implements accessibility activation as well
as touch recognition; a gesture alone does not implement VoiceOver activation.

The generator reads the explicit `UIAccessibility` category filter for NSObject.
It refuses members that collide with embedded Go handle names. `ios-interptest`
checks native hierarchy, accessible values, recognizer and accessibility actions
at standard and maximum accessibility text sizes, compares measured extents and
saves screenshots. `ios-smoke` logs in, receives Bob's audio over sync, invokes
the installed native contact action and verifies the native conversation actions.

The current compiler still needs ticketed immutable snapshots around the retained
stage's patch queue and the pump's probe queue. The session catches supervised
errors explicitly. A direct native `func(int)` callback fails at emitted-Go build
on the provisional compiler (`WATA-IOS-NATIVE-ACTION-CALLBACK`); the runtime
adapter uses the existing process-lifetime `go.callback` trampoline ABI.
Native chrome and copy retirement remain separate work.
Simulator checks do not establish device PushToTalk behavior.

## Native conversation

`PhoneThread` renders `Present.rows` as native duration bars in a scroll view.
Received bars keep their palette colour and unheard cap; own bars grow from the
right. System caption labels show stamps, favourites and delivery state. Back and
Talk remain reachable outside the scroll content. Dynamic Type measurements grow
both row heights and the scroll extent. More buttons expose native Favourite /
Unfavourite and Delete actions. Each retained menu callback carries the room and
event identity, including after rows change order. The pump resolves that identity
against its current snapshot before sending an action.

`PhonePlayback` gives each playback request a unique opaque token. Tagged action,
audio-command and completion/error variants carry it through download, decoding
and the shared audio thread. Existing untagged callers keep their contract. Native
progress and pause controls attach only when the backend token matches the current
request; generation-scoped controls cannot affect the next player. Replacing a
request waits for its cancellation/completion before starting the latest pending
request. Only successful completion sends a receipt, using that request's room and
event, even when completion races a replacement. Download errors, unavailable audio,
intentional stop and Talk cancellation never mark a clip heard.

The Talk control publishes the desired hold state in an atomic cell, so a full
input queue cannot lose release/cancel. VoiceOver activation toggles the same
press/release path. While joined, that path requests transmission through the
existing PushToTalk manager; recording still waits for the framework handover.
The view distinguishes starting, actual transmitting and finishing. A light haptic
fires only on actual transmit-start. The meter reads recording levels from the
shared audio thread. Simulator gates use synthetic hardware with the real codec;
they do not exercise device PushToTalk or prove haptics on hardware.

`ios-interptest` checks duration ratios, left/right geometry, delivery/stamps,
measured progress, touch/VoiceOver hold edges and retained native menu callbacks at
standard and maximum accessibility text sizes. `ios-smoke` receives a real inbound
message, plays/pauses/resumes it, confirms its heard receipt through sync, records
and sends through Talk, then favourites and deletes only its newly sent test clip.
Framebuffer golden and all 32 UI scenarios remain byte-identical.

The provisional compiler needs an inline frame constructor at module initialization
(`WATA-IOS-MODULE-INIT-CALL-CYCLE`) and a two-record native menu marshalling entry
(`WATA-IOS-NATIVE-STRUCT-SLICE-TYPE`). The original failing shapes were delivered to
the compiler maintainer. Layout, menu policy and playback identity stay in Sgola.

## What differs from the mac stage

- **Geometry: no y flip.** UIKit's y axis points down, like the stage's
  own convention, so a semantic rect scales straight into a frame.
  `expectFrame` in interptest pins this independently, and the render
  probes' red-top/blue-bottom pin the row orientation end to end.
- **Elements.** VText/VGlyph are UILabels (text/font/colour bind
  DIRECTLY through the facade — no AppKit label glue); VRect is a plain
  background-filled UIView (no NSBox dance: a UIView's background is
  drawn by its layer, which `renderInContext:` sees); VImage is a
  UIImageView whose default scale-to-fill is exact because the pixels
  arrive pre-scaled.
- **Replace.** UIKit has no `replaceSubview:with:`; the interpreter's
  replace is `insertSubviewBelowSubview:` + `removeFromSuperview`
  (`IosStage.replaceIn`).
- **Font retention.** iOS has no retain glue, so the stage stores the
  POINT SIZE and mints the (autoreleased) font inside each label call —
  the label retains what it is handed, nothing outlives its pool. The
  mac stage instead retains one NSFont via `nativeui.retainFont`.
- **Colour assertions render.** iOS UIColor has no component reads
  (`getRed:…` takes CGFloat out-params, refused by bindgen), so every
  "this view really shows colour X" check goes through
  `iosui.RenderPixel` — an offscreen layer render needing no window.
- **The shell's inversion.** UIKit builds UI inside its own launch
  callback and `UIApplicationMain` never returns: main goes
  `iosshell.start()` → `iosshell.runApp(ready)`, and everything after
  (stage creation, adoptRoot, the keypad, forking the pump) runs inside
  `ready`, a `go.callback` trampoline invoked on the main thread once
  the window is key and visible. `ready` also paints the boot screen
  inline before the session goroutine starts, so the connect wait runs
  behind a painted "starting up..." frame, not a blank window. There is
  no headless mode; the harness always runs the real simulator.

## The seams stage 4 swaps (vs wata-mac's client)

- **Input is the shell's touch keypad** (`iosshell/keypad.go`): one
  UIButton per key of the handset's model — ▲ ▼ ◀ ▶ / BACK OK PTT —
  target-action on a synthesized ObjC class, queueing `code*4 + phase`
  in `IosKeys` codes (ioskeys.scala is the contract). Unlike macshell
  there is NO raw-platform-code translation table: the buttons ARE the
  model. PTT's press/release are the button's touch-down and
  touch-up/cancel edges, which is what makes hold-to-talk work. Real
  interaction design is `ADULT-UX-NONHAPPY`'s; these buttons make the
  shared applet logic drivable at all.
- **Audio is real** (plan 0063): wata-fb's own `audiothread.scala`
  symlinked in — the same seam wata-mac uses — over an `audio.scala`
  facade bound to `go-pkgs/macaudio` (facade-check holds all three
  declarations identical). macaudio was iOS-clean by construction; the
  one iOS-only piece is its `session_ios.go`: AVAudioSession set to
  PlayAndRecord (DefaultToSpeaker — walkie-talkie audio belongs on the
  speaker — plus AllowBluetooth) and activated before the engine is
  built, WHEN the app is allowed to (see the session rules under
  PushToTalk below: a joined app is not, and does neither); the
  record-permission ask is fired unconditionally, so the system prompt
  lands at audio-thread start rather than mid-PTT-press — gated on the
  category, as it first was, a launch that found a channel already
  joined never asked at all; and its
  `prepareInput`, which touches the engine's input node before the
  first start — on iOS the IO unit is configured lazily, and an engine
  started input-node-less runs output-only, the input node reporting a
  0 Hz format on every capture open (found on hardware; macOS's HAL
  vends the format regardless, so the mac never saw it). A denied mic
  still surfaces as MIC FAILED per command, never a wedge.
- **Push notifications are the out-of-app inbound path** (plan 0065
  tier 2). iOS suspends a backgrounded app and tears down its
  sockets, so the sync loop is a FOREGROUND mechanism by
  construction and anything reaching a closed app is an APNs push.
  `iosshell/push.go` installs four delegate methods on the same
  synthesized `WataAppDelegate` (the UIApplication delegate and the
  `UNUserNotificationCenter` delegate are one object, as in Apple's
  template): the device token (NSData → hex, QUEUED rather than
  latched so a re-issue is seen), the registration failure (queued
  as a note — survivable, never a wedge), the foreground
  presentation answer, and the tap. Everything queues; the pump
  drains it once a frame and prints `push: …`. `push.scala` POSTs
  each token to the server's `/_wata/v1/push/register` as the
  calling session, retrying every 10s until 200 and re-arming on a
  new session; a tap opens its conversation through the SAME edge
  ENTER makes, so the frame loop has no special case. Registration
  is armed from the `ready` hop rather than the launch callback, so
  `interptest` never raises a permission prompt. The environment is
  `WATA_IOS_APNS_ENV`, defaulting to sandbox: nothing short of
  parsing the embedded provisioning profile can tell an app whether
  its token is a sandbox or production one, and every build this
  repo produces is a sandbox build — an App Store build must set it.
- **The PushToTalk channel is the live arc** (plan 0065 tier 3),
  **build-checked only** — the framework does not exist in a
  simulator, so none of this is exercised by any gate here; it is
  the hardware-proven hello (`tools/bindgen/hello/`) productized.
  `iosshell/ptt.go` holds the channel manager, both delegates and
  join/leave against the family room, whose channel UUID is derived
  in Go from the family room id so every launch and every family
  device lands on the same channel. Joining REQUIRES the app to be
  foregrounded — the server can never conscript a phone into a
  channel — so a refusal reports its reason and retries; after a
  reboot or an explicit Leave the user must reopen the app once.
  The ephemeral token goes to `/_wata/v1/push/channel/join` and is
  kept in a table apart from the stable alert token, since it dies
  with the join.
  **A JOINED APP HAS NO AUDIO SESSION OF ITS OWN** (plan 0066), and
  that is the fact everything else here follows from. Not "not
  during an episode" — never: iOS refuses the app's `setActive:` with
  `'ent?'` (missing entitlement) AND refuses the engine's own start,
  which implicitly activates, with `'ent?'` at launch and `'what'`
  (`kAudioUnitErr_CannotDoInCurrentContext`) between episodes. Apple
  states the rule ("the activation of your audio session MUST be
  triggered by the PushToTalk system, NOT your app") and DTS explains
  why a pre-join build looked fine: `setActive:` works for a
  foreground app because a foreground app owns the audio system, and
  fails in the background — where a walkie-talkie lives.
  So `sessionpolicy.go` decides, from two facts (joined? episode
  live?), what may be touched: unjoined the app owns everything;
  joined-and-idle it touches NOTHING and has no running engine, which
  is a normal state rather than a defect to report; mid-episode the
  engine runs on the session the framework handed over and no
  category or activation is set on top of it. The ownership flag is
  flipped SYNCHRONOUSLY from the activate/deactivate callbacks, never
  through the pump — a 33 ms frame is too late for a yield that must
  be true the instant the framework says so.
  **Every sound is therefore an episode**, including one the user
  asked for. A transmission's recording begins on the handover that
  follows `requestBeginTransmitting`. PLAYBACK — a tapped message, or
  one the arrival policy auto-plays — asks for an episode the same
  way an incoming push does: `macaudio.PlayMessage` calls
  `beginPlaybackSession`, which raises the speaker through the hook
  `iosshell` registers (`setActiveRemoteParticipant`, named after the
  channel), waits for the handover, plays, and lowers it. Nothing
  above macaudio knows: the audio thread, the applets and wataclient
  ask for a sound and get one. A live episode is JOINED rather than
  reopened, and is not the caller's to end — lowering the speaker
  under a draining burst would cut off the message in the air.
  Both directions are best-effort and log-only: a session that cannot
  be reclaimed must never wedge the app. `PTTServiceStatus` feeds the
  system UI the session's own connection state, so the pill stops
  claiming a healthy channel while the app knows the sync is down.
  Transmit is ONE path — while joined, the on-screen PTT button goes
  through the framework rather than the applet, and recording starts
  on a derived event (both `didBeginTransmitting` and
  `didActivateAudioSession` seen, in either order — nothing documents
  their order) turned into the same `KPtt` edge the button made, so
  the system UI, the session and the applet cannot drift.
  **Receiving is a BURST on one episode.** An episode is one raised
  speaker, not one push: the first `pushtotalk` push raises the
  system speaker and the framework activates one audio session for
  it; every push arriving while that speaker is still up joins the
  same episode; the speaker comes down only when the app says the
  whole burst is done (`PTTSpeakerStopped`, named with the episode
  id, so a burst that is over cannot tear down the one after it).
  `ptt.scala` queues what the pushes named and plays them in arrival
  order, one at a time, on that one session — four messages in a row
  is what a walkie-talkie does, and the last-one-wins version of this
  played one of four on hardware (2026-08-18). The queue and its
  deadlines are `wataclient`'s portable `PlayQ`, gated off-device by
  `wata-fb playqtest`; what is iOS's is the session gate and the
  speaker. **Nothing plays before the EPISODE's handover**: answering
  a push only asks for the session, the activation arrives later on
  `didActivateAudioSession`, and it reconfigures the session under
  the running engine — which stops the engine and strands the
  scheduled buffer with no error and no completion handler. So
  `PTTPlayReady` counts activations against the episode: a message
  joining a live episode is ready at once (same session, no boundary
  crossed), while a push that finds the speaker down opens a new
  episode and waits for its own fresh activation. "Is a session
  active" is a different question, and answering it played messages
  onto a session an older episode was about to take away.
  A message that waits out `PlayQ.PLAY_WINDOW_MS` — no handover, or
  the sync never brings its event in — is given up on and the burst
  moves to the next; that window counts only the time a message
  spends at the head of the queue, so a burst whose playback outlasts
  it still plays in full.
- **The stores are sandbox files** (`config.scala`): wata-mac's three
  stores with the keychain swapped for `secrets.json` (0600) in the
  app's own data container — the honest simulator-grade store; the iOS
  keychain crossing is the signed-device legs' work. Env overrides:
  `WATA_IOS_CONFIG`/`WATA_IOS_OUTBOX`; login from
  `WATA_IOS_HS`/`WATA_IOS_USER`/`WATA_IOS_PASS`.
- **Dropped mac chrome**: window title, Dock badge, banners, the login
  sheet, the Devices window, headless mode, the leak-bisect arms. The
  arrival decision still prints (`notify: play|noted …` — `noted`
  because there is no banner surface yet); a rejected session ends the
  pump with a printed `rejected` (the ask-again arc is
  `ADULT-UX-NONHAPPY`'s iOS half).
- **The iroh transport + enrolment are real** (plan 0062): `Enrol`
  (enrol.scala) is wata-fb's enrolment with the QR replaced by the app
  itself bouncing to Safari. The fresh-install arc: `setupWait` paints
  the setup screen and opens `<adminUrl>/admin`; the page's "Add this
  phone" link comes back as `wata://configure?peer&relay&admin&addrs`
  (iosshell's URL delegate queues it, `takeURL` drains — the scheme is
  registered by both simrun's bundler and ios-device.py); the config
  is merge-written to the sandbox `iroh.json` (a minted secretKey
  survives) and the session starts on the iroh transport
  (`IosCaps.httpDo` swaps clients when `Enrol.configured()`). A
  not-allowlisted refusal paints the shared enrol screen, whose first
  frame announces over plain TCP and THEN bounces to
  `/admin#enroll/<id>/<nonce>` — strictly after the announce lands
  (`openAfterAnnounce`), because opening Safari suspends this app and
  freezes the announce mid-POST. Approval allowlists the node and binds
  a passwordless account; login is the iroh connection proving its
  identity (wataclient's device-login). A configure link arriving
  mid-session (`pollUrl`) restarts the session onto the new server.
- **The assertable surface is printed lines + the render probe**:
  `ready <userId>`, `screen boot|contacts|conversation` per change, and
  `paint <screen> lit=<n>/<m>` — a main-queue trampoline renders the
  live stage offscreen after the frame that changed the screen applied
  (one serial queue, publish order) and counts non-black pixels. That
  is the "did UIKit really paint it" evidence a windowless-assertion
  harness needs, since there is no TreeDump and no headless REPL.

## Open work

Items with a `[KEY]` tag have a line in `TODO.jsonl`; grep the key here
for the body.

> `[IOS-PUSH-ON-DEVICE]` **Open: the owner's on-device leg for push.**
> Plan 0065's tiers 1 and 2 are done and gated, but the simulator can
> prove only half of the client: a hand-bundled ad-hoc-signed app has
> no `aps-environment` entitlement, so it never receives a device
> token and `push.scala`'s POST has never executed in a gate. What
> the simulator DOES prove is that the failure is delivered, logged
> and survived, and that a real wata payload is presented with its
> room and event ids intact. First-proven on the phone, in order:
> (1) enable Push Notifications on the App ID and add
> `aps-environment: development` to `tools/ios-device.py`'s sign
> stage — deliberately NOT done blind, since claiming an entitlement
> the profile does not grant makes signing fail; (2) confirm
> `push: device token …` then the server registration in
> `just ios-log`; (3) point the server at a real `.p8` and send from
> the mac or the BQ268 with the phone backgrounded — the banner, the
> tap, and `push: tap room=…` opening the right conversation are all
> unexercised until then. The inbound report that started plan 0065
> was NOT a delivery failure: foreground delivery measures instant on
> both transports, and the delay was the platform suspending a
> backgrounded app, which is what this tier closes.

> `[IOS-PUSH-TO-TALK]` **Open: the PushToTalk framework, background
> transmit, and the system PTT UI.** Plan 0063 deliberately shipped
> foreground-only voice; this is the follow-up it names. The hardware
> risk is already retired — the PTT hello (`just ptt-hello`,
> `tools/bindgen/hello/`) drove Apple's framework from Go on the
> phone 2026-08-17: channel manager, join, ephemeral push token,
> transmit, and the system handing over an activated
> `AVAudioSession`, every line a delegate callback arriving in Go
> through `go-pkgs/appleptt`. What is left is product work in two
> halves, and only the first is self-contained: (1) TRANSMIT — join
> the family channel while the app is up, let the system talk button
> (Dynamic Island, lock screen) drive the same record/send arc the
> on-screen PTT button drives, and let macaudio yield session
> ownership to the framework for the duration of a transmission
> (`session_ios.go` activates its own session today, which plan 0008
> records as incompatible with PTT); plus the `push-to-talk` and
> `audio` background modes and the `com.apple.developer.push-to-talk`
> + `aps-environment` entitlements in `tools/ios-device.py` (the sign
> stage's comment already promises them). (2) RECEIVE while
> backgrounded — an APNs `pushtotalk` push to the per-join ephemeral
> channel token, which needs a server-side APNs pusher and a
> registration endpoint (plan 0008's prerequisites) and is a plan of
> its own. **Owner ruling 2026-08-18 on APNs and self-hosting:** an
> APNs credential is team-owned by construction — a `.p8` token key is
> scoped to the whole team, the older `.p12` is per-App-ID but still
> issued to the team, and a push is accepted only from credentials
> authorized for the `apns-topic`'s bundle id. Apple offers no
> delegation, so a family server cannot be handed a narrowed key.
> That is fine, because a self-hoster already needs their own
> developer account to sideload the app at all: self-hosters bring
> their own team, bundle id and key. The hosted tier (paid, v2 — our
> server, our key, and no iroh) is the answer for everyone else. The
> remaining combination — our App Store build pointed at someone
> else's server — is **not a supported configuration** (owner, same
> ruling): that server could never push without our key, and the only
> ways to make it work are a push relay we operate or handing out a
> key, neither of which we want. Self-host means building it
> yourself; using our build means using our service. Whether half 1 alone yields background RECEIVE over our
> own iroh transport turns on whether a joined channel keeps the app
> running rather than suspended — an Apple-docs claim to verify, not
> assume, before the plan commits to it. Blocked on
> `[IOS-INBOUND-MESSAGES]`.

## The persistent log (plan 0064)

On a physical iPhone the app's stdout/stderr are visible only through
a tethered `devicectl … launch --console`, so the first thing `main`
does — before any output — is `go.iosshell.teeLog(FbConfig.logPath())`:
`iosshell.TeeLog` (log.go) dup2's a pipe under fds 1 and 2 and copies
every chunk to BOTH the original console (tethered launches and the
simulator harnesses keep their output unchanged) and
`Documents/wata.log` in the app's sandbox — truncated at each launch,
growth capped at 4 MiB per run (past the cap the console copy
continues, the file stops). Raw fd work is not expressible in the
dialect, so the mechanism is Go; the facade returns "" or the error
text, and a failed tee is printed and ignored. Pull the log off the
phone with `just ios-log` (tools/ios-log.py): `devicectl device copy
from --domain-type appDataContainer --domain-identifier
$WATA_BUNDLE_ID --source Documents/wata.log`, device from
`--device`/`$WATA_DEVICE` or the single attached iPhone. Audio
failures are readable there because the shared audio thread's
non-throws boundaries (wata-fb's audiothread.scala — the handset and
the mac print the same lines) name their cause:
`audio: <record|play|playback|echo record|echo play> failed: <err>`.

## The gates

- `just ios-build-check` — vet + build of uikit/iosui/iosshell, the
  hello, and (when emitted) wata-ios's generated module for
  GOOS=ios/arm64 against the iphonesimulator sysroot.
- `just ios-interptest` (tools/ios-interptest.py) — the stage-3 gate:
  `sgo build` emits (and native-builds — the type gate), the emitted
  module cross-builds for the simulator (tools/iosenv.py), is bundled by
  hand and launched on the shared device (tools/simrun.py, custom device
  set `~/.wata-simdevices`) with argv `interptest`. The verdict is the
  app's printed `interptest: PASS` — launchd owns the process exit, so
  the line IS the exit code. The suite is wata-mac's interptest
  transliterated; dropped as AppKit-specific: keyTranslation (MacKeys
  maps raw macOS virtual key codes; stage 4's touch mapping brings its
  own tests). A cold-booted fresh runtime can blow the first launch's
  watchdog with zero output — the harness retries a zero-line run once
  on the warm device before failing (plan 0044's recorded gotcha).

- `just ios-smoke` (tools/ios-smoke.py) — the stage-4 gate: one fresh
  wata-server on a random localhost port (the simulator shares the
  host's loopback), the app launched on the shared device with alice's
  credentials in the environment (`SIMCTL_CHILD_*` is how simctl hands
  env vars through), asserting the printed lines: the boot screen
  painted before the session connected, `ready @alice:localhost`, the
  contact list painted. Harness gotcha, recorded twice now: simrun's
  `expect` regexes are searched against the JOINED output without
  MULTILINE, and console-pty lines can carry a stray `\r` — never
  anchor them with `^`/`$`.

- `just ios-enroll-smoke` (tools/ios-enroll-smoke.py) — plan 0062's
  gate: one iroh-mode wata-server on the host, the app from a FRESH
  sandbox with no credentials, the harness playing the admin page
  (`simctl openurl` with the configure link built from
  `GET /_wata/v1/enroll/server`) and the approving owner (poll pending,
  approve as `phone`). Asserts, off the printed lines: the setup
  screen, the configure claim, the announce landing 200, the restart,
  `ready @phone:` (device-login — no password exists by construction),
  the painted contacts. Both this gate and ios-smoke run the app with
  `WATA_MAC_AUDIO=fake` (macaudio's tone/clock hardware ends — the env
  name is the package's, kept for facade parity): the REAL audio
  thread links, starts and pumps, and no mic-permission prompt can
  block a harness. Three simulator facts it depends on, learned
  the hard way: (1) a custom scheme opened from outside shows a
  consent alert no harness can tap — pre-seed the per-device
  `com.apple.launchservices.schemeapproval.plist`
  (simrun.approve_scheme; lsd reads it at boot, so a fresh entry needs
  a device reboot); (2) `simctl openurl` delivers WITHOUT activating
  the target — the backgrounded app is suspended (Go runtime frozen)
  seconds later, so every delivery is followed by a bare
  `simctl launch`, which foregrounds an already-running app without
  restarting it; (3) `login failed` is a mid-arc line here (the
  pre-approve session's honest verdict), not a terminal marker.

None of the gates are in ci (Xcode-gated), the same posture as
nativeui-tests/mac-smoke.
