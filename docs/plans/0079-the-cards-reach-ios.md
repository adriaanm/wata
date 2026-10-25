# 0079 — the cards reach iOS

status: proposed

## The problem

The card language (plan 0070) is on the handset, the wrist and the mac. The
iOS client is **three plans behind**: its last change was plan 0072
(2026-08-22), and it still renders the model-forward grid — `contactRowView`'s
18-character rows, `msgRowsView`'s `hh:mm 0:07` table. It has no `motion`, no
rolodex, no drawn thread, and no connectivity chip.

Measured baseline, 2026-10-25: `just ios-build-check`, `just ios-interptest`
and `just ios-smoke` are **all green**. wata-ios carries *copies* of
wata-fb's files (plan 0044 stage 4's "honest duplication"), so plans 0073,
0077 and 0078 landed on one side of the copy and not the other. The
duplication tripwire is a compile check, and a compile check cannot see a
feature that was never copied. **That is the defect this plan fixes** — three
plans of drift with no signal; the missing screens are the symptom.

What iOS already has, and why the gap is narrower than it looks: the stage
renders the shared vocabulary natively — `VFill` (radius + alpha,
`iosstage.scala` ~329), `VLabel` by ROLE (DISPLAY `cell*3.2`, NAME `*1.6`,
CAPTION `*1.1`) — in the same 160×128 semantic space, scaled to points by
`IosStage.frame`. The type wall that cost plan 0077 a baked-strike pipeline
does not exist on iOS: UIKit gives any size. What iOS lacks is the BODIES,
and the motion state under them.

## The decision

Three stages, each independently gated and independently useful.

### 1. The bodies move to `wataui`, parameterized — not copied a third time

`Rolodex` (contacts) and `Thread` (messages) become `wataui` objects —
`RoloCard`, `ThreadRow`, `body`, `cardView` and the pure helpers — exactly as
plan 0077 predicted: "when the iOS client adopts the rolodex, that is the
moment to lift the shared body up rather than make a third copy." Three seams
make it possible, each smaller than it reads:

- **`Color`** — the RGB565 table exists per app today (fb, watch, ios each
  have an `object Color`). It moves to `wataui`; the app files alias it. The
  portability tripwire (`just wataui-tests`: zero `go.*` references) is
  satisfied because it is plain ints.
- **`TypeFit`** — the two bodies touch `go.strikes` in exactly four places:
  the display name's line box and fit-down (`displayStrikeFor`), and the
  thread chip's line box and measure. Each becomes a capability the app
  supplies: `lineBox(role, text, availW)` and `fits(role, text, availW)`.
  wata-fb's instance IS today's strike ladder, so its frames stay
  byte-identical; iOS's is arithmetic over its native role sizes; the watch's
  is its constant fractions.
- **`Palette.INK`** — the one wataclient value in the body path (0x0000, the
  same int as `Color.black`). The bodies say `Color.black`; `Palette.INK`
  stays what it is in wataclient, for the roster colours. wataui still links
  nothing beyond its prelude.

**Geometry is a record, not constants.** The two existing copies disagree on
`VISIBLE` (3 landscape / 5 portrait), `REACH` (2 / 3), the name box's basis
(strike line box / `h/3`), the state line (`h/6` / `h/10`) and the mark
square. Each app states its own record; the bodies interpolate the same way.

**Renaming is part of the move.** The DATA builders (`Rolodex.cards`,
`Thread.rows`) stay per-app, because they call wataclient (`Palette.forRoster`,
`convName`, `outboxMark`, `ageStr`). They become `RoloCards.cards` and
`ThreadRows.rows`: wataui now owns the names `Rolodex` and `Thread`.

Watch consequence, stated plainly: unifying means the wrist gets the handset's
later rulings (the strike-ladder name fit, the sending suffix, the mark
square, the lifted name, the state fade) in its own numbers. `just
watch-interptest` — four rolodex cases — is the gate; the wrist's feel is
hardware and stays queued with the watch work. If the wrist leg later says
the grown body does not fit a 208×248 panel, its `TypeFit`/`Geometry` are
where to say so, not a resurrected copy.

### 2. iOS adopts the bodies and the motion state

- `WataState` swaps the discrete `msgScroll` for `convMotion`, and gains
  `motion`, `convMotion` and the scrub-chip frame count — the handset's model,
  verbatim.
- `main.scala`'s pump joins `stepMotions` once per frame. No cadence work:
  iOS already sleeps 20 ms/frame (~50 fps); the handset's
  `MOTION_FRAME_MS = 16` exists only because its base sleep is 33 ms.
- **Held-arrow repeat.** The touch keypad emits press and release only
  (`go-pkgs/iosshell/keypad.go`), so a held arrow would be ONE impulse. The
  typematic rule (delay 0.33 s, period 0.066 s, last-pressed-wins, a
  wake-swallowed press disarmed) moves out of `wata-fb/ui.scala` into
  wataui as a small pure `Repeats`, on arrow codes + dt; each pump adapts it
  to its own `KeyEvent`. Drag/flick is NOT this: that is plan 0071's intent
  layer.
- The card's connectivity chip arrives with the body (`netChip`,
  `NetStatus.isHealthy`). The charge-anomaly mark (plan 0073) needs sysfs, so
  iOS's `ChargeStatus` stub answers false — the handset's own off-device
  behaviour.

### 3. The copy becomes a symlink wherever the platform allows

After stage 2 `applets.scala` should be platform-neutral — it already is for
the mac, which symlinks it. iOS follows mac's pattern: symlink what fits
(`applets`, `display`, `input`, `netstatus`, `syscall`, `audiothread`), and
keep a real file only where the platform genuinely differs, with the reason
recorded in `wata-ios.md`. iOS's `paint.scala` is dead apart from
`FbPaint.centerCol`, which is layout and moves to wataui (`Views.centerCol`);
the copy is deleted rather than refreshed. Plan 0044's "honest duplication"
ruling is replaced by this rule in the same change.

## Verification

- **Stage 1** (no visible change anywhere): `just golden`, `just fb-ui-tests`,
  `just fb-smoke`, `just wataui-tests`, `just mac-smoke`, `just mac-ui-tests`,
  `just watch-interptest`.
- **Stage 2**: `just ios-build-check`, `just ios-interptest` — extended with
  the four rolodex body cases lifted from the watch's suite
  (`rolodexAtRestIsOneCard`, `rolodexMidScrollIsAStack`,
  `rolodexCentreCardIsMarked`, `rolodexVocabularyDraws`) — and `just
  ios-smoke`, whose contact-screen assertion changes from "grid rows painted"
  to the card body.
- **Stage 3**: the same three iOS gates, plus a check that every remaining
  copy is justified in `wata-ios.md`.

## Out of scope

- Drag/flick on the phone, and the intent layer generally (plan 0071 step 1
  covers only what the pump already needs).
- wataui step 2's metrics: `Geometry` here is an explicit record; deriving it
  from the panel is that plan's act.
- The colour field and its picker (`ROLODEX-COLOUR-FIELD`), the watch's drawn
  thread (`WATCH-DRAWN-THREAD`), the iOS settings surface
  (`ADULT-UX-NONHAPPY`), plan 0071 steps 3–4 (frame renderer, SwiftUI shell).
- The handset's by-eye tuning (`FB-ROLODEX-HW`) — the card design this ports
  may still move under it.
