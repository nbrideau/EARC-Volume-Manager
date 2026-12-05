# Test plan for unknowns

> Lab notebook from the first TV (Hisense, Android 14, SMSL PS100 over ARC). Kept because
> the same experiments answer the same questions on other TVs: see
> [CONTRIBUTING.md](../../CONTRIBUTING.md) for running them on yours.

The design in [DESIGN.md](DESIGN.md) depended on facts about the TV that weren't known at
the start. Each unknown below has an experiment, the expected observations, and what each
outcome means for the design. The results log at the end records what was found.

> **Hearing safety for every test:** before each experiment, turn the **amplifier's own
> volume knob down** (or select a different input on the amp / disconnect speakers) so
> that a jump to 100 % is harmless. Use the amp's display, not your ears, to observe
> levels wherever possible. Tests never script volume *increases*.

Legend: 👤 = needs a person (physical observation or the remote), 🤖 = can be run over ADB.

---

## Phase 0 — Connectivity and baseline capture

**Prerequisite (👤):** on the TV go to *Settings → System → Developer options →
Wireless debugging* and turn it on. Note the `IP:port` shown. If the computer is no
longer paired, use *Pair device with pairing code* and run
`adb pair <ip>:<pair-port> <code>`. Then:

```sh
adb connect <tv-ip>:<port>
scripts/probe.sh <tv-ip>:<port> baseline
```

`scripts/probe.sh` is read-only. It saves `getprop`, features, `dumpsys audio`,
`dumpsys hdmi_control`, `settings list {system,global,secure}` filtered for
volume/hdmi/cec/arc, and audio device ports into `probe-out/<label>-<timestamp>/`.

**👤 Also record:** TV brand/model, amplifier brand/model, and whether the amp is
connected to the TV's eARC port directly. Also whether "Sound output" in TV settings shows
eARC/ARC/"Audio system", and the CEC/"HDMI control" settings as shown.

---

## Unknowns

### U1 — What exactly is "100 %"? 👤
Is it the TV's on-screen slider, the amp's display, or just perceived loudness?

- **Test:** With eARC active, press TV remote Vol−. Watch both the TV screen and the
  amp's display. Then power-cycle the TV (standby → on) and record what each shows.
- **Record:** what changes on the amp display when the TV remote's volume keys are
  pressed? Does the amp's number change after TV wake?
- **Decides:** H1/H3 (the TV index matters) vs H2 (only the amp level matters).

### U2 — What output device and volume behaviour is eARC? 🤖
- **Test:** from the baseline dump, read `Devices:` under `STREAM_MUSIC`,
  `mFullVolumeDevices`, `mFixedVolumeDevices`, `absolute volume devices=`,
  `adjust-only absolute volume devices=`, `mHdmiCecVolumeControlEnabled`,
  `mHdmiSystemAudioSupported`.
- **Outcomes:**
  - `0x40001`/`0x40000` in **full volume** → H2 (or H3 if also listed as absolute).
  - Listed in **absolute volume devices** → H3 (AVB active).
  - Neither, with a per-device index under `Current:` → H1.

### U3 — Is the TV sending CEC volume to the amp? 🤖 + 👤
- **Test:** `dumpsys hdmi_control` before and after pressing Vol− a few times; look
  for `<User Control Pressed>` (0x44, operand 0x42) or `<Set Audio Volume Level>`
  (0x73) in the message history, and `<Report Audio Status>` (0x7A) replies.
  `cmd hdmi_control help` lists the available shell controls on this build.
- **Decides:** whether the amp ever reports its level, which is needed for the OSD in
  the H2/H3 cases.

### U4 — Can an app read and set the eARC level? 🤖
- **Test (read):** `adb shell cmd media_session volume --stream 3 --get` with eARC active.
- **Test (set, downward only):** with the amp knob low,
  `adb shell cmd media_session volume --stream 3 --set <current-2>` and confirm with
  👤 that the amp/TV actually got quieter. Then repeat the same call from a debug
  button in the app (`AudioManager.setStreamVolume`). The shell has more privileges
  than an app, so the app call must be tested separately.
