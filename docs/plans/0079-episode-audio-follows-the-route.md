# 0079 — episode audio follows the route

Status: accepted

`[IOS-EPISODE-AUDIO-FIELD]`

## The problem

Hardware, 2026-08-27: AirPods connected, music playing, six rapid
tap-to-play episodes on the joined phone. Three findings, one log:

1. **Wrong route.** Every episode activated on the built-in speaker
   (`outCh=1 rate=48000`), never the AirPods, though the music
   correctly paused. Plan 0066's rule 1 — "joined ⇒ no `setCategory:`,
   not even outside an episode" — left the app with NO configured
   category, so the framework's session had nothing to follow the
   user's route with.
2. **Interrupted playback dropped.** Episode 1 died with `the audio
   session changed under the playback` (the route change landing
   mid-play) and the message was dropped without a retry. The tap-play
   path also lacks the per-episode generation gate the push path has
   (`PTTPlayReady`, ptt.go): `waitForHandover` answers "a session is
   active", which can be the PREVIOUS episode's session on its way down.
3. **Death.** After episode 6's activation the app died mid-log-line
   with no `.ips` — the shape of a Go panic whose output the log tee
   loses. The audio path has no `recover()`; crash capture via
   `debug.SetCrashOutput` (iosshell/log.go) now writes `wata.log.crash`,
   but a recoverable panic should be recovered and printed, not fatal.

## The amended rule

**Configuration is the app's; activation is the framework's.** Plan
0066's rule 1 overshot: its "no setCategory even outside an episode"
half is falsified by Apple's own guidance. WWDC22 session 10117
(Push to Talk), verbatim: *"you should still configure your audio
session's category to play and record when your app launches"* and
*"You should not activate or deactivate your own audio sessions."*
DTS (forum thread 804205) forbids only `setActive:`. The `'ent?'`
refusal 0066 recorded was the ENGINE's start (an implicit activation),
never the category call — 0066 gets a correction note pointing here.

## The decision

- **Category PlayAndRecord + mode voiceChat + option allowBluetooth**
  (HFP: both directions on AirPods; call semantics are what a
  walkie-talkie is). `allowBluetoothA2DP` deliberately NOT set for
  now — one route story; revisit on playback-quality complaints.
  Set at launch AND re-asserted in `didActivateAudioSession`.
  `setActive:` stays never-ours while joined.
- The **not-joined** path gains mode voiceChat and keeps its options:
  `defaultToSpeaker` stays (the phone-speaker walkie-talkie default
  when no headset; joined, the framework and the user's route decide),
  `allowBluetooth` already there.
- The **tap-play path gets the episode-generation gate** the push path
  has: a playback that opened a fresh episode waits for an activation
  NEWER than the open, not for "some session is active".
- A playback failing with the session-changed error is **retried once**
  on the new session, then surfaces the existing error. The retry
  prints its own line, so the log says which kind of failure this was.
- A **logging `recover()`** on the audio path's Go entry points: a
  panic there prints its stack through the tee and becomes a per-command
  error; `wata.log.crash` catches what recover misses.

## What changes

- `go-pkgs/macaudio/sessionpolicy.go` — joined and episode states allow
  `setCategory` (never `setActive`); header states the amended rule.
  `sessionpolicy_test.go`'s table pins it.
- `go-pkgs/macaudio/session_ios.go` — the joined path configures
  category+mode+options at launch (where it logged "leaving it alone")
  with a log line naming all three, and re-asserts in
  `PTTSessionActivated`; the activation counter + generation-gated
  `waitForHandover`/`beginPlaybackSession`.
- `go-pkgs/macaudio/engine.go` — the one-shot session-changed retry in
  `PlayMessage` (macaudio is where platform rules live, plan 0066);
  the recover helper.
- `docs/design/wata-ios.md` — the audio/session section rewritten to
  the amended rule. `docs/plans/0066-…md` — the correction note.

## Verification

- `just macaudio-tests` — the rule table asserts joined-may-configure
  and joined-never-activates.
- `just ios-build-check`, `just ios-smoke`, `just ios-enroll-smoke`,
  `just ios-ui-tests` — the not-joined simulator path must not regress
  (the mic-fail scenario exercises fake audio).
- **The device half is the owner's AirPods retest**, not fakeable here:
  route lands on AirPods (HFP), a mid-play route change retries and
  plays, the rapid-episode death is gone or `wata.log.crash` names it.

## Out of scope (recorded follow-ups)

- Serializing framework-callback objc calls onto the audio thread's
  owner, and AVAudioSession route-change/interruption observers — only
  if the death or route instability survives this slice.
- `allowBluetoothA2DP` (playback quality on AirPods) — revisit on
  complaint.
- Naming the actual sender on the system UI (`PTT-CHANNEL-TARGET`).
