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

## Boot-time service queue (no fix needed)

Hisense firmware also queues every service that asks to start during boot, and releases
the queue about 15 s after the home screen appears, one service every 0.3 s. Since B3 the
app doesn't wait for its service: the restore starts as soon as the app's process does,
so the queue costs nothing (restore settled 38.6 s after boot, while the service was held
back until 42 s). The diagnostics may show `service start held back … s`; that's expected.

`adb shell setprop persist.vt.batch_start false` turns the queue off for every app, but
the app gains nothing from it any more. Leave it at the default (`true`).

Background: [DESIGN.md](../research/DESIGN.md), "Hisense boot service queue".

## Tested

| Model | Android | Result |
|---|---|---|
| SmartTV 4K FFM (HVCL) | 14 | Works with the fix above |
