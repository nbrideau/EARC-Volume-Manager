# Roadmap: from personal fix to public release

The app works on one setup (Hisense Google TV, Android 14, SMSL PS100 over ARC). This is
the plan for making it safe and usable on other people's setups, and for collecting
reports from them.

## Decisions

| Decision | Choice | Date |
|---|---|---|
| License | MIT ([LICENSE](../LICENSE)) | 2026-12-04 |
| Scope at launch | **Narrow:** TVs that treat ARC/eARC as an *absolute volume* device (Android 14+ AVB, H3 in [DESIGN.md](research/DESIGN.md)). On other TVs, detect them and say "unsupported". Don't try to support full-volume (H2) TVs. | 2026-12-04 |
| Persistent event log | Built now for our own testing (`EventLog`, `scripts/pull-events.sh`). Reuse it later for public diagnostics. | 2026-12-04 |
| Raising the volume | Allowed since 2026-12-05: restores raise an amp that woke quieter, up to the saved level and never above it (probe press first, bulk a step short, not while muted, not after lowering in the same restore), and the test restore undoes its own press. Was "only ever lowers". Switch on the setup screen ("Raise the volume", default on; off also skips the test's undo). Needs a wake test on the TV | 2026-12-05 |
| Distribution | GitHub Releases (signed APK) first. Obtainium-friendly. F-Droid maybe later. Not Play Store for now (review of `specialUse` FGS + accessibility service). | proposed |

## Remaining work (plan, 2026-12-05)

Phases 1–3 are done, apart from the items below. Phase 4 waits for Phase 0 and the
maintainer's own review. Work in this order; A runs on the calendar alongside B.

**A. Finish Phase 0 (needs nights, mostly you)**

1. Log at least 3 more nights, so 4 in total. Run the "before each night" commands every
   evening: a reboot clears the CEC history, as it did on night 1.
2. Include at least one **power cut** (unplug the TV, and the amp if it's on its own
   supply) and one night with the TV left **in standby for 8 h or more**, to catch a
   maintenance wake.
3. Exit when: every wake restored to the saved level, there were no restarts and no
   wasted or lost presses we can't explain, and every FEEDBACK line is either struck
   through or has an item here.

**B. Engineering left before launch**

| # | Item | Why | Size |
|---|---|---|---|
| B1 | ~~Re-run short standby and power cycle~~ **Done 2026-12-05** on the B5 build (CI key, fresh data). Short standby (13:11): fake 100 ignored, no presses, settled at 50. Long standby, DAC powered down (13:14): 7 presses with one dropped (`not learned`) plus two 1-press corrections, at 50 by +20 s after screen on. Power cycle (13:16): started at +20.9 s from `LOCKED_BOOT_COMPLETED`, 8 presses 100 → 50 with no correction, at 50 by +34 s, settled +39.5 s; service held 19 s by the Hisense queue, restore didn't wait | Closes the Phase 1 re-test. Step now 6.27 from 5 batches (PS100 ≈ 6.25) | done |
| B2 | ~~Boot gap~~ **Done 2026-12-05.** A `start timing` line showed request → `onCreate` at 15.5–16.9 s, against ~150 ms of our own setup. Cause: the Hisense boot service queue (`VtUniversalBatchStartProc`). `persist.vt.batch_start false` cuts it to 72 ms and the restore starts ~15 s sooner. A gap of 5 s or more logs `service start held back`. Since B3 the restore doesn't wait for the service, so the setprop isn't needed | Other vendors may throttle boot services too, and the app-side fix is folded into B3 | done |
| B3 | ~~Restore-logic tests~~ **Done 2026-12-05.** The state machine is now plain-Java `VolumeGuard` with injected clock, scheduler and I/O. `VolumeGuardTest` replays the TEST_PLAN timelines on a simulated TV and amp (`FakeTv`); each of 6 past bugs, re-introduced, fails its test. `GuardHost` owns the guard in the process and starts it from `BootReceiver` and the accessibility bind; the service is only the foreground keep-alive. On the TV with the Hisense queue on, the restore settled at 38.6 s while the service was held until 42 s | Follow-up done: a batch a whole step short of an established estimate (a dropped press) isn't learned. One drop had pulled the step 6.26 → 6.06; a drop on every wake would have overshot within 5 wakes. A too-high estimate still converges through the 1-press corrections | done |
| B4 | ~~Release pipeline dry run~~ **Done 2026-12-05.** `v0.1.0-rc1` ran green (tag check now allows `-rcN`). CI cert SHA-256 matches the one above, `check-release.sh` OK, downloaded APK matches its `.sha256`. The rc1 pre-release is kept for review C, then delete it: `gh release delete v0.1.0-rc1 --cleanup-tag` | done |
| B5 | ~~Fresh-install pass~~ **Done 2026-12-05.** CI-key release build installed over rc1, data cleared, setup done with the new first-run wizard (33a2728). Found: the first open restored to the default (20) before the user had chosen a level; fixed in 8dc26ed (keeps the current level). Reboot afterwards: restore started 22 s after boot and settled at 50 by 40 s, one dropped press absorbed by a 1-press correction, step 6.38 vs 6.26 before the wipe | Minor: missed the wizard's "press volume-up to undo" after the test (FEEDBACK) | done |

**C. Your review (the launch gate)**

- Read README, HOW_IT_WORKS, CONTRIBUTING and the vendor page as a stranger would.
- Install the CI-signed APK (from B4), not a local debug build.
- Re-check history for personal data (pre-publish checklist).
- Decide: v0.1.0 as is, or one more Phase 0 week.

**Deferred until after launch:** a step model per amp (today it's per TV, see the README
limitations), a full-volume (H2) TV mode, F-Droid, vendor pages beyond Hisense
(they'll come from reports), and the battery exemption on TVs without a screen for it.
On the Hisense both battery screens are stubs, so since 2026-12-05 the setup screen and
the guide hide the row there (restores pass without it, B1). If a report shows a TV that
does stop the app in standby, document `adb shell dumpsys deviceidle whitelist +<pkg>`
in that vendor page, or bring back a row that shows the command.

## Phase 0: Live with it (now → a few days)

- [x] Persistent event log in device-protected storage, rotated at 1 MB, including crashes.
      Pull it with `scripts/pull-events.sh <serial>`.
- [ ] Keep a feedback list: one line per annoyance, with the time, so it can be matched to the event log. Started: [FEEDBACK.md](FEEDBACK.md).
- [ ] Collect several nights of data. Look for:
  - overnight maintenance wakes (like the 03:27 one in the research/TEST_PLAN log): does the
    restore run with the screen off, or not at all?
  - process deaths or restarts over multi-day uptime (`process start` / `service destroyed` lines)
  - restores that "succeed" at the wrong level, wasted or lost presses

  Before each night: `cmd hdmi_control history_size set 1000` (reset by reboot) and
  `setprop persist.log.tag.EarcVolume V`. Next morning: `scripts/pull-events.sh <serial>`.

  | Night | Wakes | Restores | Restarts | Maintenance wakes |
  |---|---|---|---|---|
  | 2026-12-04→05 | 3, all by the user (23:23, 01:07, 08:30) | 3/3 restored 100 → 50 in one 8-press batch, settled in 14–17 s | none (uptime 19.6 h) | none seen; the TV's CPU was awake ~5 min of the 3.5 h standby before 08:30. The CEC history had been reset by a reboot, so the amp's side of the night is missing |
- [ ] Turn the feedback into issues or items below.

## Phase 1: Safe on hardware we haven't seen (release blockers)

The code assumes this exact setup in places. On other setups, these would misbehave:

| Assumption | Risk elsewhere | Fix | Status |
|---|---|---|---|
| `DAC_STEP = 100/16` (PS100) | An amp with 50/100 steps gets too few presses per batch; the restore crawls or times out | Calibrate: measure the reported change per press, store it per device | Done: `StepModel`, keyed by `ArcRoute.key`. An amp it hasn't seen gets a 1-press probe, then it learns from every good batch. Your own presses are sampled as a cross-check |
| The TV uses absolute volume | A full-volume TV reads a fake 100 forever; the app could press volume-down for 60 s and take the amp to 0 | Detect "presses don't move the index, or move it by 1" → stop, report unsupported, never retry blindly | Done: every settled batch is checked (`StepModel.check`). No movement, or less than half the expected step per press, stops the restore. A second such stop in a row pauses automatic restore until the user resumes it in the app |
| Link is ARC | eARC is untested | Log the route type. Mark it "untested" in the compatibility table | Done: logged on start and when ARC is added; shown in the app with "(untested)" for eARC |
| Hisense boot block | Other vendors have their own background-start killers | Detect a late start after boot (uptime at `process start`), show it in the app, link a per-vendor page | Done: first start per `BOOT_COUNT` later than 180 s → "LATE" in the app with a link to `docs/vendors/` |

Safety guarantees to state publicly and test:

- [x] It never goes above the saved level (was "only ever lowers" until 2026-12-05). It never uses `setStreamVolume`.
- [x] There's a hard cap on presses per restore: `StepModel.budget` (enough for max → 0
      once per amp reset, plus 2) and at most 8 batches.
- [x] It bails out on anything unexpected: no movement, too little movement, a rise, more
      than one amp reset, budget or batch cap reached, or a timeout after pressing.
- [x] It has no `INTERNET` permission. `scripts/check-release.sh` checks the built APK
      (and that `ProbeReceiver` isn't in it).

Still to do before release: re-run the U6/U7/U9 wake and power-cycle tests on this build.
Watch the `batch:` lines in the event log. The first restore after install probes with
1 press.

## Phase 2: Usable without adb knowledge

- [x] Setup screen with live checks (`MainActivity`): one card per check, each with a
      status icon (green / amber / red / grey info), what's wrong, and a button to fix it. Checks: automatic restore (resume if
      paused), audio output (ARC / eARC untested / not ARC), test restore, saved level and
      amp step, volume display (accessibility, overlay or toast), battery exemption (asks
      directly, then the settings list, then shows the adb command), start at boot
      (LATE → "How to fix" shows the vendor page as a QR code).
- [x] **"Test restore" button:** 1 press down, waits for the reading to settle, judges it
      with `StepModel.check` like a restore batch, and learns the step if it's OK. The saved
      level is left alone, and since 2026-12-05 the test presses volume-up to undo its press.
      The result is stored and shown as the compatibility check. A change of 1 is flagged
      as "probably works, check your amp's display": a 100-step amp and a full-volume TV
      look the same. Tested on the Hisense/PS100: 31 → 25, OK.
- [x] Diagnostics screen (`DiagnosticsActivity`): device, Android version, route, volume,
      behaviour guess, step model, last test, restore state, boot start, display,
      battery, the last 200 events, and a **QR code that opens a prefilled GitHub issue**
      (`IssueLink`, max 1200 chars, about a version 24 code: a six-line summary plus as many
      recent non-debug events as fit, condensed to `HH:MM:SS message` with the date once per
      day and back-to-back repeats folded). The first version allowed 1800 chars (version 31)
      and was slow to scan. It decodes to a complete link (checked with zxing on a TV screenshot).
- [x] Event log in release builds: on the diagnostics screen, and through
      `adb shell dumpsys activity service io.github.nbrideau.earcvolume/.VolumeGuardService [events]`.
      `scripts/pull-events.sh` falls back to that when `run-as` isn't available.
- [x] Release signing from env or a gitignored `keystore.properties`; `versionName` 0.1.0
      (`versionCode` 2); `ci.yml` (tests, unsigned release, `check-release.sh`) and
      `release.yml` (on `v*` tag: tag = versionName check, sign, `apksigner verify`,
      pre-release with APK + SHA-256). See [RELEASING.md](RELEASING.md).
- [x] **You:** create the release key, back it up, and add the 4 repository secrets
      (RELEASING.md). Done 2026-12-04: RSA 4096, alias `earc-volume`; local signed build
      passes `apksigner verify` and `check-release.sh`. Cert SHA-256:
      `6a5f0447579802b90c74cd8f91fc386895b53c98aa55aa33575522678f573c56`.

## Phase 3: Public docs

Restructured, nothing deleted. The research docs are useful to contributors with other TVs.

- [x] `README.md` rewritten: the problem, "is it your hardware?" (USB power), who it's for,
      safety promises, install, setup, limitations, report your TV.
- [x] `docs/HOW_IT_WORKS.md`: the three volume behaviours in plain words (H1–H3), what
      the app does, safety promises, boot start.
- [x] `docs/COMPATIBILITY.md`: TV / Android / amp / link / step / result / notes / reporter.
- [x] `docs/vendors/hisense.md`: boot block + setprop workaround (from Phase 1).
- [x] `docs/research/`: DESIGN.md and TEST_PLAN.md as the lab notebook. The "tell me"
      voice is gone, and the DESIGN architecture and safety rules now match the code (it
      still described `setStreamVolume`).
- [x] `CONTRIBUTING.md`: device reports, `probe.sh`, `pull-events.sh` (incl. release
      builds), vendor pages, code layout, safety rules for changes.
- [x] `.github/ISSUE_TEMPLATE/`: "Device report" and "Bug" issue forms. The app's QR code
      now opens the device report form with the `diagnostics` field prefilled
      (`?template=device-report.yml&diagnostics=…`).
- [x] Check the QR prefill on github.com: works (2026-12-04, signed in while the repo is
      still private; a private repo shows 404 to everyone else). The QR fills `tv` and
      `diagnostics`; the amplifier is typed in. Test report: issue #1.
- [ ] After launch: scan once signed out to confirm the public form opens.
- [x] Look: "inoffensive and unobtrusive" (see "App look" in [DESIGN.md](research/DESIGN.md)).
      Original grey "ARC + level meter" launcher icon, TV banner and status-bar icon; an
      always-dark slate theme with card rows, muted Material status icons and a light-grey
      focus fill that reads across the room; themed dialogs that start on the safe button.
      README has a beta warning and two screenshots (`docs/images/`).

## Phase 4: Launch

1. Make the repo public and publish v0.1.0 as a **pre-release**, labelled "tested on one TV".
2. Install paths: APK from Releases via the Downloader app, or `adb install`. Make it Obtainium-friendly.
3. Post where affected people are: r/AndroidTV, r/googletv, r/hometheater, XDA (Hisense),
   AVS Forum Hisense threads, and owners of ARC DACs/soundbars. Lead with the problem, not the app.
4. Triage: each device report becomes a row in `COMPATIBILITY.md`. Contributor PRs will
   probably be vendor pages and step-size/quirk entries.

## Pre-publish checklist

- [x] No IPs, serials or personal email in tracked files or history (checked 2026-12-04;
      `probe-out/` is gitignored)
- [x] LICENSE
- [ ] Re-check history right before flipping the repo public
- [x] Debug-only `ProbeReceiver` absent from the release APK (`scripts/check-release.sh`)
