package io.github.nbrideau.earcvolume;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;

/**
 * A simulated TV, amplifier and main thread for {@link VolumeGuard}, modelled on the
 * Hisense + SMSL PS100 timelines in TEST_PLAN:
 *
 * - The amp has {@link #ampSteps} of {@code 100 / ampMaxSteps} each and reports its level a
 *   while after each change ({@link #reportLagMs}); the TV floors it (31.25 reads 31).
 * - The TV starts each ARC connection in FULL volume behaviour: the index reads a fake 100
 *   and a key press only moves that index by 1, never reaching the amp. Some time after ARC
 *   is added ({@link #absoluteDelayMs}) it switches to absolute volume and the index snaps
 *   to the amp's real level. A full-volume TV ({@link #fullVolumeTv}) never switches.
 * - Time only moves in {@link #runUntil} / {@link #runFor}; posted tasks run in order, one
 *   at a time, like a Looper.
 */
final class FakeTv implements VolumeGuard.Env {
    // --- setup, set before running ---
    int ampMaxSteps = 16;
    long reportLagMs = 1000;
    long pressApplyMs = 150;
    long absoluteDelayMs = 700;
    boolean fullVolumeTv;
    /**
     * The amp sends one report {@link #reportLagMs} after the first unreported change, carrying
     * the level at that moment, then goes quiet until the next change: a burst of presses
     * gives a few stale reports with silent gaps between them (the PS100 in TEST_PLAN's 4th
     * wake test). Off: one report per press.
     */
    boolean coalesceReports;
    private boolean reportPending;
    /** Presses the amp ignores, counted down as presses arrive. */
    int dropPresses;

    // --- live state ---
    int ampSteps;
    boolean ampPowered = true;
    int index;
    boolean absolute;
    boolean arcPresent;
    /** What the amp reports about itself ({@link VolumeGuard.Arc#amp}); null: not yet. */
    String amp = "sad:0a7f07";
    boolean screenOn;
    boolean muted;
    /** Down presses the guard sent, and those that reached the amp; up presses sent. */
    int pressesSent;
    int pressesApplied;
    int pressesUpSent;
    /** Highest amp level (in steps) reached since it was last reset by the test. */
    int peakSteps;

    VolumeGuard guard;

    private long now;
    private long seq;
    private final PriorityQueue<Task> queue = new PriorityQueue<>();

    private static final class Task implements Comparable<Task> {
        final long at, order;
        final Runnable r;

        Task(long at, long order, Runnable r) {
            this.at = at;
            this.order = order;
            this.r = r;
        }

        @Override
        public int compareTo(Task o) {
            return at != o.at ? Long.compare(at, o.at) : Long.compare(order, o.order);
        }
    }

    FakeTv(long startMs) {
        now = startMs;
    }

    int ampLevel() {
        return (int) Math.floor(ampSteps * 100.0 / ampMaxSteps);
    }

    /** Amp level in steps, from a 0-100 level that sits on a step (31 -> 5 on the PS100). */
    int stepsFor(int level) {
        return (int) Math.round(level * ampMaxSteps / 100.0);
    }

    // --- running ----------------------------------------------------------------------

    void at(long t, Runnable r) {
        queue.add(new Task(t, seq++, r));
    }

    void after(long delayMs, Runnable r) {
        at(now + delayMs, r);
    }

    void runUntil(long t) {
        while (!queue.isEmpty() && queue.peek().at <= t) {
            Task task = queue.poll();
            now = Math.max(now, task.at);
            task.r.run();
        }
        now = Math.max(now, t);
    }

    void runFor(long ms) {
        runUntil(now + ms);
    }

    // --- TV and amp events, as the scenario scripts them -------------------------------

    void screenOn() {
        screenOn = true;
        guard.onScreenOn();
    }

    void screenOff() {
        screenOn = false;
        guard.onScreenOff();
    }

    /** ARC (re)connects: FULL behaviour first, absolute volume a moment later. */
    void arcAdded() {
        arcPresent = true;
        absolute = false;
        guard.onArcAdded(new VolumeGuard.Arc("arc|test", "ARC test", false, amp));
        if (!fullVolumeTv) {
            after(absoluteDelayMs, () -> {
                if (!arcPresent) return;
                absolute = true;
                setIndex(ampLevel()); // <Give Audio Status>: the index snaps to the real level
            });
        }
    }

    void arcRemoved() {
        arcPresent = false;
        absolute = false;
        guard.onArcRemoved();
    }

    /** The TV drops ARC into FULL behaviour (fake 100), as it does just before standby. */
    void fullPlaceholder() {
        absolute = false;
        setIndex(100);
    }

    /** The amp reports its level (after power-up, or after a change). */
    void ampReports() {
        if (absolute) setIndex(ampLevel());
    }

    /** The user presses a volume key on the remote. */
    void userPress(int direction) {
        sendKey(direction);
    }

    private void setIndex(int v) {
        if (v == index) return;
        int prev = index;
        index = v;
        guard.onVolumeChanged(prev, v);
    }

