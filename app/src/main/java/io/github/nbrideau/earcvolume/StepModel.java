package io.github.nbrideau.earcvolume;


/**
    What one volume press does to the reported ARC/eARC level, learned per amplifier. Up and
    down presses are assumed to move it by the same step; every batch is checked either way.
    No Android dependencies, so it is unit-tested directly.
    
    Amplifiers differ: the SMSL PS100 has 16 steps (6.25 per press on the TV's 0..100 scale),
    others have 50 or 100. A wrong fixed step either crawls (too large) or overshoots (too
    small). Worse, on a TV that keeps ARC in *full volume* behaviour the reported level is
    not the amplifier's at all: presses still reach the amplifier over CEC but the index
    stays put or moves by 1 (DESIGN.md H2, TEST_PLAN 5th wake test). {@link #check} spots
    that signature so the restore can stop instead of pressing the amplifier down to 0.
   
    Review/Audit log:

    Dec 5 2026 nbrideau
    
    Notes:
*/
final class StepModel {
    /** Less than one index unit per press means the index isn't tracking the amplifier. */
    static final double MIN_STEP = 1.0;
    /** Fewer than 2 steps across the whole range isn't a volume control. */
    static final double MAX_STEP = 50.0;
    /** A batch's change per press must be within this factor of the expected step. */
    static final double TOLERANCE = 2.0;
    /** A rise bigger than this is an amplifier reset (cold boot to its default), not a key press. */
    static final int RESET_JUMP = 30;
    /**
     * Presses of history kept when averaging a new batch into {@link #step} (about two full
     * restores). Weighting by presses matters: the TV floors readings (31.25 reads 31), so a
     * 1-press batch can be off by ~16% while a 12-press batch is within ~1%.
     */
    static final int MAX_HISTORY_PRESSES = 24;

    enum Result {
        /** Moved by about the expected step per press. Safe to learn from. */
        OK,
        /** Reached 0; the last press may have been clipped, so it can't be measured. */
        AT_FLOOR,
        /** Moved down much more than expected (user pressed too, or the TV re-synced). Re-plan, don't learn. */
        TOO_LARGE,
        /** Jumped up: the amplifier reset. Re-plan from the new reading. */
        RESET,
        /** Went up a little: someone else is adjusting. Stop. */
        ROSE,
        /** Raising: went down instead. Someone else is adjusting. Stop. */
        FELL,
        /** Raising: reached the maximum; the last press may have been clipped. Re-plan, don't learn. */
        AT_CEILING,
        /** Didn't move: the index isn't the amplifier's level (full-volume TV?). Stop. */
        NO_EFFECT,
        /** Moved less than a step per press: same suspicion as {@link #NO_EFFECT}. Stop. */
        TOO_SMALL;

        /** Results that suggest presses reach the amplifier but the reading doesn't follow. */
        boolean suspicious() {
            return this == NO_EFFECT || this == TOO_SMALL;
        }
    }

    /** Learned index units per press; 0 = not measured yet. */
    double step;
    /** Number of batches {@link #step} was learned from. */
    int samples;
    /** Presses behind {@link #step}, capped at {@link #MAX_HISTORY_PRESSES}. */
    int weight;
    /** Smallest change seen from the user's own key presses; 0 = none seen yet. */
    int minUserDelta;

    StepModel() {}

    StepModel(double step, int samples, int minUserDelta) {
        this(step, samples, Math.min(samples, MAX_HISTORY_PRESSES), minUserDelta);
    }

    StepModel(double step, int samples, int weight, int minUserDelta) {
        this.step = step;
        this.samples = samples;
        this.weight = weight;
        this.minUserDelta = minUserDelta;
    }

    boolean known() {
        return step > 0;
    }

    /**
     * Presses for the next batch. With no measurement yet, a single probe press.
     *
     * Never plans past the target on the current estimate: if the step is a little off, or
     * the amp drops a press, the batch lands a step above and a 1-press correction follows
     * (a few seconds). Planning to land "at or just below" instead overshot whenever the
     * estimate was slightly low (TEST_PLAN, U6
     * re-run 2026-12-04: step 6.0 for a real 6.25 took 100 to 25, target 31). The +0.5
     * absorbs the TV reporting whole numbers (31.25 reads 31). At least 1 press while
     * above the target, so a restore always ends at or below it.
     */
    int plan(int current, int target) {
        if (current <= target) return 0;
        if (!known()) return 1;
        return Math.max(1, (int) Math.floor((current - target + 0.5) / step));
    }

