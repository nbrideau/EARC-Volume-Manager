# Design

> Lab notebook: how the app came to be, written while investigating one Hisense TV and an
> SMSL PS100 DAC. For the short version, read [HOW_IT_WORKS.md](../HOW_IT_WORKS.md).

## Problem

The TV is connected to a stereo amplifier (150 W/channel) over HDMI eARC.

1. **No volume display.** The TV doesn't show the eARC volume on screen, so you can't
   tell how loud the next sound will be before you hear it. The previous TV did show it.
2. **Unsafe default.** When eARC (re)connects (boot, wake from standby, possibly
   input/AVR power changes), the TV defaults to 100 % volume. Into a 150 W/ch amplifier,
   that is a hearing hazard and a nuisance to neighbours.

## Goals

| # | Goal | Priority |
|---|------|----------|
| G1 | Remember the last user-chosen eARC volume, and restore it after boot, wake, and eARC reconnect. | Must |
| G2 | Never go *above* the saved level. Raise only carefully (probe first, never while muted, never after lowering in the same restore). If in doubt, go lower. | Must (safety invariant; was "never raise" until 2026-12-05) |
| G3 | Show an on-screen indicator when the eARC volume changes. | Should |
| G4 | Optional ceiling: clamp any volume above a user-set maximum. | Should |
| G5 | Run unattended. No need to open the app after a reboot. | Must |
| G6 | No root, no system signature. ADB-granted permissions are acceptable (the TV is in developer mode). | Constraint |

Non-goals: controlling sources other than eARC, multi-room, phone remote apps.

## How Android TV handles eARC volume (background)

The design depends on which of these behaviours the TV uses. [TEST_PLAN.md](TEST_PLAN.md)
records how that was worked out for the first TV.

On AOSP, `HDMI_ARC` (`0x40000`) and `HDMI_EARC` (`0x40001`) are in
`AudioService.mFullVolumeDevices` by default. A *full-volume* device always gets a
full-scale PCM signal from the TV. The TV's volume keys are forwarded to the amplifier
over **HDMI-CEC** (`<User Control Pressed> Volume Up/Down`), and the amplifier does the
real attenuation. Android 14+ adds **Absolute Volume Behavior (AVB)**: when the
amplifier supports `<Set Audio Volume Level>`, the TV sends it absolute levels and
mirrors its `<Report Audio Status>`.

So "100 %" could mean any of these:

| Hypothesis | What "100 %" is | Where loudness is really set | Consequence for this app |
|---|---|---|---|
| **H1 – Software volume** | The TV's `STREAM_MUSIC` index for the eARC device is reset to max | The TV (PCM attenuation) | Easiest. `AudioManager.setStreamVolume` should work. |
| **H2 – Full volume + CEC relative** | The TV is at full scale by design. The amp's own volume is what jumps or is unknown. | The amp | The TV can't set an absolute level. We'd need to step the amp down via CEC keys or the amp's network/IR API. |
| **H3 – AVB / absolute CEC** | The TV pushes `<Set Audio Volume Level 100>` to the amp on connect | The amp, driven by the TV | Dangerous TV behaviour. Restoring the TV's index may propagate to the amp, which is good. Racing is a risk. |
| **H4 – Vendor-specific** | TCL/vendor audio HAL or settings app does its own thing | Unknown | Investigate vendor settings keys and logcat. |

> **Phase 0 result (2026-12-04): this TV is H3.** ARC/eARC are absolute-volume
> devices. The TV mirrors the amp's `<Report Audio Status>` into `STREAM_MUSIC` (0–100)
> and sends volume keys as CEC `<User Control Pressed>`. The "100" is the **amp's own
> level** reported back after reconnect. The TV never commanded 100. Absolute
> `setStreamVolume` from the shell is ignored, but key events work. The restorer will
> therefore probably **step down with volume-down key presses** (~6 units each) until
> the level reaches the saved value, instead of setting it directly. See TEST_PLAN results log, U1b, U4b.
>
> **Root cause (likely):** the SMSL PS100 DAC is powered from the TV's USB port, which
> turns off in standby, so the DAC cold-boots to 100 on every wake. A separate USB power
> supply for the DAC should fix the everyday case without software. The app is still
> useful for full power cycles and power cuts (DAC cold-boots to 100), and for the on-screen display.

