package io.github.nbrideau.earcvolume;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * Replays the wake, standby and boot timelines from the TEST_PLAN results log against
 * {@link VolumeGuard} on a simulated TV and amp ({@link FakeTv}). Each test names the
 * TEST_PLAN row it comes from. Times are ms; wakes start an hour after boot.
 */
public class VolumeGuardTest {
    private static final double PS100 = 100.0 / 16;
    private static final long HOUR = 3_600_000;

    private final FakeTv.Store store = new FakeTv.Store();
    private final FakeTv.Display osd = new FakeTv.Display();
    private final FakeTv.Log log = new FakeTv.Log();
    private FakeTv tv;
    private VolumeGuard guard;

    /** A TV that has been running with ARC up and the amp at {@code level}, screen on. */
    private void running(long startMs, int level, int saved, StepModel model) {
        tv = new FakeTv(startMs);
        guard = new VolumeGuard(tv, store, osd, log);
        tv.guard = guard;
        store.saved = saved;
        if (model != null) store.models.put("arc|test", model);
        tv.ampSteps = tv.stepsFor(level);
        tv.screenOn = true;
        tv.arcPresent = true;
        tv.absolute = true;
        tv.index = tv.ampLevel();
        guard.onStart("boot");
        tv.runFor(10_000);
        assertEquals(VolumeGuard.State.TRACKING, guard.state());
        tv.pressesSent = 0;
        tv.pressesApplied = 0;
        log.lines.clear();
        osd.calls.clear();
    }

    private static StepModel learned() {
        return new StepModel(6.21, 3, 24, 6);
    }

    /** Standby: the screen goes off, then ARC goes away. */
    private void standby() {
        tv.screenOff();
        tv.runFor(500);
        tv.arcRemoved();
        tv.runFor(60_000);
    }

    /**
     * Long standby: the DAC lost power, so it cold-starts at 100. TEST_PLAN 13:38 (step fix):
     * DAC 100 at +2 s, ARC added at +5.4 s and again at +7.1 s after a 100 ms drop.
     */
    private void wakeColdAmp() {
        tv.ampPowered = false;
        tv.runFor(1000);
        tv.ampPowered = true;
        tv.ampSteps = tv.ampMaxSteps;
        long t0 = tv.now();
        tv.screenOn();
        tv.at(t0 + 2000, tv::fullPlaceholder);
        tv.at(t0 + 5400, tv::arcAdded);
        tv.at(t0 + 7000, tv::arcRemoved);
        tv.at(t0 + 7100, tv::arcAdded);
        tv.runUntil(t0 + 60_000);
    }

    @Test
    public void longStandbyRestoresToSavedLevel() {
        running(HOUR, 31, 31, learned());
        standby();
        wakeColdAmp();
        assertEquals(log.toString(), 31, tv.ampLevel());
        assertEquals(11, tv.pressesSent);
        assertTrue(log.has("batch: 11 press(es) moved 100 -> 31: OK"));
        assertEquals(VolumeGuard.State.TRACKING, guard.state());
        assertEquals(0, store.strikes);
        // "Restoring" was shown on wake and taken down when done.
        assertTrue(osd.calls.toString(), osd.calls.indexOf("restoring 31") >= 0);
        assertEquals("hide", osd.calls.get(osd.calls.size() - 1));
    }

    /** B5: first open after install, nothing saved. It used to restore 43 -> 20 unasked. */
    @Test
    public void freshInstallKeepsTheCurrentLevel() {
        tv = new FakeTv(HOUR);
        guard = new VolumeGuard(tv, store, osd, log);
        tv.guard = guard;
        tv.ampSteps = tv.stepsFor(43);
        tv.screenOn = true;
        tv.arcPresent = true;
        tv.absolute = true;
        tv.index = tv.ampLevel();
        int level = tv.ampLevel();
        guard.onStart("app opened");
        tv.runFor(10_000);
        assertEquals(log.toString(), 0, tv.pressesSent);
        assertEquals(level, store.saved);
        assertTrue(log.has("no saved level yet: keeping " + level));
        assertEquals(VolumeGuard.State.TRACKING, guard.state());
        // From then on it's the saved level as usual: a cold amp is brought back to it.
        standby();
        wakeColdAmp();
        assertEquals(log.toString(), level, tv.ampLevel());
    }

    @Test
    public void noPressesUntilArcHasBeenBackForTheTrustDelay() {
        running(HOUR, 31, 31, learned());
        standby();
        tv.ampSteps = tv.ampMaxSteps;
        long t0 = tv.now();
        tv.screenOn();
        tv.at(t0 + 2000, tv::fullPlaceholder);
        tv.at(t0 + 5400, tv::arcAdded);
        tv.runUntil(t0 + 5400 + VolumeGuard.ARC_TRUST_DELAY_MS - 1);
        assertEquals(0, tv.pressesSent);
    }

