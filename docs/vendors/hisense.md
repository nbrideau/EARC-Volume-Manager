# Hisense (Google TV, Android 14)

## The app starts about 5 minutes late after a power cycle

Hisense firmware blocks third-party apps from starting in the background for about
5 minutes after boot. During that time the amplifier stays at whatever level it powered
up at, often 100. The Device Assistant "auto launch" toggle doesn't help on the firmware
we tested.

**Fix (one-time, needs adb):**

```
adb shell setprop persist.vt.hi_intercept_proc 0
```

The setting survives reboots. To undo it, set it back to `1`. Side effect: all
third-party apps may start in the background during boot again, as on stock Android.

Background: [DESIGN.md](../research/DESIGN.md), "Hisense boot-start block", and TEST_PLAN U7/U11.

## The restore starts about 15 seconds late after a power cycle (optional fix)

Even with the fix above, Hisense firmware queues every service that asks to start during
boot. It releases the queue about 15 s after the home screen appears, one service every
0.3 s. The app's own process is running, but its restore service waits in that queue,
so the amplifier stays at its power-on level for about 15 s longer. The diagnostics
screen shows this as `service start held back … s`.

**Fix (one-time, needs adb):**

```
adb shell setprop persist.vt.batch_start false
```

This turns off the boot queue for every app, so boot-time services start as soon as they
ask, as on stock Android. On the TV we tested, the restore started 15 s sooner and
`BOOT_COMPLETED` arrived 45 s sooner. No downside seen so far, but it has only been
tried for a few boots. To undo it, set it back to `true`.

Background: [DESIGN.md](../research/DESIGN.md), "Hisense boot service queue".

## Tested

| Model | Android | Result |
|---|---|---|
| SmartTV 4K FFM (HVCL) | 14 | Works with the first fix; the second saves about 15 s at boot |
