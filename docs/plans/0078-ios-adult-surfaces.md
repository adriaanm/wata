# 0078 — the adult surfaces on iOS

Status: done — all five surfaces landed as chrome, and the verification
half is `just ios-ui-tests` (tools/ios-ui-tests.py: wrong-password,
mid-session-loss, ptt-target, signout, mic-fail — 5/5 green 2026-08-27,
riding the `WATA_IOS_SCRIPT` injection seam in iosshell/harness.go).

`[ADULT-UX-NONHAPPY]` — the iOS half of the work plan 0045 finished on
the mac. Same principle, restated for this platform: **the shared grid
stays the kid's; the adult surfaces are chrome.** wata-ios's
`applets.scala`/`netstatus.scala`/`paint.scala` are copies of wata-fb's
files, so every word added there lands on the handset at the next
re-copy — adult language goes only where the handset does not:
iosshell's own views around the stage, the system's own UI (alerts,
Settings.app), and the printed lines.

## Problem

The mac's five findings, as they stand on iOS today:

1. A rejected session ends the pump with a printed `rejected`
   (`main.scala:352`) — no screen says why, and nothing offers a way
   back. There is no login sheet to bounce to and none is wanted:
   credentials are env vars (the harness path) or the enrolment arc
   (plan 0062, the product path), so the missing surface is "why was
   this device refused, and how do I re-pair", not credential entry.
2. Mid-session network loss shows only the shared header's NET
   indicator — correct, one `NetState` source, but pixels and a blink,
   no words. iOS has no title bar to put the words in.
3. There is no settings surface at all. The touch keypad is
   ▲▼◀▶ BACK OK PTT with no applet-switch key, so the shared settings
   applet is unreachable — which is also what blocks plan 0067's
   picker (`PTT-CHANNEL-TARGET`): mode 2 is reachable only by editing
   `config.json`.
4. A denied microphone flashes `MIC FAILED` (the shared fix already
   landed) but nothing names the cause or the fix — on iOS that is a
   toggle in Settings.app the user has to be pointed at.
5. Nothing gates any of this: the harnesses assert printed lines and
   the paint probe, and `iosshell.PushKey` is documented as a harness
   injection seam but nothing exposes it to a harness process.

## Decision

Five surfaces, all chrome. The mac's two settings rules carry over
unchanged: **Settings shows the account; it does not edit it**, and
**a control reports, it does not act** — every control pushes a string
command onto a queue and the pump decides and persists.

**1. Rejection returns to the setup screen, with a reason.** The mac's
"rejected → forget the secrets → back to the sheet" becomes "rejected →
`forgetAndReload` → `setupWait`", because on iOS the setup/enrol screen
IS the sheet: it is where an identity is (re)acquired. `setupWait`
gains a reason line (drawn red above the instructions — the sheet's
reason-row idea on the screen wata-ios already owns; `setupTree` is
iOS-local, not shared grid): "the server refused this device — pair it
again". Unreachable stays plan 0022's never-terminate on the boot
screen — nobody is standing at a sheet. The printed line grows the
why: `rejected` stays, followed by `screen setup`.

**2. The connection words live in a chrome status label.** A UILabel in
the shell's own strip between the stage and the keypad — the title
bar's analog: outside the shared grid, always visible, words not
pixels. Same derivation as the mac title, verbatim: nothing
pre-`everLive` (the boot screen owns that presentation), empty when
healthy, "reconnecting…" on trouble, "offline" once it has lasted the
sync backoff's 60s ceiling (`TITLE_OFFLINE_MS`'s shape). One `NetState`
source — the label is a louder rendering of the header's NET indicator,
never a second opinion — pushed once a frame through a deduping
`iosshell.SetStatus`, and printed as `status: <words>` per change (the
assertion seam; there is no REPL to read it back). `PTTServiceStatus`
already tells the system pill the same story from the same source.

**3. Settings is a native chrome panel, opened by a gear button.** A ⚙
button in the shell's chrome strip (NOT a new keypad code — the keypad
codes are the handset's key model, and an iOS-only key would leak into
the shared contract) opens a full-screen overlay over the container,
rebuilt from setters on every open exactly like `prefs.go`
(`fillPrefs`): signed in as / server (`SetAccount`), the walkie-talkie
toggle (`SetNotifyPlay`; pushes `notify:play|quiet`), the PTT target
picker (below), and "Forget this server…" — iOS's Sign Out: it pushes
`signout`, the pump runs the SAME forget the rejected arc runs
(`forgetAndReload` — one semantics, not two) and restarts the session
loop into `setupWait`, which is the re-pair path. Rejected alternative:
adopting wata-fb's `Shell` applet array — it would put adult settings
on the kid's grid in kid vocabulary, need an applet-switch key the
keypad deliberately lacks, and re-open exactly the trade plan 0037/0045
already settled on the mac. The panel is plain UILabels/UIButtons via
the keypad's raw-selector idiom; no new bindgen targets.

