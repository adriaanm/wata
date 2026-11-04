#!/usr/bin/env python3
"""`just ios-interptest` — the native phone hierarchy/action gate: `wata-ios interptest`
run in the simulator.

Builds wata-ios twice — the pinned `sgo` emits (and native-builds) the app,
then a plain `go build` of the EMITTED module for the simulator
(tools/iosenv.py, the same two-step fb-deploy uses for its iroh build) —
bundles it by hand and runs it on the shared simulator device
(tools/simrun.py) with argv `interptest`. The verdict is the app's own
printed line, the `wata-mac interptest` discipline: `interptest: PASS`
present and no FAIL lines, or this exits non-zero.

Console capture is lossy (cold-runtime first launch, pty attach racing a
fast app) — simrun.launch_expect_verdict retries a run whose output never
reached a done marker; see its docstring.

Stages (each runnable alone with --only): build, bundle, run.
Needs Xcode + an iOS simulator runtime; not in ci.
"""

import argparse
import os
import pathlib
import re
import subprocess
import sys
import time

HERE = pathlib.Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))
import iosenv  # noqa: E402
import simrun  # noqa: E402

REPO = HERE.parent
MODULE = REPO / "wata-ios"
EMIT = MODULE / ".sgo" / "wata-ios"  # <module>/.sgo/<emitname>, sgo.build's
BIN = "wata-ios-sim"
APP = EMIT / "WataIos.app"
BUNDLE_ID = "net.wa-ta.ios"

PASS_RE = r"^interptest: PASS$"
DONE_RES = (r"interptest: (PASS|FAIL)",)

STAGES = ["build", "bundle", "run"]


def stage_build():
    # sgo emits the Go module (and native-builds it — the type gate) ...
    simrun.run([str(REPO / "tools" / "sgo"), "build"], cwd=MODULE)
    # ... then the emitted module cross-builds for the simulator.
    env = iosenv.go_env("iphonesimulator")
    t0 = time.time()
    simrun.run(["go", "build", "-ldflags=-w", "-o", str(EMIT / BIN), "."],
               cwd=EMIT, env=env)
    print(f"ios-interptest: built {BIN} {(EMIT / BIN).stat().st_size} bytes, "
          f"{time.time() - t0:.1f}s")


def stage_bundle():
    if not (EMIT / BIN).exists():
        sys.exit("ios-interptest: no binary — run the build stage")
    simrun.bundle(APP, EMIT / BIN, BUNDLE_ID)
    print(f"ios-interptest: bundled {APP}")


def stage_run():
    if not APP.exists():
        sys.exit("ios-interptest: no .app — run the bundle stage")
    os.environ["SIMCTL_CHILD_WATA_MAC_AUDIO"] = "fake"
    sc = simrun.simctl()
    udid = simrun.ensure_device(sc)
    simrun.run(sc + ["bootstatus", udid, "-b"])
    original_size = subprocess.check_output(sc + ["ui", udid, "content_size"], text=True).strip()
    heights = []
    thread_heights = []
    try:
        for size in ("large", "accessibility-extra-extra-extra-large"):
            simrun.run(sc + ["ui", udid, "content_size", size])
            lines, elapsed, missing = simrun.launch_expect_verdict(
                sc, udid, APP, BUNDLE_ID, [PASS_RE], done_res=DONE_RES,
                timeout=90, args=["interptest"],
                screenshot=EMIT / f"native-thread-{size}.png")
            print(f"ios-interptest: {size} launch-to-verdict {elapsed:.2f}s")
            fails = [line for line in lines if line.startswith("interptest: FAIL")]
            if missing or fails:
                for failure in fails + missing:
                    print("ios-interptest: " + failure, file=sys.stderr)
                sys.exit(1)
            matches = re.findall(r"native contacts rows=2 content-height=([0-9.]+)", "\n".join(lines))
            if not matches:
                sys.exit("ios-interptest: native contacts did not report their measured extent")
            heights.append(float(matches[-1]))
            matches = re.findall(r"native thread rows=4 content-height=([0-9.]+)", "\n".join(lines))
            if not matches:
                sys.exit("ios-interptest: native thread did not report its measured extent")
            thread_heights.append(float(matches[-1]))
        if heights[1] <= heights[0]:
            sys.exit(f"ios-interptest: Dynamic Type did not grow native content: {heights}")
        if thread_heights[1] <= thread_heights[0]:
            sys.exit(f"ios-interptest: Dynamic Type did not grow thread content: {thread_heights}")
        print(f"ios-interptest: PASS — native chrome, contacts, conversation, actions and Dynamic Type ({heights}, {thread_heights})")
    finally:
        if original_size not in ("unknown", "unsupported"):
            simrun.run(sc + ["ui", udid, "content_size", original_size])
        simrun.shutdown(sc, udid)


def main():
    ap = argparse.ArgumentParser(description=__doc__,
                                 formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--only", choices=STAGES, action="append",
                    help="run just these stages (default: all, in order)")
    args = ap.parse_args()
    for s in (args.only or STAGES):
        globals()["stage_" + s]()


if __name__ == "__main__":
    main()
