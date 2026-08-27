// The shell's chrome strip (plan 0078): the adult surfaces live OUTSIDE the
// shared grid — iosshell's own views around the stage — so no word added
// here can land on the handset at the next re-copy. Today the strip holds
// one thing: the connection STATUS LABEL, the title bar's analog — a UILabel
// between the stage area and the keypad carrying the connectivity words the
// pump derives ("", "reconnecting…", "offline"). The label is a louder
// rendering of the header's NET indicator, never a second opinion: the pump
// pushes it once a frame from the same NetState the header dots draw, and
// SetStatus dedupes so the UIKit hop happens only on change. The strip's
// right edge reserves room for the settings gear button (plan 0078 surface
// 3); the gear itself is not built yet.
//
// Retention: the label is retained by the container (addSubview) and kept in
// a package global (UIKit must never free it — shell.go's rule). Threading:
// AddChrome runs on the main thread inside `ready` (it reads the container's
// bounds); SetStatus is any-thread and hops to the main queue itself.

//go:build darwin

package iosshell

import (
	"sync"

	"github.com/adriaanm/wata/go-pkgs/appleptt/uikit"
	"github.com/adriaanm/wata/go-pkgs/iosui"
	"github.com/ebitengine/purego/objc"
)

// the strip's geometry (points). keypadH mirrors AddKeypad's two rows plus
// its bottom margin — keep in step with keypad.go.
const (
	chromeStripH = 28.0
	chromeGap    = 8.0
	chromeGearW  = 44.0 // reserved for the gear button (plan 0078 surface 3)
	keypadH      = 2*(52.0+8.0) + 24.0
)

var (
	chromeMu   sync.Mutex
	statusLbl  uikit.UILabel
	hasChrome  bool
	lastStatus string
)

// AddChrome lays the chrome strip into the window's container: the status
// label just above the keypad, left-aligned, with the strip's right end
// left free for the gear. Main thread, after AddKeypad (it reads the
// container's bounds).
func AddChrome() {
	mu.Lock()
	cv := container
	mu.Unlock()
	pool := iosui.PoolPush()
	defer iosui.PoolPop(pool)
	b := cv.Bounds()
	w, h := b.Size.Width, b.Size.Height
	lbl := uikit.UILabel{ID: objc.ID(objc.GetClass("UILabel")).Send(selAllocSel).Send(selInitSel)}
	v := uikit.UIView{ID: lbl.ID}
	v.SetFrame(uikit.CGRect{
		Origin: uikit.CGPoint{X: chromeGap, Y: h - keypadH - chromeGap - chromeStripH},
		Size:   uikit.CGSize{Width: w - 2*chromeGap - chromeGearW, Height: chromeStripH}})
	// trouble words on a dark stage: the system orange reads as "attention"
	// in both appearances without shouting alarm the way red would.
	lbl.SetTextColor(uikit.GetUIColorClass().SystemOrangeColor())
	cv.AddSubview(v)
	chromeMu.Lock()
	statusLbl = lbl
	hasChrome = true
	chromeMu.Unlock()
}

// SetStatus shows the connection words in the strip ("" clears the label).
// Dedupes — an unchanged value costs no UIKit hop — so the pump can push it
// every frame. Any thread; a call before AddChrome is dropped.
func SetStatus(words string) {
	chromeMu.Lock()
	if !hasChrome || words == lastStatus {
		chromeMu.Unlock()
		return
	}
	lastStatus = words
	lbl := statusLbl
	chromeMu.Unlock()
	iosui.MainQueue().Async(func() {
		pool := iosui.PoolPush()
		defer iosui.PoolPop(pool)
		lbl.SetText(words)
	})
}
