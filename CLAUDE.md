# Wata

**A secure walkie-talkie for a family**: push-to-talk voice messages over
Matrix, self-hostable by anyone who can set up a Raspberry Pi — no cloud
account, no subscription, no port forwarding. The clients are BQ268
handhelds (repurposed ~$20 4G Android walkie-talkies) that boot straight
into the app. Users see contacts and one family channel; they never see
Matrix concepts. The network is the trust boundary.

This branch (`sgola`) is the **Sgola port**: a Matrix homeserver and a
framebuffer device client written in restricted Scala 3 compiled to
readable Go source; no JVM at runtime. Wata is a plain downstream consumer
of the sgola compiler — nothing in this repo is about the compiler's own
development, and nothing here asserts anything about the compiler.

The original reference implementations (the TypeScript server/clients in
`src/`, the Zig fbclient in `src/fbclient/`, the Kotlin Android app in
`src/android/`, the jest conformance suite in `test/`, plus `specs/`,
`scripts/`, and the node tooling) live **in git history only** — the last
commit containing them is `27a2f75`. Their decision records and specs stay
in `docs/` (including `docs/planning/`). Roadmap:
[docs/plans/0003-parity-and-beyond.md](docs/plans/0003-parity-and-beyond.md).

## Siblings, device, and what may be committed

Sibling repos are assumed checked out under `~/g/bq268` — most relevantly
`bq268-alpine` (the device's Alpine rootfs; wata-fb is its single app) —
and the device is ssh host `bq268` (BQ268: MSM8909, 32-bit ARMv7, 160×128
ST7735S SPI LCD, GPIO keypad with PTT=F1, tinyalsa audio through the Q6
ADSP, red/green LEDs).

Those two facts — the `~/g/bq268` layout and the host alias `bq268` — are
the **only** local-environment specifics allowed in committed files.
No other absolute paths, machine names, IPs, or usernames; parameterize
via env vars (`BQ268_HOST`, `SGOLA_HOME`) with defaults
derived from those two facts. Public repos cross-reference by URL.

Work that belongs in a sibling repo is done directly in that repo, by
this session (owner ruling 2026-08-16: the project is stable enough that
parallel agents across repos are retired — one session works across the
repos as needed). Each change still lands where it belongs — a spec in
the sibling's `docs/planning/<feature>.md` and a line in its tracker for
non-trivial work, commits in the sibling's own history — and the wata
side of a cross-repo change is tracked here. The sgola compiler is the
exception: it has its own designer, so its work still travels by the
ticket channel below, never by editing its tree. Device work follows
commit-before-flash: commit, flash/deploy, then record the outcome.

**Compiler bugs: work around AND file, never just work around.** When a
sgola defect or gap forces a workaround here, the workaround keeps us
moving but the signal must reach the fix: drop a ticket file in the sgola
tree's `inbox/` (one JSON file per ticket, created `O_EXCL` — atomic, no
shared queue file to race on; fields `key`/`title`/`from:"wata"`/`date`/
`body`, body states repro surface + the workaround). The sgola session
drains its inbox into its own `TODO.jsonl`; queue order stays its
designer's act. Mirror the item in `WATA-TODO.md`'s waiting-on-sgola list,
and when the fix lands upstream, remove the workaround.

**Name the ticket key in the workaround's comment.** A workaround is
always explained by a comment asserting the gap, and that comment is what
outlives the gap: the code around it gets questioned, the sentence saying
"this dialect cannot X" does not, and it goes on justifying the workaround
for months after X started working. `go.exec` bound `exec.Command`'s arity
by hand under exactly such a sentence. So write the key into the comment —
`// VARIADIC-FACADE-BIND: bound by hand until the spread lands` — and a
landing notice becomes greppable: one `grep` over the tree says what that
fix just invalidated. sgola's notices name the comment as well as the code
for the same reason.

The loop closes in both directions: after a repin that consumes an
upstream fix passes the full gate, file a verification ticket back in
the sgola inbox — which fixes are confirmed green in a real consumer,
which workarounds came out, and anything the fix visibly changed (a
retry that stopped being needed is stronger evidence than a green run).
sgola's whole question is whether the compiler holds up downstream;
a fix that was verified only by its own scenario is half-verified.

