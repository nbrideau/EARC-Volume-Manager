# Phase 0 feedback

One line per annoyance or surprise, newest last. Note the time (TV clock) so it can be
matched to the event log (`scripts/pull-events.sh`). When an item is dealt with, strike it
through and say where: a commit, an issue, or a ROADMAP item.

Format: `YYYY-MM-DD HH:MM · what happened · status`

- 2026-12-04 13:27 · Long standby: restored to 25, not 31 (one step too low; 12 presses planned from a step learned by the 1-press test) · ~~fixed~~ in `stepmodel-accuracy` (press-weighted learning, never plan past the target), confirmed 13:38
- 2026-12-04 13:29 · Power cycle: `LOCKED_BOOT_COMPLETED` at +26 s but the service started at +42 s; DAC at 100 for those 16 s · ~~explained~~ (ROADMAP B2): the Hisense boot service queue holds the service 15–17 s; `persist.vt.batch_start false` cuts it to 72 ms (docs/vendors/hisense.md). ~~fixed~~ app-side in B3: the restore no longer waits for the service (settled 38.6 s after boot with the queue on), so the setprop isn't needed
- 2026-12-04 13:41 · `am force-stop` turned off the accessibility service (display fell back to the app overlay) · test-only gotcha, noted in TEST_PLAN; a user won't hit it unless they force-stop the app in Settings
- 2026-12-04 ~14:00 · The app looked like a developer's playground: Android Studio placeholder icon and banner, bright ✓/✗ characters, all-caps grey buttons · ~~fixed~~ in 7ba5fe9 (original grey "ARC + meter" icon and banner, no HDMI port shape: HDMI LA trademark) and b1d6ec7 (slate theme, cards, muted status icons, light-grey focus fill)
- 2026-12-04 ~14:15 · Report QR slow to scan (1800-char link, version 31) · ~~fixed~~ in 1cb9c5d: six-line summary, condensed events, minimal escaping, cap 1200 chars (version 25); scans within a second
- 2026-12-04 ~14:20 · Opening the app logged three `service start` lines and a no-op restore each time, crowding real events out of the report · ~~fixed~~ in 1cb9c5d: repeat starts and the no-op restores they trigger are debug
- 2026-12-04 14:40 · At 1200 chars, zxing couldn't find the QR in a TV screenshot: uneven 4/5 px modules · ~~fixed~~ in 1cb9c5d: whole pixels per module in a 310dp frame
- 2026-12-04 14:43 · Dialogs showed no focused button on the TV, and the "How to fix" QR pushed its link off the dialog · ~~fixed~~ in 318a054: themed Material dialogs, Cancel / OK focused, 200dp QR
- 2026-12-04 14:43 · `am start -S` (force-stop) turned the accessibility service off again · same test-only gotcha as 13:41; relaunch with `--activity-clear-task` instead
- 2026-12-04 ~15:00 · Report QR opened a GitHub 404 · not a bug: the repo is private; works when signed in. Signed-out check after launch is in ROADMAP
- 2026-12-04 ~15:05 · Issue form wouldn't submit: TV and amplifier are required and the placeholders looked like answers · ~~fixed~~ in 2015ebd: QR fills `tv`, placeholders say "e.g.", amp must be typed (the TV doesn't report it)
- 2026-12-04 15:09 · Test report (#1): the `device report` label wasn't applied, and the summary said "test OK" next to "unknown: run Test restore" after Re-measure · ~~fixed~~: label created on GitHub; wording in 26c9e07. #1 closed
- 2026-12-05 12:57 · Wizard test restore left the volume one press down (50 → 43) while the saved level stayed 50; missed the "press volume-up to undo" line, so the next restore went to 50, not the 43 on screen · ~~fixed~~: the test presses volume-up to undo its own press (raising allowed since 2026-12-05, ROADMAP decisions); TV check pending
