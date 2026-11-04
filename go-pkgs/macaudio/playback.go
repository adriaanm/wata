package macaudio

import (
	"errors"
	"fmt"
	"sync"
	"time"
)

// PlaybackState describes one playback generation. PositionMs is sampled from
// the native player (or the fake speaker clock), never from a UI timer.
type PlaybackState struct {
	Token string // opaque caller identity, preserved across pause/resume

	Generation int64
	Active     bool
	Paused     bool
	PositionMs int64
	DurationMs int64
	Stopped    bool
}

type playbackCommand struct {
	paused bool
	stop   bool
}
type playbackSession struct {
	state    PlaybackState
	controls chan playbackCommand
}

var playbackMu sync.Mutex
var playbackSequence int64
var currentPlayback *playbackSession

// ErrPlaybackStopped distinguishes cancellation from successful consumption.
var ErrPlaybackStopped = errors.New("macaudio: playback stopped")

func PlaybackSnapshot() PlaybackState {
	playbackMu.Lock()
	defer playbackMu.Unlock()
	if currentPlayback == nil {
		return PlaybackState{}
	}
	return currentPlayback.state
}

// SetPlaybackPaused queues a control for exactly the generation the caller saw.
// The audio owner applies it; Paused changes only after the player accepts it.
func SetPlaybackPaused(generation int64, paused bool) bool {
	return sendPlaybackControl(generation, playbackCommand{paused: paused})
}

func StopPlayback(generation int64) bool {
	return sendPlaybackControl(generation, playbackCommand{stop: true})
}

func sendPlaybackControl(generation int64, command playbackCommand) bool {
	playbackMu.Lock()
	defer playbackMu.Unlock()
	p := currentPlayback
	if p == nil || !p.state.Active || p.state.Generation != generation {
		return false
	}
	select {
	case p.controls <- command:
		return true
	default:
		return false
	}
}

func beginControlledPlayback(frames int, token string) (*playbackSession, error) {
	playbackMu.Lock()
	defer playbackMu.Unlock()
	if currentPlayback != nil && currentPlayback.state.Active {
		return nil, errors.New("macaudio: playback already active")
	}
	playbackSequence++
	p := &playbackSession{state: PlaybackState{Generation: playbackSequence, Active: true, Token: token,
		DurationMs: int64(frames) * 1000 / SampleRate}, controls: make(chan playbackCommand, 16)}
	currentPlayback = p
	return p, nil
}

func (p *playbackSession) update(paused bool, position time.Duration) {
	playbackMu.Lock()
	defer playbackMu.Unlock()
	ms := position.Milliseconds()
	if ms < p.state.PositionMs {
		ms = p.state.PositionMs
	}
	if ms > p.state.DurationMs {
		ms = p.state.DurationMs
	}
	p.state.PositionMs = ms
	p.state.Paused = paused
}

func (p *playbackSession) finish(completed, stopped bool) {
	playbackMu.Lock()
	defer playbackMu.Unlock()
	if !p.state.Active {
		return
	}
	p.state.Active = false
	p.state.Paused = false
	p.state.Stopped = stopped
	if completed {
		p.state.PositionMs = p.state.DurationMs
	}
}

type playbackDriver struct {
	pause    func(bool)
	stop     func()
	position func() time.Duration
}

// waitPlayback services controls on the audio owner. Native completion and
// session invalidation retain their separate meanings. A paused clip spends
// none of its watchdog budget, and stale controls stay in their old session.
func waitPlayback(p *playbackSession, frames int, done, sessionChanged <-chan struct{}, driver playbackDriver) (int, error) {
	duration := time.Duration(frames) * time.Second / SampleRate
	ticker := time.NewTicker(20 * time.Millisecond)
	defer ticker.Stop()
	paused := false
	running := time.Duration(0)
	last := time.Now()
	advance := func() {
		now := time.Now()
		if !paused {
			running += now.Sub(last)
		}
		last = now
	}
	for {
		select {
		case command := <-p.controls:
			select {
			case <-sessionChanged:
				p.finish(false, false)
				return 0, errors.New("macaudio: the audio session changed under playback")
			default:
			}
			advance()
			if command.stop {
				if driver.stop != nil {
					driver.stop()
				}
				p.finish(false, true)
				return 0, ErrPlaybackStopped
			}
			if paused != command.paused {
				if driver.pause != nil {
					driver.pause(command.paused)
				}
				paused = command.paused
			}
			position := running
			if driver.position != nil {
				position = driver.position()
			}
			p.update(paused, position)
		case <-ticker.C:
			advance()
			if !paused {
				position := running
				if driver.position != nil {
					position = driver.position()
				}
				p.update(false, position)
				if driver.position == nil && running >= duration {
					p.finish(true, false)
					return frames, nil
				}
				if running > duration+5*time.Second {
					if driver.stop != nil {
						driver.stop()
					}
					p.finish(false, false)
					return 0, fmt.Errorf("macaudio: playback of %d frames never completed", frames)
				}
			}
		case <-sessionChanged:
			p.finish(false, false)
			return 0, errors.New("macaudio: the audio session changed under playback")
		case <-done:
			// A framework Stop can also call the completion handler. A session
			// invalidated at that boundary must never become a successful receipt.
			select {
			case <-sessionChanged:
				p.finish(false, false)
				return 0, errors.New("macaudio: the audio session changed under playback")
			default:
			}
			p.finish(true, false)
			return frames, nil
		}
	}
}
