// playback-probe checks actual AVAudioPlayerNode controls and its sample clock.
// It plays a quiet tone; it never opens the microphone.
package main

import (
	"errors"
	"fmt"
	audio "github.com/adriaanm/wata/go-pkgs/macaudio"
	"os"
	"time"
)

type result struct {
	frames int
	err    error
}

func require(ok bool, message string) {
	if !ok {
		fmt.Println("playback-probe: FAIL " + message)
		os.Exit(1)
	}
}
func wait(predicate func(audio.PlaybackState) bool) audio.PlaybackState {
	deadline := time.Now().Add(3 * time.Second)
	for time.Now().Before(deadline) {
		s := audio.PlaybackSnapshot()
		if predicate(s) {
			return s
		}
		time.Sleep(5 * time.Millisecond)
	}
	require(false, fmt.Sprintf("state timeout: %+v", audio.PlaybackSnapshot()))
	return audio.PlaybackState{}
}
func main() {
	require(os.Getenv("WATA_MAC_AUDIO") != "fake", "native speaker required")
	audio.SetupMixer()
	done := make(chan result, 1)
	go func() {
		n, err := audio.PlayMessageTagged(audio.Tone(440, audio.SampleRate), 650, "native-probe")
		done <- result{n, err}
	}()
	playing := wait(func(s audio.PlaybackState) bool { return s.Active && s.PositionMs >= 80 })
	require(audio.SetPlaybackPaused(playing.Generation, true), "pause refused")
	paused := wait(func(s audio.PlaybackState) bool { return s.Paused })
	require(paused.Token == "native-probe", "native playback lost its token")
	time.Sleep(300 * time.Millisecond)
	require(audio.PlaybackSnapshot().PositionMs == paused.PositionMs, "paused position moved")
	require(audio.SetPlaybackPaused(playing.Generation, false), "resume refused")
	resumed := wait(func(s audio.PlaybackState) bool { return !s.Paused && s.PositionMs > paused.PositionMs+30 })
	require(resumed.PositionMs < paused.PositionMs+200, "native clock counted paused time")
	fmt.Printf("playback-probe: native clock %d -> paused %d -> resumed %d ms\n", playing.PositionMs, paused.PositionMs, resumed.PositionMs)
	require(audio.StopPlayback(playing.Generation), "stop refused")
	select {
	case r := <-done:
		require(errors.Is(r.err, audio.ErrPlaybackStopped) && r.frames == 0, "stop reported successful completion")
	case <-time.After(time.Second):
		require(false, "stop stalled")
	}
	n, err := audio.PlayMessage(audio.Tone(440, audio.SampleRate/5), 650)
	require(err == nil && n > 0 && audio.PlaybackSnapshot().Token == "", "next playback failed or retained its caller")
	require(!audio.SetPlaybackPaused(playing.Generation, true), "stale pause accepted")
	fmt.Println("playback-probe: PASS")
}