The channel is symmetric: this repo has an `inbox/` too (gitignored).
The sgola agent drops completion notices and heads-ups there — "fix
landed at `<sha>`, repin", a facade change that will hit our code, a
restriction ruling that affects us. Drain it at session start: act on or
queue each ticket in `TODO.jsonl`, then delete the file. Then keep it
live: arm a persistent Monitor on `inbox/` (a 5s poll emitting one event
per new file is enough) so tickets are acted on when they arrive, not at
the next session boundary.

**The two repos share exactly one interface:**

```
SGOLA_HOME=/path/to/sgola just smoke
```

That answers sgola's only question — does the compiler still build and
pass tests on a non-trivial Sgola codebase? Anything that would only
serve the compiler's own gate does not belong here.

## Layout

| dir                | what it is                                                              |
|--------------------|-------------------------------------------------------------------------|
| `wata-server/`     | app — the Matrix client-server homeserver                                |
| `wata-fb/`         | app — the device client (framebuffer display, input, audio, LEDs)        |
| `wata-tui/`        | app — the terminal client and admin REPL (host-side, no device layer)    |
| `wata-mac/`        | app — the macOS client: wata-fb's bodies on the retained AppKit backend  |
| `wata-ios/`        | app — the iOS client (plan 0044, simulator-first): the retained UIKit stage |
| `wata-watch/`      | app — the standalone Apple Watch client: wata-ios's client under WatchKit |
| `wataclient/`      | library — the portable Matrix client core, linked by `wata-fb`            |
| `wataui/`          | library — the declarative view algebra and differ, backend-free           |
| `go-pkgs/audio/`   | plain Go cgo module — opus + tinyalsa, `wata-fb`'s device audio           |
| `go-pkgs/nativeui/`| plain Go — the retained AppKit backend for wataui (plan 0032)             |
| `go-pkgs/watchshell/`| plain Go — WatchKit's entry point, the watch's window and its input     |
| `tools/`           | build, test, and deploy scripts                                          |
| `docs/`            | design and plan docs (index below)                                       |

Every module path is `github.com/adriaanm/wata/...`. Deps between modules
are ordinary go.mod `require` lines; `json` comes from sgola and has no
fetchable remote yet, so `sgo` compiles it from the toolchain tree.

## Toolchain

Building needs the sgola compiler, pinned by `tools/toolchain-pin.txt` and
cloned to `.toolchain/sgola` (gitignored). A local sgola checkout is an
active development tree — never build against it by default; a toolchain
change must be a pin commit here.

```
just            # every recipe this repo has
just sync       # clone/checkout the pin, build in the sandbox environment
just sandbox just ci  # run any recipe with writable state and the configured JDK
just sandbox-tests   # environment/argument/exit-status checks (also in ci)
just build-fb-diagnostics  # all emitted-Go errors, without the usual cutoff
just status     # what's present, does it match the pin
just classifier-provision <prepared-checkout>  # install the pinned classifier
just toolchain-tests  # bootstrap orchestration tests (also in ci)
just pin <sha>  # bump (then `just sync`)
just build      # both apps;  also build-server, build-fb, server
just ci         # the whole gate: smoke, persist, fb-smoke, client-tests,
                #   integ, golden, amd64-smoke — each runnable on its own
just ide        # Metals BSP launch files (VS Code: open wata.code-workspace)
```

`tools/sgo` is the pinned driver plus the right environment; use it rather
than a bare `sgo`. Prerequisites: `go`, JDK, `sbt`, `git`. The pinned Go
version is read out of the toolchain — emitted Go is a pinned-toolchain
product, so a different `go` reformats it and byte-comparisons drift.

`just sync` uses `tools/sandbox.py` automatically. For other commands use
`just sandbox <command> [args...]`, such as `just sandbox just ci`. It follows
sgola's sandbox recipe: `SGOLA_SBT_RUNTIME_DIR` selects the runtime socket
root (default: UID-derived), and `SGOLA_SANDBOX_TMPDIR` selects temporary
storage outside the checkout. Mutable sbt global/Ivy state and the default
Zig global cache stay under `.toolchain/sandbox`, with the shared sbt boot
cache reused. An explicit `ZIG_GLOBAL_CACHE_DIR` is preserved. `JAVA_HOME` wins;
on macOS, Homebrew's OpenJDK is discovered when needed. Existing
`JAVA_TOOL_OPTIONS` and `SBT_OPTS` are preserved, including proxy agents.
Shell tests pass explicit temporary-file templates so they honor the selected
temp directory on BSD as well as GNU systems. The wrapper does not escape or
change sandbox policy, and command failures remain failures.

