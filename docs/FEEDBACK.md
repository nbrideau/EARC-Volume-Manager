# Phase 0 feedback

One line per annoyance or surprise, newest last. Note the time (TV clock) so it can be
matched to the event log (`scripts/pull-events.sh`). When an item is dealt with, strike it
through and say where: a commit, an issue, or a ROADMAP item.

Format: `YYYY-MM-DD HH:MM · what happened · status`

- 2026-12-04 13:27 · Long standby: restored to 25, not 31 (one step too low; 12 presses planned from a step learned by the 1-press test) · ~~fixed~~ in `stepmodel-accuracy` (press-weighted learning, never plan past the target), confirmed 13:38
- 2026-12-04 13:29 · Power cycle: `LOCKED_BOOT_COMPLETED` at +26 s but the service started at +42 s; DAC at 100 for those 16 s · ~~explained~~ (TEST_PLAN, B2 boot gap): the Hisense boot service queue holds the service 15–17 s; `persist.vt.batch_start false` cuts it to 72 ms (docs/vendors/hisense.md). ~~fixed~~ app-side in the B3 refactor (TEST_PLAN): the restore no longer waits for the service (settled 38.6 s after boot with the queue on), so the setprop isn't needed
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
- 2026-12-05 12:57 · Wizard test restore left the volume one press down (50 → 43) while the saved level stayed 50; missed the "press volume-up to undo" line, so the next restore went to 50, not the 43 on screen · ~~fixed~~: the test presses volume-up to undo its own press (raising allowed since 2026-12-05, ROADMAP decisions)

## Nights

Before each night: `cmd hdmi_control history_size set 1000` (a reboot resets it) and
`setprop persist.log.tag.EarcVolume V`. Next morning: `scripts/pull-events.sh <serial>`.
Look for overnight maintenance wakes (does the restore run with the screen off, or not at
all?), process deaths or restarts (`process start` / `service destroyed` lines), and
restores that "succeed" at the wrong level, or that waste or lose presses.

| Night | Wakes | Restores | Restarts | Maintenance wakes |
|---|---|---|---|---|
| 2026-12-04→05 | 3, all by the user (23:23, 01:07, 08:30) | 3/3 restored 100 → 50 in one 8-press batch, settled in 14–17 s | none (uptime 19.6 h) | none seen; the TV's CPU was awake ~5 min of the 3.5 h standby before 08:30. The CEC history had been reset by a reboot, so the amp's side of the night is missing |
| 2026-12-05→06 | 2, both by the user (23:20, 07:19) | 2/2 restored 100 → 75 in a 3-press batch plus 1, settled in 21–22 s | none overnight (uptime 16.3 h; the last start was a system restart at 19:35, during daytime testing) | none seen by the app. The CEC log shows the amp's ARC hotplug (port 3) dropping and coming back 85 times in standby (00:25–07:19, about every 3 min), each time with Give/Report Audio Status = 100. The app stayed ARMED with no presses |
| 2026-12-06→07 | 2, both by the user: 00:10 (an 8 s check, on then off: the workstation monitors had woken on their own), 08:33 | 1/1 restored 100 → 50 in a 7-press batch plus 1 (8 presses, none wasted), settled in 23 s. The 00:10 restore stood down when the screen went off, before any press (RESTORING → ARMED), and the 08:33 one ran normally after it. Target 50 came from the user's 20:18 change (75 → 50) | none (uptime 41.6 h, last start 2026-12-05 19:35) | none seen by the app. Amp hotplug dropped 88 times in standby (00:21–08:27, every 3–6 min), always reporting 100; it reset 50 → 100 about 5 min after the 23:59 standby (00:04:54) |
| 2026-12-07→08 (rc5, signed) | 1, by the user: 08:48:52. The TV was slower than usual to respond, so the user pressed power several times (deep sleep?): screen on, off 1.5 s later, on again 08:48:56 | 1/1 restored 100 → 56 in one 7-press batch (none wasted), settled 25 s after the first screen-on. ARC dropped and came back twice during the batch (08:49:05–08:49:13). The app held the last press until ARC was back, and it landed. The user's reading: on wake the TV lists eARC as connected and then re-inits the port, which looks like a drop. The on-off blip stood down before any press (RESTORING → ARMED → RESTORING). Target 56 came from the user's 22:17 change. At standby (00:11) the amp already read 100, but the app didn't learn it | none (one process since the 14:42 boot, 18.1 h; afternoon power-cycle tests before that) | none seen by the app. The CEC history covers only 02:16–08:49 (1000 entries). In that window the amp hotplug dropped 108 times, every 2–6 min, always reporting 100 |
