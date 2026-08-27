// The shell's chrome strip and settings panel (plan 0078): the adult
// surfaces live OUTSIDE the shared grid — iosshell's own views around the
// stage — so no word added here can land on the handset at the next re-copy.
//
// The strip holds the connection STATUS LABEL, the title bar's analog — a
// UILabel between the stage area and the keypad carrying the connectivity
// words the pump derives ("", "reconnecting…", "offline"). The label is a
// louder rendering of the header's NET indicator, never a second opinion:
// the pump pushes it once a frame from the same NetState the header dots
// draw, and SetStatus dedupes so the UIKit hop happens only on change. The
// strip's right end holds the ⚙ GEAR, which opens the SETTINGS PANEL — a
// full-screen overlay over the container, rebuilt from the setters on every
// open exactly like macshell's fillPrefs, because rebuilding is cheaper than
// keeping controls in step.
//
// The mac's two settings rules are law here too: the panel SHOWS the account
// (SetAccount), it does not edit it — changing the server IS re-pairing, so
// the button says "Forget this server…"; and a control REPORTS, it does not
// act — every tap pushes a string onto the command queue (NextCommand) and
// the pump decides and persists. The chrome keeps only what it needs to
// draw: the account line, the toggle's position (SetNotifyPlay), the picker
// rows and which is checked (SetPttChoices).
//
// The MIC ALERT (ShowMicAlert) is the one system surface: a UIAlertController
// naming the fix ("Allow it in Settings") with an Open Settings button that
// bounces to this app's page in Settings.app (`app-settings:`). The pump
// gates it to once per run; this side only presents.
//
// Retention: every view is retained by its superview (addSubview) and the
// panel + target live in package globals (UIKit must never free them —
// shell.go's rule). UIButton does NOT retain its target. Threading: AddChrome
// runs on the main thread inside `ready` (it reads the container's bounds);
// the control actions fire on the main thread (UIControl events); SetStatus,
// the setters, and ShowMicAlert are any-thread — UIKit work hops to the main
// queue itself.

//go:build darwin

package iosshell

import (
	"strings"
	"sync"

	"github.com/adriaanm/wata/go-pkgs/appleptt/objcrt"
	"github.com/adriaanm/wata/go-pkgs/appleptt/uikit"
	"github.com/adriaanm/wata/go-pkgs/iosui"
	"github.com/ebitengine/purego/objc"
)

// the strip's geometry (points). keypadH mirrors AddKeypad's two rows plus
// its bottom margin — keep in step with keypad.go.
const (
	chromeStripH = 28.0
	chromeGap    = 8.0
	chromeGearW  = 44.0 // the gear button's slot at the strip's right end
	keypadH      = 2*(52.0+8.0) + 24.0
)

var (
	chromeMu   sync.Mutex
	statusLbl  uikit.UILabel
	hasChrome  bool
	lastStatus string
)

