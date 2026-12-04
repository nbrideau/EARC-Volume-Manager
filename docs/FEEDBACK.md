# Phase 0 feedback

One line per annoyance or surprise, newest last. Note the time (TV clock) so it can be
matched to the event log (`scripts/pull-events.sh`). When an item is dealt with, strike it
through and say where: a commit, an issue, or a ROADMAP item.

Format: `YYYY-MM-DD HH:MM · what happened · status`

- 2026-12-04 13:27 · Long standby: restored to 25, not 31 (one step too low; 12 presses planned from a step learned by the 1-press test) · ~~fixed~~ in `stepmodel-accuracy` (press-weighted learning, never plan past the target), confirmed 13:38
- 2026-12-04 13:29 · Power cycle: `LOCKED_BOOT_COMPLETED` at +26 s but the service started at +42 s; DAC at 100 for those 16 s · open: watch over more boots, then look at what holds `startForegroundService` back at boot
- 2026-12-04 13:41 · `am force-stop` turned off the accessibility service (display fell back to the app overlay) · test-only gotcha, noted in TEST_PLAN; a user won't hit it unless they force-stop the app in Settings
