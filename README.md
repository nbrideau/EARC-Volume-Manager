# eARC Volume

**Does your TV blast your amplifier at full volume when it wakes up?**

On many Android / Google TVs, an amplifier, soundbar or DAC on HDMI ARC/eARC comes back
at 100 after standby or a power cut, and the TV doesn't even show the level on screen. This
small background app remembers the volume you chose and brings it back down when the TV
wakes. It also shows the volume on screen.

> [!WARNING]
> **Beta software, for technical users while it's in testing.** It has been tested on one
> TV (Hisense, Android 14) with one DAC (SMSL PS100) over ARC. Installing it means
> sideloading an APK, and some TVs need a one-time `adb` command before it starts on time
> at boot. It presses your TV's volume keys for you: it only ever presses volume-down and
> stops on anything unexpected, but keep your amplifier's own volume at a sensible level
> while you try it. If you do, please [report how it goes](CONTRIBUTING.md#file-a-device-report),
> working or not.

## First: is it your hardware?

The jump to 100 is often the amplifier cold-starting at its power-on default. If it's
powered from a **USB port on the TV**, that port may switch off in standby. **Try a
separate USB power supply first.** If your amp has a "power-on volume" setting, set it.
The app is for when that isn't possible, and for power cuts.

## Who it's for

- Android TV / Google TV, Android 14 or newer is most likely to work.
- Amplifier, soundbar or DAC on HDMI ARC or eARC (eARC untested so far).
- The TV must report the amp's real volume (*absolute volume*). Many do, some don't. The
  app's **Test restore** button tells you which yours is: see
  [How it works](docs/HOW_IT_WORKS.md).

## Safety promises

- It **only ever lowers** the volume. Nothing in the app raises it.
- **Hard limits** on presses per restore. It **stops** on anything unexpected, and pauses
  itself after two suspicious restores in a row.
- **No internet permission.** Nothing leaves the TV.

[Details](docs/HOW_IT_WORKS.md#safety-promises). Each release is checked automatically
for the internet permission.

## Install

Download the APK from [Releases](https://github.com/nbrideau/EARC-Volume-Manager/releases)
(pre-releases for now). Then either:

- **On the TV:** install the *Downloader* app, enter the APK's link, and allow it to
  install unknown apps when asked. Or use [Obtainium](https://github.com/ImranR98/Obtainium)
  to install and update straight from this repo's releases.
- **From a computer:** `adb install earc-volume-<version>.apk`.

## Setup

Open **eARC Volume** and work down the checklist. Each row has a status icon (green: fine,
amber: worth a look, red: needs fixing), and the line under the title says how things stand.

![Setup screen: automatic restore on, HDMI ARC output, test restore passed](docs/images/setup.png)

1. **Audio output** should say HDMI ARC or eARC.
2. Press **Test restore**. It presses volume-down once and checks the TV reported it.
   Press volume-up afterwards to undo.
3. **Volume display:** turn on *eARC Volume display* in Accessibility for a proper
   on-screen volume bar. It doesn't read your screen.
4. **Battery optimisation:** allow the exemption if asked.
5. **Start at boot:** after the next reboot, come back and check it's green. If the TV held
   the app back it turns red with a **How to fix** button. On Hisense TVs it will, until you
   apply the [one-time fix](docs/vendors/hisense.md).

Then set the volume you like with the remote, as usual. That's the level it restores.

**Only want the volume display?** Turn **Automatic restore** off on the setup screen. The
app then shows the volume but never presses keys.

## Limitations

- It can't raise the volume, so an amp that wakes up quieter than you left it stays quiet.
- Restoring takes a few seconds after the TV wakes, and you may hear the first moment of
  sound at the higher level. Keep the amp's own master volume sensible.
- Full-volume TVs (presses don't change the reported level) aren't supported. The app
  detects them and stops.
- The step calibration is per TV, not per amp. After swapping amps, the first restore may
  stop as a mismatch. Press Test restore to re-learn.
- Some TV makers delay apps at boot. See [vendor notes](docs/vendors/).

## Report your TV

In the app, open **Diagnostics and report your TV** and scan the QR code with your phone.
It opens a GitHub issue with a short summary of your setup and the recent events filled in.
You review it before submitting. Results go in the [compatibility list](docs/COMPATIBILITY.md).

![Diagnostics screen: event log on the left, report QR code on the right (blurred here)](docs/images/diagnostics.png)

## More

- [How it works](docs/HOW_IT_WORKS.md)
- [Compatibility](docs/COMPATIBILITY.md) · [Vendor notes](docs/vendors/)
- [Contributing](CONTRIBUTING.md): adb probes, event logs, code
- [Roadmap](docs/ROADMAP.md) · [Releasing](docs/RELEASING.md)
- Lab notebook: [design](docs/research/DESIGN.md), [test plan and results](docs/research/TEST_PLAN.md)

## License

[MIT](LICENSE)
