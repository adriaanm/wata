#!/usr/bin/env python3
"""The iOS failure-scenario suite (plan 0078): every non-happy path an adult
meets, run in the simulator and judged the way ios-smoke judges — the app's
printed lines and the paint probe — plus reading the sandbox stores back
(`simctl get_app_container … data`). What no touch can drive from outside
rides the injection seam (iosshell/harness.go): WATA_IOS_SCRIPT names a dumb
script of `key`/`cmd`/`sleep` lines, `cmd` pushing the SAME queue the
settings panel's controls push, so each scenario tests the pump's half of a
chrome command without synthesizing a touch.

    tools/ios-ui-tests.py               # every scenario, scoreboard
    tools/ios-ui-tests.py <scenario>    # one scenario

Scenarios (the plan's verification list):

    wrong-password    a refused login prints `rejected`, forgets the
                      secrets and lands on the painted setup screen
    mid-session-loss  the chrome label says `status: reconnecting…`, then
                      `status: offline` past the (shortened) ceiling
    ptt-target        a scripted `cmd ptt_target:<key>` persists to the
                      sandbox config.json, and a relaunch primes it
                      (`ptt: target primed`) — plan 0067's picker seam,
                      round-tripped; the relaunch's script resets it
    signout           a scripted `cmd signout` ends the session, forgets
                      the secrets (read back from secrets.json) and lands
                      on the setup screen — with no `rejected` line
    mic-fail          WATA_MAC_MIC_FAIL under the fake audio backend:
                      `mic: banner` exactly once across two scripted
                      record attempts (two `audio: record failed`)

Hermetic — one fresh wata-server per scenario on a random localhost port,
which also isolates the sandbox stores between scenarios (secrets are keyed
`<kind>:<user>@<homeserver>`, and the homeserver embeds the port). The
chrome's own pushes (that a tap emits the right string) are the panel's
half, outside this suite. Needs Xcode + an iOS simulator runtime; run by
`just ios-ui-tests`, not by ci (mac-ui-tests' posture)."""

import importlib.util
import json
import os
import pathlib
import random
import subprocess
import sys
import tempfile

HERE = pathlib.Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))
import simrun  # noqa: E402

spec = importlib.util.spec_from_file_location("iossmoke", HERE / "ios-smoke.py")
iossmoke = importlib.util.module_from_spec(spec)
spec.loader.exec_module(iossmoke)

REPO = HERE.parent
APP = iossmoke.APP
BUNDLE_ID = iossmoke.BUNDLE_ID
PASSWORD = iossmoke.PASSWORD

# shared per-run simulator state, set up once in main().
SC, UDID = None, None


# ---- scenario plumbing -------------------------------------------------------
class Scene:
    """one scenario's resources: a fresh server on a fresh port, a dir for
    logs and scripts. The fresh port is also the store isolation: the app's
    sandbox persists across launches, but every credential and secret is
    keyed by `user@http://127.0.0.1:<port>`."""

    def __init__(self, name, outdir, env, server_bin):
        self.name = name
        self.dir = os.path.join(outdir, name)
        os.makedirs(self.dir, exist_ok=True)
        self.port = random.randint(20000, 39999)
        self.base = f"http://127.0.0.1:{self.port}"
        iossmoke.PORT = self.port  # start_server/our_listener read these
        iossmoke.BASE = self.base
        self.sproc, self.slog = iossmoke.start_server(
            server_bin, os.path.join(self.dir, "server.log"), env)
        if self.sproc is None:
            raise RuntimeError(f"{name}: server never came up")

    def script(self, tag, text):
        """write a harness script and return its path (the simulator app
        reads host paths directly — same filesystem)."""
        p = os.path.join(self.dir, f"script-{tag}.txt")
        with open(p, "w") as f:
            f.write(text)
        return p

    def stop_server(self):
        if self.sproc is not None:
            iossmoke.stop_server(self.sproc, self.slog)
            self.sproc = None

    def close(self):
        self.stop_server()


def child_env(vars):
    """set the app's environment for the next launch: clear every previous
    SIMCTL_CHILD_WATA_* first, so a scenario's arms never leak into the
    next launch."""
    for k in list(os.environ):
        if k.startswith("SIMCTL_CHILD_WATA_"):
            del os.environ[k]
    for k, v in vars.items():
        os.environ["SIMCTL_CHILD_" + k] = v