- **Outcomes:** works from the app → G1 is feasible on-TV. Ignored for the full-volume
  device → move to fallback A/B/C.

### U5 — How can we observe volume changes? 🤖
Candidates, ranked best first:
1. Dynamic receiver for `android.media.VOLUME_CHANGED_ACTION` (hidden, but delivered
   in practice). Check that `EXTRA_VOLUME_STREAM_TYPE` = 3 fires on remote presses.
2. `ContentObserver` on `Settings.System` keys matching `volume_music_hdmi*`. Find the
   exact key names with `settings list system | grep volume` before/after pressing Vol−.
3. Polling `getStreamVolume` every 500 ms while the screen is on (last resort).
- **Test:** a debug build logs all three. 👤 Press Vol± and mute on the remote.
- **Note:** in the H2 case none of these fire, because the TV index never changes. We'd
  need `<Report Audio Status>` (system-only) or the amp's network API.

### U6 — When and how does the TV reset volume? 🤖 + 👤
- **Test:** run `adb logcat -v time -b all > reset.log` plus a 500 ms poll of
  stream 3 volume. 👤 Perform each scenario, noting the wall-clock time:
  1. Standby → on (remote power button)
  2. Full reboot (`adb reboot` or unplug)
  3. Amp off → on while TV is on
  4. Switch TV input away from and back to an HDMI source / apps
  5. Leave the TV idle until screen-saver/sleep, then wake
- **Record:** which scenarios reset to 100 %, and how many ms after
  `SCREEN_ON`/device-added the reset lands. That gives the settle delay and retry
  window for the Restorer.

### U7 — Does a background service survive standby and boot? 🤖
- **Test:** install the debug build with a `specialUse` FGS that logs a heartbeat
  every 30 s. Check `BOOT_COMPLETED` delivery time after reboot and heartbeats across
  a 1 h standby. Test with and without the `deviceidle whitelist` entry.
- **Also check:** does TCL/Google TV "quick start"/eco standby freeze or kill the
  process? (`dumpsys activity processes | grep earcvolume` after standby.)

### U8 — Can we draw an on-screen indicator? 🤖 + 👤
- **Test:** grant `SYSTEM_ALERT_WINDOW` via `appops`, show a
  `TYPE_APPLICATION_OVERLAY` bar from the service over (a) the home screen, (b) a
  streaming app (YouTube/Netflix), (c) an HDMI input. Fallback: a text `Toast`.
- **Feedback needed:** 👤 does it appear in each context? Is it readable from the couch?
  Does it steal remote focus? It must not.

### U9 — Race with the TV's own reset 🤖
- **Test:** using U6 timings, run the restore at +0, +500, +1500, +3000 ms after the
  trigger and verify that the level sticks 10 s later. Repeat 10× per scenario.
- **Pass:** 10/10 sticks with no audible 100 % burst. 👤 report if any burst is heard
  at a low amp setting.