    /**
     * Short standby, the DAC kept power at 31: the TV reads a fake 100 until it switches to
     * absolute volume. TEST_PLAN 5th test stepped it to 0; the ARC trust gate fixed it.
     */
    @Test
    public void shortStandbyIgnoresTheFakeHundred() {
        running(HOUR, 31, 31, learned());
        standby();
        long t0 = tv.now();
        tv.screenOn();
        tv.at(t0 + 300, tv::fullPlaceholder);
        tv.at(t0 + 3000, tv::arcAdded); // absolute, and the real 31, 0.7 s later
        tv.runUntil(t0 + 30_000);
        assertEquals(0, tv.pressesSent);
        assertEquals(31, tv.ampLevel());
        assertEquals(VolumeGuard.State.TRACKING, guard.state());
        assertEquals(31, store.saved);
    }

    /**
     * Back to standby during a short-standby wake: the TV sets the FULL placeholder (100)
     * 0.24 s before SCREEN_OFF reaches the app. TEST_PLAN 6th test planned 11 presses from
     * it; the reading-stable rule fixed it.
     */
    @Test
    public void quickReStandbyPlansNothingFromThePlaceholder() {
        running(HOUR, 31, 31, learned());
        standby();
        long t0 = tv.now();
        tv.screenOn();
        tv.at(t0 + 3000, tv::arcAdded);
        tv.at(t0 + 7400, tv::fullPlaceholder);
        tv.at(t0 + 7640, tv::screenOff);
        tv.at(t0 + 8000, tv::arcRemoved);
        tv.runUntil(t0 + 30_000);
        assertEquals(0, tv.pressesSent);
        assertFalse(log.has("restoring 100"));
        assertEquals(31, tv.ampLevel());
    }

    /**
     * The ~100 ms route drop must not restart the restore and recompute from a stale index
     * on top of presses in flight. TEST_PLAN 3rd wake test overshot to 6.
     */
    @Test
    public void routeFlapDuringRestoreDoesNotOvershoot() {
        running(HOUR, 31, 31, learned());
        standby();
        tv.ampSteps = tv.ampMaxSteps;
        long t0 = tv.now();
        tv.screenOn();
        tv.at(t0 + 2000, tv::fullPlaceholder);
        tv.at(t0 + 3000, tv::arcAdded);
        // Mid-batch: presses start at about +4.5 s, 400 ms apart.
        tv.at(t0 + 6000, tv::arcRemoved);
        tv.at(t0 + 6100, tv::arcAdded);
        tv.runUntil(t0 + 60_000);
        assertTrue(log.toString(), tv.ampLevel() >= 31);
        assertEquals(31, tv.ampLevel());
        assertTrue(log.has("already restoring; ignoring trigger: ARC added"));
        // One batch: the presses still to send survive the drop (TEST_PLAN 2nd wake test lost
        // them and needed a second batch, 3.7 s slower).
        assertEquals(log.toString(), 1, log.count("I restoring "));
    }

    /**
     * The amp's reports lag ~3 s behind fast presses. TEST_PLAN 4th wake test re-checked too
     * early, read 50 instead of 37, and overshot to 12. The settle rule fixed it.
     */
    @Test
    public void slowReportsDoNotCauseOvershoot() {
        running(HOUR, 31, 31, learned());
        tv.reportLagMs = 3000;
        tv.coalesceReports = true;
        standby();
        wakeColdAmp();
        assertEquals(log.toString(), 31, tv.ampLevel());
        assertEquals(11, tv.pressesSent);
    }

    /** A dropped press lands a step above the target; a 1-press correction follows. */
    @Test
    public void droppedPressGetsACorrectionBatch() {
        running(HOUR, 31, 31, learned());
        standby();
        tv.dropPresses = 1;
        wakeColdAmp();
        assertEquals(log.toString(), 31, tv.ampLevel());
        assertEquals(12, tv.pressesSent);
        assertTrue(log.has("restoring 37 -> 31: 1 step(s) down"));
        assertTrue(log.has("a press looks dropped: not learned"));
        assertTrue(store.models.get("arc|test").step > 6.1);
    }

    /** A dropped press on every wake must not drift the step until a restore overshoots. */
    @Test
    public void dropsOnEveryWakeNeverOvershoot() {
        running(HOUR, 31, 31, learned());
        for (int wake = 0; wake < 10; wake++) {
            standby();
            tv.dropPresses = 1;
            tv.pressesSent = 0;
            wakeColdAmp();
            assertEquals("wake " + wake + "\n" + log, 31, tv.ampLevel());
            assertEquals("wake " + wake, 12, tv.pressesSent);
        }
    }

