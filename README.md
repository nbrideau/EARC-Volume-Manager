# eARC Volume

**Volume Management For Audio Devices Connected Over ARC**

- Remembers your volume level and restores it after a power cycle.
- Numeric volume indicator on screen.

On many Android / Google TVs, an amplifier, soundbar or DAC on HDMI ARC/eARC gets a volume
bar with no number, or nothing on screen at all. eARC Volume does two things:

- **Shows the real level**, as a number, every time you press volume.
- **Prevent damage.** Many of these setups come back at 100 after standby or a power cut.
  The app remembers the volume you chose and brings it back when the TV wakes.

![eARC Volume's display at the bottom, "Volume 56" with a bar; the TV's own slider on the right shows no number](docs/images/volume-display.png)

> [!WARNING]
> **Beta, for technical users.** Tested on one TV (Hisense, Android 14) with one DAC
> (SMSL PS100) over ARC. Installing means sideloading an APK, and some TVs need a one-time
> `adb` command before the app starts on time at boot. With automatic restore on, the app
> presses your TV's volume keys for you. See [Safety](#safety) for its limits, and keep
> your amplifier's own volume at a sensible level while you test it.
>
> **Built with AI.** The code and docs were written by Claude, Anthropic's AI, under the
> direction of an experienced software engineer: see [How it was made](#how-it-was-made).

## Contents

- [What you need](#what-you-need)
- [Install](#install)
- [Set up](#set-up)
- [Safety](#safety)
- [Limitations](#limitations)
- [Help test it](#help-test-it)
- [How it was made](#how-it-was-made)
- [More](#more)

## What you need

- **An Android TV or Google TV running Android 13 or newer.** It won't install on older
  versions: they can't tell an app whether sound is going to the amp or the TV speakers,
  and the app must never touch the speakers. Streaming boxes and sticks have no ARC port,
  so they're out.
- **An amplifier, soundbar or DAC on the TV's HDMI ARC or eARC port**, chosen as the TV's
  speaker. eARC is untested so far.
- **A TV that reports the amp's real volume** (*absolute volume*). Many do, some don't,
  and both the number and the restore depend on it. The app's **Test restore** button
  tells you which yours is: see [How it works](docs/HOW_IT_WORKS.md).

## Install

Download the APK from [Releases](https://github.com/nbrideau/EARC-Volume-Manager/releases)
(pre-releases for now). Then either:

- **On the TV:** install the *Downloader* app, enter the APK's link, and allow it to
  install unknown apps when asked. Or use [Obtainium](https://github.com/ImranR98/Obtainium)
  to install and update straight from this repo's releases.
- **From a computer:** `adb install earc-volume-<version>.apk`.

## Set up

Open **eARC Volume**. A short setup guide runs the first time; follow it or skip it. You
can reopen it any time from **Setup guide**.

![Setup guide, step 1 of 7: Welcome](docs/images/setup-guide.png)

Afterwards the setup screen shows the same checks. Each row has a status icon (green:
fine, amber: worth a look, red: needs fixing, grey: for information), and the line under
the title says how things stand.

![Setup screen: all set, automatic restore on, HDMI ARC output, test restore passed](docs/images/setup.png)

1. **Volume display:** turn on **eARC Volume display** in the TV's Settings >
   Accessibility. The guide and the setup screen have a button that takes you there. It
   only reacts to volume changes; it doesn't read your screen. Once it's on, the row has
   a size drop-down (**Standard** or **Compact**), and picking one shows it.
2. **Audio output** should say HDMI ARC or eARC.
3. **Test restore:** press it. It presses volume-down once, checks that the TV reported
   the change, then presses volume-up to put it back. Your saved level isn't changed.
4. **Choose what it does.** **Automatic restore** off: the app only shows the volume and
   never presses keys. **Raise the volume** off: it brings a loud amp down but never
   brings a quiet one up.
5. **Start at boot:** after the next reboot, come back and check that it's green. If the
   TV held the app back it turns red, with a **How to fix** button. **Hisense TVs** always
   do this, display included, until you apply the [one-time fix](docs/vendors/hisense.md).
6. **Battery optimisation** is optional, and only shown if your TV has a screen for it.
   Restores have worked without it so far.

Then set the volume you like with the remote, as usual. That's the level it restores.

## Safety

- **It acts only on the amp.** When sound goes to the TV speakers, Bluetooth or
  headphones, it presses nothing.
- **It never goes above your saved level.** It brings a loud amp down to it and a quiet
  one up to it. Raising is careful: one test press first, and never while the TV is muted.
- **Hard limits** on presses per restore. It **stops** on anything unexpected, and pauses
  itself after two suspicious restores in a row, until you resume it in the app.
- **No internet permission**, checked automatically on every release. Nothing leaves the
  TV.

[Details](docs/HOW_IT_WORKS.md#safety-promises).

## Limitations

- Restoring takes a few seconds after the TV wakes, so you may hear the first moment of
  sound at the higher level. Keep the amp's own master volume sensible.
- Full-volume TVs (presses don't change the reported level) aren't supported. The app
  detects them and stops.
- The step calibration is per TV port, not per amp. The app recognises a different amp by
  the audio formats it reports and measures the step again by itself, but two amps that
  report the same formats (two stereo DACs, say) look the same. After such a swap, if a
  restore stops as a mismatch, press **Re-measure**.
- Some TV makers delay apps at boot. See the [vendor notes](docs/vendors/).

## Help test it

So far it has run on exactly one TV and one DAC. Reports from other setups help most,
working **or not**: a "doesn't work" report is just as useful.

**Wanted:**

- **eARC:** any amplifier, soundbar or AV receiver on the TV's eARC port. Completely
  untested; the app flags it on the setup screen.
- **Other Android versions:** 13, 15 and 16. Only 14 has been tried.
- **Other TV brands:** Sony, TCL, Philips, Xiaomi, Sharp, other Hisense models: anything
  running Android TV or Google TV with an HDMI ARC/eARC port.
- **Other amplifiers:** soundbars and AV receivers (only a DAC so far), and amps that keep
  their volume through standby as well as those that come back at 100.
- **Switching outputs:** between the amp, the TV speakers, Bluetooth and headphones. The
  app must never change the volume of anything but the amp.

**How:** install it, press **Test restore**, and use the TV normally for a few days. Then
open **Diagnostics and report your TV** in the app and scan the QR code with your phone.
It opens a GitHub issue with a short summary of your setup and the recent events filled
in, which you review before submitting. Results go in the
[compatibility list](docs/COMPATIBILITY.md).

![Diagnostics screen: event log on the left, report QR code on the right (blurred here)](docs/images/diagnostics.png)

## How it was made

AI disclaimer: Written with Claude Code. It was directed by an experienced software engineer, who
set the goals and design decisions, tested it on a real TV and amp. Human: I have read and reviewed
the entire codebase - nbrideau

## More

- [How it works](docs/HOW_IT_WORKS.md)
- [Compatibility](docs/COMPATIBILITY.md) · [Vendor notes](docs/vendors/)
- [Contributing](CONTRIBUTING.md): adb probes, event logs, code
- [Roadmap](docs/ROADMAP.md) · [Releasing](docs/RELEASING.md)
- Lab notebook: [design](docs/research/DESIGN.md), [test plan and results](docs/research/TEST_PLAN.md)

## License

[MIT](LICENSE)