## Architecture (as built, H3)

```
┌──────────────────────── EARC Volume Manager (APK) ───────────────────────┐
│                                                                          │
│  BootReceiver ──(LOCKED_BOOT / BOOT_COMPLETED / MY_PACKAGE_REPLACED)──┐  │
│  VolumeKeyService (accessibility, optional) ──────────────────────────┤  │
│                                                                       ▼  │
│  GuardHost  (one per process, started at once: doesn't wait for the      │
│   │          service, which vendor firmware may queue at boot)           │
│   ├─ AudioDeviceCallback   → ARC/eARC output added/removed (ArcRoute)    │
│   ├─ Receiver              → SCREEN_ON / SCREEN_OFF / VOLUME_CHANGED     │
│   └─ VolumeGuard  (plain Java, unit-tested with a simulated TV)          │
│       ├─ Restore loop      → adjustStreamVolume(ADJUST_LOWER) presses in │
│       │                      batches, each judged by StepModel.check     │
│       ├─ Test restore      → one press, judged the same way              │
│       ├─ VolumeStore       → saved level, step calibration, restore      │
│       │                      health (device-protected storage)           │
│       └─ VolumeOsd         → accessibility/app overlay, or toast         │
│  VolumeGuardService  (foreground, specialUse) → keeps the process alive; │
│                       dump() → diagnostics + event log for dumpsys       │
│                                                                          │
│  MainActivity        → setup checklist                                   │
│  DiagnosticsActivity → report, event log, "report your TV" QR code       │
│  EventLog            → persistent log, survives reboots and crashes      │
└──────────────────────────────────────────────────────────────────────────┘
```

States: `TRACKING` (screen on: user changes are learned and shown), `ARMED` (screen off
or ARC gone: changes ignored), `RESTORING`, `TESTING`.

### Event flow

1. **Trigger:** the ARC/eARC output appears, the screen turns on, or the app starts
   (boot broadcast, accessibility bind, app opened). Triggers during a restore only extend its deadline (restarting it lost
   track of presses in flight, TEST_PLAN 3rd wake test).
2. **Wait for real readings:** right after wake the TV keeps ARC in *full volume*
   behaviour and reads a fake 100. Nothing is read or pressed until ARC has been back
   for 1.5 s (8 s fallback after screen-on), and a reading must hold for 1 s.
3. **Restore:** if `current > saved`, plan as many volume-down presses as reach `saved`
   on the current step estimate without passing it, send them 400 ms apart, then wait until the reading has been unchanged
   for 2.5 s (the PS100's reports lag 2–3 presses). Check the batch, re-plan, repeat.
   If the estimate is a little off or the amp drops a press, the batch lands a step above
   and a 1-press correction follows. Planning to land "at or just below" overshot instead,
   (TEST_PLAN, U6 re-run).
   If `current < saved` by at least a step, and nothing has been lowered in this restore,
   raise (unless the user turned "Raise the volume" off; default on): first a 1-press probe, judged like any batch, then bulk batches planned a step
   short (`StepModel.planUp`, `approachUp`) and a 1-press finish. A raise never plans past
   `saved`, so a step estimate up to ~1/n low can't overshoot. Not while muted (volume-up
   would unmute). A fall during a raise means someone else is adjusting: stop. A rise too
   big for the presses counts as an amplifier reset and the restore re-plans, downwards if
   need be.
4. **Settle:** nothing left to press for 3 s, then back to `TRACKING`.
5. **Track:** any change while `TRACKING` updates `saved`, including lower levels, so the
   app learns the user's preference. A jump of more than 30 means the amp reset, and
   starts a restore.

### On-screen display

Bottom centre. Colours come from the device theme (`Theme.DeviceDefault`), not the app's:
`textColorPrimary` for text and icon, `colorBackgroundFloating` at ~80% opacity for the
background, and the stock progress bar in the device accent colour. The icon is on the left: a Material Icons volume glyph (up / down / off by level).
The text is centred in the window.

The OSD always shows the **target** volume, never the intermediate levels the app
passes through to reach it:

- **Boot and wake** only: `Restoring to 31` stays up until the restore settles (or
  times out), then disappears. Its disappearing is the "volume is restored" signal. "Boot" is the first service start within 10 min of
  boot (`BOOT_ANNOUNCE_WINDOW_MS`, to outlast the Hisense boot block); "wake" is
  screen-on. Other restores (app opened later, app update, ARC reconnect, jump
  recovery) run silently.