    /** An amp the app hasn't measured yet: a 1-press probe, then a planned batch. */
    @Test
    public void unknownAmpProbesThenLands() {
        running(HOUR, 31, 31, null);
        standby();
        wakeColdAmp();
        assertEquals(log.toString(), 31, tv.ampLevel());
        assertTrue(log.has("restoring 100 -> 31: 1 step(s) down (step unknown"));
        assertTrue(log.has("batch: 1 press(es) moved 100 -> 93: OK"));
        StepModel m = store.models.get("arc|test");
        assertNotNull(m);
        assertTrue(Math.abs(m.step - PS100) < 0.5);
    }

    /**
     * Power cycle: the first start after boot with the screen on and ARC already up, as
     * from BootReceiver (TEST_PLAN U7 pass, and the B2 boots).
     */
    @Test
    public void bootStartRestoresAndAnnounces() {
        tv = new FakeTv(42_000);
        guard = new VolumeGuard(tv, store, osd, log);
        tv.guard = guard;
        store.saved = 50;
        store.models.put("arc|test", learned());
        tv.ampSteps = tv.ampMaxSteps;
        tv.screenOn = true;
        tv.arcPresent = true;
        tv.absolute = true;
        tv.index = 100;
        guard.onStart("boot");
        tv.runFor(30_000);
        assertEquals(log.toString(), 50, tv.ampLevel());
        assertEquals(8, tv.pressesSent);
        assertEquals("restoring 50", osd.calls.get(0));
        assertEquals(VolumeGuard.State.TRACKING, guard.state());
    }

    /** Repeat starts (app opened, accessibility bound) don't interrupt a restore. */
    @Test
    public void repeatStartsDuringARestoreAreIgnored() {
        running(HOUR, 31, 31, learned());
        standby();
        long t0 = tv.now();
        tv.ampSteps = tv.ampMaxSteps;
        tv.screenOn();
        tv.at(t0 + 2000, tv::arcAdded);
        tv.at(t0 + 5000, () -> guard.onStart("app"));
        tv.at(t0 + 5500, () -> guard.onStart("app"));
        tv.runUntil(t0 + 60_000);
        assertEquals(log.toString(), 31, tv.ampLevel());
        assertEquals(11, tv.pressesSent);
    }

    /** It only ever lowers: an amp that wakes below the saved level is left alone. */
    @Test
    public void neverRaises() {
        running(HOUR, 31, 31, learned());
        standby();
        long t0 = tv.now();
        tv.ampSteps = tv.stepsFor(12);
        tv.screenOn();
        tv.at(t0 + 2000, tv::arcAdded);
        tv.runUntil(t0 + 30_000);
        assertEquals(0, tv.pressesSent);
        assertEquals(12, tv.ampLevel());
    }

    /**
     * A full-volume TV: presses only move the TV's own index by 1. The batch check stops the
     * restore (TOO_SMALL), and two such stops in a row pause automatic restore.
     */
    @Test
    public void fullVolumeTvStopsAndPauses() {
        running(HOUR, 31, 31, learned());
        tv.fullVolumeTv = true;
        for (int wake = 0; wake < 2; wake++) {
            standby();
            long t0 = tv.now();
            tv.screenOn();
            tv.at(t0 + 300, tv::fullPlaceholder);
            tv.at(t0 + 3000, tv::arcAdded);
            tv.runUntil(t0 + 60_000);
        }
        assertEquals(0, tv.pressesApplied);
        assertTrue(log.toString(), log.has("TOO_SMALL"));
        assertNotNull(store.paused);
        assertTrue(log.has("automatic restore PAUSED"));
        // Once paused, a third wake presses nothing.
        int before = tv.pressesSent;
        standby();
        long t0 = tv.now();
        tv.screenOn();
        tv.at(t0 + 300, tv::fullPlaceholder);
        tv.at(t0 + 3000, tv::arcAdded);
        tv.runUntil(t0 + 60_000);
        assertEquals(before, tv.pressesSent);
        assertTrue(log.toString(), log.has("restore paused: leaving 100 (saved 31)"));
    }

    /** Presses that don't move the reading at all stop the restore at once. */
    @Test
    public void noEffectStops() {
        running(HOUR, 31, 31, learned());
        standby();
        tv.dropPresses = 100;
        wakeColdAmp();
        assertTrue(log.toString(), log.has(": NO_EFFECT"));
        assertTrue(log.has("restore stopped: presses didn't move the level"));
        assertEquals(1, store.strikes);
        assertEquals(VolumeGuard.State.TRACKING, guard.state());
    }

