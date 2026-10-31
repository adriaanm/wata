# 0082 — shared card and row facts

status: done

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
- Include the prerequisite Delivery/Stamps/rules-oracle moves and Palette.MINE
  addition with the owner's approval; preserve all unrelated unfinished work.
  Do not fold toolchain/bootstrap/workaround adoption into this data slice. Existing
  compiler workarounds retain their exact-ticket comments; source evidence is
  already archived separately for the maintainer's coordinated comparison.
- Record actual gate outcomes and any remaining broader compatibility or
  Apple-runtime blocker. Do not claim a complete repin or native phone screen
  from successful portable/handset gates.

## Verification outcome

The selected commit tree is verified independently of the provisional repin
and its uncommitted compatibility changes. An isolated consumer worktree uses
the unchanged committed compiler pin,
`050a93fec3ba2057a3223d1b47ea8b3972257d84`, with freshly built driver/plugin.
Its supported `SGOLA_FRONTEND_COLD=1` mode runs these foreground gates:

- `just sandbox just build client-tests wataui-tests golden mac-build-check`:
  server, framebuffer and terminal build; all ten client checks and four
  UI-library checks pass; the golden is byte-identical at 61,636 bytes;
  the Mac app compiles with the shared geometry files.
- `just sandbox just fb-ui-tests`: all 32 scenarios pass, with unchanged
  image checkpoints. Run this variadic recipe alone, or last in a command.
- `just sandbox just fb-smoke`: native stub/PNG/text/age/strike/chirp/blit
  checks pass; static ARMv7-musl app and audio foreign-decode test cross-build.
  Neither binary was run on hardware.

The old pin's resident frontend bootstrap cannot finish in this sandbox:
its BSD `mktemp -d` selects a denied macOS temp directory, and the exact
permission request is rejected because Guardian is unavailable. Cold mode
uses the same compiler plugin without that daemon; crossing checks remain
enabled. This is not a successful warm bootstrap or a compiler repin. No
compiler source, active toolchain pin or classifier configuration is changed.

Before builder removal, independent framebuffer/shared implementations produce
an identical 94-line report over six fixtures and nine age boundaries. Review
adds two independently checked fixtures for queued/refused prefixes followed
by a timeline, including a refused-only prefix. The final 107-line expectation
retains all original report bytes and pins all card/row fields and ordering.
The temporary parity driver is removed; existing expectations/images are
unchanged. An intentional `synthCount + 1` mutation fails the one-shot action
oracle and the presentation comparison; restoring it returns the tests green.

The active provisional cdf31d4 checkout also passes the expanded ten client
checks, with its existing ticketed workarounds. These are separate results,
not evidence of a clean upstream fix. The owner authorizes including the
prerequisite file moves and Palette.MINE; unrelated toolchain, exception and
workaround edits remain outside this commit. Full CI and Apple runtime gates
are not claimed. Native phone contacts remain the next slice of plan 0079.

## Out of scope

Compiler repins/repairs, cache purges, candidate comparisons, Apple binding
changes, native contacts implementation, geometry changes, new outbox semantics,
PushToTalk/hardware verification, and changes to golden expectations.
