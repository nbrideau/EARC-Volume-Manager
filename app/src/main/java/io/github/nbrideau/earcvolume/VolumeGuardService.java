package io.github.nbrideau.earcvolume;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.media.AudioDeviceCallback;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;

import androidx.core.content.ContextCompat;

/**
 * Keeps the HDMI ARC/eARC volume at the user's last chosen level.
 *
 * States:
 *  TRACKING  – screen on, route settled: user volume changes are learned and shown.
 *  ARMED     – screen off or ARC gone: changes are ignored (the TV/DAC are tearing down).
 *  RESTORING – after boot, wake or ARC (re)connect: any level above the saved one is
 *              pulled back down until it stays put. Never raises volume.
 *  TESTING   – the user asked for a test restore: one volume-down press, then check that
 *              the reported level followed ({@link #startTest}).
 *
 * Restores press volume-down in batches. After each batch settles, {@link StepModel#check}
 * confirms the level moved by about one amplifier step per press; anything else stops the
 * restore. Each restore also has a press budget and a batch cap. Two suspicious stops in a
 * row pause automatic restore until the user resumes it in the app ({@link VolumeStore}).
 *
 * Background: see docs/research/DESIGN.md and the TEST_PLAN results log. On the Hisense/PS100 setup
 * the DAC loses power in standby and reports 100 ~1 s after hotplug; the ARC route
 * flaps for ~5 s afterwards.
 */
public class VolumeGuardService extends Service {
    private static final String CHANNEL = "guard";

    private static final String ACTION_VOLUME_CHANGED = "android.media.VOLUME_CHANGED_ACTION";
    private static final String EXTRA_STREAM_TYPE = "android.media.EXTRA_VOLUME_STREAM_TYPE";
    private static final String EXTRA_VALUE = "android.media.EXTRA_VOLUME_STREAM_VALUE";
    private static final String EXTRA_PREV_VALUE = "android.media.EXTRA_PREV_VOLUME_STREAM_VALUE";

    /** Poll interval while restoring. */
    private static final long RESTORE_TICK_MS = 200;
    /** Level must stay at/below saved this long before we trust the route again. */
    private static final long RESTORE_STABLE_MS = 3000;
    /** Give up restoring after this long (e.g. DAC switched off). */
    private static final long RESTORE_MAX_MS = 60_000;
    /**
     * A single change bigger than this is a DAC reset, not a key press. Generous so that
     * coalesced reports while the user holds a key aren't mistaken for a reset.
     */
    private static final int JUMP_LIMIT = StepModel.RESET_JUMP;
    /** Batches per restore. A good one needs 1-3 (probe, bulk, correction). */
    private static final int MAX_BATCHES = 8;
    /** Amplifier resets (jumps back up) tolerated within one restore. */
    private static final int MAX_RESETS = 1;
    /**
     * Gap between volume-down presses. Each is a CEC <User Control Pressed>/<Release>;
     * the DAC applies every press but its <Report Audio Status> lags 2-3 presses behind.
     */
    private static final long STEP_INTERVAL_MS = 400;
    /**
     * Before re-checking after our presses, the reported level must have stopped changing
     * for this long. The PS100 queues rapid presses and its reports lag up to ~3 s, so a
     * fixed delay after the last press is not enough (TEST_PLAN, 4th wake test).
     */
    private static final long SETTLE_MS = 2500;

    /**
     * Right after wake the TV keeps ARC in FULL volume behaviour: getStreamVolume() reads a
     * fake 100 and a volume key only moves that local index by 1, never reaching the DAC.
     * About 0.3-1 s after the ARC device is (re)added, the TV switches to absolute volume
     * and pulls the DAC's real level (<Give Audio Status>). Only then are readings and
     * presses meaningful (TEST_PLAN, 5th wake test).
     */
    private static final long ARC_TRUST_DELAY_MS = 1500;
    /** A reading must be unchanged this long before we plan presses from it. */
    private static final long READING_STABLE_MS = 1000;
    /** After screen-on, wait this long for an ARC-added event before trusting readings anyway. */
    private static final long ARC_ADD_WAIT_MS = 8000;
    /**
     * A first service start this soon after boot counts as "launch on boot" and shows
     * "Restoring". Covers the ~5 min Hisense boot block (TEST_PLAN U7, U11) with margin.
     */
    private static final long BOOT_ANNOUNCE_WINDOW_MS = 10 * 60_000;
    /** A test restore that hasn't settled by now is reported as failed. */
    private static final long TEST_MAX_MS = 15_000;

