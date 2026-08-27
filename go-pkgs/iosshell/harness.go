// The harness injection seam (plan 0078): a failure harness has no touch —
// `simctl launch` gives it a console pty and nothing else — so the chrome
// (the gear, the panel's rows) and the keypad are drivable from outside only
// through this file. WATA_IOS_SCRIPT names a script file; without it this is
// inert, and no gate or product path sets it.
//
// The script is deliberately DUMB — no conditionals, no output parsing, no
// waiting on app state; the judging happens in the harness process, on the
// app's printed lines. One directive per line:
//
//	key <code> <phase>   PushKey — the keypad buttons' own path (codes are
//	                     ioskeys.scala's contract, phase 0 release / 1 press)
//	sleep <ms>           wall-clock pause between directives
//	cmd <string>         the command queue — the SAME queue the settings
//	                     panel's controls push to, so this drives the pump's
//	                     half of every chrome command without synthesizing a
//	                     touch (the chrome's own pushes are pinned separately)
//
// Blank lines and `#` comments are skipped; a malformed line is printed and
// skipped rather than aborting — a script's worth is judged by the lines the
// app then prints, not by the script engine. Every executed directive echoes
// as `harness: <line>` and the exhausted script prints `harness: done`, which
// is a scenario's natural done marker when nothing else terminates it.
//
// The goroutine starts after `ready` has run (didFinishLaunching), so the
// pump exists before the first directive lands; both queues are any-thread.

//go:build darwin

package iosshell

import (
	"fmt"
	"os"
	"strconv"
	"strings"
	"time"
)

// startHarness reads WATA_IOS_SCRIPT and, if set, feeds the script on its
// own goroutine. Called once, from didFinishLaunching, after `ready` ran.
func startHarness() {
	path := os.Getenv("WATA_IOS_SCRIPT")
	if path == "" {
		return
	}
	data, err := os.ReadFile(path)
	if err != nil {
		fmt.Println("harness: script unreadable: " + err.Error())
		return
	}
	go runScript(string(data))
}

func runScript(text string) {
	for _, raw := range strings.Split(text, "\n") {
		line := strings.TrimSpace(raw)
		if line == "" || strings.HasPrefix(line, "#") {
			continue
		}
		f := strings.Fields(line)
		switch {
		case f[0] == "sleep" && len(f) == 2:
			ms, err := strconv.Atoi(f[1])
			if err != nil {
				fmt.Printf("harness: bad line %q\n", line)
				continue
			}
			fmt.Println("harness: " + line)
			time.Sleep(time.Duration(ms) * time.Millisecond)
		case f[0] == "key" && len(f) == 3:
			code, err1 := strconv.Atoi(f[1])
			phase, err2 := strconv.Atoi(f[2])
			if err1 != nil || err2 != nil {
				fmt.Printf("harness: bad line %q\n", line)
				continue
			}
			fmt.Println("harness: " + line)
			PushKey(code, phase)
		case f[0] == "cmd" && len(f) >= 2:
			fmt.Println("harness: " + line)
			pushCommand(strings.TrimSpace(line[len("cmd "):]))
		default:
			fmt.Printf("harness: bad line %q\n", line)
		}
	}
	fmt.Println("harness: done")
}
