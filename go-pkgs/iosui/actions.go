//go:build darwin

package iosui

import (
	"github.com/adriaanm/wata/go-pkgs/appleptt/uikit"
	"github.com/ebitengine/purego"
	"github.com/ebitengine/purego/objc"
)

// ActionTarget bridges UIKit target/action to a registered trampoline. Callers own
// one process-lifetime target for each registered callback class.
// All operations, including the callback, run on the main thread.
type ActionTarget struct {
	objc.ID
	viewClass  objc.Class
	pressClass objc.Class
}

// NewActionTarget creates a process-lifetime callback target. The runtime
// keeps the callback closure alive; create one per screen, never per row.
func NewActionTarget(name string, action uintptr) ActionTarget {
	cls, err := objc.RegisterClass("WataUIActionTarget"+name, objc.GetClass("NSObject"), nil, nil,
		[]objc.MethodDef{{Cmd: objc.RegisterName("invoke:"), Fn: func(self objc.ID, _ objc.SEL, sender objc.ID) {
			AssertMainThread()
			view := sender.Send(objc.RegisterName("view"))
			purego.SyscallN(action, uintptr(view.Send(objc.RegisterName("tag"))))
		}}, {Cmd: objc.RegisterName("invokeControl:"), Fn: func(self objc.ID, _ objc.SEL, sender objc.ID) {
			AssertMainThread()
			purego.SyscallN(action, uintptr(sender.Send(objc.RegisterName("tag"))))
		}}, {Cmd: objc.RegisterName("releaseControl:"), Fn: func(self objc.ID, _ objc.SEL, sender objc.ID) {
			AssertMainThread()
			purego.SyscallN(action, uintptr(-int(sender.Send(objc.RegisterName("tag")))))
		}}})
	if err != nil {
		panic(err)
	}
	viewClass, err := objc.RegisterClass("WataUIActionView"+name, objc.GetClass("UIView"), nil, nil,
		[]objc.MethodDef{{Cmd: objc.RegisterName("accessibilityActivate"), Fn: func(self objc.ID, _ objc.SEL) bool {
			AssertMainThread()
			purego.SyscallN(action, uintptr(self.Send(objc.RegisterName("tag"))))
			return true
		}}, {Cmd: objc.RegisterName("accessibilityTraits"), Fn: func(self objc.ID, _ objc.SEL) uint64 {
			return 1 // UIAccessibilityTraitButton: the view exposes one action.
		}}})
	if err != nil {
		panic(err)
	}
	pressClass, err := objc.RegisterClass("WataUIPressButton"+name, objc.GetClass("UIButton"), nil, nil,
		[]objc.MethodDef{{Cmd: objc.RegisterName("accessibilityActivate"), Fn: func(self objc.ID, _ objc.SEL) bool {
			AssertMainThread()
			selected := objc.Send[bool](self, objc.RegisterName("isSelected"))
			self.Send(objc.RegisterName("setSelected:"), !selected)
			tag := int(self.Send(objc.RegisterName("tag")))
			if selected {
				tag = -tag
			}
			purego.SyscallN(action, uintptr(tag))
			return true
		}}})
	if err != nil {
		panic(err)
	}
	return ActionTarget{objc.ID(cls).Send(objc.RegisterName("alloc")).Send(objc.RegisterName("init")), viewClass, pressClass}
}

// AddTap installs a recognizer and tags its view with the caller's identity.
// The view retains the recognizer; the caller keeps the target alive.
func AddTap(v uikit.UIView, target ActionTarget, tag int) {
	v.SetTag(tag)
	tap := uikit.UIGestureRecognizer{ID: uikit.GetUITapGestureRecognizerClass().Alloc().ID}.
		InitWithTargetAction(target.ID, objc.RegisterName("invoke:"))
	v.AddGestureRecognizer(tap)
	tap.ID.Send(objc.RegisterName("release"))
}

