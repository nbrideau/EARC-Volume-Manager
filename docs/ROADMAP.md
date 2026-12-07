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
| Distribution | GitHub Releases (signed APK) first. Obtainium-friendly. F-Droid maybe later. Not Play Store for now (review of `specialUse` FGS + accessibility service). | proposed |

## 1. Live with it (Phase 0, needs nights)

Exit when every wake restored to the saved level, there were no restarts and no wasted or
lost presses we can't explain, and every FEEDBACK line is struck through or has an item
here.

- [ ] At least 4 logged nights in total (2 so far, in [FEEDBACK](FEEDBACK.md#nights)).
      Run the "before each night" commands every evening: a reboot clears the CEC history.
- [ ] One of them with a **power cut** (unplug the TV, and the amp if it has its own
      supply).
- [ ] One with the TV **in standby for 8 h or more**, to catch a maintenance wake.
- [ ] Turn the remaining feedback into issues or items here.

## 2. The maintainer's review (the launch gate)

- [x] Read README, HOW_IT_WORKS, CONTRIBUTING and the vendor page as a stranger would
      (done 2026-12-07, several passes, no notes).
- [ ] Install the CI-signed APK from the `v0.1.0-rc4` pre-release, not a local build
      (rc1 to rc3 predate raising and the route checks), and run the remaining nights
      on it.
- [ ] Re-check history for personal data (see the checklist below).
- [ ] Decide: v0.1.0 as is, or one more week of nights.
- [ ] Then delete the rcs: `gh release delete v0.1.0-rcN --cleanup-tag` for rc1 to rc4.

## 3. Launch (Phase 4, not before 1 and 2)

1. Make the repo public and publish v0.1.0 as a **pre-release**, labelled "tested on one
   TV", with hand-written release notes ([RELEASING.md](RELEASING.md)).
2. Install paths: APK from Releases via the Downloader app, or `adb install`. Make it
   Obtainium-friendly.
3. Post where affected people are: r/AndroidTV, r/googletv, r/hometheater, XDA (Hisense),
   AVS Forum Hisense threads, and owners of ARC DACs/soundbars. Lead with the problem, not
   the app.
4. Scan the report QR once while signed out, to confirm the public issue form opens (a
   private repo shows everyone else a 404).
5. Triage: each device report becomes a row in `COMPATIBILITY.md`. Contributor PRs will
   probably be vendor pages and step-size/quirk entries.

### Pre-publish checklist

- [x] No IPs, serials or personal email in tracked files or history (checked 2026-12-04;
      `probe-out/` is gitignored)
- [x] LICENSE
- [x] Debug-only `ProbeReceiver` absent from the release APK (`scripts/check-release.sh`)
- [ ] Re-check history right before flipping the repo public

## Later (after launch)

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
