# Roadmap: from personal fix to public release

The app works on one setup (Hisense Google TV, Android 14, SMSL PS100 over ARC). This is
the plan for making it safe and usable on other people's setups, and for collecting
reports from them.

**Where it stands (2026-12-06):** the engineering is done. That covers safety on hardware
we haven't seen, setup and diagnostics without adb, public docs, and a release pipeline
proven with `v0.1.0-rc1`. What's left: finish living with it, the maintainer's review,
then launch. Results are in [TEST_PLAN](research/TEST_PLAN.md) and the git history;
day-to-day notes are in [FEEDBACK](FEEDBACK.md).

## Decisions

| Decision | Choice | Date |
|---|---|---|
| License | MIT ([LICENSE](../LICENSE)) | 2026-12-04 |
| Scope at launch | **Narrow:** TVs that treat ARC/eARC as an *absolute volume* device (Android 14+ AVB, H3 in [DESIGN.md](research/DESIGN.md)). On other TVs, detect them and say "unsupported". Don't try to support full-volume (H2) TVs. | 2026-12-04 |
| Persistent event log | Built for our own testing (`EventLog`, `scripts/pull-events.sh`), reused for public diagnostics. | 2026-12-04 |
| Raising the volume | Allowed: a restore raises an amp that woke quieter, up to the saved level and never above it. There's a switch on the setup screen ("Raise the volume", default on). Before this, the app only ever lowered. | 2026-12-05 |
| Distribution | GitHub Releases (signed APK) first. Obtainium-friendly. F-Droid maybe later. Not Play Store for now (review of `specialUse` FGS + accessibility service). | proposed (still to mark decided before launch) |

## 1. Live with it (Phase 0, needs nights)

Exit when every wake restored to the saved level, there were no restarts and no wasted or
lost presses we can't explain, and every FEEDBACK line is struck through or has an item
here.

- [x] At least 4 logged nights in total (in [FEEDBACK](FEEDBACK.md#nights); the 4th,
      2026-12-07→08, on `v0.1.0-rc5`, was clean).
      Run the "before each night" commands every evening: a reboot clears the CEC history.
- [ ] One of them with a **power cut** (unplug the TV, and the amp if it has its own
      supply).
- [x] One with the TV **in standby for 8 h or more**, to catch a maintenance wake.
      Met by 2026-12-05→06 (~8 h) and 2026-12-06→07 (~8.4 h after the 00:10 check). No
      maintenance wake was seen in either, so whether they happen is still open.
- [ ] Turn the remaining feedback into issues or items here.

## 2. The maintainer's review (the launch gate)

- [x] Read README, HOW_IT_WORKS, CONTRIBUTING and the vendor page as a stranger would
      (done 2026-12-07, several passes, no notes).
- [x] Install the CI-signed APK from the `v0.1.0-rc5` pre-release, not a local build,
      and run the remaining nights on it. rc4 was never installed (the TV kept a local
      debug build), and four commits after it (the earlier volume pop-up, the BETA tag,
      README wording, CI action bumps) had not been through a signed build. rc5 covers
      both; installed 2026-12-07, night 4 ran on it.
- [x] Re-check history for personal data (see the checklist below; done 2026-12-08).
- [x] Decide: v0.1.0 as is, or one more week of nights. **v0.1.0 as is** (2026-12-08).
- [x] Then delete the rcs: `gh release delete v0.1.0-rcN --cleanup-tag` for rc1 to rc4
      (rc4, the last one, deleted 2026-12-08; rc5 stays, night 4 ran on it).

### Known, not blocking (2026-12-07)

The maintainer's pre-launch review agreed these are known and don't block launch:

- **Priority to investigate (curiosity, not a blocker): the app is SIGKILLed about 60 s
  after it leaves the screen**, all day, on every build (`exit-info`: status 9,
  importance 125, foreground service; TEST_PLAN U12). It's probably the Hisense
  background cleaner. The system restarts the service within 1 s, and no restore has
  been missed. The maintainer wants to know what's killing it and why, so it's the next
  thing to dig into. It doesn't hold up launch. If reports from other TVs show restores
  missed after a kill, that's where to look too.
- **The amp's ARC hotplug drops 85–88 times a night in standby** (every 3–6 min, always
  reporting 100). The app stays ARMED with no presses. Informational.
- **The overnight power cut** is a nice-to-have: daytime power cycles (TEST_PLAN U7, B2,
  B3) cover the same code path.

## 3. Launch (Phase 4, not before 1 and 2)

1. Make the repo public and publish v0.1.0 as a **pre-release**, labelled "tested on one
   TV", with hand-written release notes ([RELEASING.md](RELEASING.md)). **Done
   2026-12-08**, and v0.1.0 is installed on the test TV.
2. Install paths: APK from Releases via the Downloader app, or `adb install`. Make it
   Obtainium-friendly.
3. ~~Post where affected people are~~. No advertising (decided 2026-12-08): people find it
   through search only. So the README's opening lines should name the problem in the words
   people search for (amp/soundbar volume jumps to 100 after the TV wakes, HDMI ARC/eARC).
4. Scan the report QR once while signed out, to confirm the public issue form opens (a
   private repo shows everyone else a 404). **Done 2026-12-08:** signed out it goes to the
   GitHub login, and after signing in the issue form opens filled in.
5. Triage: each device report becomes a row in `COMPATIBILITY.md`. Contributor PRs will
   probably be vendor pages and step-size/quirk entries.

### Pre-publish checklist

- [x] No IPs, serials or personal email in tracked files or history (checked 2026-12-04;
      `probe-out/` is gitignored)
- [x] LICENSE
- [x] Debug-only `ProbeReceiver` absent from the release APK (`scripts/check-release.sh`)
- [x] Re-check history right before flipping the repo public (2026-12-08, 54 commits:
      only the noreply author address; no emails, serials, MACs, keys or tokens; the
      only IP is the `10.0.0.5` usage example; signing secrets never tracked; the PNGs
      have no metadata and the diagnostics QR is pixelated. Redo it if anything is
      committed between now and the flip)

## Later (after launch)

- A faster restore. Raising the volume has been allowed since 2026-12-05, so a restore
  can afford to overshoot and correct with one volume-up press. Today it plans
  conservatively (never past the target, then a top-up batch, a settle wait after each
  batch and a final confirm), so a typical wake settles 21–25 s after screen-on.
  Try a less conservative plan: round to the nearest step instead of stopping short, so
  one batch usually does it, and fix a miss with a single press in either direction.
  Also look at the settle waits. Measure against the nights in FEEDBACK (presses,
  seconds to settle).
- A step model per amp. Today it's per TV port (see the README limitations). Prepared on
  2026-12-07: the app records the amp on each link (`ArcRoute.amp`, its Short Audio
  Descriptors) and resets the step model when that changes. Next: keep a model per amp
  instead of resetting, so swapping back doesn't re-measure.
- A full-volume (H2) TV mode.
- F-Droid.
- Vendor pages beyond Hisense, written from reports.
- The battery exemption on TVs that have no screen for it. On the Hisense both battery
  screens are stubs, so the setup screen hides the row there, and restores pass without
  it. If a report shows a TV that does stop the app in standby, document
  `adb shell dumpsys deviceidle whitelist +<pkg>` on that vendor page, or bring back a row
  that shows the command.
