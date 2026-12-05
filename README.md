# eARC Volume

**See your amplifier's volume on the TV screen.**

On many Android / Google TVs, an amplifier, soundbar or DAC on HDMI ARC/eARC gets a volume
bar with no number, or nothing on screen at all. eARC Volume shows the real level, as a
number, every time you press volume.

![eARC Volume's display at the bottom, "Volume 56" with a bar; the TV's own slider on the right shows no number](docs/images/volume-display.png)

**It also stops the blast.** Many of these setups come back at 100 after standby or a power
cut. The app remembers the volume you chose and brings it back when the TV wakes. If
you only want the number, turn that part off.

> [!WARNING]
> **Beta software, for technical users while it's in testing.** It has been tested on one
> TV (Hisense, Android 14) with one DAC (SMSL PS100) over ARC. Installing it means
> sideloading an APK, and some TVs need a one-time `adb` command before it starts on time
> at boot. With automatic restore on, it presses your TV's volume keys for you: it only
> ever presses volume-down and stops on anything unexpected, but keep your amplifier's own
> volume at a sensible level while you try it. If you do, please
> [report how it goes](CONTRIBUTING.md#file-a-device-report), working or not.

## Who it's for

- Android TV / Google TV, **Android 13 or newer** (it won't install on older versions,
  which can't tell an app whether sound goes to the amp or the TV speakers). Android 14 is
  what it's been tested on.
- Amplifier, soundbar or DAC on HDMI ARC or eARC (eARC untested so far).
- The TV must report the amp's real volume (*absolute volume*). Many do, some don't, and
  both the number and the restore depend on it. The app's **Test restore** button tells
  you which yours is: see [How it works](docs/HOW_IT_WORKS.md).

## Install

Download the APK from [Releases](https://github.com/nbrideau/EARC-Volume-Manager/releases)
(pre-releases for now). Then either:

- **On the TV:** install the *Downloader* app, enter the APK's link, and allow it to
  install unknown apps when asked. Or use [Obtainium](https://github.com/ImranR98/Obtainium)
  to install and update straight from this repo's releases.
- **From a computer:** `adb install earc-volume-<version>.apk`.

## Setup: the volume display

Open **eARC Volume**. A short setup guide opens the first time; follow it or skip it, and
you can reopen it later from **Setup guide**.

![Setup guide, step 1 of 7: Welcome](docs/images/setup-guide.png)

1. Turn on **eARC Volume display** in the TV's Settings > Accessibility. The guide and the
   setup screen have a button that takes you there. It only reacts to volume changes; it
   doesn't read your screen.
2. **Only want the number?** Turn **Automatic restore** off on the setup screen. The app
   then shows the volume but never presses keys.
3. **Hisense TVs:** after a reboot the TV keeps the app from starting, display included,
   until you apply the [one-time fix](docs/vendors/hisense.md).

## Setup: automatic restore

The setup guide walks through these too. Afterwards, the setup screen shows the same checks.
Each row has a status icon (green: fine, amber: worth a look, red: needs fixing, grey: for
information), and the line under the title says how things stand.

![Setup screen: all set, automatic restore on, HDMI ARC output, test restore passed](docs/images/setup.png)

1. **Audio output** should say HDMI ARC or eARC.
2. Press **Test restore**. It presses volume-down once, checks the TV reported it, then
   presses volume-up to put it back. The test doesn't change your saved level.
3. **Volume display:** as above.
4. **Battery optimisation** is optional, and only shown if your TV has a screen for it.
   Restores worked without it on the TVs tested so far.
5. **Start at boot:** after the next reboot, come back and check it's green. If the TV held
   the app back it turns red with a **How to fix** button. On Hisense TVs it will, until you
   apply the [one-time fix](docs/vendors/hisense.md).

Then set the volume you like with the remote, as usual. That's the level it restores.

## First: is it your hardware?

If the jump to 100 is what bothers you, it's often the amplifier cold-starting at its
power-on default. If it's powered from a **USB port on the TV**, that port may switch off in
standby. **Try a separate USB power supply first.** If your amp has a "power-on volume"
setting, set it. Automatic restore is for when that isn't possible, and for power cuts.

## Safety promises

- It **never goes above your saved level.** It brings a loud amp down to it, and a quiet
  one up to it, carefully: one test press first, and never while the TV is muted. Don't
  want it raising at all? Turn off **Raise the volume** on the setup screen.
- **Hard limits** on presses per restore. It **stops** on anything unexpected, and pauses
  itself after two suspicious restores in a row.
- **No internet permission.** Nothing leaves the TV.

[Details](docs/HOW_IT_WORKS.md#safety-promises). Each release is checked automatically
for the internet permission.

## Limitations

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
