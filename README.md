# EARC Volume Manager

A small background helper for Android / Google TV that keeps the HDMI **eARC**
output volume at a safe level.

## Why

Some TVs reset eARC output to **100 %** when it reconnects (boot, wake from standby),
and don't show the eARC volume on screen. Into a high-power amplifier, that is loud
enough to hurt.

## What it will do

- Remember the last volume you chose for eARC.
- Restore it after boot, screen wake, and eARC reconnect. It **only ever lowers**
  the volume, never raises it.
- Show a small on-screen volume bar when the eARC volume changes.
- Optionally cap the volume at a maximum you choose.

## Status

**Investigation phase.** How this TV controls eARC volume (software attenuation vs.
HDMI-CEC to the amp) is still unknown, and that decides the implementation.

- [docs/DESIGN.md](docs/DESIGN.md): goals, architecture, safety rules, fallbacks
- [docs/TEST_PLAN.md](docs/TEST_PLAN.md): unknowns, experiments, results log
- [docs/ROADMAP.md](docs/ROADMAP.md): plan for a public release
- `scripts/probe.sh`: read-only ADB snapshot of the TV's audio/CEC state

## Build

```sh
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell setprop persist.log.tag.EarcVolume V   # this TV only logs errors by default (log.tag=E)
adb logcat -s EarcVolume
```

The app also keeps a persistent event log (boots, wakes, restores, presses, crashes) in
device-protected storage, rotated at 1 MB. Pull it from a debug build with:

```sh
scripts/pull-events.sh <adb-serial>      # writes probe-out/events-<timestamp>/all.log
```

## Probe a TV

```sh
adb connect <tv-ip>:<port>          # Wireless debugging port shown on the TV
scripts/probe.sh <tv-ip>:<port> baseline
```

## License

[MIT](LICENSE)
