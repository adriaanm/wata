package audio

// PlayMessageTagged preserves the shared audio-thread signature. The device
// backend has no native progress surface and does not interpret the token.
func PlayMessageTagged(pcm []byte, vol int, token string) (int, error) {
	return PlayMessage(pcm, vol)
}
