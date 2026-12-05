# How it works

## Why your amplifier is at full volume after the TV wakes

When a TV sends sound to an amplifier, soundbar or DAC over **HDMI ARC/eARC**, the volume
keys on the TV remote usually don't change the TV's own output. The TV passes them to the
amplifier over **HDMI-CEC**, and the amplifier does the real volume control. Android TVs
handle this link in one of three ways:

| | What the TV does | Can this app help? |
|---|---|---|
| **Software volume** | The TV turns its own output down, like its built-in speakers. | Not needed: the TV remembers the level itself. |
| **Full volume** | The TV always sends full-scale sound and forwards volume keys to the amp. It doesn't know the amp's level, so it can't show it. | **No.** The app can't see the real level, so it can't restore it safely. It detects this and refuses. |
| **Absolute volume** (Android 14+) | Same, but the amp reports its level back and the TV mirrors it, from 0 to 100. | **Yes.** This is what the app needs. |

The jump to 100 usually isn't the TV's doing. Many amps and DACs start at full volume
when they power up. If yours is powered from a **TV USB port**, that port may switch off
in standby, so every wake is a cold start at 100. **Try a separate USB power supply
first**: it may fix the problem without any app. The app still helps after power cuts and
full power cycles, and it adds an on-screen volume display, which many TVs don't show for
ARC.

## What the app does

1. **Remembers** the volume you last chose while the TV was on.
2. **Notices** the TV waking up, booting, or the amp reconnecting.
3. **Waits** for real readings. Right after waking, many TVs briefly report a placeholder
   100 before asking the amp for its real level. The app ignores readings until the link
   has settled.
4. **Presses volume-down** (or **volume-up**, if the amp woke quieter) for you, in small
   batches, the same way your remote does, until the level is back at your saved level (or,
   if the amp's steps don't line up with it, just below). Going up, it sends one press first
   to check the reading follows, and stops each batch a step short so it can't overshoot.
   It never sets a level directly: some amps acknowledge that command and then ignore it.
5. **Checks every batch.** It measures how far one press moves your amp ("step size") and
   checks each batch moved about that much. If presses don't move the reading, the TV is
   probably in full-volume mode and the app stops. Two suspicious stops in a row pause
   automatic restore until you resume it in the app.
6. **Shows the volume** on screen when it changes, and "Restoring to N" while it brings it
   back after a wake.

## Safety promises

- It **never goes above your saved level.** Raising is only to the saved level, starts with
  a single checked press, stops if the level moves the other way, never happens while the
  TV is muted, and never after the same restore has already lowered the volume. **Raise the
  volume** on the setup screen (on by default) turns raising off entirely, the test's undo
  press included.
- **Hard limits** on every restore: a press budget (enough to go from max to 0 once, plus
  2) and at most 8 batches.
- It **stops** on anything unexpected: no movement, too little or too much movement, the
  level moving the other way, the amp resetting more than once, or a timeout.
- **No internet permission.** Nothing leaves the TV. The "report your TV" QR code is opened
  by your phone, and you read the report before submitting it.

## Starting at boot

The app starts itself when the TV boots. Some TV makers delay third-party apps after boot,
so the volume stays loud until the app gets to run. The app notices and shows "Start at
boot: LATE" with a fix for your brand, if one is known: see [vendors/](vendors/).

## More detail

[research/DESIGN.md](research/DESIGN.md) and [research/TEST_PLAN.md](research/TEST_PLAN.md)
are the lab notebook from the first TV: every experiment, timing and dead end.