- **Volume keys:** the reported level is shown. Two triggers:
  1. **The system's own volume pop-up opening.** `VolumeKeyService` gets
     `TYPE_WINDOW_STATE_CHANGED` from `com.android.systemui` (class
     `VolumeDialogImpl$CustomDialog` on this TV; we match any class containing "volume").
     By then the TV already has the new level, so `VolumeGuard.onSystemVolumeUi()` reads it
     and shows it, but only while TRACKING, and never for a reset-sized jump. Fires once per
     burst, when the system pop-up opens; presses while it's open don't fire it again.
  2. **`VOLUME_CHANGED_ACTION`**, which does everything else (learning, jump checks,
     restores) and covers the presses within a burst. It reaches us ~450 ms after the
     system pop-up: Android 14's broadcast queue holds it by `bcast_delay_normal_millis`
     (+500 ms) for our process (`procState=4`, foreground service). Android also merges
     queued ones, so a fast burst can arrive as fewer broadcasts.

  Measured Dec 7 2026 (`getevent -lt` against `logcat -v monotonic`): key down → system
  pop-up ~380–440 ms (TV and CEC; nothing we can do about it); system pop-up → ours ~40 ms;
  system pop-up → broadcast ~445 ms. Before trigger 1, ours was ~850 ms behind the key.
  Showing the *target* level needs the key presses, which this TV doesn't give apps; see
  *Shelved* below. Polling the volume is ruled out (see *Ruled out* below).

  The pop-up window stays attached between shows and is hidden by making the view
  invisible: re-showing takes ~25 ms, against ~80 ms `addView` plus first draw for a new
  window. `detach()` removes it when the size or window manager changes, or when the
  accessibility service goes away.

### App look

Aim: inoffensive and unobtrusive. It fixes an annoyance; it shouldn't become one.

- **Icon, banner, status-bar icon:** original stroke artwork in greys: "ARC" over a
  six-bar level meter (four lit). No font and no HDMI connector shape: HDMI Licensing
  Administrator registers the port outline as a trademark (its "Port Design Logo") and
  only licensed products may show it. The status-bar icon is the meter alone.
- **Theme:** always dark (`Theme.Material3.Dark`), slate greys matching the icon. Setup
  checks are cards with a muted Material status icon (green / amber / red / grey info);
  the header summarises the worst one in a sentence.
- **Focus on a TV:** buttons are flat grey and fill light grey with dark text when
  focused, plus a 5% grow. No colour needed to see where you are from across the room.