    /** Set while the service is running. Main thread only. */
    static VolumeGuardService instance;

    enum State { TRACKING, ARMED, RESTORING, TESTING }

    private final Handler handler = new Handler(Looper.getMainLooper());
    private AudioManager audio;
    private PowerManager power;
    private VolumeStore store;
    private VolumeOsd osd;

    private State state = State.ARMED;
    private long restoreStartedAt;
    private long restoreDeadlineExtendedAt;
    private long stableSince;
    private long lastWriteAt;
    private long lastVolumeEventAt;
    private int lastSeenVolume = -1;
    private long lastSeenVolumeChangeAt;
    private int pendingSteps;
    private long lastArcAddedAt;
    private boolean awaitingArcAdd;
    /** The OSD is showing "Restoring"; replace it with the volume when the restore ends. */
    private boolean restoringShown;
    /** False until the first start command of this process. */
    private boolean started;
    /**
     * The current restore came from a repeat service start (app opened, accessibility bound):
     * if it presses nothing, its state changes are debug, since a no-op there is routine.
     */
    private boolean quietRestore;

    /** Step calibration for the amplifier link {@link #modelKey}. */
    private StepModel model = new StepModel();
    private String modelKey;
    /** Reading when the current batch was planned, and presses sent in it so far. */
    private int batchBefore;
    private int batchPresses;
    /** Per restore: presses sent, batches planned, amplifier resets seen. */
    private int restorePresses;
    private int batches;
    private int resets;
    /** Logged once per restore that only observes (restore paused or off). */
    private boolean observeLogged;
    /** Test restore: reading before the press, when it started, who to tell. */
    private int testBefore;
    private long testStartedAt;
    private Runnable testListener;

    /**
     * Boot timing (ROADMAP B2): when the first start was requested in this process, how long
     * the request call took, and when onCreate began and ended. Logged once by the first
     * onStartCommand, to tell a system delay (request to onCreate) from our own slow setup.
     */
    private static long requestAt, requestMs = -1;
    private long createAt, createMs;

    static void start(Context context) {
        long t = SystemClock.elapsedRealtime();
        ContextCompat.startForegroundService(context, new Intent(context, VolumeGuardService.class));
        if (requestAt == 0) {
            requestAt = t;
            requestMs = SystemClock.elapsedRealtime() - t;
        }
    }

