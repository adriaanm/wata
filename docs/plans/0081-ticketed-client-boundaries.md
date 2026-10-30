# 0081 — ticket-marked consumer boundaries

status: accepted

## Problem

The requested compiler pin `cdf31d4db55bf340202ad75309e50bc30c0c869a`
builds the server but rejects six IArray tabulate stores and twelve List
storage crossings in the client. The owner has delivered those reports to
the compiler designer and asks Wata to continue with minimal workarounds,
with marker comments that make removal mechanical when fixes arrive.

## Decision

First prove two bounded alternatives in an isolated consumer probe:

- An explicitly indexed local Array loop followed by `IArray.from` publishes
  a copied immutable array. For interface elements, copy the existing IArray
  through `IArray.genericWrapArray(xs).toArray` before updating it: allocating
  uninitialized interface slots is not lawful. The simpler Array.tabulate
  spelling still hits native callback/view errors and is rejected. Keep
  lengths, element order, callback order and values; accept a small extra copy,
  not fixture-valued replacements or removal of original source witnesses.
- A monomorphic immutable record holding a List can be the Atomic snapshot.
  Keep the original List value/order and the existing atomic load/store
  discipline; do not introduce casts, mutable unguarded state, or a rewritten
  queue algorithm. Only apply this to actual blocked storage boundaries.
  Private adapters retain each existing cell's get/set API, so callers and
  their ordering do not change. The independent probe passes int/empty and
  interface arrays, callback order, copy isolation and List reset snapshots.

Do not assume either spelling works: compile and run the probe before
changing app code. If the small alternatives fail, stop that route rather
than grow a compiler shim inside Wata. Never edit compiler sources or emitted
Go. The candidate pin remains provisional until its gates pass.

Every workaround has a nearby comment containing `WORKAROUND` and its exact
upstream key: `IARRAY-TABULATE-CALLBACK-READBACK`,
`SYNCHRONIZER-FAMILY-ELEMENT-CARRIER` and, where applicable,
`WATA-CLIENT-LIST-CARRIER-CONSUMERS`. The comment states the temporary shape
and what to restore. Keep a removal list in `docs/design/sgola-ffi.md`; the
original unmodified source witnesses remain in the upstream evidence reports.

## File-level work and verification

- Start with an ignored standalone consumer probe, using `tools/sgo` and
  `just sandbox`. Exercise int/interface arrays, copying/non-aliasing and
  immutable List snapshots through a producer method. It changes no app API.
- If proved, change only the blocked calls/cells in wataclient's oracle,
  outbox, runtime, sync engine and the framebuffer shell/snake/UI. Preserve
  existing public types and semantics; shared/symlinked consumers inherit
  fixes rather than receiving unrelated rewrites.
- Run `just build-fb-diagnostics`, `just sandbox just client-tests`, the live
  integration cases, the framebuffer golden/UI gates and foreground CI.
  Expected transcripts/pixels must not be regenerated to hide differences.
- With a runnable client, resume plan 0079's first slice: finish and test the
  existing shared card/row data extraction, then let native iOS consume it.
  Keep geometry/native UI policy out of wataclient. Every further native
  screen keeps plan 0079's own simulator/accessibility/wire gates.
- Record probes/gates and any new blocker accurately. Existing user changes
  and their staging remain intact; do not fold unfinished presentation work
  into a compiler-repin/workaround commit. Native Apple gates still require
  host-service access; a successful frontend is not simulator evidence.

## Out of scope

Compiler development, unchecked throws, changed queue semantics, weakened
oracles, generic collection emulation, PushToTalk hardware claims and a phone
UI redesign beyond plan 0079. Removing a marker requires rerunning its original
source shape and the relevant consumer gate on the repaired compiler.
