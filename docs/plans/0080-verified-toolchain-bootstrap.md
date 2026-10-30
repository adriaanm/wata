# 0080 — verified compiler bootstrap and scope failure delivery

status: accepted

## Problem

The requested compiler candidate is
`cdf31d4db55bf340202ad75309e50bc30c0c869a`. Adoption requires an explicit
classifier bundle and the declared `sgo.supervised` exception contract.
`tools/toolchain.py` currently skips classifier validation and ignores frontend
restart failures. `ClientHandle.runScope` has neither a throws declaration nor
an exception boundary. A pin edit alone cannot establish compatibility.

The candidate was imported read-only from the maintainer checkout. Its full
SHA is available in the prepared clone; origin availability is not verified
because this session cannot obtain host Git authentication.

## Decision

- Use the existing pin/sync recipes and the pinned clone. Preserve all
  unfinished UI changes, including their index state.
- `ClientHandle.runScope` propagates tracked failure with `throws Exception`.
  The detached goroutine catches the tracked error at its root, logs
  `client: scope failed: <reason>`, and requests idempotent client shutdown.
  Its terminal notification and done-channel closure run at that root on both
  normal and tracked-error exits, after failure handling finishes. This boundary cannot return an error to its original caller; a
  logged failure plus the existing stopped notification is its explicit
  policy. Do not import unchecked-throws capability or suppress the error.
- Other app scope owners must also declare or handle `Exception`. Framebuffer
  commands propagate it to their dispatcher, which prints `WATA-FB FAIL scope`;
  integration-test phases log the cause and return false so the existing
  scenario verdict remains a failure. Apply equally explicit boundaries to
  other app pumps before claiming the corresponding gates are green.
- Bootstrap verifies the selected toolchain's classifier bundle and requires
  frontend restart to succeed before printing ready. An optional
  `SGOLA_CLASSIFIER_CHECKOUT` points to a prepared classifier checkout for the
  driver's supported `classifier provision` command; no development-checkout
  fallback or machine-specific path is committed. An already installed bundle
  is verified on every bootstrap. Document provisioning and add a recipe.
  Keep bootstrap hardening with the classifier-aware pin: committing it alone
  against the old pin would require a command that the old driver lacks.
- Follow the maintainer's `just sandbox` pattern: a thin recipe delegates to
  a Python environment wrapper, and `just sync` uses it automatically. Select
  the UID-derived runtime socket directory, allow `SGOLA_SBT_RUNTIME_DIR` and
  `SGOLA_SANDBOX_TMPDIR` overrides, and keep temporary staged modules outside
  the checkout. Keep sbt's mutable global/Ivy state under `.toolchain` while
  reusing the existing boot cache. Honor `JAVA_HOME`, discover Homebrew's JDK
  through `brew --prefix openjdk` when needed, and preserve proxy-bearing
  `JAVA_TOOL_OPTIONS`. No machine-specific JDK path or UID is committed.
- Add Python orchestration tests covering failed provisioning, failed
  verification, failed restart and successful ordering. Existing client-handle
  integration checks cover normal stop/join/restart. Exercise the tracked-error
  lifecycle path explicitly if the consumer compiles far enough to run it.

## File-level changes and verification

- `tools/toolchain.py`, `tools/sandbox.py`, a focused Python test, and
  `justfile`: explicit provision/verify/restart and discoverable sandbox/test
  recipes. Test the environment overrides, JDK selection, instrumentation
  preservation and child exit status as well as bootstrap ordering. Tests use
  fake tool commands and temporary directories, not a compiler build/network.
- `wataclient/src/main/scala/handle.scala`: the detached root and tracked-error
  cleanup, keeping the handle's existing public record/event vocabulary.
  `wata-fb` command/driver signatures and `main.scala` propagate to the
  dispatcher; `integ.scala` keeps the test-phase failure verdict. Other Apple
  and terminal pumps require the same explicit exception-boundary audit.
- `tools/toolchain-pin.txt`, `docs/design/sgola-ffi.md`,
  `docs/design/wataclient.md`, `TODO.jsonl`, `WATA-TODO.md`: candidate SHA,
  bootstrap/lifecycle contracts, and verified outcomes without claiming a
  partial gate is green.
- Run bootstrap tests, `just sync`, `just build`, and foreground `just ci`;
  then the iOS build/interpreter/smoke gates. Use the configured `$TMPDIR` for
  temporary files when the sandbox needs an explicit writable location.
- Confirm the native Mutex source cases compile and run. Verify deleted-source
  pruning and MVS separately before removing their workarounds. Send upstream
  precise verification or blocker evidence; do not edit compiler sources.

## Out of scope

UI implementation, application architecture migration, compiler repair,
unrelated workaround retirement, and hardware verification. A new compiler
failure is reported upstream rather than hidden by changing the consumer's
meaning or weakening its gates.