The compiler also requires its pinned classifier bundle. A cold toolchain
needs `just classifier-provision <prepared-checkout>` before sync completes;
alternatively set `SGOLA_CLASSIFIER_CHECKOUT` to that prepared input when
running `just sync`. No sibling checkout is selected implicitly. Every sync
verifies the installed bundle's manifest/checksums and requires frontend
restart to succeed before declaring the toolchain ready. Provisioning,
verification and restart failures are fatal, not warnings.

**Run gates in the foreground.** A verification run (`just ci`, a suite
rerun) is the thing a session exists to wait for — run it blocking, not
backgrounded, and never end a session while its gate is still running. A
session that stops before its gate reports has not finished its task.
Also: piping a gate through `tail` eats its exit code — check the status,
not the last lines of output.

### Building against a different sgola

A preset `$SGOLA_HOME` overrides the pin, so sgola can drive wata as a
proving consumer — real code against an in-development compiler:

```
SGOLA_HOME=/path/to/sgola just smoke
```

Nothing needs installing in wata first. Every script sources
`tools/sgo-env.sh`, which resolves the home, applies the Go pin, and builds
that home's `sgo` driver if it is absent.

### How the deps resolve

Two kinds of dependency, resolved two different ways.

**In-link Sgola libraries** (`json`, `wataclient` — the names in
`sgo.deps`) need **no module proxy and no populated module cache**. `sgo`
searches the declaring module's parent dir first, then the toolchain home
— so `wataclient` is found as a sibling in this repo and `json` as the
author module in the sgola tree, and both compile from those sources.

**Go module dependencies are ordinary Go dependencies.** External ones are
permitted and deliberately exercised (plan 0014's revised ruling — the
first is `rsc.io/qr`): a normal `require` plus a committed `go.sum` in the
`go-pkgs/` module that declares it, fetched through the module proxy like
any Go project. The offline-no-proxy build was a self-imposed invariant
and is **no longer absolute**; a cold build may reach the network.

Because `sgo.build`'s `godep` names a local directory, an upstream package
rides in through a local `go-pkgs/` module that requires it. The `go-pkgs/`
module's committed `go.sum` is authoritative: `sgo`'s go.mod stage
propagates each godep's direct requires and go.sum into the emitted app
module, and errors loudly on a require without a committed go.sum.

## How we work here

Non-trivial work gets a **plan doc** in `docs/plans/`, committed *before*
the code, and reviewed as a plan. The point is that the reasoning survives
the session it happened in.

- **Name**: `docs/plans/NNNN-short-slug.md`, NNNN monotonic.
- **Contents**: the problem, the decision and why, what changes
  (file-level), how it will be verified, and what is explicitly out of
  scope. Keep it short — a plan that needs 20 pages is two plans.
- **Status line** at the top: `proposed` / `accepted` / `done` /
  `abandoned`. Abandoned plans stay in the tree with a line saying why;
  that record is the point.
- Skip the plan doc only for genuinely mechanical work (a typo, a version
  bump). If you are unsure, it needs one.

Design docs in `docs/design/` describe **how a subproject is built today**,
not how it should be. When a change lands that invalidates one, update it
in the same commit.

**Finishing a logical task means committing it.** A plan carried out, or a
`TODO.jsonl` item that had no plan of its own, ends in a commit — code,
doc updates, and queue edits together — once its verification is green.
Don't leave finished work sitting in the working tree waiting to be asked
about; an uncommitted tree is work nobody else can see or bisect.

### Working with subagents

The main session is the **designer/reviewer**; implementation chunks go
to subagents. A brief points at the governing plan/design doc and the
oracle that judges the work (a conformance suite, an integ scenario, a
golden), states the acceptance checks, and demands a gotcha report back —
durable gotchas get folded into the design docs at review. **At most one
subagent works in a given checkout at a time**: agents in the same tree
share `.toolchain`, the emitted Go, and the ci gate, so two of them
poison each other's runs. Parallel agents are fine when each has its own
isolated worktree; keep the overall parallelism low enough to stay
clear of session limits while agents are mid-flight.