### U10 — What does the amp expose? 👤 → 🤖
- **Needed only if H2.** Look up the amp model for an IP control API (or scan its ports
  on the LAN, with the owner's OK) or an IR code set.

---

## Exit criteria (before writing the real service)

All met on the first TV; see the results log.

- [x] H1/H2/H3/H4 decided (U1–U3): H3, absolute volume
- [x] Restore mechanism proven to make it quieter, from the app (U4): `adjustStreamVolume(ADJUST_LOWER)`, never `setStreamVolume` (U4b)
- [x] Change-detection mechanism chosen (U5): `VOLUME_CHANGED_ACTION`
- [x] Reset scenarios and timings recorded (U6), restore race solved (U9)
- [x] Service survives boot and standby (U7): with the Hisense boot fix
- [x] OSD method chosen (U8): accessibility overlay, then app overlay, then toast

## Results log

| Date | Unknown | Result | Notes |
|------|---------|--------|-------|
| 2026-12-04 | Phase 0 | Hisense "SmartTV 4K FFM" (HVCL), Android 14 / API 34, Google TV | Amp on HDMI 3 identifies over CEC as "Soundbar", CEC 2.0, supports `<Set Audio Volume Level>` |
| 2026-12-04 | U2 | **H3: Absolute Volume Behavior.** `absolute volume devices=0x40000,0x40001`, CEC volume control on, System Audio active | Link actually runs as **ARC** (`mEarcStatus: 2` = ARC pending, route `hdmi_arc`), not eARC. Indexes: `volume_music_hdmi_arc=68`, `volume_music_hdmi_earc=100` |
| 2026-12-04 | U3 | The TV mirrors the amp. The amp sends `<Report Audio Status>` and the TV copies it into `STREAM_MUSIC` (`setStreamVolume … flags:0x2001 from android`). Remote keys → `<User Control Pressed> Volume Down`, one step = ~6 units | The only `<Set Audio Volume Level>` the TV ever sent was `0x7F` (AVB support probe, "no change"). The TV never sent `0x64`. |
| 2026-12-04 | U1 (partial) | **The amp itself reports 100** right after reconnect (08:26:42, `50:7A:64`). It was at 31 at 23:40 the night before. | The reconnect at 03:27 (TV maintenance wake?) predates the CEC history. Open question: does the amp reset itself to 100 (power-on volume setting), or does it misread the `0x7F` probe as "max"? → U1b |
| 2026-12-04 | U4 | Shell `setStreamVolume(64)` → **ignored**, no CEC sent. Shell `adjustStreamVolume(LOWER, flags 0)` → **ignored**. `input keyevent VOLUME_DOWN` → **works** (68→62, CEC UCP sent) | Key path uses `adjustSuggestedStreamVolume` with flags `0x1005` (FROM_KEY\|PLAY_SOUND\|SHOW_UI). Next: test app-side variants (U4b) |
| 2026-12-04 | U5 | `VOLUME_CHANGED` is sent with `device:262144` (`0x40000`, hdmi_arc) on every amp report | Dynamic receiver for `android.media.VOLUME_CHANGED_ACTION` should work |
| 2026-12-04 | U1b | **Root cause (likely): the DAC is powered from the TV's rear USB 2 port, which this TV switches off in standby.** Every wake is a cold boot for the DAC, which starts at 100. | User-confirmed. The old TV had a USB "charging"-type setting that kept the port powered. No equivalent found on this TV: searched `settings` and the strings in TvSettings + `com.vt.customsettings`. "PowerMOD Power" is for Hisense laser TVs, not USB. Fix: power the DAC from a separate USB supply, then re-test whether the AVB `0x7F` probe alone changes the level (cause b). |
| 2026-12-04 | U1b | Standby/wake at 09:49: the DAC reported 62 before `<Standby>`, then **100 on its first report after hotplug, before** the TV's `0x7F` probe | Confirms power loss as the cause. Timeline: hotplug +0 s, report 100 at +1 s, ARC route flaps until about +5 s |
| 2026-12-04 | U4b | From the **app**: `adjustStreamVolume(LOWER, 0)` and `adjustSuggestedStreamVolume` send CEC volume-down (works). `setStreamVolume` sends `<Set Audio Volume Level>`, which the **PS100 ACKs but ignores**: the TV's index changes and the DAC doesn't, a dangerous desync. `dispatchMediaKeyEvent` has no effect | The restore must use relative steps only, **never** `setStreamVolume` |
| 2026-12-04 | U4b | The PS100 has **16 steps** (6.25 per press on the 0–100 scale). It applies every press, but `<Report Audio Status>` lags 2–3 presses behind | A closed loop reading the index overshot (25 → 0). Fix: compute the steps needed, send them 400 ms apart, wait 1.5 s for reports to settle, then re-check |
| 2026-12-04 | U6/U9 | **End-to-end standby/wake ×2: restored to saved 31 both times.** Timeline (2nd run): screen on +0, DAC reports 100 at +2.1 s, ARC route at +4.6 s, first press +5.5 s, 68 at +7 s, 31 at +16 s | Slow because (1) a 100 ms route drop at +7.4 s discarded pending presses and caused a 3.7 s gap, (2) 1.5 s settle before the first batch, (3) 1 of 6 presses lost. Fixed: keep pending presses across route drops, no settle before the first press, settle 1.0 s. Expected ~+10 s to target. Re-test pending |
| 2026-12-04 | U9 | 3rd wake test: the OSD "(restored)" appeared (U8 ✓), but the restore **overshot to 6** (target 31) | The "ARC added" callback after the 100 ms route drop restarted the restore, so pending presses were discarded and recomputed from a stale index (75) on top of the presses still in flight. Fixed: triggers during an active restore only extend its deadline. Re-test pending |
| 2026-12-04 | U9 | 4th wake test: duplicate triggers were ignored ✓, but it **overshot to 12** | Batch 1 sent 10 presses (one lost in the route drop). The DAC applied all of them but its reports lagged ~3 s, so the re-check 1 s after the last press read 50 instead of 37 and added 3 more. Fixed: re-check only after the reported value has been unchanged for 2.5 s. Re-test pending |
| 2026-12-04 | U6/U9 | 5th test, normal standby: **restored to 31** ✓ (DAC 100 at +2 s, 56 at +7 s, 31 at +14 s) | 4 presses were wasted before ARC switched to absolute volume |
| 2026-12-04 | U6/U9 | 5th test, **short standby, DAC kept power**: the DAC was at 31, but the app read **100** and stepped it to **0** | After wake the TV holds ARC in `DEVICE_VOLUME_BEHAVIOR_FULL`: the index reads a fake 100, and presses only move the local index by 1 (99, 98…). About 0.3–1 s after ARC is re-added, the TV sends `<Give Audio Status>` itself and the index snaps to the DAC's real level. Fixed: no reading or pressing until ARC has been back for 1.5 s (after screen-on, wait for ARC-added first, with an 8 s fallback). Re-test both kinds of standby |
| 2026-12-04 | U6/U9 | 6th test, normal standby: **restored to 31 with no wasted presses** ✓ (DAC 100 at +3 s, 11 presses from +7 s, 31 at +14 s) | ARC trust gate works |
| 2026-12-04 | U6/U9 | 6th test, short standby (DAC kept power): the wake was handled correctly (index snapped to the real 31 at +3.8 s). But the user pressed standby again at +7.4 s; the TV set FULL behaviour (index 100) **0.24 s before** `SCREEN_OFF` reached the app, and the app planned 11 presses from that 100. None were sent, by luck | Standby race. Fixed: plan presses only from a reading that has been unchanged for ≥ 1 s. Re-test the short standby |
| 2026-12-04 | U6/U9 | 7th test, two short standbys (DAC kept power). 1st: wake 10:27:59, back to standby at +6 s; no presses planned (race fix held). 2nd: wake 10:28:10, settled at 31 at +9 s with no presses. CEC history: DAC reported 31 (`0x1F`) throughout, no Volume Down sent | **Pass.** Short standby and quick re-standby handled |
| 2026-12-04 | U7 | Full power cycle: **app never started.** `LOCKED_BOOT_COMPLETED`/`BOOT_COMPLETED` were queued for `BootReceiver`, but ActivityManager looped `Failure starting process` (~2800 times in 2 min, no reason logged). The DAC came up at 100 (`50:7A:64`) and stayed there; lowered to 31 manually via `input keyevent`. Opening the app by hand started it at once. Cause: Hisense DeviceAssistant (`com.vt.tv.protector`, `hook_service`) blocks auto-launch of apps not on its boot whitelist | **Fail.** User must allow auto launch in Device Assistant → App Manager. Re-test the power cycle after |
| 2026-12-04 | U7 | Power cycle after allowing auto launch: **still blocked** (~2900 start failures; DAC at 100, lowered to 31 manually). The toggle did save: `settings global allowed_self_launch_3rd_packages` contains the package. Decompiled `services.jar`: the block is `com.vt.hisensehook.AppSwitchVtImp.beforeStartProcess` → `VtInterceptApp.blockProcStart`. `intercept3rdProc` reads the allowed list only once per boot, on its first call, and caches it with an `XXX.XXXX` sentinel, so a read that runs too early is never refreshed. Enabled `persist.log.tag.HiPerf V` and `persist.sys.perf.log true` to log the reason on the next boot | Re-test the power cycle with HiPerf logging |
| 2026-12-04 | U7 | Power cycle with HiPerf logging: **blocked**; HiPerf log confirms `[VtInterceptApp] intercept 3rd app.processName: io.github.nbrideau.earcvolume(broadcast) before boot_completed` (~3900 times, for at least 2 min). The allowed-list load message never appears, although the package is in `allowed_self_launch_3rd_packages`, so the Device Assistant toggle has no effect at boot on this firmware. DAC lowered 100 → 31 manually. The amp's analog master is at 15 %, which caps the risk | Choose a bypass: `persist.vt.hi_intercept_proc=0` (global) or a package name matching the code's exemption list |
| 2026-12-04 | U7 | Same boot, checked later: the block is **time-limited**. `VtUniversalBatchStartProc.bootServiceRunnable` clears `persist.vt.hi_interce_after_launcher` at `mTime:300` (about 5 min after boot), and the app then started by itself (`BOOT_COMPLETED` at 10:48:11, settled at 31). Turbo mode (`persist.sys.hi_perf_mode`, the only setting Device Assistant writes for it) is not read by `intercept3rdProc` or the boot timer | Auto start works, but 5 min late; the DAC sits at 100 until then. Turbo mode ruled out by code |
| 2026-12-04 | U7 | Power cycle with `persist.vt.hi_intercept_proc=0` (set by the user over ADB; it persisted): **pass**. No interceptions, no start failures. `LOCKED_BOOT_COMPLETED` at 10:52:33, service up at 10:52:53, DAC reported 100 → 11 presses → 31 at 10:53:00 (about 7 s after the service started), settled 10:53:07. HiPerf debug logging turned back off | **Pass.** Requires `persist.vt.hi_intercept_proc=0` on this Hisense firmware |
| 2026-12-04 | U6/U7/U9 re-run (Phase 1 build) | Long standby: DAC 100, one batch of **12** presses → **25** (target 31), check OK. Short standby: fake 100 ignored, no presses. Power cycle: app started 25 s after boot (not late; boot detection ✓), 12 presses → 31, OK | **Undershoot.** The step was learned only from the 1-press test restore (31 → 25 = 6.0; the real PS100 step is 6.25, floored). Planning `ceil((c−t−0.5)/s)` gave 12 instead of 11. The power cycle hit 31 only because the DAC dropped one press. Fixed: learning weighted by presses (a 12-press batch counts 12× a probe), and planning `floor((c−t+0.5)/s)`, so a slightly-off estimate lands a step above and a correction follows. Also seen: `LOCKED_BOOT_COMPLETED` at +26 s, but the service started at +42 s (DAC at 100 meanwhile; the earlier U7 pass shows the same ~20 s gap). |
| 2026-12-04 | U6/U9 (step fix) | Long standby: DAC 100 at screen on 13:38:29; ARC added at +5.4 s and again at +7.1 s (route flap); **11 presses** from +8.7 s; `batch: 11 press(es) moved 100 -> 31: OK` at +17 s; settled at **31** at +20 s. Step 6.00 → 6.21 | **Pass.** On target, no correction batch needed, no dropped presses this time |
| 2026-12-05 | B2 boot gap | `adb reboot` with the `start timing` build: `BootReceiver` at 26.4 s, service `onCreate` at 41.9 s. `start timing ms: request call 278, request -> onCreate 15473, onCreate 100, startForeground 15, route 36`. Restore 100 → 50 from 43.9 s | **System delay, not ours.** Our setup is ~150 ms; the main thread was free from 26.8 s (accessibility connected) |
| 2026-12-05 | B2 boot gap | Reboot with HiPerf logging: `VtAssociationForAppLaunch is Disabled` (ruled out). `[VtBatchStartProc] add boot Service: …VolumeGuardService` at 21.8 s; launcher on top 21.5 s; queue released from 36.8 s, one service per 0.3 s; ours `start boot Service` at 38.7 s. request → onCreate 16925 ms | **Cause: Hisense boot service queue** (`VtUniversalBatchStartProc`). Skipped when `persist.vt.batch_start=false` (`isSpecialMode`) |
| 2026-12-05 | B2 boot gap | Reboot with `persist.vt.batch_start false`: no `add boot Service` lines. `request -> onCreate 72` ms; service up at 22.4 s; restore 100 → 50 from 29.2 s (waits for ARC), `batch: 8 press(es) moved 100 -> 50: OK`, settled 39.6 s. `BOOT_COMPLETED` at 29.7 s (was 74 s) | **Pass.** Restore ~15 s sooner. Documented as an optional fix in `docs/vendors/hisense.md` |
| 2026-12-05 | B3 refactor | Standby/wake ×2 on the `VolumeGuard` build (step 1, then step 2 with `GuardHost`): 100 → 50, one with a dropped press and a 1-press correction, one in a single 8-press batch across a route flap | **Pass.** Same behaviour as before the refactor |
| 2026-12-05 | B3 boot | Reboot with `persist.vt.batch_start` back at `true` (queue on) and the restore owned by the process: `BootReceiver` 21.6 s, restore started 21.8 s (waits for ARC), `restoring 100 -> 50` at 28.0 s, `batch: 8 press(es) moved 100 -> 50: OK`, settled 38.6 s. Service released by the queue at 42.1 s (`held back 19 s; the restore didn't wait for it`) | **Pass.** The queue no longer delays the restore; `batch_start=false` not needed. Property left at `true` |
| 2026-12-04 | U11 | `SYSTEM_ALERT_WINDOW` reset to `default`, accessibility service bound: volume keys on the home screen still showed "Volume 25" / "31". The topmost window was the app's with `appop=NONE`, i.e. the accessibility overlay, not `TYPE_APPLICATION_OVERLAY`. Grant restored afterwards | **Pass.** The display needs no adb grant when the accessibility service is on |
| 2026-12-04 | Phase 2 UI | Paused state injected into prefs (2 strikes + NO_EFFECT reason): setup screen showed ✗ "Paused: …", "Run Test restore below", **Resume** focused. Resume cleared the reason and strikes and restarted the service | **Pass.** Gotcha: `am force-stop` removes the app's accessibility service from `enabled_accessibility_services`, so the display silently falls back. Re-enable it with `settings put secure enabled_accessibility_services io.github.nbrideau.earcvolume/io.github.nbrideau.earcvolume.VolumeKeyService` (and `accessibility_enabled 1`) |
| 2026-12-04 | — | This TV only logs errors by default (`log.tag=E`). Enable app logs with `setprop persist.log.tag.EarcVolume V` | Log tag can't contain spaces |
| 2026-12-04 | — | Set CEC history to 1000 (`cmd hdmi_control history_size set 1000`) to capture a full standby/wake cycle | Resets on reboot |
| 2026-12-04 | U11 | Accessibility service bound and connected, but **received no volume keys** (0 of ~30 presses). `dumpsys audio`: every press is `adjustSuggestedStreamVolume(… flags:0x1005) from android/WindowManager`, i.e. `PhoneWindowManager` handles TV volume keys itself (`dispatchDirectAudioEvent`) and doesn't pass them to apps, and `AccessibilityInputFilter` skips keys not passed to apps. Report lag: ~0.2 s for a single press, up to ~3 s while pressing quickly or holding | **Fail** for instant key feedback on this TV. The service still gives an overlay window without the adb grant; boot-start test still open |
| 2026-12-04 | U11 | Power cycle with `persist.vt.hi_intercept_proc=1` and the accessibility service enabled: **blocked**. `dumpsys accessibility` showed the service in `Binding services` but never `Bound`; ~3100 `Failure starting process` in 2 min; DAC at 100 from 11:17:40. Opened the app by hand at 11:19:49 → settled at 25 at 11:20:02. Property set back to 0. (With the property at 0, the previous boot bound the service at the same moment as `LOCKED_BOOT_COMPLETED`.) | **Fail.** The Hisense hook blocks accessibility binds too; it is not a startup fix |
| 2026-12-05 | U12 | `cmd hdmi_control setarc off` → output `speaker(2)` at 15 (ARC 50, saved 50). Two volume-down presses on the speakers: no app log line, no app window (only `VolumeDialogImpl`), saved still 50. Test restore: refused (toast), no `adjustStreamVolume` from the app in `dumpsys audio` after ARC went off. Opening the app started a restore that waited for ARC and timed out after 0 presses | **Pass**: nothing touched the speakers. Two findings, below the U12 steps |
| 2026-12-05 | U12 | `setarc on` → `hdmi_arc(40000)` at 50, but the app logged no "ARC added", and a volume press logged `ignored change 50->43 while ARMED`. The ARC device seems to stay in the device list across `setarc off`/`on`, so no add/remove callback fires. Opening the app put it back to TRACKING | **Finding**: stuck in ARMED after a route switch with no device add (only via adb so far) |
| 2026-12-05 | U12 | After the fixes: on the speakers, Test restore toast "Audio isn't going to an HDMI ARC/eARC device." (also while a restore waits). `setarc on` while ARMED: "media back on ARC … with no device-added event" 6 s later, settled at 50, 0 presses. `setarc off` fires no device-removed event either (the guard stays TRACKING, ignoring changes: safe). No app `adjustStreamVolume` since 15:09 | **Pass**. Also seen: `exit-info` shows the app SIGKILLed (status 9, importance 125, foreground service) ~60 s after it leaves the screen, all day, older builds too; the system restarts the service within 1 s. Probably the Hisense background cleaner |

### Follow-up tests added after Phase 0

**Context (from user, 2026-12-04):** the "amp" is an **SMSL PS100** DAC (HDMI ARC input,
CEC, no network control). With the **old TV**, the volume survived sleep cycles and reset
only after a *full power cycle*. So the DAC probably keeps its level in RAM and powers up at
100. Fallback A (network control) is ruled out.

**U1b — Who causes the jump to 100? 👤 + 🤖**
Candidate causes:
- **(a) Power loss.** The DAC loses power in standby (for example, it's powered from a TV USB port
  that this TV switches off in standby) and comes back at its power-on default of 100.
- **(b) AVB probe.** The new TV sends `<Set Audio Volume Level> 0x7F` on every
  reconnect. The old TV (no AVB) never did. The DAC may read 0x7F (127) as a level and clamp it to 100.
- **(c)** The DAC resets its volume on ARC re-initiation.


Make sure nothing is playing, and switch the speakers off or mute at the amp. Note the amp
level (it was 62). Put the TV in standby with the remote, wait 1 min, wake it, then read
the CEC history (`dumpsys hdmi_control`) to see the order of events:
- `<Set Audio Volume Level> 0x7F` **followed by** a report of `0x64` → the amp misreads
  the AVB probe. Fix on the TV side (avoid AVB) or in the amp firmware.
- A report of `0x64` with no TV command before it → the amp's **power-on volume** setting.
  Check the amp menu for "Initial/Power-on volume". That may fix it with no app at all.
- Also repeat with the **amp** power-cycled while the TV stays on.

**U4b — Which app API reaches the amp? 🤖**
The debug build tries each of these once, downward only, and logs the CEC result:
1. `adjustStreamVolume(STREAM_MUSIC, ADJUST_LOWER, 0x1000 /*FLAG_FROM_KEY*/ | FLAG_SHOW_UI)`
2. `adjustSuggestedStreamVolume(ADJUST_LOWER, USE_DEFAULT_STREAM_TYPE, 0x1000 | FLAG_SHOW_UI)`
3. `AudioManager.dispatchMediaKeyEvent(KEYCODE_VOLUME_DOWN down/up)`
4. `setStreamVolume(STREAM_MUSIC, current-6, FLAG_SHOW_UI)` (an app may differ from the shell)
If none works, the fallback is an AccessibilityService (cannot inject keys, so this is unlikely), the amp's network
API, or a host-side ADB daemon sending `input keyevent`.

**U11 — Accessibility service: key events and boot start 👤 + 🤖**
- Enable "eARC Volume display" in Settings → Accessibility (button in the app).
- ~~Volume keys reach the service~~: **failed**, see results log. Key filtering shelved.
- ~~Check the OSD shows over other apps without `SYSTEM_ALERT_WINDOW`
  (`appops set … SYSTEM_ALERT_WINDOW default`)~~: **passed**, see results log.
- Power cycle with `persist.vt.hi_intercept_proc` back at `1`: does the accessibility bind
  start the app before the 5-minute Hisense block ends?

**U12 — Hands off the TV speakers 👤 + 🤖**
**Requirement (from user, 2026-12-05):** the app must **never** change the volume of the
TV's own speakers. It acts only when audio goes to an external HDMI ARC/eARC device.
Switch the output to the TV speakers (TV sound settings, or switch the amp off so ARC
drops), with `persist.log.tag.EarcVolume V` set, then:
- Press volume up/down a few times. **Pass:** no OSD from the app, no "learned volume"
  in the log, and the saved level unchanged.
- Standby/wake and a reboot. **Pass:** no "restoring" log line, no presses, no
  "Restoring to" OSD; the speaker level after wake is whatever the TV chose.
- Run **Test restore** in the app. **Pass:** refused with "Audio isn't going to an HDMI
  ARC/eARC device", no press sent.
- Switch to the amp while a restore is waiting, and back to speakers mid-restore
  (amp off during the presses). **Pass:** no press lands on the speaker route
  (`dumpsys audio`: no `adjustStreamVolume` from the app while the output is the speaker).
- Same checks with Bluetooth audio or headphones, if the TV has them.

Run 2026-12-05 over adb (results log): volume presses, Test restore and the no-ARC wait
**passed**. Still to do 👤: standby/wake and reboot on the speakers, the mid-restore
switch (needs the amp level to differ from saved), Bluetooth/headphones. Findings:
- ~~Test restore on the speakers says "Busy restoring the volume" (it checks the state,
  ARMED, before the route)~~: **fixed**, the route is checked first.
- ~~After `setarc on` the guard stayed ARMED (no device-added callback), so user volume
  changes weren't learned until the app was opened~~: **fixed**, while armed with the
  screen on it checks the route every 2 s (`ROUTE_POLL_MS`). Still to check 👤: the TV's
  own sound-output setting.
- ~~Android 8–12 (API < 33): `ArcRoute.current` falls back to "an ARC device is connected",
  not "media is routed to it"~~: **fixed** by raising minSdk to 33 (Android 13). Older
  Android has no public way to see the media route. Possible later, to support them:
  probe the route with a silent `AudioTrack` and `getRoutedDevice()`.