    @Override
    public void onCreate() {
        createAt = SystemClock.elapsedRealtime();
        super.onCreate();
        audio = getSystemService(AudioManager.class);
        power = getSystemService(PowerManager.class);
        store = new VolumeStore(this);
        osd = new VolumeOsd(this);
        instance = this;

        IntentFilter f = new IntentFilter();
        f.addAction(ACTION_VOLUME_CHANGED);
        f.addAction(Intent.ACTION_SCREEN_ON);
        f.addAction(Intent.ACTION_SCREEN_OFF);
        // Protected system broadcasts; only the system can send them.
        ContextCompat.registerReceiver(this, receiver, f, ContextCompat.RECEIVER_EXPORTED);
        audio.registerAudioDeviceCallback(deviceCallback, handler);
        createMs = SystemClock.elapsedRealtime() - createAt;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        long t0 = SystemClock.elapsedRealtime();
        startForegroundCompat();
        long t1 = SystemClock.elapsedRealtime();
        AudioDeviceInfo arc = ArcRoute.current(audio);
        if (arc != null) useModelFor(arc);
        if (!started) logStartTiming(t0, t1, SystemClock.elapsedRealtime());
        // The route is logged when it changes (useModelFor), not on every start. Later starts
        // in the same process (app opened, accessibility bound) are debug: any restore they
        // trigger logs its own state change.
        String msg = "service start; saved=" + saved() + " current=" + current()
                + " screen " + (power.isInteractive() ? "on" : "off") + (arc == null ? " no ARC" : "")
                + (!store.restoreEnabled() ? " restore OFF (display only)"
                : store.pausedReason() != null ? " restore PAUSED: " + store.pausedReason() : "");
        if (started) EventLog.d(msg); else EventLog.i(msg);
        // Say "Restoring" only for the start that follows a boot (BootReceiver, accessibility
        // bind, or a manual launch while the Hisense boot block held us off). Opening the app
        // later still runs a silent restore.
        boolean boot = !started && SystemClock.elapsedRealtime() < BOOT_ANNOUNCE_WINDOW_MS;
        boolean repeat = started;
        started = true;
        if (power.isInteractive()) startRestore("service start", boot, repeat);
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        EventLog.w("service destroyed");
        if (instance == this) instance = null;
        unregisterReceiver(receiver);
        audio.unregisterAudioDeviceCallback(deviceCallback);
        handler.removeCallbacksAndMessages(null);
        osd.hide();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    // --- events -----------------------------------------------------------------------

    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            String action = intent.getAction();
            if (Intent.ACTION_SCREEN_OFF.equals(action)) {
                EventLog.i("screen off; current=" + current());
                setState(State.ARMED, "screen off");
                osd.hide();
                restoringShown = false;
            } else if (Intent.ACTION_SCREEN_ON.equals(action)) {
                EventLog.i("screen on; current=" + current());
                awaitingArcAdd = true;
                startRestore("screen on", true);
            } else if (ACTION_VOLUME_CHANGED.equals(action)
                    && intent.getIntExtra(EXTRA_STREAM_TYPE, -1) == AudioManager.STREAM_MUSIC) {
                onVolumeChanged(intent.getIntExtra(EXTRA_PREV_VALUE, -1),
                        intent.getIntExtra(EXTRA_VALUE, -1));
            }
        }
    };

    private final AudioDeviceCallback deviceCallback = new AudioDeviceCallback() {
        @Override
        public void onAudioDevicesAdded(AudioDeviceInfo[] added) {
            AudioDeviceInfo arc = ArcRoute.find(added);
            if (arc == null) return;
            EventLog.d("ARC added: " + ArcRoute.describe(arc) + "; current=" + current()
                    + " interactive=" + power.isInteractive());
            useModelFor(arc);
            lastArcAddedAt = SystemClock.elapsedRealtime();
            awaitingArcAdd = false;
            if (power.isInteractive()) startRestore("ARC added", false);
        }

        @Override
        public void onAudioDevicesRemoved(AudioDeviceInfo[] removed) {
            if (ArcRoute.find(removed) == null) return;
            EventLog.d("ARC removed; state=" + state);
            // Route flaps during reconnect; only arm if we were tracking.
            if (state == State.TRACKING || state == State.TESTING) setState(State.ARMED, "ARC removed");
        }
    };

    private void onVolumeChanged(int prev, int now) {
        lastVolumeEventAt = SystemClock.elapsedRealtime();
        if (now < 0 || !routeIsArc()) return;
        switch (state) {
            case RESTORING:
                EventLog.d("report " + prev + "->" + now + " while restoring");
                restoreTick(); // react immediately instead of waiting for the next poll
                break;
            case ARMED:
            case TESTING:
                EventLog.d("ignored change " + prev + "->" + now + " while " + state);
                break;
            case TRACKING:
                if (prev >= 0 && now - prev > JUMP_LIMIT && now > saved()) {
                    EventLog.w("jump " + prev + "->" + now + " looks like a DAC reset");
                    startRestore("jump", false);
                    return;
                }
                if (now != saved()) {
                    store.setSaved(now);
                    EventLog.i("learned volume " + now);
                }
                // The user's own presses give a reference step for checking our restores.
                AudioDeviceInfo arc = ArcRoute.current(audio);
                if (prev >= 0 && arc != null) {
                    useModelFor(arc);
                    if (model.learnUser(now - prev)) {
                        store.saveModel(modelKey, model);
                        EventLog.i("smallest user step now " + model.minUserDelta);
                    }
                }
                osd.show(now, max());
                break;
        }
    }

    /** The accessibility overlay window went away with its service. */
    void onOverlayHostLost() {
        osd.hide();
    }

    // --- restore loop -------------------------------------------------------------------

    private void startRestore(String why, boolean announce) {
        startRestore(why, announce, false);
    }

    private void startRestore(String why, boolean announce, boolean quiet) {
        // While paused or switched off, the loop still runs (to wait out the wake-up readings
        // before tracking, so a fake 100 isn't learned) but never presses, so don't claim to
        // be restoring.
        if (announce && store.restoreAllowed()) showRestoring();
        if (state == State.RESTORING) {
            // Screen-on, ARC-added (repeats on every ~100 ms route drop) and jump triggers
            // overlap. Restarting would discard the count of presses still in flight and
            // recompute from a stale index, overshooting (TEST_PLAN, 3rd wake test).
            restoreDeadlineExtendedAt = SystemClock.elapsedRealtime();
            EventLog.d("already restoring; ignoring trigger: " + why);
            return;
        }
        restoreStartedAt = SystemClock.elapsedRealtime();
        restoreDeadlineExtendedAt = restoreStartedAt;
        stableSince = 0;
        observeLogged = false;
        pendingSteps = 0;
        batchPresses = 0;
        restorePresses = 0;
        batches = 0;
        resets = 0;
        quietRestore = quiet;
        setState(State.RESTORING, why, quiet);
        handler.removeCallbacks(restoreLoop);
        handler.post(restoreLoop);
    }

    private final Runnable restoreLoop = new Runnable() {
        @Override
        public void run() {
            if (state != State.RESTORING) return;
            restoreTick();
            if (state == State.RESTORING) handler.postDelayed(this, RESTORE_TICK_MS);
        }
    };

    private void restoreTick() {
        long now = SystemClock.elapsedRealtime();
        if (now - restoreDeadlineExtendedAt > RESTORE_MAX_MS) {
            // Normal if the amplifier is off. Suspicious only if we pressed without settling.
            stopRestore("timeout after " + restorePresses + " press(es)", restorePresses > 0);
            return;
        }
        // Track when the reading last moved, on every tick, so the stability checks below
        // see changes that happen while other gates are closed.
        int current = audio.getStreamVolume(AudioManager.STREAM_MUSIC);
        if (current != lastSeenVolume) {
            lastSeenVolume = current;
            lastSeenVolumeChangeAt = now;
        }
        AudioDeviceInfo arc = ArcRoute.current(audio);
        if (arc == null) {
            // The ARC route drops for ~100 ms during reconnect. Pause, but keep the
            // remaining presses: a volume key on the speaker route would not reach the DAC.
            stableSince = 0;
            return;
        }
        if (!readingsTrusted(now)) {
            // Don't read or press yet: the index may be the FULL-volume placeholder.
            stableSince = 0;
            return;
        }
        // Only ever lower, by relative CEC key presses. Do NOT use setStreamVolume: the TV
        // sends it as <Set Audio Volume Level>, which the SMSL PS100 ACKs but ignores,
        // leaving the TV's index out of sync with the real DAC level (TEST_PLAN, U4b).
        if (pendingSteps > 0) {
            if (now - lastWriteAt < STEP_INTERVAL_MS) return;
            lastWriteAt = now;
            pendingSteps--;
            batchPresses++;
            restorePresses++;
            EventLog.d("press down at " + current + "; " + pendingSteps + " left");
            audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, 0);
            stableSince = 0;
            return;
        }
        // A reading that just changed may be the FULL-volume placeholder the TV sets a moment
        // before SCREEN_OFF arrives (standby race, TEST_PLAN 6th test). Wait until it holds.
        if (now - lastSeenVolumeChangeAt < READING_STABLE_MS) return;
        // After our own presses, the index is only trustworthy once the DAC's lagging
        // reports have stopped moving. Before the first press the reading (e.g. 100) is accurate.
        boolean pressedThisRestore = lastWriteAt > restoreStartedAt;
        if (pressedThisRestore
                && now - Math.max(lastWriteAt, Math.max(lastVolumeEventAt, lastSeenVolumeChangeAt)) < SETTLE_MS) {
            return;
        }

        if (batchPresses > 0 && !checkBatch(current)) return;

        int target = saved();
        if (current > target && !store.restoreAllowed()) {
            if (!observeLogged) {
                observeLogged = true;
                EventLog.i("restore " + (store.restoreEnabled() ? "paused" : "off")
                        + ": leaving " + current + " (saved " + target + ")");
            }
        } else if (current > target) {
            useModelFor(arc);
            if (++batches > MAX_BATCHES) {
                stopRestore("still above target after " + MAX_BATCHES + " batches", true);
                return;
            }
            int left = model.budget(max(), resets) - restorePresses;
            if (left <= 0) {
                stopRestore("press budget used up (" + restorePresses + ")", true);
                return;
            }
            // Up to the target on the current estimate, never past it; a correction batch
            // follows if it lands a step above. Unknown amp: one probe press.
            pendingSteps = Math.min(model.plan(current, target), left);
            batchBefore = current;
            batchPresses = 0;
            EventLog.i("restoring " + current + " -> " + target + ": " + pendingSteps
                    + " step(s) down (" + model + ")");
            stableSince = 0;
            return;
        }
        if (stableSince == 0) {
            stableSince = now;
        } else if (now - stableSince >= RESTORE_STABLE_MS) {
            if (current <= target) store.clearStrikes(); // not when we only observed above it
            setState(State.TRACKING, "restore settled at " + current, quietRestore && restorePresses == 0);
            endRestoringDisplay();
        }
    }

    /**
     * Judges the batch that just settled at {@code current}. Learns from a good one. Returns
     * false if the restore was stopped.
     */
    private boolean checkBatch(int current) {
        int presses = batchPresses;
        batchPresses = 0;
        StepModel.Result r = model.check(batchBefore, current, presses);
        EventLog.i("batch: " + presses + " press(es) moved " + batchBefore + " -> " + current + ": " + r);
        switch (r) {
            case OK:
                model.learn(batchBefore - current, presses);
                store.saveModel(modelKey, model);
                return true;
            case AT_FLOOR:
            case TOO_LARGE:
                return true; // re-plan from the new reading, don't learn
            case RESET:
                if (++resets > MAX_RESETS) {
                    stopRestore("amplifier reset more than " + MAX_RESETS + " time(s)", false);
                    return false;
                }
                return true;
            case ROSE:
                stopRestore("level rose during restore; someone else is adjusting", false);
                return false;
            default: // NO_EFFECT, TOO_SMALL
                stopRestore("presses didn't move the level as expected (" + r
                        + "); the TV may not report the amplifier's real volume", r.suspicious());
                return false;
        }
    }

    /**
     * Ends a restore early. {@code suspicious} stops count towards pausing automatic restore:
     * never keep pressing blindly on a setup that doesn't behave like the ones we tested.
     */
    private void stopRestore(String why, boolean suspicious) {
        pendingSteps = 0;
        batchPresses = 0;
        EventLog.w("restore stopped: " + why);
        if (suspicious && store.addStrike(why)) {
            EventLog.w("automatic restore PAUSED after " + VolumeStore.MAX_STRIKES
                    + " suspicious stops in a row; resume it in the app");
        }
        setState(routeIsArc() ? State.TRACKING : State.ARMED, "restore stopped");
        endRestoringDisplay();
    }

    /** Switches calibration to the given amplifier link, loading it if it changed. */
    private void useModelFor(AudioDeviceInfo arc) {
        String key = ArcRoute.key(arc);
        if (key.equals(modelKey)) return;
        modelKey = key;
        model = store.loadModel(key);
        String route = ArcRoute.describe(arc);
        store.setLastRoute(route);
        EventLog.i("route " + route + (ArcRoute.isEarc(arc) ? " (eARC: untested)" : "")
                + "; " + model);
    }

    private void showRestoring() {
        if (restoringShown) return;
        restoringShown = true;
        osd.showRestoring(saved(), max());
    }

    /** Take "Restoring" down: its disappearing is the signal that the restore is done. */
    private void endRestoringDisplay() {
        if (!restoringShown) return;
        restoringShown = false;
        osd.hide();
    }

    // --- test restore -------------------------------------------------------------------

    /**
     * Sends one volume-down press and checks that the reported level follows, like one restore
     * batch. Doubles as the compatibility check: on a full-volume TV the reading won't move.
     * The saved level is left alone (we never raise the volume, so the user presses volume-up
     * to undo). Returns null if the test started, else why it can't run now. {@code listener}
     * runs on the main thread when the result is in {@link VolumeStore#lastTest}.
     */
    String startTest(Runnable listener) {
        if (state == State.TESTING) return "A test is already running.";
        if (state != State.TRACKING) return "Busy restoring the volume. Try again in a few seconds.";
        if (!power.isInteractive()) return "The screen is off.";
        AudioDeviceInfo arc = ArcRoute.current(audio);
        if (arc == null) return "Audio isn't going to an HDMI ARC/eARC device.";
        long now = SystemClock.elapsedRealtime();
        if (!readingsTrusted(now) || now - lastSeenVolumeChangeAt < READING_STABLE_MS
                || now - lastVolumeEventAt < SETTLE_MS) {
            return "The volume is still changing. Try again in a few seconds.";
        }
        int before = current();
        if (before <= 0) return "The volume is at 0. Turn it up a little first.";
        useModelFor(arc);
        testBefore = before;
        testStartedAt = now;
        testListener = listener;
        lastSeenVolume = before;
        lastSeenVolumeChangeAt = now;
        setState(State.TESTING, "test restore from " + before);
        lastWriteAt = now;
        audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, 0);
        handler.postDelayed(testLoop, RESTORE_TICK_MS);
        return null;
    }

    boolean testing() {
        return state == State.TESTING;
    }

    /** Drops the cached calibration so the next restore or test re-reads it from the store. */
    void reloadModel() {
        modelKey = null;
        model = new StepModel();
    }

    /** Stops telling an activity that has gone away. */
    void clearTestListener(Runnable listener) {
        if (testListener == listener) testListener = null;
    }

    private final Runnable testLoop = new Runnable() {
        @Override
        public void run() {
            long now = SystemClock.elapsedRealtime();
            if (state != State.TESTING) {
                finishTest(null, "Interrupted (" + state + "). Run it again with the screen on.");
                return;
            }
            int cur = current();
            if (cur != lastSeenVolume) {
                lastSeenVolume = cur;
                lastSeenVolumeChangeAt = now;
            }
            boolean settled = now - Math.max(lastWriteAt,
                    Math.max(lastVolumeEventAt, lastSeenVolumeChangeAt)) >= SETTLE_MS;
            if (!settled && now - testStartedAt < TEST_MAX_MS) {
                handler.postDelayed(this, RESTORE_TICK_MS);
                return;
            }
            StepModel.Result r = model.check(testBefore, cur, 1);
            EventLog.i("test: 1 press moved " + testBefore + " -> " + cur + ": " + r);
            if (r == StepModel.Result.OK) {
                model.learn(testBefore - cur, 1);
                store.saveModel(modelKey, model);
            }
            setState(State.TRACKING, "test done");
            osd.show(cur, max());
            finishTest(r, describeTest(r, testBefore, cur));
        }
    };

    private void finishTest(StepModel.Result r, String message) {
        handler.removeCallbacks(testLoop);
        if (r == null) EventLog.w("test: " + message);
        store.setLastTest(r == null ? "INTERRUPTED" : r.name(), message);
        Runnable l = testListener;
        testListener = null;
        if (l != null) l.run();
    }

    private String describeTest(StepModel.Result r, int before, int after) {
        String moved = "1 press: " + before + " -> " + after + ". ";
        switch (r) {
            case OK:
                if (before - after == 1) {
                    return moved + "Probably works, but check your amplifier's own display went"
                            + " down one step. A change of 1 is normal for an amp with 100 steps,"
                            + " and also what a TV that doesn't report the amp's level does.";
                }
                return moved + "Works: the TV reports your amplifier's real volume, so restores"
                        + " can bring it back down. Press volume-up to undo.";
            case AT_FLOOR:
                return moved + "Reached 0, so the step couldn't be measured. Turn the volume up"
                        + " and test again.";
            case NO_EFFECT:
                return moved + "Doesn't work: the reported level didn't move. Either the press"
                        + " didn't reach the amplifier, or this TV doesn't report the amplifier's"
                        + " volume. Automatic restore can't work safely here.";
            case TOO_SMALL:
                return moved + "Suspicious: it moved less than your own key presses do. This TV"
                        + " may not report the amplifier's real volume.";
            case TOO_LARGE:
                return moved + "It moved more than expected. Make sure nobody else pressed a"
                        + " volume key, then test again.";
            default: // ROSE, RESET
                return moved + "The level went up during the test (the amplifier reset, or"
                        + " someone pressed volume-up). Test again.";
        }
    }

    /** {@code adb shell dumpsys activity service io.github.nbrideau.earcvolume/.VolumeGuardService [events]} */
    @Override
    protected void dump(java.io.FileDescriptor fd, java.io.PrintWriter out, String[] args) {
        out.println(Diagnostics.report(this));
        out.println("State: " + state);
        boolean all = args != null && args.length > 0 && "events".equals(args[0]);
        out.println(all ? "--- event log ---" : "--- last 50 events (add 'events' for all) ---");
        for (String line : EventLog.tail(all ? Integer.MAX_VALUE : 50)) out.println(line);
    }

    // --- helpers ------------------------------------------------------------------------

    private boolean readingsTrusted(long now) {
        if (awaitingArcAdd && now - restoreStartedAt < ARC_ADD_WAIT_MS) return false;
        return now - lastArcAddedAt >= ARC_TRUST_DELAY_MS;
    }

    private void setState(State next, String why) {
        setState(next, why, false);
    }

    /** {@code quiet}: log the change as debug (kept in the file, left out of reports). */
    private void setState(State next, String why, boolean quiet) {
        if (next != state) {
            String msg = state + " -> " + next + " (" + why + ")";
            if (quiet) EventLog.d(msg); else EventLog.i(msg);
        }
        state = next;
        if (next != State.RESTORING) handler.removeCallbacks(restoreLoop);
    }

    private int saved() {
        return store.getSaved(max());
    }

    private int current() {
        return audio.getStreamVolume(AudioManager.STREAM_MUSIC);
    }

    private int max() {
        return audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
    }

    private boolean routeIsArc() {
        return ArcRoute.current(audio) != null;
    }

    /** One line per process; see {@link #requestAt}. All times in ms. */
    private void logStartTiming(long cmdAt, long fgDone, long routeDone) {
        String request = requestAt == 0 ? "request by the system (no start() in this process)"
                : "request call " + requestMs + ", request -> onCreate " + (createAt - requestAt);
        EventLog.i("start timing ms: " + request + ", onCreate " + createMs
                + ", onCreate -> onStartCommand " + (cmdAt - createAt - createMs)
                + ", startForeground " + (fgDone - cmdAt) + ", route " + (routeDone - fgDone));
        long heldS = requestAt == 0 ? 0 : (createAt - requestAt) / 1000;
        if (heldS >= HELD_BACK_WARN_S) {
            EventLog.w("service start held back " + heldS + " s by the system"
                    + " (on Hisense: persist.vt.batch_start, see docs/vendors/hisense.md)");
        }
    }

    /** A start request this slow to reach onCreate was queued by a vendor boot throttle. */
    private static final long HELD_BACK_WARN_S = 5;

    private void startForegroundCompat() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(
                CHANNEL, getString(R.string.channel_guard), NotificationManager.IMPORTANCE_MIN));
        Notification n = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_meter)
                .setContentTitle(getString(R.string.app_name))
                .setContentText(getString(R.string.guard_running))
                .setOngoing(true)
                .build();
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(1, n);
        }
    }
}
