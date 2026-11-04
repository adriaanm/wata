//go:build darwin

package iosui

import (
	"github.com/adriaanm/wata/go-pkgs/appleptt/uikit"
	"github.com/ebitengine/purego"
	"github.com/ebitengine/purego/objc"
	"strconv"
)

// MenuItem carries presentation and an opaque callback tag. The caller owns
// the meaning of each tag; native code only constructs UIKit actions.
type MenuItem struct {
	Title       string
	Tag         int
	Destructive bool
}

func SetActionMenu(button uikit.UIView, callback uintptr, items []MenuItem) {
	AssertMainThread()
	children := uikit.GetNSMutableArrayClass().ArrayWithCapacity(uint(len(items)))
	for _, item := range items {
		action := uikit.GetUIActionClass().ActionWithTitleImageIdentifierHandler(
			item.Title, uikit.UIImage{}, "wata.native-menu."+strconv.Itoa(item.Tag), func(_ uikit.UIAction) {
				AssertMainThread()
				purego.SyscallN(callback, uintptr(item.Tag))
			})
		if item.Destructive {
			action.SetAttributes(uikit.UIMenuElementAttributesDestructive)
		}
		children.AddObject(action.ID)
	}
	menu := uikit.GetUIMenuClass().MenuWithChildren(uikit.NSArray{ID: children.ID})
	uikit.UIButton{ID: button.ID}.SetMenu(menu)
	uikit.UIControl{ID: button.ID}.SetShowsMenuAsPrimaryAction(true)
}

// InvokeMenuAction exercises UIKit's retained UIAction handler after its
// construction pool has drained, rather than calling the trampoline directly.
func InvokeMenuAction(button uikit.UIView, index int) {
	AssertMainThread()
	children := uikit.UIButton{ID: button.ID}.Menu().Children()
	if index < 0 || uint(index) >= children.Count() {
		panic("iosui: menu action index")
	}
	uikit.UIControl{ID: button.ID}.SendAction(uikit.UIAction{ID: children.ObjectAtIndex(uint(index))})
}

func MenuActionTitle(button uikit.UIView, index int) string {
	children := uikit.UIButton{ID: button.ID}.Menu().Children()
	return uikit.UIAction{ID: children.ObjectAtIndex(uint(index))}.Title()
}

// RetainView allows a hierarchy probe to hold a control across replacement.
func RetainView(v uikit.UIView) { v.ID.Send(objc.RegisterName("retain")) }

// WORKAROUND [WATA-IOS-NATIVE-STRUCT-SLICE-TYPE]: marshal the two native
// records here until the consumer emits Slice[MenuItem] as []iosui.MenuItem.
// Remove this pair entry point when callers can use SetActionMenu directly.
func SetActionMenuPair(button uikit.UIView, callback uintptr, first, second MenuItem) {
	SetActionMenu(button, callback, []MenuItem{first, second})
}
