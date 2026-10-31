#!/usr/bin/env bash
# The wataclient library gate — ten checks over the portable client core.
#
#   1. PORTABILITY TRIPWIRE: wataclient sources must have ZERO `go.*`
#      references. The core is portable by construction: it reaches hardware,
#      the network, and the clock only through the HttpDo/Clock
#      capability traits its consumer implements.
#   2. SYNC-ENGINE UNIT ORACLE: `wata-fb synctest` runs the 19 sync-engine
#      scenarios; byte-diffed against tools/wataclient-sync.expected.txt.
#   3. SYNC-ENGINE FIXTURE ORACLE: `wata-fb syncfix` replays the checked-in
#      /sync fixtures (captured from a live wata-server by
#      tools/wataclient-fixtures.sh) and byte-diffs the emitted events, state,
#      and snapshot against tools/wataclient-fixtures.expected.txt.
#   4. OGG/CRC BYTE ORACLE: `wata-fb oggtest` runs OggOracle.report() — CRC-32
#      golden vectors, an Ogg write/read round trip over a multi-segment frame,
#      Byte narrowing/widening, BytesBuilder.freeze semantics. Byte-diffed
#      against tools/wataclient-ogg.expected.txt.
#   5. ARRIVAL-NOTIFICATION ORACLE: `wata-fb notifytest` runs
#      NotifyOracle.report() — the edge both clients notify on (a
#      conversation's unplayed count rising), who the arrival names, and the
#      badge count. Byte-diffed against tools/wataclient-notify.expected.txt.
#   6. FOREIGN-CONTAINER FIXTURE: `wata-fb oggforeign` runs the portable Ogg
#      reader over a pinned container written by someone else
#      (go-pkgs/audio/testdata/tui-foreign.ogg — 60ms@16kHz packets, foreign
#      serial, audio carried in the EOS page), so the reader is held to more
#      than the writer's own conventions. Byte-diffed against
#      tools/wataclient-foreign.expected.txt. The decode half of the same
#      class is go-pkgs/audio's linux/arm Go test over the same bytes.
#      The fixture's generator (tools/tui-encode.mts, needed the retired TS
#      tree) lives in git history at 27a2f75; the pinned bytes are the oracle.
#
#   7. PENDING-ONE-SHOT ORACLE: `wata-fb oneshottest` runs OneshotTest.run()
#      against a parked client (plan 0046) — a full action queue keeps a
#      refused delete/favorite pending, coalesces a repeat, and the frame tick
#      re-offers until the queue takes each exactly once, in order. Byte-diffed
#      against tools/wataclient-oneshot.expected.txt.
#
#   8. TXN-SEED ORACLE: `wata-fb txntest` runs TxnTest.run() (plan 0048) —
#      client construction seeds the txn counter from the clock and only moves
#      it forward, so a restart can never replay a txn id the server would
#      dedup into an old event. Byte-diffed against
#      tools/wataclient-txn.expected.txt.
#
#   9. WOKEN-PLAYBACK QUEUE ORACLE: `wata-fb playqtest` runs
#      PlayQOracle.report() (plan 0065 tier 3) — a burst of pushes drains in
#      arrival order on one audio episode, a message's window counts only its
#      own waiting (so four messages whose playback outlasts the window all
#      play), a failed playback is never counted as played, and the
#      no-progress cap ends a wedged burst. Byte-diffed against
#      tools/wataclient-playq.expected.txt. wata-ios's PushToTalk receive half
#      is the only consumer today and cannot be gated on a machine with no
#      phone; the scheduling it got wrong on hardware is pure, and is gated
#      here.
#
#  10. PRESENTATION ORACLE: `wata-fb presenttest` pins shared card and row
#      facts over snapshot fixtures: names/keys, roster colours, outbox counts,
#      delivery, collapsed/exact/scrub stamps and playback/favourite state.
#      Initial expectations were compared field-by-field with the independent
#      pre-extraction framebuffer builders (plan 0082).
#
#   tools/wataclient-tests.sh
set -uo pipefail
cd "$(dirname "$0")/.."
WATA="$(pwd)"
. "$WATA/tools/sgo-env.sh"                        # SGOLA_HOME, GOTOOLCHAIN, SGO
. "$WATA/tools/emitdir.sh"                        # emit paths from the module markers
SRC="$WATA/wataclient/src/main/scala"

# Use a real file: BSD diff reopens stdin/process substitutions through
# /dev/fd, which is not available in every sandbox. Check producer exit too.
ACTUAL="$(mktemp "${TMPDIR:-/tmp}/wataclient-actual.XXXXXX")" || exit 1
trap 'rm -f "$ACTUAL"' EXIT
oracle_matches() {
  local expected=$1; shift
  "$@" >"$ACTUAL" || return 1
  diff "$ACTUAL" "$expected"
}

echo "== wataclient-tests: 1/10 portability tripwire (zero go.* in $SRC) =="
# match a `go.` qualifier that is NOT part of `sgo.` (word-boundary before `go`).
HITS=$(grep -rnE '(^|[^A-Za-z0-9_])go\.' "$SRC" || true)
if [ -n "$HITS" ]; then
  echo "TRIPWIRE FAIL: wataclient references the go.* facade (must be portable):"
  echo "$HITS"
  exit 1
