# Set Q6 ASM stream volume after opening the playback PCM

**Origin:** bq268-alpine (2026-07-05 audio debugging session). See
`~/g/bq268/audio_experiments.md` for the investigation.

## What

After `Playback.open()` succeeds (tinyalsa `pcm_open` on hw:0,0), set the
mixer control **`Playback 0 Volume`** to **8192** (max) before writing audio.

## Why

This is the Q6 ASM per-stream soft volume for the MultiMedia1 frontend. The
kernel handler (`msm_pcm_volume_ctl_put` in msm-pcm-q6-v2.c) **only applies
the value to an open substream** — it errors out ("substream not found")
otherwise. So:

- The boot-time set in bq268-alpine's `/etc/init.d/audio-mixer` is a cached
  intent only; it does NOT carry over to wata's streams.
- Nothing else sets it for wata's sessions, so playback may be scaled by
  whatever per-open default the driver uses.

## Contract

**Verified on-device 2026-07-05 with `volume-probe`** (`src/volume_probe.zig`,
`zig build volume-probe -Dtarget=arm-linux-musleabihf`):

| when | mixer set result |
|---|---|
| no stream open | no-op (rc=0 but value not even cached) |
| right after `pcm_open` | rc=-1 — ASM session not up; value stored but never applied |
| after the first `pcm_writei` (stream running) | rc=0 — **applied to the DSP** |

- Set it via the tinyalsa mixer API **after the first period is written**
  (stream past `start_threshold`), every playback session. Echo test and
  Matrix-receive path both go through `Playback` in `alsa.zig`; the cleanest
  single call site is inside the first `writeFrames` (a `volume_set` flag on
  `Playback`), or immediately after the caller's first write.
- Do NOT set it at app startup / in `setupMixer()`, and do NOT set it between
  `open` and the first write — both are dead ends per the table.
- Don't dawdle between first write and the rest: the 2-period buffer underruns
  in ~80 ms and a stalled stream can wedge `pcm_writei` into a timeout.

## Out of scope

This alone does not fix the silent-playback regression (root cause still under
investigation on the bq268-alpine side — digital RX data is lost upstream of
the codec). It removes one known silencer so it can't mask the eventual fix.