    /**
     * Volume-up presses for the next batch; 0 when the level is less than a step below the
     * target. Never plans past the target on the current estimate. The caller sends a 1-press
     * probe first and stops each bulk batch a step short ({@link #approachUp}), because a
     * raise that overshoots is the loud mistake.
     */
    int planUp(int current, int target) {
        if (current >= target) return 0;
        if (!known()) return 1;
        return (int) Math.floor((target - current + 0.5) / step);
    }

    /**
     * Stops a bulk raise one press short, so the last step is a 1-press batch judged on its
     * own: an estimate up to ~1/n low can't take n presses past the target.
     */
    static int approachUp(int planned) {
        return planned > 1 ? planned - 1 : planned;
    }

    /**
     * Most presses one restore may send: enough to go from {@code max} to 0 once per amplifier
     * reset, plus slack. Bounds the damage if the model is wrong.
     */
    int budget(int max, int resets) {
        double s = known() ? step : MIN_STEP;
        return (resets + 1) * (int) Math.ceil(max / s) + 2;
    }

    /** Judges a settled batch of {@code presses} volume-down presses that took the level from {@code before} to {@code after}. */
    Result check(int before, int after, int presses) {
        int drop = before - after;
        if (-drop > RESET_JUMP) return Result.RESET;
        if (drop < 0) return Result.ROSE;
        if (drop == 0) return Result.NO_EFFECT;
        if (after == 0) return Result.AT_FLOOR;
        return judge((double) drop / presses);
    }

    /**
     * Judges a settled batch of {@code presses} volume-up presses from {@code before} to
     * {@code after}. A rise too big for the presses (an amplifier reset among them) comes back
     * {@link Result#TOO_LARGE}: the caller re-plans, downwards if need be.
     */
    Result checkUp(int before, int after, int presses, int max) {
        int rise = after - before;
        if (rise < 0) return Result.FELL;
        if (rise == 0) return Result.NO_EFFECT;
        if (after >= max) return Result.AT_CEILING;
        return judge((double) rise / presses);
    }

    /** The part of a batch check shared by both directions: the change per press. */
    private Result judge(double perPress) {
        if (perPress < MIN_STEP) return Result.TOO_SMALL;
        if (minUserDelta > 0 && perPress * TOLERANCE < minUserDelta) return Result.TOO_SMALL;
        if (known() && perPress * TOLERANCE < step) return Result.TOO_SMALL;
        if (perPress > MAX_STEP) return Result.TOO_LARGE;
        if (known() && perPress > step * TOLERANCE) return Result.TOO_LARGE;
        return Result.OK;
    }

    /**
     * Averages an {@link Result#OK} batch into {@link #step}, weighted by presses. Returns
     * false, and learns nothing, if it looks like a press was dropped ({@link #lookedShort}).
     */
    boolean learn(int drop, int presses) {
        if (lookedShort(drop, presses)) return false;
        double perPress = clamp((double) drop / presses);
        int w = known() ? Math.min(weight, MAX_HISTORY_PRESSES) : 0;
        step = clamp((step * w + perPress * presses) / (w + presses));
        weight = Math.min(w + presses, MAX_HISTORY_PRESSES);
        samples++;
        return true;
    }

    /**
     * The batch fell at least a whole step short of what the current estimate predicts, and
     * that estimate rests on at least as many presses as the batch. Usually a press the amp
     * dropped (the PS100 drops about one in 10-20 at wake). Such a batch isn't learned:
     * at full weight one drop in an 8-press batch pulled the step from 6.26 to 6.06, and a
     * step learned too low plans a press too many, past the target. Even counted as one press, a drop on every wake drifted it there in ~17 wakes.
     * An estimate that really is too high makes every batch look short, but still converges:
     * the 1-press correction batches that follow are never "short". A fresh probe (weight 1,
     * often rounded high: 100 -> 93 reads as 7) never outvotes a real batch.
     */
    boolean lookedShort(int drop, int presses) {
        return known() && presses > 1 && weight >= presses
                && Math.round(drop / step) < presses;
    }

    /** Records a change from the user's own key press. Returns true if the model changed. */
    boolean learnUser(int delta) {
        delta = Math.abs(delta);
        if (delta == 0 || delta > RESET_JUMP) return false;
        if (minUserDelta != 0 && delta >= minUserDelta) return false;
        minUserDelta = delta;
        return true;
    }

    private static double clamp(double s) {
        return Math.max(MIN_STEP, Math.min(MAX_STEP, s));
    }

    @Override
    public String toString() {
        return known()
                ? String.format(java.util.Locale.US, "step %.2f from %d batch(es) (weight %d), min user delta %d",
                        step, samples, weight, minUserDelta)
                : "step unknown, min user delta " + minUserDelta;
    }
}
