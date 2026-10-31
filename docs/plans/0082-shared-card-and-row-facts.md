# 0082 — shared card and row facts

status: accepted

## Problem

Plan 0079 needs one portable definition of what contacts and messages say
before a native phone screen can consume them. The pending `Present` records
and builders duplicate the framebuffer's builders but are not wired or gated.
A native UI must not grow a second policy for identity, colour, queued sends,
unheard state, delivery or timestamps.

## Decision

Complete the data slice without changing the handset's rendering or the
compiler pin. `Present.CardData` and `Present.RowData` are the shared records;
`Present` owns names, conversation keys, outbox membership/counts, state
lines, roster colours, row delivery, stamps and synthetic-row ordering. Add
its synthetic-row count so cursor offsets and built rows use the same rule.
No geometry, native handles, views, clocks or platform imports enter wataclient.

The framebuffer rolodex and thread consume those records directly. Remove
their duplicate domain builders and records; keep their drawing, motion,
length/look-up helpers and constants unchanged. Existing WataLogic helpers
that actions still call delegate to Present rather than keeping another rule.
Mac consumers inherit the shared files by symlink; the phone's native list
and its simulator/accessibility gates remain a separate slice of plan 0079.

## Verification

- Add a portable `PresentOracle` over deterministic snapshot fixtures. Pin all
  record fields and order, including family/group/contact/fallback names,
  room/contact keys, duplicate queued sends, refused precedence, playing state,
  age boundaries, roster-consistent speaker colour, own/received delivery,
  played/favourite flags, collapsed stamps, exact/future timestamps and empty
  inputs. Drive it as `presenttest` from the existing client-tests recipe.
- Before deleting the old builders, compare old and shared records field by
  field over the same fixtures with a temporary framebuffer parity driver.
  Record the result, then remove that driver rather than ship a tautological
  comparison after extraction. The pinned oracle remains independent of the
  rendering adapter; existing expectations and image files are not changed.
- Run client-tests, wataui-tests, golden, all framebuffer UI scenarios and
  native/ARM framebuffer smoke in the foreground. A mismatch is a regression,
  not permission to regenerate expected pixels. Confirm existing queued-row
  selection/actions still address timeline rows after the synthetic prefix.
- Preserve the user's staged file moves and other unfinished work. Do not
  fold toolchain/bootstrap/workaround adoption into this data slice. Existing
  compiler workarounds retain their exact-ticket comments; source evidence is
  already archived separately for the maintainer's coordinated comparison.
- Record actual gate outcomes and any remaining broader compatibility or
  Apple-runtime blocker. Do not claim a complete repin or native phone screen
  from successful portable/handset gates.

## Out of scope

Compiler repins/repairs, cache purges, candidate comparisons, Apple binding
changes, native contacts implementation, geometry changes, new outbox semantics,
PushToTalk/hardware verification, and changes to golden expectations.
