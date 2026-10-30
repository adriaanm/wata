#!/usr/bin/env bash
# The live client-server oracle: run the scenarios in
# wata-fb/src/main/scala/integ.scala against a FRESH wata-server per scenario.
# The server keeps its state in memory and accumulates it across a run, so a
# per-scenario server is what keeps the assertions independent.
#
#   tools/wataclient-integ.sh              # all scenarios, scoreboard
#   tools/wataclient-integ.sh <scenario>   # one scenario
#
# The client driver runs as a `-race` BINARY (built from wata-fb's emitted
# sources) — every scenario exercises the sync loop + action loop + driver
# concurrently, so the whole oracle doubles as a -race gate. Any "DATA RACE" in
# client or server output fails the run.
set -uo pipefail
cd "$(dirname "$0")/.."
WATA="$(pwd)"
# A RANDOM port per run (INTEG_PORT overrides): a fixed port collides with a
# sibling checkout running this same harness — its per-scenario server bounces
# turn into mid-scenario connection errors here (sync backoff, wait expiry),
# failing a different scenario each time.
PORT="${INTEG_PORT:-$(( 20000 + (RANDOM % 20000) ))}"
BASE="http://127.0.0.1:$PORT"
ONLY="${1:-}"

SCENARIOS=(login-syncing both-sync voice-to-bob receipt-accepted receipt-roundtrip
           multiturn-order redaction download-bytes family-room session-resume
           dm-idempotent dm-stock-create backfill-paged backfill-cap
           offline-retry auth-rejected admin-rename outbox-restart client-handle
           group-room family-no-leave wifi-cmd receipt-both-played)

# A misspelled filter must not become a green run with zero scenarios.
if [ "$#" -gt 1 ]; then
  echo "usage: wataclient-integ.sh [scenario]" >&2
  exit 2
fi
if [ -n "$ONLY" ]; then
  known=0
  for s in "${SCENARIOS[@]}"; do [ "$s" = "$ONLY" ] && known=1; done
  if [ "$known" -eq 0 ]; then
    echo "integ: unknown scenario '$ONLY'" >&2
    exit 2
  fi
fi
. "$WATA/tools/sgo-env.sh"  # validate arguments before building any toolchain

# ---- build -------------------------------------------------------------------
( cd "$WATA/wata-server" && "$SGO" build ) >/dev/null || { echo "integ: wata-server build failed"; exit 1; }
( cd "$WATA/wata-fb" && "$SGO" build ) >/dev/null || { echo "integ: wata-fb build failed"; exit 1; }
. "$WATA/tools/emitdir.sh"                        # emit paths from the module markers
FB_EMIT="$(emitdir wata-fb)"; WATA_EMIT="$(emitdir wata-server)"
echo "integ: building -race client binary…"
( cd "$FB_EMIT" && go build -race -o wata-fb_race . ) || { echo "integ: go build -race failed"; exit 1; }
CLIENT="$FB_EMIT/wata-fb_race"
SERVER="$WATA_EMIT/$(binname wata-server)"

TMP=$(mktemp -d "${TMPDIR:-/tmp}/wataclient-integ.XXXXXX")
# The wifi-cmd scenario's fake device seam (plans 0020/0031): the client's
# WifiCmd runs these instead of wpa_cli / the alpine wifi-join helper, and the
# fake helper records what reached it (ssid via argv, PSK via stdin) for the
# scenario to assert. Inert for every other scenario — nothing else reads them.
export WATA_WIFI_CLI="$WATA/tools/integ-wifi-cli.py"
export WATA_WIFI_JOIN="$WATA/tools/integ-wifi-join.py"
export WATA_WIFI_CAPTURE="$TMP/wifi-capture.json"
# Plan 0031's truthfulness knobs, harness-sized: the canned scan_results never
# move so the settle poll must not wait; the fake association state (written
# by the fake helper for HomeNet only, read by the fake cli's `status`) drives
# both join verdicts with a short probe window; the invocation log is how the
# scenario sees wifi_off's disable and the auto-restore firing (300ms here).
export WATA_WIFI_SETTLE_MS=0
export WATA_WIFI_ASSOC_MS=1500
export WATA_WIFI_RESTORE_MS=300
export WATA_WIFI_STATE="$TMP/wifi-state.txt"
export WATA_WIFI_CLI_LOG="$TMP/wifi-cli.log"
SRV_PID=""
cleanup() { [ -n "$SRV_PID" ] && kill "$SRV_PID" 2>/dev/null || true; }
trap cleanup EXIT

start_server() { # $1 = scenario (log name)
  "$SERVER" ":$PORT" >"$TMP/server-$1.log" 2>&1 &
  SRV_PID=$!
  for _ in $(seq 1 100); do
    # OUR process must be THE LISTENER: a server that lost the bind race exits
    # zero (the subset has no os.Exit facade), and a bare curl probe would
    # happily accept a FOREIGN process squatting on the port — including one
    # that answers before our server has even attempted its bind.
    if ! kill -0 "$SRV_PID" 2>/dev/null; then
      echo "integ: server exited before becoming ready for $1 (port :$PORT taken?)"
      cat "$TMP/server-$1.log"; SRV_PID=""; return 1
    fi
    if lsof -ti "tcp:$PORT" -sTCP:LISTEN 2>/dev/null | grep -qx "$SRV_PID"; then
      curl -s -o /dev/null "$BASE/_matrix/client/versions" 2>/dev/null && return 0
    fi
    sleep 0.1
  done
  echo "integ: server never became ready for $1"; cat "$TMP/server-$1.log"; return 1
}

stop_server() {
  [ -n "$SRV_PID" ] && kill "$SRV_PID" 2>/dev/null || true
  wait "$SRV_PID" 2>/dev/null || true
  SRV_PID=""
}

pass=0; fail=0; declare -a ROWS=()
for s in "${SCENARIOS[@]}"; do
  [ -n "$ONLY" ] && [ "$s" != "$ONLY" ] && continue
  start_server "$s" || { ROWS+=("FAIL  $s (server)"); fail=$((fail+1)); continue; }
  t0=$(date +%s)
  out="$("$CLIENT" integ "$s" "$BASE" 2>&1)"
  rc_line=$(printf '%s\n' "$out" | grep -c "INTEG PASS $s" || true)
  t1=$(date +%s)
  stop_server
  race=0
  printf '%s' "$out" | grep -q "DATA RACE" && race=1
  grep -q "DATA RACE" "$TMP/server-$s.log" && race=1
  if [ "$rc_line" -ge 1 ] && [ "$race" -eq 0 ]; then
    ROWS+=("ok    $s (${t0:+$((t1-t0))}s)"); pass=$((pass+1))
  else
    [ "$race" -eq 1 ] && ROWS+=("FAIL  $s (DATA RACE)") || ROWS+=("FAIL  $s")
    fail=$((fail+1))
    echo "---- $s output ----"; printf '%s\n' "$out" | tail -20
  fi
done

echo
echo "==== wataclient live oracle (fresh wata-server per scenario, -race client) ===="
for r in "${ROWS[@]}"; do echo "  $r"; done
echo "  $pass passed, $fail failed"
[ "$fail" -eq 0 ] || exit 1
echo "integ: ALL GREEN"
