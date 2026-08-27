package macaudio

import "testing"

// The rule hardware taught us (plan 0066, amended by plan 0079), asserted
// where it can actually run: a joined PushToTalk app CONFIGURES its session in
// every state but never activates it — activation (setActive:, or an engine
// start outside an episode) is the framework's — and asks for an episode when
// it wants to play. The iOS side of this is ungateable on any machine without
// a phone, so the DECISION is pinned here and session_ios.go only obeys it.
func TestPolicyFor(t *testing.T) {
	for _, c := range []struct {
		name           string
		joined, episode bool
		want           sessionPolicy
	}{{
		// macOS, the simulator, the handset, or a phone that left the channel.
		name: "not joined: the session is the app's own",
		want: sessionPolicy{setCategory: true, setActive: true, startEngine: true},
	}, {
		// The state that had wata-ios silent: at launch (joined by channel
		// restoration) and again after every episode handed back. Configure —
		// the category is what routes the NEXT episode to the user's AirPods
		// (plan 0079) — but never activate, and a sound needs an episode.
		name:   "joined and idle: configure only, and a sound needs an episode",
		joined: true,
		want:   sessionPolicy{setCategory: true, needEpisode: true},
	}, {
		// The framework handed over an ACTIVATED session: run the engine on
		// it, re-assert the category (WWDC 10117), and activate nothing.
		name:    "episode live: run the engine, re-assert the category, never activate",
		joined:  true,
		episode: true,
		want:    sessionPolicy{setCategory: true, startEngine: true},
	}, {
		// Should not happen (an episode implies a join), and if it ever does
		// the handover is what to believe: a session we were handed is active.
		name:    "episode without a join: the handover wins",
		episode: true,
		want:    sessionPolicy{setCategory: true, startEngine: true},
	}} {
		t.Run(c.name, func(t *testing.T) {
			if got := policyFor(c.joined, c.episode); got != c.want {
				t.Errorf("policyFor(joined=%v, episode=%v) = %+v, want %+v",
					c.joined, c.episode, got, c.want)
			}
		})
	}
}

// setActive: is the call iOS refuses with 'ent?', and a start implicitly makes
// it. Neither may be reachable while a channel is joined; the CATEGORY, by
// contrast, must be settable in every state (plan 0079 — a session nobody
// configured routed every episode to the built-in speaker past the AirPods).
// Stated separately from the table because it is the whole point of the two
// plans and a future edit that breaks it should fail on a sentence, not on a
// struct literal.
func TestJoinedConfiguresButNeverActivates(t *testing.T) {
	for _, joined := range []bool{false, true} {
		for _, episode := range []bool{false, true} {
			if !policyFor(joined, episode).setCategory {
				t.Errorf("joined=%v episode=%v: setCategory must always be allowed — "+
					"configuration is the app's (WWDC 10117)", joined, episode)
			}
		}
	}
	for _, episode := range []bool{false, true} {
		if policyFor(true, episode).setActive {
			t.Errorf("joined (episode=%v): setActive must never be allowed", episode)
		}
	}
	if p := policyFor(true, false); p.startEngine {
		t.Error("joined and idle: the engine start is refused by iOS ('ent?'/'what'), " +
			"so it must not be attempted")
	}
}
