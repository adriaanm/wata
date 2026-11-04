# 0079 — the phone's own surface

status: accepted

## The problem

The card language (plan 0070) is on the handset and the wrist, and reaches
the mac by symlink. The iOS client is **three plans behind** — last touched by
plan 0072 (2026-08-22) — and still renders the model-forward grid.

Measured baseline, 2026-10-25: `just ios-build-check`, `just ios-interptest`
and `just ios-smoke` are **all green** while the client is three plans behind.
wata-ios carries *copies* of wata-fb's files (plan 0044's "honest duplication",
and its "transliterate, do not redesign" mandate), so plans 0073, 0077 and 0078
landed on one side of the copy and not the other. The duplication tripwire is a
compile check, and a compile check cannot see a feature that was never copied.

That is the second problem. The first is the one that matters:
**nothing in this tree says what the phone's interface should be.** Plan 0044
mandated transliteration to get a working client, and it worked — the phone
renders the handset's 160×128 semantic panel scaled up: bitmap-grid type,
letterboxing, no safe-area handling, no native scroll physics, no accessibility,
and a nine-button on-screen keypad standing in for a case that the phone does
not have.

**Plan 0044's transliteration mandate is spent.** It bought a client to build
on. The phone is the surface a stranger judges in ten seconds, and it is the one
client with real typography, real input and a system-level talk button to work
with.

## What each platform is for

One design language, three drawing strategies:

| platform | what it is | how it renders | why |
|---|---|---|---|
| **handset** (160×128, hardware keys) | the reference product | drawn pixels: full-bleed card, struck type, motion detents | sun-readable at arm's length, ~20 fps panel, one glance = one answer. This is where the language was born |
| **watch** (208×248, crown) | answer-it-fast | drawn, portrait numbers | no text entry, no room; drawing is the only option |
| **mac** | dev/admin surface | inherits the handset bodies by symlink | nobody judges the product here; zero cost |
| **phone** | the judged surface, and the only one with real hardware | **native**: system type, native scrolling, real controls, safe areas, VoiceOver, haptics, APNs, the system PushToTalk arc | a phone is not a pixel panel; an upscaled panel reads as a toy |

What stays shared is **what a card says** — name, colour, unheard count, state
line, delivery state, stamps. Never its geometry.

## The decision

### 1. The card and row DATA move into `wataclient`

The builders that decide what a card and a message row *say* — `Rolodex.cards`
and `Thread.rows` in wata-fb today (convName/isFamily, `Palette.forRoster`
colours, `outboxMark`/sending, unheard counts, the state line's `ageStr`; per
row: duration, own/colour, unheard, `Delivery`, the `Stamps` labels, playing,
favorite) — are domain, not presentation. They move to
`wataclient/present.scala` as plain records (`CardData`, `RowData`). Every
client then reads the same data, so the phone cannot drift from the handset
about what a card means. `Palette` already lives in wataclient; this is the
same layer.

They stay out of `wataui` on purpose: `wataui` must not link `wataclient`
(`just wataui-tests` tripwire 2), and geometry-free data is what the shared
layer needs, not a second view tree.

### 2. iOS gets a native screen layer, screens one at a time

**Contacts — the native list** (the owner's ruling: the list first, the
rolodex as branding is revisited later, not scheduled). A `UIScrollView` of
card rows: a rounded card per contact in that contact's palette colour, the
name in a bold `.title3`/`.headline` text style, the state line in
`.subheadline` at secondary emphasis, the unheard count as a native badge, the
outbox mark as a small square. Tap a row to open the conversation; the tap is a
`UITapGestureRecognizer`, not a ninth on-screen key. `UIScrollView` and not
`UITableView`: N is a family (≤ ~10), so cell reuse buys nothing and would drag
in `UITableViewDataSource`/delegate protocols through `go.callback`; native
physics, bounce, `contentInset` and safe-area insets come free with the scroll
view. If the roster ever gets big enough to need reuse, that is a decision to
revisit, not a default.

**Conversation — the drawn thread, natively.** The message bars survive as
*shape* (length ∝ duration, in the speaker's colour; mine grow from the right;
unheard is full ink with a yellow cap, played a third of it) because that
language is the product, but the phone adds what a phone can: a play/pause
affordance and a progress line on the playing row, tap-to-play, a native
scroll, and the stamps from `Stamps` at caption size. The recording state is a
native bottom bar with a level meter and the hold-to-talk control.