def launch(expect, done_res, screenshot=None, on_match=(), timeout=120):
    return simrun.launch_expect_verdict(
        SC, UDID, APP, BUNDLE_ID, expect, done_res=done_res, timeout=timeout,
        screenshot=screenshot, on_match=on_match)


def container():
    """the app's data-container path (the sandbox the stores live in)."""
    out = subprocess.run(SC + ["get_app_container", UDID, BUNDLE_ID, "data"],
                         capture_output=True, text=True)
    if out.returncode != 0:
        raise RuntimeError("get_app_container failed: " + out.stderr)
    return out.stdout.strip()


def store_json(name):
    """a parsed store file from the sandbox, or None when absent/broken."""
    p = pathlib.Path(container()) / "Library" / "Application Support" / \
        "wata" / name
    try:
        return json.loads(p.read_text())
    except (OSError, ValueError):
        return None


def idx(lines, needle):
    """first line index containing needle, or -1 — for ordering assertions."""
    for i, l in enumerate(lines):
        if needle in l:
            return i
    return -1


def ordered(fails, lines, first, then):
    a, b = idx(lines, first), idx(lines, then)
    if a < 0 or b < 0 or a >= b:
        fails.append(f"expected {first!r} (line {a}) before {then!r} (line {b})")


def base_env(scene, password=PASSWORD, **extra):
    e = {"WATA_IOS_HS": scene.base, "WATA_IOS_USER": "alice",
         "WATA_IOS_PASS": password, "WATA_MAC_AUDIO": "fake"}
    e.update(extra)
    return e


# ---- the scenarios -----------------------------------------------------------
def sc_wrong_password(scene):
    fails = []
    child_env(base_env(scene, password="not-the-password"))
    # a login that SUCCEEDS is a verdict too — end early rather than sit out
    # the watchdog on a broken premise.
    lines, _, missing = launch(
        ["login failed", "rejected", "screen setup", r"paint setup lit=[1-9]"],
        (r"paint setup lit=", r"ready @"),
        screenshot=pathlib.Path(scene.dir) / "screen.png")
    fails += ["MISSING " + m for m in missing]
    ordered(fails, lines, "rejected", "screen setup")
    # the refused identity's secrets are forgotten before the setup screen.
    secrets = store_json("secrets.json")
    if secrets is not None:
        for kind in ("token", "password"):
            if f"{kind}:alice@{scene.base}" in secrets:
                fails.append(f"the {kind} survived the rejected arc")
    return fails


def sc_mid_session_loss(scene):
    fails = []
    child_env(base_env(scene, WATA_IOS_OFFLINE_MS="4000"))
    lines, _, missing = launch(
        ["ready @alice:localhost", r"status: reconnecting…", r"status: offline"],
        (r"status: offline", "login failed", "rejected"),
        on_match=[(r"paint contacts lit=", scene.stop_server)])
    fails += ["MISSING " + m for m in missing]
    ordered(fails, lines, "status: reconnecting…", "status: offline")
    # loss is chrome's to announce — the stage must not fall back to setup.
    if idx(lines, "screen setup") >= 0:
        fails.append("mid-session loss fell back to the setup screen")
    return fails


def sc_ptt_target(scene):
    fails = []
    key = "@bob:localhost"  # a DM-without-a-room's picker key (contact id)
    child_env(base_env(scene, WATA_IOS_SCRIPT=scene.script(
        "set", f"sleep 5000\ncmd ptt_target:{key}\n")))
    lines, _, missing = launch(
        ["ready @alice:localhost", f'ptt: target "{key}"'],
        (f'ptt: target "{key}"', "login failed", "rejected"))
    fails += ["MISSING " + m for m in missing]
    cfg = store_json("config.json")
    got = None if cfg is None else cfg.get("ptt_target")
    if got != key:
        fails.append(f"config.json ptt_target={got!r}, wanted {key!r}")
    # the relaunch primes the stored target (loadPttTarget), then its script
    # resets it to the default — which both re-proves the drain on a second
    # launch and leaves the shared sandbox clean for the other gates.
    child_env(base_env(scene, WATA_IOS_SCRIPT=scene.script(
        "reset", "sleep 5000\ncmd ptt_target:\n")))
    lines, _, missing = launch(
        [f'ptt: target primed "{key}"', "ready @alice:localhost",
         r'ptt: target ""'],
        (r'ptt: target ""', "login failed", "rejected"))
    fails += ["relaunch MISSING " + m for m in missing]
    cfg = store_json("config.json")
    got = None if cfg is None else cfg.get("ptt_target")
    if got != "":
        fails.append(f"after the reset, config.json ptt_target={got!r}")
    return fails