func AllocScrollAsView() uikit.UIView {
	return uikit.UIView{ID: uikit.GetUIScrollViewClass().Alloc().ID}
}
func AsScroll(v uikit.UIView) uikit.UIScrollView { return uikit.UIScrollView{ID: v.ID} }
func AsObject(v uikit.UIView) uikit.NSObject     { return uikit.NSObject{ID: v.ID} }

// ReleaseView balances alloc after a superview has taken ownership, or when
// an owned root is discarded. A Go handle alone does not retain an ObjC view.
func ReleaseView(v uikit.UIView) { v.ID.Send(objc.RegisterName("release")) }

// AllocActionView creates a UIView whose accessibility activation calls the
// same action as its tap recognizer. It owns no application state.
func AllocActionView(target ActionTarget) uikit.UIView {
	return uikit.UIView{ID: objc.ID(target.viewClass).Send(objc.RegisterName("alloc"))}
}

// InvokeTap sends the recognizer's target/action, for native integration tests.
// It exercises the installed recognizer and its view tag without synthesizing
// a touch or bypassing the callback adapter.
func InvokeTap(v uikit.UIView, target ActionTarget) {
	recognizers := v.GestureRecognizers()
	if recognizers.Count() != 1 {
		panic("InvokeTap: expected one recognizer")
	}
	target.ID.Send(objc.RegisterName("invoke:"), recognizers.ObjectAtIndex(0))
}

// AssertMainThread checks the native thread identity at UI callback boundaries.
// Go goroutine identity alone does not establish UIKit confinement.
func AssertMainThread() {
	if !objc.Send[bool](objc.ID(objc.GetClass("NSThread")), objc.RegisterName("isMainThread")) {
		panic("iosui: UIKit callback is not on the main thread")
	}
}

func AllocButtonAsView() uikit.UIView        { return uikit.UIView{ID: uikit.GetUIButtonClass().Alloc().ID} }
func AsButton(v uikit.UIView) uikit.UIButton { return uikit.UIButton{ID: v.ID} }

// AddClick wires a native control's touch-up action to its positive view tag.
func AddClick(v uikit.UIView, target ActionTarget, tag int) {
	v.SetTag(tag)
	uikit.UIControl{ID: v.ID}.AddTargetActionForControlEvents(target.ID, objc.RegisterName("invokeControl:"), uikit.UIControlEventTouchUpInside)
}

// AddPressEdges sends the positive tag on touch-down and its negative on any
// release or cancellation. Native code knows no application key or intent.
func AddPressEdges(v uikit.UIView, target ActionTarget, tag int) {
	v.SetTag(tag)
	c := uikit.UIControl{ID: v.ID}
	c.AddTargetActionForControlEvents(target.ID, objc.RegisterName("invokeControl:"), uikit.UIControlEventTouchDown)
	c.AddTargetActionForControlEvents(target.ID, objc.RegisterName("releaseControl:"),
		uikit.UIControlEventTouchUpInside|uikit.UIControlEventTouchUpOutside|uikit.UIControlEventTouchCancel)
}

// SendControlEvent exercises the installed native targets in simulator probes.
// event: 0=touch down, 1=touch up inside, 2=touch cancel.
func SendControlEvent(v uikit.UIView, event int) {
	mask := uikit.UIControlEventTouchDown
	if event == 1 {
		mask = uikit.UIControlEventTouchUpInside
	}
	if event == 2 {
		mask = uikit.UIControlEventTouchCancel
	}
	uikit.UIControl{ID: v.ID}.SendActionsForControlEvents(mask)
}

// AllocPressButtonAsView supports ordinary hold edges and an accessible
// start/stop activation. Both paths call the same registered edge trampoline.
func AllocPressButtonAsView(target ActionTarget) uikit.UIView {
	return uikit.UIView{ID: objc.ID(target.pressClass).Send(objc.RegisterName("alloc"))}
}
func SetControlSelected(v uikit.UIView, selected bool) {
	uikit.UIControl{ID: v.ID}.SetSelected(selected)
}

func ButtonTitleAsView(v uikit.UIView) uikit.UIView {
	return uikit.UIView{ID: uikit.UIButton{ID: v.ID}.TitleLabel().ID}
}