**Chrome migrates with the screens**: boot, enrolment, error sentences and the
connection line become native labels in the same pass that retires the screen
they replace. The retained semantic stage stops being used by iOS screen by
screen, not in one cut; `interptest` keeps its meaning (it judges the differ and
the stage, which the watch still uses) and retires when the last iOS screen
stops using it. `wata-ios.md` records which screens are native and which are
still staged.

**Typography is the system's**: SF, `UIFont` text styles, Dynamic Type
(`preferredFontForTextStyle:`), never a baked bitmap face. Atkinson stays
where it was chosen — the handset's 13 px legibility problem — and does not
follow the language onto a phone where the system face is clean at any size.
Colour, weight and spacing carry the brand on the phone, not a pixel grid.

**Talk control**: the PushToTalk arc already exists (`ptt.scala`,
`go-pkgs/iosshell/ptt.go`: the one family channel, join/leave, ephemeral tokens,
and a press that REQUESTS a transmission while joined). The owner's rule: the
in-app control must feel as smooth as the system button. So the in-app control
drives the SAME request-transmission path (it already does), gains a haptic on
transmit-start, and only records directly when no channel exists. There is one
code path per press, whichever button the user pressed.

The native conversation also needs a reusable audio-control seam: macaudio's
current `PlayMessage` blocks until a complete PCM buffer finishes and exposes
neither pause nor playback position. Extend that backend with queued
pause/resume/stop controls and a thread-safe status/position read. The audio
owner performs native player operations; the UI never touches its native
handles. Preserve PlayMessage's completion contract for existing consumers.
Pause excludes paused time from the watchdog and freezes measured progress;
stop must not report a clip as heard. The fake backend exercises the same
control protocol. The Sgola phone controller owns message identity, navigation,
queued replacement requests and the decision to send a read receipt. A message
keeps its identity until its completion/cancellation event is drained. Carry a unique
opaque request token through tagged action/audio-command variants and the shared
audio thread to `PlayMessageTagged`; keep existing untagged callers unchanged.
A media URL identifies content, so it is not a playback-request identity. The native
controller must match the token before attaching progress or controls, because
a download can finish after a chime has already started. The framebuffer
backend preserves the tagged-call signature without interpreting the token.

Verify pause/resume, stopped playback, completion after resume, repeated
sessions and stale-control isolation in backend tests. Native thread probes
must cover row identity/duration/delivery/stamps, play/pause/progress and the
hold-to-talk press/release/cancel path; the existing PushToTalk request path
remains authoritative. Keep simulator audio and real-device session evidence
separate.

### 3. The bindings grow to exactly what the surface needs

`tools/bindgen/bindgen.json`'s uikit target gains: `UIScrollView`, `UIControl`,
`UIButton`, `UIGestureRecognizer`, `UITapGestureRecognizer`,
`UIImpactFeedbackGenerator`, `UIAccessibility`'s label/value properties, the
`UIFont` text-style API with the `UIFontTextStyle` enum, and the structs
`UIEdgeInsets`/`NSDirectionalEdgeInsets` (safe-area insets, `contentInset`,
`layoutMargins` — all refused today for want of the struct, per
`go-pkgs/appleptt/uikit/REFUSALS.md`). Every remaining refusal stays in that
file as the worklist it is. `just bindgen`, `just bindgen-tests` and
`just ios-build-check` are the gate; no hand-written binding.

### 4. The copies stop being copies

Once the screens are native, `applets.scala` has no iOS consumer: the app keeps
`main.scala` (the pump), the screen layer, and the platform files it genuinely
owns. `wata-ios.md`'s "honest duplication" paragraph is replaced by the rule
that a copied file is a bug unless the platform truly differs, and then the
reason is written down. Where iOS still needs a handset file (the audio thread
seam, the config, the enrolment flow), it symlinks it exactly as wata-mac does.

## Verification