// AddChrome lays the chrome strip into the window's container: the status
// label just above the keypad, left-aligned, and the settings gear in the
// strip's right end. Main thread, after AddKeypad (it reads the container's
// bounds).
func AddChrome() {
	mu.Lock()
	cv := container
	mu.Unlock()
	pool := iosui.PoolPush()
	defer iosui.PoolPop(pool)
	b := cv.Bounds()
	w, h := b.Size.Width, b.Size.Height
	stripY := h - keypadH - chromeGap - chromeStripH
	lbl := uikit.UILabel{ID: objc.ID(objc.GetClass("UILabel")).Send(selAllocSel).Send(selInitSel)}
	v := uikit.UIView{ID: lbl.ID}
	v.SetFrame(uikit.CGRect{
		Origin: uikit.CGPoint{X: chromeGap, Y: stripY},
		Size:   uikit.CGSize{Width: w - 2*chromeGap - chromeGearW, Height: chromeStripH}})
	// trouble words on a dark stage: the system orange reads as "attention"
	// in both appearances without shouting alarm the way red would.
	lbl.SetTextColor(uikit.GetUIColorClass().SystemOrangeColor())
	cv.AddSubview(v)
	// the gear (plan 0078 surface 3): opens the settings panel. Target-action
	// through the chrome's own synthesized class — the keypad's idiom.
	gear := objc.ID(objc.GetClass("UIButton")).Send(selButtonWithType, 1)
	gear.Send(selSetTitleForState, objcrt.NSString("⚙"), 0)
	gear.Send(selAddTarget, chromeTargetObj(), selGearCmd, touchUpInside)
	gv := uikit.UIView{ID: gear}
	gv.SetFrame(uikit.CGRect{
		Origin: uikit.CGPoint{X: w - chromeGap - chromeGearW, Y: stripY},
		Size:   uikit.CGSize{Width: chromeGearW, Height: chromeStripH}})
	cv.AddSubview(gv)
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

// ---- the command queue (macshell menu.go's shape) ---------------------------

// the commands a settings control can push. The chrome knows the spellings
// because it draws the controls; what they MEAN is the pump's.
const (
	CmdSignOut     = "signout"
	CmdNotifyPlay  = "notify:play"
	CmdNotifyQuiet = "notify:quiet"
	CmdPttTarget   = "ptt_target:" // + the choice's key ("" = follow recent)
)

const cmdQueueCap = 8

var cmds = make(chan string, cmdQueueCap)

// pushCommand queues one command from a control's action (main thread).
func pushCommand(c string) {
	select {
	case cmds <- c:
	default: // a pump that stopped polling is already ending; drop, not block
	}
}

// NextCommand pops one pending chrome command, or "" — never blocks. The
// pump calls it once a frame, exactly as it calls NextKey.
func NextCommand() string {
	select {
	case c := <-cmds:
		return c
	default:
		return ""
	}
}

// ---- what the panel draws (fed by the pump, redrawn on every open) ----------

var (
	panelMu     sync.Mutex
	acctHs      string
	acctUser    string
	notifyPlay  bool
	choiceNames []string
	choiceKeys  []string
	choiceSel   string // "" = the default row ("whoever talked last")
	panel       objc.ID
)

// SetAccount tells the chrome what the session is signed in as — at session
// start, and "" "" when no session is running. Any thread.
func SetAccount(hs, user string) {
	panelMu.Lock()
	acctHs, acctUser = hs, user
	panelMu.Unlock()
}

// SetNotifyPlay tells the chrome which walkie-talkie mode the session is in,
// so the toggle renders the stored answer rather than a default. Any thread.
func SetNotifyPlay(on bool) {
	panelMu.Lock()
	notifyPlay = on
	panelMu.Unlock()
}

// SetPttChoices hands the picker its rows: the joinable conversations, names
// and keys tab-separated pairwise, and the selected key ("" = the default
// mode, follow the most recent interaction). The pump feeds it whenever the
// snapshot's conversations change. Any thread.
func SetPttChoices(names, keys, selected string) {
	panelMu.Lock()
	choiceNames = splitTab(names)
	choiceKeys = splitTab(keys)
	choiceSel = selected
	panelMu.Unlock()
}

func splitTab(s string) []string {
	if s == "" {
		return nil
	}
	return strings.Split(s, "\t")
}

// ---- the settings panel -----------------------------------------------------

const chromeTargetClass = "WataChromeTarget"

var (
	chromeTarget objc.ID // the owned action target (never released)

	selGearCmd         = objc.RegisterName("wataGear:")
	selDoneCmd         = objc.RegisterName("wataDone:")
	selNotifyToggleCmd = objc.RegisterName("wataNotifyToggle:")
	selPttRowCmd       = objc.RegisterName("wataPttRow:")
	selForgetCmd       = objc.RegisterName("wataForget:")
	selSetTitleColor   = objc.RegisterName("setTitleColor:forState:")
	selTitleLabel      = objc.RegisterName("titleLabel")
)

func chromeTargetObj() objc.ID {
	if chromeTarget != 0 {
		return chromeTarget
	}
	cls, regErr := objc.RegisterClass(chromeTargetClass, objc.GetClass("NSObject"), nil, nil,
		[]objc.MethodDef{
			{Cmd: selGearCmd, Fn: func(self objc.ID, _ objc.SEL, sender objc.ID) {
				openSettings()
			}},
			{Cmd: selDoneCmd, Fn: func(self objc.ID, _ objc.SEL, sender objc.ID) {
				closeSettings()
			}},
			// The toggle reports the state it just moved to. The chrome does
			// NOT act on it — persisting the choice and changing what an
			// arrival does belong to the pump, which polls the queue.
			{Cmd: selNotifyToggleCmd, Fn: func(self objc.ID, _ objc.SEL, sender objc.ID) {
				panelMu.Lock()
				notifyPlay = !notifyPlay
				on := notifyPlay
				panelMu.Unlock()
				if on {
					pushCommand(CmdNotifyPlay)
				} else {
					pushCommand(CmdNotifyQuiet)
				}
				fillPanel()
			}},
			// A picker row reports its key (tag 0 = the default row, else
			// choiceKeys[tag-1]); the pump persists it and the descriptor
			// step renames the system pill on its own next frame.
			{Cmd: selPttRowCmd, Fn: func(self objc.ID, _ objc.SEL, sender objc.ID) {
				i := int(sender.Send(selTag))
				panelMu.Lock()
				key := ""
				if i > 0 && i <= len(choiceKeys) {
					key = choiceKeys[i-1]
				}
				choiceSel = key
				panelMu.Unlock()
				pushCommand(CmdPttTarget + key)
				fillPanel()
			}},
			// iOS's Sign Out: the pump runs the SAME forget the rejected arc
			// runs and returns to the setup screen — the re-pair path.
			{Cmd: selForgetCmd, Fn: func(self objc.ID, _ objc.SEL, sender objc.ID) {
				closeSettings() // the panel names an account that is about to go
				pushCommand(CmdSignOut)
			}},
		})
	if regErr != nil {
		panic("iosshell: RegisterClass " + chromeTargetClass + ": " + regErr.Error())
	}
	chromeTarget = objc.ID(cls).Send(selAllocSel).Send(selInitSel)
	return chromeTarget
}

// openSettings shows the panel over the container (built once, refilled from
// the setters on every open — fillPrefs' rebuild-don't-sync rule). Main
// thread: it is a control action.
func openSettings() {
	mu.Lock()
	cv := container
	mu.Unlock()
	pool := iosui.PoolPush()
	defer iosui.PoolPop(pool)
	panelMu.Lock()
	p := panel
	panelMu.Unlock()
	if p == 0 {
		b := cv.Bounds()
		pv := uikit.GetUIViewClass().Alloc().InitWithFrame(
			uikit.CGRect{Size: uikit.CGSize{Width: b.Size.Width, Height: b.Size.Height}})
		// opaque: the panel covers the stage and the keypad, and an overlay
		// with the grid ghosting through would read as part of the grid.
		pv.SetBackgroundColor(uikit.GetUIColorClass().BlackColor())
		cv.AddSubview(pv)
		panelMu.Lock()
		panel = pv.ID
		p = pv.ID
		panelMu.Unlock()
	}
	fillPanelView(uikit.UIView{ID: p})
	pv := uikit.UIView{ID: p}
	pv.SetHidden(false)
	cv.BringSubviewToFront(pv)
}

func closeSettings() {
	panelMu.Lock()
	p := panel
	panelMu.Unlock()
	if p != 0 {
		pool := iosui.PoolPush()
		defer iosui.PoolPop(pool)
		uikit.UIView{ID: p}.SetHidden(true)
	}
}

// fillPanel refills the open panel in place — a control changed what it
// should draw. Main thread (only reached from control actions).
func fillPanel() {
	panelMu.Lock()
	p := panel
	panelMu.Unlock()
	if p != 0 {
		pool := iosui.PoolPush()
		defer iosui.PoolPop(pool)
		fillPanelView(uikit.UIView{ID: p})
	}
}

// fillPanelView rebuilds the panel's content from the current setters —
// macshell's fillPrefsView, on a view so nothing here needs the window.
func fillPanelView(pv uikit.UIView) {
	panelMu.Lock()
	hs, user := acctHs, acctUser
	play := notifyPlay
	names := choiceNames
	sel := choiceSel
	keys := choiceKeys
	panelMu.Unlock()

	// drop what a previous open left; walk the copy backwards — removing
	// from a view mutates the subviews array being walked.
	subs := pv.Subviews()
	for i := int(subs.Count()) - 1; i >= 0; i-- {
		uikit.UIView{ID: subs.ObjectAtIndex(uint(i))}.RemoveFromSuperview()
	}

	b := pv.Bounds()
	w, h := b.Size.Width, b.Size.Height
	const margin, rowH, rowGap = 20.0, 26.0, 4.0
	colors := uikit.GetUIColorClass()
	fonts := uikit.GetUIFontClass()

	label := func(text string, x, y, lw, lh float64, color uikit.UIColor, font uikit.UIFont) {
		l := uikit.UILabel{ID: objc.ID(objc.GetClass("UILabel")).Send(selAllocSel).Send(selInitSel)}
		lv := uikit.UIView{ID: l.ID}
		lv.SetFrame(uikit.CGRect{
			Origin: uikit.CGPoint{X: x, Y: y},
			Size:   uikit.CGSize{Width: lw, Height: lh}})
		l.SetText(text)
		l.SetTextColor(color)
		l.SetFont(font)
		pv.AddSubview(lv)
	}
	button := func(title string, sel objc.SEL, tag int, x, y, bw, bh float64) objc.ID {
		btn := objc.ID(objc.GetClass("UIButton")).Send(selButtonWithType, 1)
		btn.Send(selSetTitleForState, objcrt.NSString(title), 0)
		btn.Send(selSetTag, tag)
		btn.Send(selAddTarget, chromeTargetObj(), sel, touchUpInside)
		bv := uikit.UIView{ID: btn}
		bv.SetFrame(uikit.CGRect{
			Origin: uikit.CGPoint{X: x, Y: y},
			Size:   uikit.CGSize{Width: bw, Height: bh}})
		pv.AddSubview(bv)
		return btn
	}

	y := margin
	label("Settings", margin, y, w-2*margin-70, 30,
		colors.WhiteColor(), fonts.BoldSystemFontOfSize(22))
	button("Done", selDoneCmd, 0, w-margin-70, y, 70, 30)
	y += 30 + 3*rowGap

	// the account, shown not edited (the mac's rule): changing the server IS
	// re-pairing, which is the Forget button below.
	who, where := user, hs
	if user == "" && hs == "" {
		who, where = "not signed in", "—"
	} else if user == "" {
		who = "(this device)" // an enrolled device logs in by its iroh identity
	}
	labelCol := 110.0
	gray := colors.SystemGrayColor()
	small := fonts.SystemFontOfSize(15)
	label("Signed in as", margin, y, labelCol, rowH, gray, small)
	label(who, margin+labelCol, y, w-2*margin-labelCol, rowH, colors.WhiteColor(), small)
	y += rowH + rowGap
	label("Server", margin, y, labelCol, rowH, gray, small)
	label(where, margin+labelCol, y, w-2*margin-labelCol, rowH, colors.WhiteColor(), small)
	y += rowH + 3*rowGap

	// the walkie-talkie toggle, phrased for the ON state (the mac's note:
	// playing out loud the moment a message lands is the surprising half).
	toggleTitle := "Play arriving messages right away: off"
	if play {
		toggleTitle = "Play arriving messages right away: ON"
	}
	button(toggleTitle, selNotifyToggleCmd, 0, margin, y, w-2*margin, rowH)
	y += rowH + 3*rowGap

	// the PTT target picker (plan 0067's seam): the default row first, then
	// the conversations the pump handed in. ✓ marks the stored choice.
	label("System talk button sends to:", margin, y, w-2*margin, rowH, gray, small)
	y += rowH + rowGap
	rowTitle := func(name string, key string) string {
		if key == sel {
			return "✓ " + name
		}
		return "   " + name
	}
	button(rowTitle("whoever talked last", ""), selPttRowCmd, 0, margin, y, w-2*margin, rowH)
	y += rowH
	// cap the rows to what fits above the Forget button; a family's list is
	// short, and a truncated picker still writes any of the visible rows.
	maxY := h - margin - 44 - 3*rowGap - rowH
	for i := 0; i < len(names) && i < len(keys) && y+rowH <= maxY; i++ {
		button(rowTitle(names[i], keys[i]), selPttRowCmd, i+1, margin, y, w-2*margin, rowH)
		y += rowH
	}

	// iOS's Sign Out. Red: it forgets the pairing, and the way back is the
	// setup screen.
	forget := button("Forget this server…", selForgetCmd, 0, margin, h-margin-44, w-2*margin, 44)
	forget.Send(selSetTitleColor, colors.SystemRedColor().ID, 0)
}

// ---- the mic alert (plan 0078 surface 5) ------------------------------------

var (
	selAlertWith  = objc.RegisterName("alertControllerWithTitle:message:preferredStyle:")
	selActionWith = objc.RegisterName("actionWithTitle:style:handler:")
	selAddAction  = objc.RegisterName("addAction:")
	selPresentVC  = objc.RegisterName("presentViewController:animated:completion:")
)

// ShowMicAlert presents the system alert naming the mic fix, with an Open
// Settings button bouncing to this app's page in Settings.app. The pump
// gates it to once per run (the shared MIC FAILED flash repeats per
// attempt); this side only presents. Any thread.
func ShowMicAlert() {
	iosui.MainQueue().Async(func() {
		pool := iosui.PoolPush()
		defer iosui.PoolPop(pool)
		// UIAlertControllerStyleAlert = 1
		alert := objc.ID(objc.GetClass("UIAlertController")).Send(selAlertWith,
			objcrt.NSString("Microphone"),
			objcrt.NSString("Wata can't use the microphone. Allow it in Settings."), 1)
		// the handler block is copied by UIAlertAction, so releasing our
		// reference after the Send is safe (the usernotifications idiom).
		open := objc.NewBlock(func(_ objc.Block, _ objc.ID) {
			// `app-settings:` opens Settings.app at this app's page.
			OpenURL("app-settings:")
		})
		// UIAlertActionStyleDefault = 0
		openAct := objc.ID(objc.GetClass("UIAlertAction")).Send(selActionWith,
			objcrt.NSString("Open Settings"), 0, open)
		okAct := objc.ID(objc.GetClass("UIAlertAction")).Send(selActionWith,
			objcrt.NSString("OK"), 0, objc.ID(0))
		alert.Send(selAddAction, openAct)
		alert.Send(selAddAction, okAct)
		open.Release()
		mu.Lock()
		vc := rootVC
		mu.Unlock()
		if vc != 0 {
			vc.Send(selPresentVC, alert, false, objc.ID(0))
		}
	})
}