fi
echo "   ok — no go.* references"

echo "== wataclient-tests: 2/10 sync-engine unit oracle (wata-fb synctest) =="
# The driver is wata-fb itself (it links core+json+wataclient). Hash-gated
# build, so usually a no-op.
( cd "$WATA/wata-fb" && "$SGO" build ) >/dev/null || { echo "wataclient-tests FAIL: wata-fb build"; exit 1; }
FB="$(emitdir wata-fb)/$(binname wata-fb)"
if ! oracle_matches tools/wataclient-sync.expected.txt "$FB" synctest; then
  echo "wataclient-tests FAIL: sync-engine unit oracle diverged from expected"
  exit 1
fi
echo "   ok — 19 sync-engine scenarios byte-match the pinned expectations"

echo "== wataclient-tests: 3/10 sync-engine fixture oracle (wata-fb syncfix) =="
# FIX stays repo-RELATIVE: the fixture paths echo into the oracle transcript
# (the pinned expectation), so the spelling is part of the byte contract.
FIX="wataclient/test-fixtures"
for f in alice__01-initial alice__02-incr alice__03-incr bob__01-initial; do
  [ -f "$FIX/$f.json" ] || { echo "wataclient-tests FAIL: missing fixture $FIX/$f.json"; exit 1; }
done
if ! oracle_matches tools/wataclient-fixtures.expected.txt "$FB" syncfix \
    "@alice:localhost=$FIX/alice__01-initial.json" \
    "@alice:localhost=$FIX/alice__02-incr.json" \
    "@alice:localhost=$FIX/alice__03-incr.json" \
    "@bob:localhost=$FIX/bob__01-initial.json"; then
  echo "wataclient-tests FAIL: fixture oracle diverged from expected"
  exit 1
fi
echo "   ok — live-server fixtures replay to the pinned events/state/snapshot"

echo "== wataclient-tests: 4/10 Ogg/CRC byte oracle (wata-fb oggtest) =="
if ! oracle_matches tools/wataclient-ogg.expected.txt "$FB" oggtest; then
  echo "wataclient-tests FAIL: Ogg oracle diverged from the pinned expected"
  exit 1
fi
echo "   ok — OggOracle.report() byte-matches the pinned expected"

echo "== wataclient-tests: 5/10 arrival-notification oracle (wata-fb notifytest) =="
if ! oracle_matches tools/wataclient-notify.expected.txt "$FB" notifytest; then
  echo "wataclient-tests FAIL: notify oracle diverged from the pinned expected"
  exit 1
fi
echo "   ok — NotifyOracle.report() byte-matches the pinned expected"

echo "== wataclient-tests: 6/10 foreign-container fixture (wata-fb oggforeign) =="
FOREIGN="$WATA/go-pkgs/audio/testdata/tui-foreign.ogg"
[ -f "$FOREIGN" ] || { echo "wataclient-tests FAIL: missing pinned fixture $FOREIGN"; exit 1; }
if ! oracle_matches tools/wataclient-foreign.expected.txt "$FB" oggforeign "$FOREIGN"; then
  echo "wataclient-tests FAIL: foreign-container report diverged from the pinned expected"
  exit 1
fi
echo "   ok — foreign fixture parses to the pinned packets/granule/EOS shape"

echo "== wataclient-tests: 7/10 pending-one-shot oracle (wata-fb oneshottest) =="
if ! oracle_matches tools/wataclient-oneshot.expected.txt "$FB" oneshottest; then
  echo "wataclient-tests FAIL: one-shot oracle diverged from the pinned expected"
  exit 1
fi
echo "   ok — refused delete/favorite retried to exactly-once, in-order delivery"

echo "== wataclient-tests: 8/10 txn-seed oracle (wata-fb txntest) =="
if ! oracle_matches tools/wataclient-txn.expected.txt "$FB" txntest; then
  echo "wataclient-tests FAIL: txn-seed oracle diverged from the pinned expected"
  exit 1
fi
echo "   ok — clock-seeded, monotonic txn ids across reconstruction"

echo "== wataclient-tests: 9/10 woken-playback queue oracle (wata-fb playqtest) =="
if ! oracle_matches tools/wataclient-playq.expected.txt "$FB" playqtest; then
  echo "wataclient-tests FAIL: playq oracle diverged from the pinned expected"
  exit 1
fi
echo "   ok — a burst of four drains in order; only the head ages; no false 'played'"

echo "== wataclient-tests: 10/10 shared presentation oracle (wata-fb presenttest) =="
if ! oracle_matches tools/wataclient-present.expected.txt "$FB" presenttest; then
  echo "wataclient-tests FAIL: presentation facts diverged from the pinned expected"
  exit 1
fi
echo "   ok — shared card/row facts match the pinned snapshot contract"

echo "wataclient-tests: PASS (tripwire + sync unit/fixture + ogg + notify + foreign-container + one-shot + txn-seed + playq + presentation oracles)"
