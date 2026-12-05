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
    public void knownStepLandsOnTarget() {
        StepModel m = new StepModel(PS100, 3, 6);
        int presses = m.plan(100, 31);
        assertEquals(11, presses); // the TEST_PLAN U7 restore: 100 -> 31 in 11 presses
        assertEquals(31, (int) Math.floor(100 - presses * PS100)); // the TV floors: 31.25 -> 31
        assertEquals(1, m.plan(37, 31));
        assertEquals(1, m.plan(32, 31)); // always at least 1 while above
    }

    /** A slightly low estimate must not overshoot: landing a step above, then 1 press, is the safe side. */
    @Test
    public void lowEstimateLandsAboveThenCorrects() {
        StepModel m = new StepModel(6.0, 1, 1, 6); // from a 1-press test that read 31 -> 25
        assertEquals(11, m.plan(100, 31)); // ceil planning sent 12: 100 -> 25
        StepModel high = new StepModel(6.6, 3, 24, 6);
        int n = high.plan(100, 31);
        assertEquals(10, n);
        int landed = (int) Math.floor(100 - n * PS100); // 37
        assertEquals(1, high.plan(landed, 31));
    }

    /** Replays the 2026-12-04 wake and power-cycle log with the fixed model. */
    @Test
    public void replayU6Rerun() {
        StepModel m = new StepModel();
        m.learn(6, 1);                      // test restore: 31 -> 25
        assertEquals(6.0, m.step, 1e-9);
        m.learn(75, 12);                    // long sleep: 12 presses, 100 -> 25
        assertEquals(81.0 / 13, m.step, 1e-9); // 6.23, not (6 + 6.25) / 2 weighted as equals
        assertEquals(11, m.plan(100, 31));
        // Power cycle: one of 11 presses lost, 100 -> 37, then a 1-press correction.
        assertEquals(StepModel.Result.OK, m.check(100, 37, 11));
        assertFalse(m.learn(63, 11));       // a whole step short: not learned
        assertEquals(1, m.plan(37, 31));
        assertTrue(m.learn(6, 1));
        assertEquals(11, m.plan(100, 31));
        assertEquals(14, m.weight);         // 1 + 12 + 1
        assertTrue(Math.abs(m.step - 6.2) < 0.05);
    }

    @Test
    public void droppedPressIsNotLearned() {
        // TV, 2026-12-05 10:26: 8 presses, one dropped, 100 -> 56. Full weight took 6.26 to 6.06.
        StepModel m = new StepModel(6.26, 9, 24, 6);
        assertEquals(StepModel.Result.OK, m.check(100, 56, 8));
        assertTrue(m.lookedShort(44, 8));
        assertFalse(m.learn(44, 8));
        assertEquals(6.26, m.step, 1e-9);
        assertEquals(9, m.samples);
        assertEquals(8, m.plan(100, 50));
    }

    @Test
    public void fullBatchesStillLearnAtFullWeight() {
        StepModel m = new StepModel(6.26, 9, 24, 6);
        assertFalse(m.lookedShort(50, 8));  // 100 -> 50
        assertFalse(m.lookedShort(69, 11)); // 100 -> 31: the TV floors 31.25
        assertFalse(m.lookedShort(6, 1));   // a single press is never "short"
    }

    @Test
    public void repeatedDropsDontDragTheStepPastTheTarget() {
        // One dropped press per wake, every wake: 11 presses planned, 10 applied, then a
        // 1-press correction. At full weight the step fell below 5.8 by the 5th wake and
        // planned 12 presses for 100 -> 31, overshooting to 25; counted as one press, by
        // the 17th.
        StepModel m = new StepModel(6.21, 3, 24, 6);
        for (int wake = 0; wake < 100; wake++) {
            int presses = m.plan(100, 31);
            assertEquals("wake " + wake, 11, presses);
            m.learn(100 - 37, presses);
            m.learn(6, 1);
        }
    }

    @Test
    public void estimateTooHighStillConverges() {
        // Learned 6.9 for a real 6.25: every batch looks a step short, but still counts.
        StepModel m = new StepModel(6.9, 10, 24, 6);
        for (int wake = 0; wake < 40; wake++) {
            int presses = m.plan(100, 31);
            int landed = (int) Math.floor(100 - presses * 6.25);
            m.learn(100 - landed, presses);
            while (landed > 31) {           // 1-press corrections
                m.learn(6, 1);
                landed -= 6;
            }
        }
        assertTrue("step " + m.step, m.step < 6.5);
        assertEquals(11, m.plan(100, 31));
    }

    @Test
    public void probeThenLearnPs100() {
        StepModel m = new StepModel();
        assertEquals(StepModel.Result.OK, m.check(100, 93, 1));
        m.learn(7, 1);
        assertEquals(7.0, m.step, 1e-9);
        assertEquals(StepModel.Result.OK, m.check(93, 31, 10));
        m.learn(62, 10);
        assertEquals((7.0 + 62) / 11, m.step, 1e-9); // weighted by presses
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
        StepModel m = new StepModel(6.0, 10, 24, 6);
        m.learn(7, 1);
        assertEquals((6.0 * 24 + 7) / 25, m.step, 1e-9);
        assertEquals(11, m.samples);
        assertEquals(24, m.weight);
        StepModel legacy = new StepModel(6.13, 2, 6); // stored before weights: 1 press per batch
        assertEquals(2, legacy.weight);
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

    @Test
    public void planUpNeverPlansPastTheTarget() {
        StepModel m = new StepModel(PS100, 3, 6);
        assertEquals(0, m.planUp(50, 50));
        assertEquals(0, m.planUp(60, 50));
        assertEquals(0, m.planUp(46, 50)); // less than a step below
        assertEquals(6, m.planUp(12, 50)); // 12.5 + 6 * 6.25 = 50
        assertEquals(1, new StepModel().planUp(12, 50)); // unknown amp: a probe
    }

    @Test
    public void approachUpStopsOneShort() {
        assertEquals(0, StepModel.approachUp(0));
        assertEquals(1, StepModel.approachUp(1));
        assertEquals(5, StepModel.approachUp(6));
    }

    @Test
    public void checkUpJudgesRises() {
        StepModel m = new StepModel(PS100, 3, 6);
        assertEquals(StepModel.Result.OK, m.checkUp(12, 50, 6, 100));
        assertEquals(StepModel.Result.FELL, m.checkUp(18, 12, 1, 100));
        assertEquals(StepModel.Result.NO_EFFECT, m.checkUp(12, 12, 1, 100));
        assertEquals(StepModel.Result.TOO_SMALL, m.checkUp(12, 13, 1, 100));
        assertEquals(StepModel.Result.TOO_LARGE, m.checkUp(12, 68, 1, 100)); // a reset among them
        assertEquals(StepModel.Result.AT_CEILING, m.checkUp(93, 100, 1, 100));
    }
}