def sc_signout(scene):
    fails = []
    child_env(base_env(scene, WATA_IOS_SCRIPT=scene.script(
        "signout", "sleep 5000\ncmd signout\n")))
    lines, _, missing = launch(
        ["ready @alice:localhost", "signout", "screen setup",
         r"paint setup lit=[1-9]"],
        (r"paint setup lit=", "login failed"))
    fails += ["MISSING " + m for m in missing]
    ordered(fails, lines, "signout", "screen setup")
    if idx(lines, "rejected") >= 0:
        fails.append("a user signout printed `rejected`")
    # the secrets are gone: the launch stored a password and the session a
    # token (both keyed by this scenario's fresh port), and the signout runs
    # the same forget the rejected arc runs.
    secrets = store_json("secrets.json")
    if secrets is None:
        fails.append("no readable secrets.json after the run")
    else:
        for kind in ("token", "password"):
            if f"{kind}:alice@{scene.base}" in secrets:
                fails.append(f"the {kind} survived the signout")
    return fails


def sc_mic_fail(scene):
    fails = []
    # two scripted record attempts on the PTT key (ioskeys.scala: code 7,
    # phase 1 press / 0 release); the injected keys bypass the alert the
    # first failure presents, which no touch could.
    child_env(base_env(scene, WATA_MAC_MIC_FAIL="1", WATA_IOS_SCRIPT=scene.script(
        "mic", "sleep 8000\nkey 7 1\nsleep 700\nkey 7 0\nsleep 1500\n"
               "key 7 1\nsleep 700\nkey 7 0\nsleep 1000\n")))
    lines, _, missing = launch(
        ["ready @alice:localhost", "mic: banner", "harness: done"],
        ("harness: done", "login failed", "rejected"))
    fails += ["MISSING " + m for m in missing]
    banners = sum(1 for l in lines if "mic: banner" in l)
    if banners != 1:
        fails.append(f"`mic: banner` printed {banners} times, wanted once per run")
    failed = sum(1 for l in lines if "audio: record failed" in l)
    if failed < 2:
        fails.append(f"only {failed} `audio: record failed` — the second "
                     "attempt never recorded a failure")
    return fails


SCENARIOS = [
    ("wrong-password", sc_wrong_password),
    ("mid-session-loss", sc_mid_session_loss),
    ("ptt-target", sc_ptt_target),
    ("signout", sc_signout),
    ("mic-fail", sc_mic_fail),
]


def main():
    global SC, UDID
    if sys.platform != "darwin":
        sys.exit("ios-ui-tests: macOS only")
    only = sys.argv[1] if len(sys.argv) > 1 else None
    table = [r for r in SCENARIOS if only is None or r[0] == only]
    if not table:
        sys.exit(f"ios-ui-tests: no scenario named {only!r} "
                 f"(have: {', '.join(n for n, _ in SCENARIOS)})")

    sgo, server_bin, tui_bin, env = iossmoke.build_env()
    r = subprocess.run([sgo, "build"], cwd=REPO / "wata-server", env=env)
    if r.returncode != 0:
        sys.exit("ios-ui-tests: wata-server build failed")
    r = subprocess.run([str(HERE / "ios-interptest.py"),
                        "--only", "build", "--only", "bundle"])
    if r.returncode != 0:
        sys.exit("ios-ui-tests: wata-ios build/bundle failed")

    SC = simrun.simctl()
    UDID = simrun.ensure_device(SC)
    outdir = tempfile.mkdtemp(prefix="ios-ui-tests-")
    rows, failed = [], 0
    try:
        for name, fn in table:
            scene = Scene(name, outdir, env, server_bin)
            try:
                fails = fn(scene)
            except Exception as e:  # a wedged scenario is a failure, not an abort
                fails = [f"exception: {e}"]
            finally:
                scene.close()
            rows.append((name, fails))
            failed += bool(fails)
            mark = "PASS" if not fails else "FAIL"
            print(f"{mark} {name}", flush=True)
            for f in fails:
                print(f"      {f}")
    finally:
        simrun.shutdown(SC, UDID)
    print(f"\nios-ui-tests: {len(rows) - failed}/{len(rows)} scenarios green"
          f" (logs: {outdir})")
    sys.exit(1 if failed else 0)


if __name__ == "__main__":
    main()
