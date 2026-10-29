# 0080 — verified compiler bootstrap and scope failure delivery

status: accepted

## Problem

The compiler candidate `e771f0760d8705e679f213ae8ab3050a8ae67ee9` repairs
native Mutex callback projection, but adopting it also requires an explicit
classifier bundle and the declared `sgo.supervised` exception contract.
`tools/toolchain.py` currently skips classifier validation and ignores frontend
restart failures. `ClientHandle.runScope` has neither a throws declaration nor
an exception boundary. A pin edit alone cannot establish compatibility.

The candidate was supplied as a local-only compiler commit. Its full SHA is
reproducible from the prepared clone but is not claimed fetchable from origin
until upstream publishes it.

## Decision

- Use the existing pin/sync recipes and the pinned clone. Preserve all
  unfinished UI changes, including their index state.
- `ClientHandle.runScope` propagates tracked failure with `throws Exception`.
  Its terminal notification and done-channel closure run on both normal and
  tracked-error exits. The detached goroutine catches the tracked error at its
  root, logs `client: scope failed: <reason>`, and requests idempotent client
  shutdown. This boundary cannot return an error to its original caller; a
  logged failure plus the existing stopped notification is its explicit
  policy. Do not import unchecked-throws capability or suppress the error.
- Bootstrap verifies the selected toolchain's classifier bundle and requires
  frontend restart to succeed before printing ready. An optional
  `SGOLA_CLASSIFIER_CHECKOUT` points to a prepared classifier checkout for the
  driver's supported `classifier provision` command; no development-checkout
  fallback or machine-specific path is committed. An already installed bundle
  is verified on every bootstrap. Document provisioning and add a recipe.
- Add Python orchestration tests covering failed provisioning, failed
  verification, failed restart and successful ordering. Existing client-handle
  integration checks cover normal stop/join/restart. Exercise the tracked-error
  lifecycle path explicitly if the consumer compiles far enough to run it.

## File-level changes and verification

- `tools/toolchain.py`, a focused Python test, and `justfile`: explicit
  provision/verify/restart and a discoverable test recipe. Tests use fake tool
  commands and temporary directories, not a compiler rebuild or network.
- `wataclient/src/main/scala/handle.scala`: the detached root and tracked-error
  cleanup, keeping the handle's existing public record/event vocabulary.
- `tools/toolchain-pin.txt`, `docs/design/sgola-ffi.md`,
  `docs/design/wataclient.md`, `TODO.jsonl`, `WATA-TODO.md`: candidate SHA,
  bootstrap/lifecycle contracts, and verified outcomes without claiming a
  partial gate is green.
- Run bootstrap tests, `just sync`, `just build`, and foreground `just ci`;
  then the iOS build/interpreter/smoke gates. Use `/tmp/wata` for temporary
  files when the configured sandbox needs an explicit writable location.
- Confirm the native Mutex source cases compile and run. Verify deleted-source
  pruning and MVS separately before removing their workarounds. Send upstream
  precise verification or blocker evidence; do not edit compiler sources.

## Out of scope

UI implementation, application architecture migration, compiler repair,
unrelated workaround retirement, and hardware verification. A new compiler
failure is reported upstream rather than hidden by changing the consumer's
meaning or weakening its gates.
