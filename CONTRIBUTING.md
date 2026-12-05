# Contributing

The app has been tested on one TV. The most useful contribution is a **device report**
from yours, working or not.

## File a device report

1. Install the app and open it. Work through the setup checklist and press **Test restore**.
2. Use the TV normally for a day or two, including standby and at least one full power
   cycle (unplug it, or a reboot from settings).
3. Open **Diagnostics and report your TV** and scan the QR code with your phone. It opens a
   [device report](https://github.com/nbrideau/EARC-Volume-Manager/issues/new?template=device-report.yml)
   with the diagnostics filled in. Add your TV and amplifier models, read it, and submit.

Reports become rows in [docs/COMPATIBILITY.md](docs/COMPATIBILITY.md).

## Dig deeper with adb

You need the TV in developer mode with **Wireless debugging** on (Settings → System →
Developer options), and `adb` on a computer on the same network.

```sh
adb pair <tv-ip>:<pairing-port>          # once, with the code shown on the TV
adb connect <tv-ip>:<port>
```

**Snapshot the TV's audio and HDMI-CEC state** (read-only, changes nothing):

```sh
scripts/probe.sh <tv-ip>:<port> baseline   # writes probe-out/baseline-<timestamp>/
```

`SUMMARY.txt` shows whether the ARC/eARC devices are in the *absolute volume* list. That's
the first thing to check on a TV that doesn't work: see [docs/HOW_IT_WORKS.md](docs/HOW_IT_WORKS.md).

**Pull the app's event log** (boots, wakes, every restore batch, crashes):

```sh
scripts/pull-events.sh <tv-ip>:<port>      # writes probe-out/events-<timestamp>/all.log
```

On release builds this goes through
`adb shell dumpsys activity service io.github.nbrideau.earcvolume/.VolumeGuardService events`.
`probe-out/` is gitignored. Check it for anything personal before attaching it to an issue.

The experiments used on the first TV are in [docs/research/TEST_PLAN.md](docs/research/TEST_PLAN.md).
They answer the same questions on other TVs.

## Vendor pages

If your TV holds the app back at boot ("Start at boot: LATE") and you find a fix, add a
page under [docs/vendors/](docs/vendors/) and a row in its README. If the brand name
matches `Build.BRAND`, add it to `VENDOR_PAGES` in `Diagnostics.java` so the app links
straight to it.

## Code

```sh
./gradlew testDebugUnitTest assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell setprop persist.log.tag.EarcVolume V   # some TVs only log errors by default
adb logcat -s EarcVolume
```

- `VolumeGuard`: the state machine, restore loop and test restore (pure Java). Its tests,
  `VolumeGuardTest`, replay the recorded wake timelines on a simulated TV and amp
  (`FakeTv`): add a scenario there for any timing change.
- `StepModel`: step learning and batch checks (pure Java, unit-tested; start here).
- `GuardHost`: connects the process's one `VolumeGuard` to Android (broadcasts, ARC
  callbacks, key presses). `VolumeGuardService` only keeps the process in the foreground.
- `ArcRoute`, `VolumeStore`, `EventLog`, `Diagnostics`, `IssueLink`, `VolumeOsd`.
- The debug build includes `ProbeReceiver` for experiments; `scripts/check-release.sh`
  makes sure it isn't in release builds.

**Safety rules for changes:** never go above the saved level, never call `setStreamVolume`, keep
every restore bounded, and stop rather than guess. A pull request that changes the restore
loop needs a wake test on real hardware (TEST_PLAN U6/U9), with the event log.
Releases: [docs/RELEASING.md](docs/RELEASING.md).
