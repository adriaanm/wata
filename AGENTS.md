# Agent instructions

Read [CLAUDE.md](CLAUDE.md) for the project's operating rules, layout,
verification gates, and cross-repo ticket protocol.

## Local skills

Read the applicable skill completely before starting work. These skills are
available under `.skills/`; do not assume the harness discovers them
without this explicit reference.

| Skill | Read when |
| --- | --- |
| [sgola](.skills/sgola/SKILL.md) | Working on Wata's Sgola sources, toolchain setup or repins, module dependencies, compiler diagnostics, publishing, or IDE setup. This is consumer guidance, not authorization to develop the compiler. |
| [sgola-ios](.skills/sgola-ios/SKILL.md) | Working on the iOS client, UIKit/Apple bindings, native lifecycle and threading, simulator/device builds, signing, audio, or PushToTalk. Read the general `sgola` skill first. |

Keep these distinctions explicit:

- Verify the actual compiler SHA and any `SGOLA_HOME` override before
  diagnosing a language limitation. A cached remote ref is not proof of the
  latest upstream revision, and changing the pin is not a verified repin.
- Use Wata's existing pin/sync/build recipes and `tools/sgo`. Rebuild all
  required toolchain artifacts, including the classifier bundle, and run the
  relevant gates before claiming compatibility.
- Keep application behavior in Sgola when the native binding surface supports
  it. Existing application-specific Go shells describe the current code, not
  a requirement for new screens. Architectural migrations still require the
  project's plan/review process.
- Preserve UIKit main-thread confinement and native object lifetimes. Grow
  generated bindings through the allowlist/generator, not hand edits to
  emitted Go.
- Distinguish simulator evidence, device cross-builds, and actual hardware
  verification; in particular, simulator gates do not exercise PushToTalk.
- Follow the compiler inbox/reporting procedure for confirmed defects. Keep
  per-machine paths and identity out of committed files; use the project's
  environment/configuration seams instead of copying local skill examples.