### Open work — `TODO.jsonl`

`TODO.jsonl` is an **ephemeral work queue**, one JSON object per line,
**top line = work next** — to pick the next task, read the top of the
queue. It holds only open items; it is not a record of anything. The
durable content lives in the docs.

```json
{"key":"FB-PNG-BLOCK","title":"one-line description","doc":"docs/design/wata-fb.md","inProgress":false}
```

- **`key`** — unique and greppable. The full body is tagged `` `[KEY]` ``
  in `doc`; grep it there rather than reading the whole doc.
- **`doc`** — a design doc, or a plan doc for work that has one.
- **`inProgress`** — true while someone is on it.
- **`blocked`** — optional: the `key` of the item this one waits on, or a
  short phrase for an external dependency. A blocked item stays in the
  queue (the dependency is the durable part) but is not up for grabs.

**Lifecycle.** Finishing an item, or deciding it is out of scope, means
**deleting its line** and reflecting the outcome in its `doc` — the fix
folded into the description of how the thing now works, or the decision
recorded with its reasoning. A line that just disappears has lost the only
thing worth keeping.

Writing style for all docs and comments: say what the code does and why.
No project-history vocabulary, no milestone tags, no references to how the
code got here — git holds that.

Scripts over ~10 lines are Python, not bash.

**Repeated tasks are code, and are treated as such.** A command you run
twice belongs in the `justfile` — named, documented in one line, and
reviewed like anything else here. `just` lists what this repo can do; a
command that lives only in someone's shell history is undiscoverable and
drifts silently. Recipes stay thin: the logic goes in `tools/`, the
justfile just gives it a name.

## Docs

| doc | what it covers |
|-----|----------------|
| [docs/design/wata-server.md](docs/design/wata-server.md) | homeserver: routing, store, sync, persistence |
| [docs/design/wataclient.md](docs/design/wataclient.md) | client core: sync engine, domain model, transport, audio |
| [docs/design/wataui.md](docs/design/wataui.md) | UI layer: the view algebra, the purity rule, the differ |
| [docs/design/wata-fb.md](docs/design/wata-fb.md) | device client: display, input, audio, cross-build, deploy |
| [docs/design/wata-tui.md](docs/design/wata-tui.md) | terminal client: the command REPL, the admin surface, its smoke |
| [docs/design/wata-mac.md](docs/design/wata-mac.md) | macOS client: the retained AppKit backend, the shared bodies, its smoke |
| [docs/design/wata-ios.md](docs/design/wata-ios.md) | iOS client: what UIKit changes vs wata-mac, the simulator gates |
| [docs/design/wata-watch.md](docs/design/wata-watch.md) | watch client: how Go reaches watchOS, WatchKit's entry point, the gestures, audio |
| [docs/design/bindgen.md](docs/design/bindgen.md) | Apple bindings: the generator, the allowlist, refusals, how they are verified |
| [docs/design/sgola-ffi.md](docs/design/sgola-ffi.md) | the FFI frontier: what Sgola reaches today, what is queued, what stays Go and why |
| [justfile](justfile) | every repeatable operation, one recipe each (`just` to list) |
| [TODO.jsonl](TODO.jsonl) | the open-work queue (protocol above) |
| [WATA-TODO.md](WATA-TODO.md) | known debt |
| [docs/plans/](docs/plans/) | plan docs, newest last |

Reference material from the original implementation. The docs are in-tree;
the code lives in git history — check out `27a2f75` to read it:

| ref | what it covers |
|-----|----------------|
| [docs/wata-matrix-spec.md](docs/wata-matrix-spec.md) | the Matrix C-S subset wata needs — the server requirements doc |
| [docs/family-model.md](docs/family-model.md) | the product model: contacts, family channel, trust boundary |
| [docs/planning/connectivity-iroh.md](docs/planning/connectivity-iroh.md) | the iroh transport decision + sidecar spike (`src/iroh-tunnel/` at `27a2f75`) |
| `test/integration/` at `27a2f75` | the jest conformance oracle the server was verified against (84/84 green before removal) |
| `src/fbclient/` at `27a2f75` | the Zig device client — the behavioral spec `wata-fb` was ported from |