**4. The picker is a settings row writing `FbConfig.savePttTarget`.**
"System talk button sends to:" with "whoever talked last" (the default,
key "") first, then the joinable conversations — the pump builds the
choices from the snapshot (each conversation's `convName`; the key is
its `roomId`, or the contact id for a DM room that does not exist yet —
`PttChan.roomOf` already resolves both) and hands them to the chrome
via `SetPttChoices(names, keys, selected)`. A tap pushes
`ptt_target:<key>`; the pump calls `FbConfig.savePttTarget` — the seam
plan 0067 left — and the descriptor step renames the pill on its own
next frame. This unblocks `PTT-CHANNEL-TARGET`.

**5. The mic banner is an alert pointing at Settings.app.** First
`AeRecordingError` per run: print `mic: banner` (the mac's assertable
line) and present a system alert — "Wata can't use the microphone.
Allow it in Settings." — with an Open Settings button that calls the
existing `iosshell.OpenURL` on `app-settings:` (opens Settings.app at
this app's page) and an OK button. Once per run; the shared flash
repeats per attempt. The test arm is the mac's: `WATA_MAC_MIC_FAIL=1`
under the fake audio backend.

## What changes

- `go-pkgs/iosshell/chrome.go` (new) — the chrome strip (status label,
  gear button), the settings overlay (build + fill from setters), the
  mic alert, and the command queue: `SetStatus`, `SetAccount`,
  `SetNotifyPlay`, `SetPttChoices`, `ShowMicAlert`, `NextCommand`.
  Same retention and main-thread discipline as `keypad.go`.
- `go-pkgs/iosshell/harness.go` (new, env-gated) — the injection seam
  (see Verification): a script file of `key <code> <phase>` /
  `cmd <string>` / `sleep <ms>` lines feeding `PushKey` and the command
  queue. Inert without `WATA_IOS_SCRIPT`.
- `wata-ios/src/main/scala/main.scala` — the session loop's rejected
  arc (forget + return to `setupWait` with a reason); `setupTree`'s
  reason line; `statusStep` (the debounced words); the command drain
  (`notify:*`, `ptt_target:*`, `signout`); `noteMicError`; feeding the
  setters (account at session start, choices when the panel's data
  changes).
- `wata-ios/src/main/scala/iosui.scala` — the facade lines for the new
  shell entry points.
- `tools/ios-ui-tests.py` + justfile recipe — the failure-scenario
  runs (below), `mac-ui-tests`' posture: not in ci, Xcode-gated.
- Docs: `wata-ios.md` (chrome section replaces the "dropped mac
  chrome" note's IOU), `0067` status, `TODO.jsonl` (this key,
  `PTT-CHANNEL-TARGET` unblocked).

## Verification

Honest split, plan 0066's discipline:

- **Simulator-gated** (`ios-ui-tests`, judged on printed lines + the
  paint probe + reading back `config.json` from the sandbox):
  wrong-password → `rejected` then `screen setup` and the reason
  line's paint; server killed mid-run → `status: reconnecting…` then
  `status: offline` (the smoke owns the server, so this needs no key
  injection); scripted `cmd ptt_target:<key>` → `config.json` carries
  it and a restart's `loadPttTarget` primes it; `cmd signout` →
  secrets gone, `screen setup`; mic-fail arm → `mic: banner` printed
  once across two failures. `ios-smoke`/`ios-enroll-smoke` stay green
  unchanged.
- **Needs the new seam**: anything driven by touch on chrome (the gear,
  the panel's rows) — the script's `cmd` lines bypass the touch and
  drive the command queue directly, which tests the pump's half; that
  the chrome pushes the right strings is pinned the cheap way, a Go
  test on `chrome.go`'s builders (the `login_test.go` pattern), not by
  synthesizing touches.
- **Device-only**: the alert actually presenting, the Settings.app
  bounce, a real TCC mic denial, and the pill renaming after a picker
  change (the descriptor is inert in the simulator).

## Out of scope

- SURFACE-BOUNDARY steps 3–4 stay parked: no StageMetrics on iOS — the
  shared grid stays today's fixed 160×128 scaled layout, and the new
  chrome is sized in the shell's own points so it moves with the shell
  when the boundary lands, not with the grid.
- Anything requiring the PushToTalk framework on hardware (the picker
  writes the config; the pill's rename is plan 0067's already-landed
  code).
- A typed credential sheet. Env vars remain the harness path;
  enrolment remains the product path.
- The startup-verdict/stdout inventory follow-ups (0045's items 8, 19,
  20) ride the status-label slice where one printed line suffices;
  anything larger stays a recorded follow-up, as on the mac.
- The keychain crossing, and any handset-side glyph-legend work.