- **Dialogs:** Material dialogs in the same slate. A confirmation starts on Cancel ("Turn
  off automatic restore?"), a single-button dialog on OK, so a stray OK press is safe and
  something is always visibly focused. Material dialogs top out around 380dp on a 540dp
  TV screen, so the "How to fix" QR is 200dp.
- **QR codes:** whole pixels per module and black on white. Uneven 4/5 px modules made
  zxing miss a 117-module code on a TV screenshot. The report link is capped at 1200
  chars (version 25, 5 px modules in a 310dp frame on 1080p).
- **The volume display is the exception:** it follows the device theme (above) so it looks
  like part of the TV, not like this app.

### Safety rules

- Nothing goes above the saved level: raises are planned to land at or below it.
- **Step model, checked every batch** (`StepModel`). The change per press is learned per
  amp link, weighted by presses (the last 24 count), because the TV floors readings and a
  1-press measurement can be off by ~16%. A batch that comes up a whole step short of an
  established estimate (usually a press the amp dropped) isn't learned: drops on every
  wake would otherwise drag the step down until a restore planned one press too many and
  went past the target. An amp it hasn't seen gets a 1-press probe, and
  the user's own presses give a reference. After each batch settles, the change must be at least 1 per press and
  within 2× of the expected step. "No movement" or "too little" means the reading isn't
  the amp's real level (full-volume behaviour, H2), so the restore stops. Two such stops
  in a row pause automatic restore until the user resumes it in the app. Too much
  movement (a TV re-sync or the user pressing too) just re-plans. A small rise stops the
  restore without counting as a strike.
- **Hard caps per restore:** a press budget (`ceil(max / step) + 2` per amp reset, one
  reset allowed) and 8 batches.
- **Never `setStreamVolume`.** On this TV it becomes `<Set Audio Volume Level>`, which the
  PS100 ACKs but ignores, leaving the TV's index out of sync with the real level (U4b).
  Only relative volume-down and volume-up presses.
- If the stored value is missing or corrupt, fall back to a conservative default (20),
  never to max.
- Persist to **device-protected storage** so the value is readable before the user
  unlocks (direct boot), which is the earliest restore point.
- Volume changes outside `TRACKING` are never learned, so the app doesn't learn its own
  presses or the TV's wake-up readings.

## Permissions

| Permission | Why | How granted |
|---|---|---|
| `RECEIVE_BOOT_COMPLETED` | Start after boot | Manifest (normal) |
| `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_SPECIAL_USE` | Stay alive in background | Manifest. `specialUse` is still allowed from `BOOT_COMPLETED` on Android 15+, but `mediaPlayback` is not. |
| `MODIFY_AUDIO_SETTINGS` | Volume control | Manifest (normal) |
| `BIND_ACCESSIBILITY_SERVICE` (optional) | Overlay window with no adb grant; maybe an earlier start after boot (U11) | User enables "eARC Volume display" in Settings → Accessibility (the app has a button for it) |
| `SYSTEM_ALERT_WINDOW` | On-screen volume overlay, if the accessibility service is off | `adb shell appops set io.github.nbrideau.earcvolume SYSTEM_ALERT_WINDOW allow` (Google TV often hides the settings toggle) |
| `POST_NOTIFICATIONS` | FGS notification (mostly invisible on TV) | `adb shell pm grant … android.permission.POST_NOTIFICATIONS` |
| *(maybe)* `WRITE_SECURE_SETTINGS` | Only if a vendor/CEC setting must be flipped | `adb shell pm grant …` — avoid unless testing shows it's needed |

**Hisense boot-start block (required setup).** Hisense firmware hooks process start
(`com.vt.hisensehook.AppSwitchVtImp.beforeStartProcess` → `VtInterceptApp.intercept3rdProc`
in `services.jar`) and refuses to start third-party apps for broadcasts/services for
about 5 min after boot (`VtUniversalBatchStartProc`, `mTime:300`). Without a fix the
DAC sits at 100 for those 5 minutes. The Device Assistant "auto launch" toggle (writes
`settings global allowed_self_launch_3rd_packages`) did **not** help on this firmware,
and Turbo mode (`persist.sys.hi_perf_mode`) is not consulted. What works:

```
adb shell setprop persist.vt.hi_intercept_proc 0   # persists across reboots; 1 restores the default
```

Side effect: all third-party apps may start in the background during boot again (stock
Android behaviour). Fallback if a firmware update resets or locks the property: a package
name containing `.google.` or `com.hisense.`, which the hook always exempts.

**Hisense boot service queue (optional setup).** A second hook delays the guard service
even when the process is allowed to start. `ActivityManagerService.startService` hands
boot-time starts to `VtUniversalBatchStartProc.addService`, which queues them
(`add boot Service:` in the HiPerf log). About 15 s after the launcher is on top
(`checkBootNavigatin`), `bootServiceRunnable` releases the queue one service every 0.3 s
(`start boot Service:`). Measured with the `start timing` line: request → `onCreate`
15.5 s and 16.9 s on two boots, against about 150 ms for our own setup. The queue is
skipped in "special mode" (`isSpecialMode`): first-boot setup not finished
(`persist.vt.boot_navigatin` 0), store mode, factory mode, or
`persist.vt.batch_start=false`. With that last one set, request → `onCreate` took 72 ms
and the restore started 15 s sooner (TEST_PLAN, B2). Since B3 the guard runs in the
process (`GuardHost`), started straight from `BootReceiver` and the accessibility bind, and
the service only keeps the process in the foreground, so the queue no longer delays the
restore and the property isn't needed. An unrelated hook,
`VtAssociationForAppLaunch.isAssociationServiceToApp`, can also defer service starts by
5 s while an app launches, but `FeatureConfigParser` reports it disabled on this firmware.

Battery optimisation exemption is likely needed so standby doesn't kill the service:
`adb shell dumpsys deviceidle whitelist +io.github.nbrideau.earcvolume`.

## Planned

- **eARC compatibility.** This TV runs the link as ARC (`mEarcStatus: 2`). The code
  already accepts `TYPE_HDMI_EARC` routes, but nothing has been tested on a real eARC
  link: timings, volume behaviour (full vs. absolute) and step size may differ.
- **Calibrate per amp, not per TV.** The step calibration is keyed by `ArcRoute.key`
  (type + product name + address of the ARC `AudioDeviceInfo`). On the Hisense the
  product name is the TV's own model (`"SmartTV 4K FFM"`) and the address is empty, so
  the key identifies the TV, not the amp. After an amp swap, the old step makes the
  first restore stop as a mismatch (safe, but a wasted wake, and a strike towards
  pausing). Options: find an amp identity apps can read (the CEC OSD name and vendor ID
  need `HdmiControlManager`, which is system-only); reset calibration when the amp
  seems to have changed (several mismatches in a row, or the reading jumping to a new
  power-on default); or a "Re-measure step" button in the app. **Partly done:** the
  setup screen has **Re-measure**, which forgets the step and the user-press reference
  (a stale reference from a coarse amp would flag a fine one as `TOO_SMALL`). The
  automatic options are still open.
- **Startup without adb.** Asking someone who doesn't want their ears blown out to run
  `setprop persist.vt.hi_intercept_proc 0` is a bit much. Options to test:
  1. ~~The accessibility service~~: **ruled out**. The Hisense hook blocks its bind at
     boot as well (TEST_PLAN, U11).
  2. A package name the hook always exempts (`.google.` / `com.hisense.`). Works, but
     it's a hack.
  3. If neither works, the app could at least detect the block and walk the user through
     the one-time command.

## Done (from Planned)

- **Volume restore on/off (display-only mode).** "Turn off" on the setup screen's
  Automatic restore row (with a confirmation saying the amp may stay at 100), stored as
  `VolumeStore.restoreEnabled`. When off, restores still run but only observe, like the
  safety pause: wake-up readings (the fake 100) aren't learned, no keys are pressed, no
  "Restoring" display, and one `restore off: leaving N (saved M)` line is logged. Tracking
  and the volume display carry on. The pause stays separate: it's the app's decision
  (red), the toggle is the user's (neutral). With restore off, Test restore is marked
  optional and a late boot start is a warning (amber), not red. Diagnostics: "Auto restore: off
  (display only)". A restore that only observed no longer clears the strike count.

## Shelved: instant feedback from volume keys

**Idea:** show the *target* volume the moment a key is pressed, instead of the DAC's
reports, which lag up to ~3 s when pressing quickly or holding a key. The accessibility
service would observe (never consume) volume keys and step a predicted target by one DAC
level per press, then correct it once keys and reports had been quiet for 2.5 s.

**Why shelved:** on this Hisense TV the window manager handles volume keys itself
(`adjustSuggestedStreamVolume … from android/WindowManager`) and doesn't pass them to
apps, so `AccessibilityInputFilter` never delivers them. 0 of ~30 presses arrived
(TEST_PLAN, U11). It may work on TVs that do pass volume keys to apps.

**To re-enable:** add `android:accessibilityFlags="flagRequestFilterKeyEvents"` and
`android:canRequestFilterKeyEvents="true"` to `res/xml/volume_key_service.xml` (this
makes Android's "can observe your actions" warning stronger), and restore the code below.
Each press also produced ~2 `adjustSuggestedStreamVolume` calls per DAC step on this TV,
so check how many calls make one step before trusting the prediction.

`VolumeKeyService`:

```java
    @Override
    protected boolean onKeyEvent(KeyEvent event) {
        if (event.getAction() == KeyEvent.ACTION_DOWN) {
            int code = event.getKeyCode();
            if (code == KeyEvent.KEYCODE_VOLUME_UP || code == KeyEvent.KEYCODE_VOLUME_DOWN) {
                VolumeGuardService guard = VolumeGuardService.instance;
                if (guard != null) guard.onVolumeKey(code == KeyEvent.KEYCODE_VOLUME_UP);
            }
        }
        return false; // never consume
    }
```

`VolumeGuardService` (plus fields `int keyTarget = -1; long lastKeyAt;`, constant
`DAC_LEVELS = 16`; reset `keyTarget = -1` on screen off, jump and restore start; and in
`onVolumeChanged` TRACKING, call `scheduleReconcile()` instead of `osd.show(now, …)`
while `keyTarget >= 0`):

```java
    /** Called by {@link VolumeKeyService} on every volume key down, before the TV acts on it. */
    void onVolumeKey(boolean up) {
        Log.d(TAG, "volume key " + (up ? "up" : "down") + " in " + state);
        if (state != State.TRACKING || !routeIsArc()) return;
        int base = keyTarget >= 0 ? keyTarget : audio.getStreamVolume(AudioManager.STREAM_MUSIC);
        int level = Math.max(0, Math.min(DAC_LEVELS, toLevel(base) + (up ? 1 : -1)));
        keyTarget = Math.min(max(), fromLevel(level));
        lastKeyAt = SystemClock.elapsedRealtime();
        Log.d(TAG, "key target " + keyTarget);
        osd.show(keyTarget, max());
        scheduleReconcile();
    }

    private void scheduleReconcile() {
        handler.removeCallbacks(reconcile);
        handler.postDelayed(reconcile, SETTLE_MS);
    }

    /**
     * Once keys and reports have both been quiet for SETTLE_MS, the reported level is the
     * DAC's real one. If a press was lost (or a held key repeated differently than we
     * counted) correct the display to it.
     */
    private final Runnable reconcile = new Runnable() {
        @Override
        public void run() {
            if (keyTarget < 0) return;
            long quietFor = SystemClock.elapsedRealtime() - Math.max(lastKeyAt, lastVolumeEventAt);
            if (quietFor < SETTLE_MS) {
                handler.postDelayed(this, SETTLE_MS - quietFor);
                return;
            }
            int current = audio.getStreamVolume(AudioManager.STREAM_MUSIC);
            if (current != keyTarget) {
                Log.i(TAG, "key target " + keyTarget + " settled at " + current);
                if (state == State.TRACKING && osd.isShowing()) osd.show(current, max());
            }
            keyTarget = -1;
        }
    };

    private static int toLevel(int volume) {
        return (int) Math.round(volume / DAC_STEP);
    }

    private static int fromLevel(int level) {
        return (int) Math.floor(level * DAC_STEP);
    }
```

## Ruled out: polling the volume

**Idea:** call `getStreamVolume` every ~100 ms while the screen is on, so the pop-up shows
without waiting for `VOLUME_CHANGED_ACTION`. That broadcast reaches us ~500 ms after the
system sends it: Android 14's broadcast queue holds it by `bcast_delay_normal_millis`
(+500 ms) for a process at `procState=4` (foreground service). Measured Dec 7 2026: key →
broadcast sent ~350 ms, sent → our receiver ~500 ms, 12 presses all within ±30 ms.

**Why ruled out, permanently (user decision, Dec 7 2026):** it would mean waking up all the
time, all evening, to save half a second. Don't bring it back as a fallback.

## Fallback plans

If testing shows the TV can't set an absolute eARC level (H2):

- ~~**A. Amp network control.**~~ *Ruled out: the amp is an SMSL PS100 DAC with no network control.* Many amps (Denon/Marantz, Yamaha MusicCast, Onkyo eISCP,
  NAD, Arcam) expose an IP API. The service would set the amp's volume directly on
  wake/connect, and read it back for the OSD. This is the most reliable option if the amp supports it.
- **B. CEC key stepping.** Send N × Volume Down. Third-party apps can't do this without
  system APIs (`HdmiControlManager` is `@SystemApi`). The only option is
  `adb shell input keyevent KEYCODE_VOLUME_DOWN` from a paired host, which is a host-side daemon
  rather than an on-TV one.
- **C. Host-side daemon.** A small service on a always-on machine on the LAN that
  watches the TV over ADB/`androidtvremote2` and corrects volume. More moving
  parts, but needs no on-TV privileges.

## Open questions

The unknowns for the first TV (U1–U11) are answered in [TEST_PLAN.md](TEST_PLAN.md).
Open for other setups: eARC links, full-volume TVs (detected and refused, not
supported), amps with other step sizes (calibrated, untested), other vendors' boot
blocks. Reports go in [COMPATIBILITY.md](../COMPATIBILITY.md).