    /** Someone presses volume-up during a restore: stop, never fight them. */
    @Test
    public void userRaisingDuringRestoreStops() {
        running(HOUR, 31, 31, learned());
        standby();
        long t0 = tv.now();
        tv.ampSteps = tv.stepsFor(50);
        tv.screenOn();
        tv.at(t0 + 2000, tv::arcAdded);
        // The 3-press batch is sent from about +3.5 s; the user presses up 3 times after it.
        tv.at(t0 + 5000, () -> tv.userPress(+1));
        tv.at(t0 + 5100, () -> tv.userPress(+1));
        tv.at(t0 + 5200, () -> tv.userPress(+1));
        tv.at(t0 + 5300, () -> tv.userPress(+1));
        tv.runUntil(t0 + 60_000);
        assertTrue(log.toString(), log.has("restore stopped"));
        assertEquals(0, store.strikes);
    }

    /** With the amp off, ARC never comes back: the restore times out without a strike. */
    @Test
    public void ampOffTimesOutQuietly() {
        running(HOUR, 31, 31, learned());
        standby();
        tv.screenOn();
        tv.runFor(VolumeGuard.RESTORE_MAX_MS + 5000);
        assertEquals(0, tv.pressesSent);
        assertTrue(log.toString(), log.has("restore stopped: timeout after 0 press(es)"));
        assertEquals(0, store.strikes);
        assertEquals(VolumeGuard.State.ARMED, guard.state());
    }

    /** The user's own presses while tracking are learned as the saved level and shown. */
    @Test
    public void tracksTheUsersLevel() {
        running(HOUR, 31, 31, learned());
        tv.userPress(+1);
        tv.runFor(3000);
        assertEquals(37, store.saved);
        assertTrue(osd.calls.contains("show 37"));
    }

    /** A sudden jump while tracking (amp reset with the TV on) triggers a restore. */
    @Test
    public void jumpWhileTrackingRestores() {
        running(HOUR, 31, 31, learned());
        tv.ampSteps = tv.ampMaxSteps;
        tv.ampReports();
        tv.runFor(30_000);
        assertTrue(log.has("looks like a DAC reset"));
        assertEquals(log.toString(), 31, tv.ampLevel());
        assertEquals(31, store.saved); // the 100 was not learned
    }

    /** Display only: the restore is switched off, so it watches but never presses. */
    @Test
    public void restoreOffOnlyObserves() {
        running(HOUR, 31, 31, learned());
        store.restoreOn = false;
        standby();
        wakeColdAmp();
        assertEquals(0, tv.pressesSent);
        assertTrue(log.has("restore off: leaving 100 (saved 31)"));
        assertFalse(osd.calls.contains("restoring 31"));
    }

    @Test
    public void testRestoreMeasuresOnePress() {
        running(HOUR, 31, 31, learned());
        boolean[] done = {false};
        assertNull(guard.startTest(() -> done[0] = true));
        assertTrue(guard.testing());
        tv.runFor(10_000);
        assertTrue(done[0]);
        assertEquals("OK", store.lastTestResult);
        assertEquals(25, tv.ampLevel());
        assertEquals(31, store.saved); // the saved level is left alone
        assertEquals(VolumeGuard.State.TRACKING, guard.state());
    }

    @Test
    public void testRestoreOnAFullVolumeTvFails() {
        running(HOUR, 31, 31, null);
        tv.absolute = false; // FULL: presses move the index by 1, not the amp
        assertNull(guard.startTest(null));
        tv.runFor(20_000);
        assertEquals(0, tv.pressesApplied);
        // A change of 1 passes the check but is flagged in the message.
        assertEquals("OK", store.lastTestResult);
        assertTrue(store.lastTestMessage.startsWith("1 press: 31 -> 30. Probably works"));
    }

    @Test
    public void testRestoreRefusesWhileRestoring() {
        running(HOUR, 31, 31, learned());
        standby();
        tv.screenOn();
        assertEquals("Busy restoring the volume. Try again in a few seconds.", guard.startTest(null));
    }

    /** Safety: every restore stays within the press budget, whatever the amp does. */
    @Test
    public void pressesNeverExceedTheBudget() {
        running(HOUR, 31, 31, learned());
        standby();
        tv.dropPresses = 3;
        wakeColdAmp();
        int budget = learned().budget(100, 0);
        assertTrue(tv.pressesSent + " > " + budget, tv.pressesSent <= budget);
        assertEquals(31, tv.ampLevel());
    }
}
