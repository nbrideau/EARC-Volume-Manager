# Design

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
| G2 | Never *raise* volume automatically. If in doubt, go lower. | Must (safety invariant) |
| G3 | Show an on-screen indicator when the eARC volume changes. | Should |
| G4 | Optional ceiling: clamp any volume above a user-set maximum. | Should |
| G5 | Run unattended. No need to open the app after a reboot. | Must |
| G6 | No root, no system signature. ADB-granted permissions are acceptable (the TV is in developer mode). | Constraint |

Non-goals: controlling sources other than eARC, multi-room, phone remote apps.

## How Android TV handles eARC volume (background)

The design depends on which of these behaviours this TV uses. That is unknown until
we test it (see [TEST_PLAN.md](TEST_PLAN.md)).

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

## Architecture (assuming H1 or H3; revisit after testing)

```
┌──────────────────────── EARC Volume Manager (APK) ───────────────────────┐
│                                                                          │
│  BootReceiver ──(BOOT_COMPLETED / LOCKED_BOOT / MY_PACKAGE_REPLACED)──┐  │
│                                                                       ▼  │
│  VolumeGuardService  (foreground service, type=specialUse)               │
│   ├─ AudioDeviceCallback   → eARC/ARC output added/removed               │
│   ├─ Receiver: SCREEN_ON / SCREEN_OFF / (vendor standby intents?)        │
│   ├─ Volume observer       → VOLUME_CHANGED_ACTION and/or                │
│   │                          ContentObserver(Settings.System volume_*)   │
│   ├─ VolumeStore           → SharedPreferences (device-protected storage)│
│   ├─ Restorer              → setStreamVolume(STREAM_MUSIC, saved, 0)     │
│   │                          with settle delay + verify + retry          │
│   └─ OsdController         → TYPE_APPLICATION_OVERLAY bar (fallback:     │
│                              Toast)                                      │
│                                                                          │
│  MainActivity  → status, saved level, ceiling, test buttons              │
└──────────────────────────────────────────────────────────────────────────┘
```

### Event flow

1. **Trigger:** eARC output appears, the screen turns on, or the service starts after boot.
2. **Settle:** wait for the TV's own reset to finish. Delay and number of retries come from testing (U6).
3. **Restore:** if `current > saved`, set `saved`. If `current <= saved`, do nothing (G2).
4. **Verify:** re-read after ~500 ms. If the TV overwrote us, retry with back-off, a few times.
5. **Track:** any user-driven change (not during the restore window) updates `saved`.
   That includes changes to a *lower* level, so we learn the user's preference.
   Clamp to the ceiling (G4).
6. **Display:** on each change, show a transient overlay: `eARC  ▮▮▮▮▯▯▯▯▯▯  12`.

### Safety rules

- The service never calls anything that raises the volume.
- If the stored value is missing or corrupt, fall back to a conservative default
  (for example 10 % of max), never to max.
- Persist to **device-protected storage** so the value is readable before the user
  unlocks (direct boot), which is the earliest restore point.
- Ignore volume events caused by our own `setStreamVolume` (restore window flag),
  or we'd learn our own writes.
- While the restore window is active, a burst of TV-initiated jumps to max is
  treated as "the TV resetting", not "the user chose max".

## Permissions

| Permission | Why | How granted |
|---|---|---|
| `RECEIVE_BOOT_COMPLETED` | Start after boot | Manifest (normal) |
| `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_SPECIAL_USE` | Stay alive in background | Manifest. `specialUse` is still allowed from `BOOT_COMPLETED` on Android 15+, but `mediaPlayback` is not. |
| `MODIFY_AUDIO_SETTINGS` | Volume control | Manifest (normal) |
| `SYSTEM_ALERT_WINDOW` | On-screen volume overlay | `adb shell appops set io.github.nbrideau.earcvolume SYSTEM_ALERT_WINDOW allow` (Google TV often hides the settings toggle) |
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

Battery optimisation exemption is likely needed so standby doesn't kill the service:
`adb shell dumpsys deviceidle whitelist +io.github.nbrideau.earcvolume`.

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

Tracked as unknowns **U1–U10** in [TEST_PLAN.md](TEST_PLAN.md).
