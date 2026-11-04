package macaudio

import (
	"errors"
	"testing"
	"time"
)

type playResult struct {
	frames int
	err    error
}

func startTestPlayback(t *testing.T, milliseconds int) (PlaybackState, <-chan playResult) {
	t.Helper()
	result := make(chan playResult, 1)
	go func() {
		n, err := PlayMessageTagged(Tone(440, SampleRate*milliseconds/1000), 0, "fixture-token")
		result <- playResult{n, err}
	}()
	state := awaitPlayback(t, func(s PlaybackState) bool { return s.Active })
	t.Cleanup(func() {
		s := PlaybackSnapshot()
		if s.Active {
			StopPlayback(s.Generation)
		}
	})
	return state, result
}

func awaitPlayback(t *testing.T, predicate func(PlaybackState) bool) PlaybackState {
	t.Helper()
	deadline := time.Now().Add(2 * time.Second)
	for time.Now().Before(deadline) {
		state := PlaybackSnapshot()
		if predicate(state) {
			return state
		}
		time.Sleep(5 * time.Millisecond)
	}
	t.Fatalf("playback state did not arrive: %+v", PlaybackSnapshot())
	return PlaybackState{}
}

func TestPlaybackPauseResumeKeepsItsPositionAndCompletion(t *testing.T) {
	state, done := startTestPlayback(t, 240)
	awaitPlayback(t, func(s PlaybackState) bool { return s.PositionMs >= 40 })
	if !SetPlaybackPaused(state.Generation, true) {
		t.Fatal("pause refused")
	}
	paused := awaitPlayback(t, func(s PlaybackState) bool { return s.Paused })
	if paused.Token != "fixture-token" {
		t.Fatalf("playback lost its token: %+v", paused)
	}
	time.Sleep(300 * time.Millisecond) // longer than the clip's entire duration
	still := PlaybackSnapshot()
	if !still.Active || still.PositionMs != paused.PositionMs {
		t.Fatalf("pause advanced: %+v -> %+v", paused, still)
	}
	select {
	case r := <-done:
		t.Fatalf("paused playback completed: %+v", r)
	default:
	}
	if !SetPlaybackPaused(state.Generation, false) {
		t.Fatal("resume refused")
	}
	select {
	case result := <-done:
		if result.err != nil || result.frames != SampleRate*240/1000 {
			t.Fatalf("completion: %+v", result)
		}
	case <-time.After(2 * time.Second):
		t.Fatal("resumed playback never completed")
	}
	final := PlaybackSnapshot()
	if final.Active || final.Stopped || final.PositionMs != final.DurationMs {
		t.Fatalf("final state: %+v", final)
	}
}

func TestPlaybackStopCancelsPausedAudioAndRejectsStaleControls(t *testing.T) {
	first, done := startTestPlayback(t, 800)
	if !SetPlaybackPaused(first.Generation, true) {
		t.Fatal("pause refused")
	}
	awaitPlayback(t, func(s PlaybackState) bool { return s.Paused })
	if !StopPlayback(first.Generation) {
		t.Fatal("stop refused")
	}
	select {
	case result := <-done:
		if !errors.Is(result.err, ErrPlaybackStopped) || result.frames != 0 {
			t.Fatalf("stop reported success: %+v", result)
		}
	case <-time.After(time.Second):
		t.Fatal("stop did not unblock playback")
	}
	stopped := PlaybackSnapshot()
	if stopped.Active || !stopped.Stopped {
		t.Fatalf("stop state: %+v", stopped)
	}
	next, nextDone := startTestPlayback(t, 160)
	if next.Generation <= first.Generation || next.PositionMs != 0 {
		t.Fatalf("new generation: %+v", next)
	}
	if StopPlayback(first.Generation) || SetPlaybackPaused(first.Generation, true) {
		t.Fatal("stale controls accepted")
	}
	select {
	case result := <-nextDone:
		if result.err != nil || result.frames != SampleRate*160/1000 {
			t.Fatalf("new play: %+v", result)
		}
	case <-time.After(time.Second):
		t.Fatal("new playback stalled")
	}
}

func TestPlaybackSessionInvalidationCannotBecomeCompletion(t *testing.T) {
	p, err := beginControlledPlayback(SampleRate, "")
	if err != nil {
		t.Fatal(err)
	}
	done := make(chan struct{})
	invalidated := make(chan struct{})
	close(done)
	close(invalidated)
	p.controls <- playbackCommand{paused: true}
	_, err = waitPlayback(p, SampleRate, done, invalidated, playbackDriver{
		position: func() time.Duration { return 0 },
		pause:    func(bool) { t.Error("control applied after session invalidation") },
	})
	if err == nil || PlaybackSnapshot().PositionMs == 1000 {
		t.Fatalf("invalidated play reported completion: %v %+v", err, PlaybackSnapshot())
	}
}

func TestUntaggedPlaybackClearsCallerIdentity(t *testing.T) {
	result := make(chan error, 1)
	go func() { _, err := PlayMessage(Tone(440, SampleRate/5), 0); result <- err }()
	state := awaitPlayback(t, func(s PlaybackState) bool { return s.Active })
	if state.Token != "" {
		t.Fatalf("untagged playback retained a caller: %+v", state)
	}
	if err := <-result; err != nil {
		t.Fatal(err)
	}
}
