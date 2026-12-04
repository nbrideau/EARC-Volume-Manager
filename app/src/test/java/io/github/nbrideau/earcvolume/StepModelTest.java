package io.github.nbrideau.earcvolume;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class StepModelTest {
    private static final double PS100 = 100.0 / 16;

    @Test
    public void unknownAmpProbesWithOnePress() {
        assertEquals(1, new StepModel().plan(100, 31));
    }

    @Test
    public void noPressesAtOrBelowTarget() {
        StepModel m = new StepModel(PS100, 3, 6);
        assertEquals(0, m.plan(31, 31));
        assertEquals(0, m.plan(25, 31));
    }

    @Test
    public void knownStepLandsAtOrJustBelowTarget() {
        StepModel m = new StepModel(PS100, 3, 6);
        int presses = m.plan(100, 31);
        assertEquals(11, presses); // the TEST_PLAN U7 restore: 100 -> 31 in 11 presses
        int reported = (int) Math.floor(100 - presses * PS100); // the TV floors: 93.75 -> 93
        assertTrue(reported <= 31 && reported > 31 - PS100);
        assertEquals(1, m.plan(32, 31));
    }

    @Test
    public void probeThenLearnPs100() {
        StepModel m = new StepModel();
        assertEquals(StepModel.Result.OK, m.check(100, 93, 1));
        m.learn(7, 1);
        assertEquals(7.0, m.step, 1e-9);
        assertEquals(StepModel.Result.OK, m.check(93, 31, 10));
        m.learn(62, 10);
        assertEquals((7.0 + 6.2) / 2, m.step, 1e-9);
    }

    @Test
    public void learns100StepAmp() {
        StepModel m = new StepModel();
        assertEquals(StepModel.Result.OK, m.check(100, 99, 1));
        m.learn(1, 1);
        assertEquals(69, m.plan(100, 31));
        assertEquals(StepModel.Result.OK, m.check(99, 31, 68));
    }

    @Test
    public void noMovementIsSuspicious() {
        StepModel.Result r = new StepModel().check(100, 100, 1);
        assertEquals(StepModel.Result.NO_EFFECT, r);
        assertTrue(r.suspicious());
    }

    /** Full-volume index moves 1 per press while the PS100 really drops 6.25 (TEST_PLAN 5th wake). */
    @Test
    public void fakeIndexCaughtByLearnedStep() {
        StepModel.Result r = new StepModel(PS100, 3, 0).check(100, 89, 11);
        assertEquals(StepModel.Result.TOO_SMALL, r);
        assertTrue(r.suspicious());
    }

    @Test
    public void fakeIndexCaughtByUserStepOnFirstProbe() {
        StepModel.Result r = new StepModel(0, 0, 6).check(100, 99, 1);
        assertEquals(StepModel.Result.TOO_SMALL, r);
    }

    @Test
    public void lessThanOnePerPressIsTooSmall() {
        assertEquals(StepModel.Result.TOO_SMALL, new StepModel().check(100, 99, 3));
    }

    @Test
    public void bigDropReplansWithoutStopping() {
        StepModel m = new StepModel(PS100, 3, 6);
        StepModel.Result r = m.check(100, 31, 1); // TV re-synced to the real level mid-probe
        assertEquals(StepModel.Result.TOO_LARGE, r);
        assertFalse(r.suspicious());
        assertEquals(StepModel.Result.TOO_LARGE, new StepModel().check(100, 31, 1));
    }

    @Test
    public void jumpUpIsReset() {
        assertEquals(StepModel.Result.RESET, new StepModel(PS100, 3, 6).check(50, 100, 3));
    }

    @Test
    public void smallRiseStops() {
        StepModel.Result r = new StepModel(PS100, 3, 6).check(50, 56, 2);
        assertEquals(StepModel.Result.ROSE, r);
        assertFalse(r.suspicious());
    }

    @Test
    public void floorIsNotMeasured() {
        assertEquals(StepModel.Result.AT_FLOOR, new StepModel(PS100, 3, 6).check(12, 0, 3));
    }

    @Test
    public void budgetBoundsPresses() {
        assertEquals(102, new StepModel().budget(100, 0));
        assertEquals(18, new StepModel(PS100, 3, 6).budget(100, 0));
        assertEquals(34, new StepModel(PS100, 3, 6).budget(100, 1));
    }

    @Test
    public void learnClampsAndWeightsHistory() {
        StepModel m = new StepModel(6.0, 10, 6);
        m.learn(7, 1);
        assertEquals((6.0 * 4 + 7) / 5, m.step, 1e-9);
        assertEquals(11, m.samples);
        StepModel z = new StepModel();
        z.learn(200, 1);
        assertEquals(StepModel.MAX_STEP, z.step, 1e-9);
    }

    @Test
    public void userDeltaKeepsSmallestPlausible() {
        StepModel m = new StepModel();
        assertTrue(m.learnUser(-12));
        assertTrue(m.learnUser(6));
        assertFalse(m.learnUser(7));
        assertFalse(m.learnUser(0));
        assertFalse(m.learnUser(69)); // a reset, not a press
        assertEquals(6, m.minUserDelta);
    }
}