- **Data** (`present.scala`): a `presentoracle` in wataclient's oracle family,
  driven by `just client-tests` like `syncoracle`/`playqoracle`, pinning card
  and row content against fixture snapshots (ages, unheard counts, colours,
  delivery states, stamps). The handset's own gates (`just golden`,
  `just fb-ui-tests`, `just fb-smoke`) prove the move changed no pixels.
- **Bindings**: `just bindgen`, `just bindgen-tests`, `just ios-build-check`.
- **Screens**: `just ios-smoke` — its assertions move from "screen names /
  grid rows painted" to native-hierarchy probes (label texts, roles, scroll
  content size, the tap opening the conversation) over the same wire legs, and
  the run keeps writing a screenshot for the by-eye half. Plus the owner's
  eyes in the simulator: this plan's whole point is how it feels.
- **The wire legs do not move**: `ios-enroll-smoke`, `ios-push-smoke`,
  `ios-interptest` stay green throughout.

## Implementation state

Plan 0082 completes the shared-data slice: `Present.CardData`/`RowData`
feed the framebuffer geometry, duplicate builders are removed, and the
presentation oracle is part of `client-tests`. Independent legacy/shared
reports match. An isolated commit tree passes server/framebuffer/terminal
builds, client/UI-library checks, Mac compilation, all 32 framebuffer UI
scenarios, the unchanged golden and native/ARM cross-build smoke on the
unchanged committed compiler pin in its supported cold-frontend mode.
Plan 0082 records that mode's bootstrap limitation and the separate
provisional-toolchain checks; this is not a clean upstream fix or repin.

The native contacts screen and its Sgola facade are implemented. A persistent
UIScrollView shows Present cards with measured system text, Dynamic Type,
accessible names/values/button roles and recognizer/VoiceOver activation.
Standard and maximum accessibility-size simulator tests pass; the fixture's
content grows from 327 to 793 points. Screenshots were inspected. Live
`ios-smoke` logs in, receives Bob's message over sync and opens its conversation
through the installed native contact action. Generated UIKit vet/cross-build and
39 generator tests pass. Enrolment (including an inbound message over iroh)
and push simulator gates pass; the push run needs the existing warm retry
after a zero-output launch. These checks use the provisional ee2661c0 compiler
with existing ticketed workarounds; they do not accept a repin.

The retained patch/probe queues and the TUI smoke sender require the existing
List-snapshot workaround on that compiler. Both clients catch supervised
errors explicitly. The native callback projection failure was delivered as
WATA-IOS-NATIVE-ACTION-CALLBACK; the action adapter uses the already supported
registered-trampoline ABI. Runtime gotchas and ownership are in wata-ios.md.
The reusable audio-control seam is implemented in macaudio: queued controls
carry a playback generation, native progress reads AVAudioTime's sample clock,
pause preserves the buffer/watchdog budget, and intentional stop returns an
error rather than successful consumption. The backend suite passes with the
race detector. The native quiet-tone probe confirms a frozen paused sample
clock, resume, cancellation and subsequent playback. The native conversation now consumes that seam through unique tagged requests.
Native duration bars, delivery/stamps, measured progress, pause/resume, Talk with
recording levels and native favourite/delete menus are implemented. Simulator
hierarchy, accessibility and retained-menu tests pass at standard and maximum
text sizes. The live gate verifies inbound playback, pause/resume, sync-confirmed
heard receipt and recording/send. All ten client checks pass; framebuffer golden
and all 32 UI scenarios remain byte-identical. Native chrome, retained-stage
retirement and copied-file cleanup remain open. Device PushToTalk and haptics
remain hardware checks.

## Out of scope

- The handset and watch look; the mac (it keeps inheriting by symlink).
- The rolodex as a phone surface — branding the owner wants to revisit once
  the list exists. If it comes back, it is a native paged scroll with native
  physics, not a re-hosted view tree.
- `IOS-PUSH-TO-TALK`'s device leg (entitlement, background modes, the system
  UI owning the session) — the arc exists; it stays device-gated.
- The settings surface (`ADULT-UX-NONHAPPY`), the colour picker
  (`ROLODEX-COLOUR-FIELD`), plan 0071 steps 3–4.
- Plan 0077's body unification (fb ↔ watch): under this plan the phone no
  longer renders those bodies, so unifying them is only the wrist's business
  and stays with the watch work.