    private void sendKey(int direction) {
        if (!arcPresent) return; // went to the speaker route, not the amp
        if (!absolute) {
            // FULL behaviour: only the TV's own index moves, by 1.
            after(50, () -> setIndex(Math.max(0, Math.min(100, index + direction))));
            return;
        }
        after(pressApplyMs, () -> {
            if (!ampPowered) return;
            if (direction < 0 && dropPresses > 0) {
                dropPresses--;
                return;
            }
            ampSteps = Math.max(0, Math.min(ampMaxSteps, ampSteps + direction));
            peakSteps = Math.max(peakSteps, ampSteps);
            if (direction < 0) pressesApplied++;
            if (coalesceReports) {
                if (reportPending) return;
                reportPending = true;
                after(reportLagMs, () -> {
                    reportPending = false;
                    ampReports();
                });
            } else {
                after(reportLagMs, this::ampReports); // reports lag; later ones carry the newest level
            }
        });
    }

    // --- VolumeGuard.Env --------------------------------------------------------------

    @Override public long now() { return now; }

    @Override public void post(Runnable r, long delayMs) { after(delayMs, r); }

    @Override public void cancel(Runnable r) { queue.removeIf(t -> t.r == r); }

    @Override public int current() { return index; }

    @Override public int max() { return 100; }

    @Override public VolumeGuard.Arc arc() {
        return arcPresent ? new VolumeGuard.Arc("arc|test", "ARC test", false, amp) : null;
    }

    @Override public boolean interactive() { return screenOn; }

    @Override public void pressDown() {
        pressesSent++;
        sendKey(-1);
    }

    @Override public void pressUp() {
        pressesUpSent++;
        sendKey(+1);
        return;
    }

    @Override public boolean muted() { return muted; }

    // --- collaborators ----------------------------------------------------------------

    /** In-memory {@link VolumeStore}. */
    static final class Store implements VolumeGuard.Store {
        int saved = -1;
        final Map<String, StepModel> models = new HashMap<>();
        boolean restoreOn = true;
        boolean raiseOn = true;
        int strikes;
        String paused;
        String lastTestResult, lastTestMessage, lastRoute;
        final Map<String, String> amps = new HashMap<>();

        @Override public int getSaved(int max) { return saved < 0 ? 20 : saved; }
        @Override public boolean hasSaved() { return saved >= 0; }
        @Override public void setSaved(int volume) { saved = volume; }
        @Override public StepModel loadModel(String key) {
            StepModel m = models.get(key);
            return m == null ? new StepModel()
                    : new StepModel(m.step, m.samples, m.weight, m.minUserDelta);
        }
        @Override public void saveModel(String key, StepModel m) {
            models.put(key, new StepModel(m.step, m.samples, m.weight, m.minUserDelta));
        }
        @Override public void resetModel(String key) { models.remove(key); }
        @Override public String lastAmp(String key) { return amps.get(key); }
        @Override public void setLastAmp(String key, String amp) { amps.put(key, amp); }
        @Override public boolean restoreEnabled() { return restoreOn; }
        @Override public boolean restoreAllowed() { return restoreOn && paused == null; }
        @Override public boolean raiseEnabled() { return raiseOn; }
        @Override public boolean addStrike(String reason) {
            if (++strikes >= VolumeStore.MAX_STRIKES) paused = reason;
            return paused != null;
        }
        @Override public void clearStrikes() { strikes = 0; }
        @Override public String pausedReason() { return paused; }
        @Override public void setLastTest(String result, String message) {
            lastTestResult = result;
            lastTestMessage = message;
        }
        @Override public void setLastRoute(String route) { lastRoute = route; }
    }

    /** Records what the on-screen display was asked to do. */
    static final class Display implements VolumeGuard.Display {
        final List<String> calls = new ArrayList<>();

        @Override public void show(int volume, int max) { calls.add("show " + volume); }
        @Override public void showRestoring(int target, int current, int max) {
            calls.add("restoring " + target + " at " + current);
        }

        /** Was "Restoring to {@code target}" ever on screen? */
        boolean showedRestoring(int target) {
            for (String c : calls) if (c.startsWith("restoring " + target + " at ")) return true;
            return false;
        }
        @Override public void hide() { calls.add("hide"); }
        @Override public void detach() { calls.add("detach"); }
    }

    /** Keeps every log line, with the level. */
    static final class Log implements VolumeGuard.Log {
        final List<String> lines = new ArrayList<>();

        @Override public void d(String msg) { lines.add("D " + msg); }
        @Override public void i(String msg) { lines.add("I " + msg); }
        @Override public void w(String msg) { lines.add("W " + msg); }

        boolean has(String fragment) {
            for (String l : lines) if (l.contains(fragment)) return true;
            return false;
        }

        int count(String fragment) {
            int n = 0;
            for (String l : lines) if (l.contains(fragment)) n++;
            return n;
        }

        @Override public String toString() { return String.join("\n", lines); }
    }
}
