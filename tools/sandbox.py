#!/usr/bin/env python3
"""Run a command with sandbox-writable build caches and the real JDK on PATH.

Follows sgola's `just sandbox` environment without changing sandbox policy.
JAVA_TOOL_OPTIONS is preserved: the harness may use it for proxy instrumentation.
"""

import os
from pathlib import Path
import shlex
import shutil
import subprocess
import sys


ROOT = Path(__file__).resolve().parent.parent


def build_env(root, source=None):
    env = dict(os.environ if source is None else source)
    java_home = env.get("JAVA_HOME")
    if not java_home and sys.platform == "darwin":
        brew = shutil.which("brew", path=env.get("PATH", os.defpath))
        if brew:
            result = subprocess.run(
                [brew, "--prefix", "openjdk"], env=env,
                capture_output=True, text=True, check=False,
            )
            if result.returncode == 0 and result.stdout.strip():
                candidate = Path(result.stdout.strip()) / "libexec/openjdk.jdk/Contents/Home"
                if (candidate / "bin/java").is_file():
                    java_home = str(candidate)
    if java_home:
        env["JAVA_HOME"] = java_home
        env["PATH"] = str(Path(java_home) / "bin") + os.pathsep + env.get("PATH", os.defpath)

    # sbt's boot socket follows XDG_RUNTIME_DIR, not sbt.global.base. Keep
    # staged consumer modules outside the checkout so sgola sees consumers.
    runtime = Path(env.get("SGOLA_SBT_RUNTIME_DIR", f"/tmp/sgo-{os.getuid()}"))
    tmp = Path(env.get("SGOLA_SANDBOX_TMPDIR", str(runtime / "tmp")))
    state = root / ".toolchain/sandbox"
    runtime.mkdir(parents=True, exist_ok=True, mode=0o700)
    for directory in (tmp, state / "sbt", state / "ivy", state / "zig"):
        directory.mkdir(parents=True, exist_ok=True)
    # Cross-cgo must not depend on write access to the host's Zig cache.
    env.setdefault("ZIG_GLOBAL_CACHE_DIR", str(state / "zig"))
    env["XDG_RUNTIME_DIR"] = str(runtime)
    env["TMPDIR"] = str(tmp)
    options = [
        f"-Djava.io.tmpdir={tmp}",
        f"-Dsbt.global.base={state / 'sbt'}",
        f"-Dsbt.boot.directory={Path.home() / '.sbt/boot'}",
        f"-Dsbt.ivy.home={state / 'ivy'}",
        "-Dsbt.server.autostart=false",
    ]
    env["SBT_OPTS"] = (env.get("SBT_OPTS", "") + " " + shlex.join(options)).strip()
    return env


def main(args):
    if not args:
        print("usage: just sandbox COMMAND [ARG ...]", file=sys.stderr)
        return 2
    env = build_env(ROOT)
    os.chdir(ROOT)
    # exec preserves the actual child verdict, including failing gates.
    os.execvpe(args[0], args, env)


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
