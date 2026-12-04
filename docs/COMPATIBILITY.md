# Compatibility

Every device report becomes a row here, working or not. To add yours, open the app's
**Diagnostics and report your TV** screen and scan the QR code, or
[open a device report](https://github.com/nbrideau/EARC-Volume-Manager/issues/new?template=device-report.yml).

| TV | Android | Amplifier | Link | Step | Result | Notes | Report |
|---|---|---|---|---|---|---|---|
| Hisense SmartTV 4K FFM (HVCL) | 14 | SMSL PS100 (DAC) | ARC | 6.25 (16 steps) | ✅ Works | Needs the [Hisense boot fix](vendors/hisense.md). The DAC is powered from a TV USB port and cold-starts at 100 on every wake | maintainer |

**Result:** ✅ works · ⚠️ works with caveats · ❌ doesn't work (e.g. full-volume TV) · ❔ untested.

**Step** is the reported change per volume-down press, from the app's diagnostics
("Step model").
