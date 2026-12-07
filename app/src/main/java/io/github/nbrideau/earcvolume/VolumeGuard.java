package io.github.nbrideau.earcvolume;


/**
    Keeps the HDMI ARC/eARC volume at the user's last chosen level. Plain Java: the clock,
    scheduler, audio, storage, display and log come in through {@link Env}, {@link Store},
    {@link Display} and {@link Log}, so the timing logic runs in unit tests against a simulated
    TV and amplifier ({@code VolumeGuardTest}). {@link VolumeGuardService} wires it to Android.
 
    States:
    TRACKING  – screen on, route settled: user volume changes are learned and shown.
    ARMED     – screen off or ARC gone: changes are ignored (the TV/DAC are tearing down).
    RESTORING – after boot, wake or ARC (re)connect: the level is brought back to the saved
                 one until it stays put. Down from above; up from below, never past it.
    TESTING   – the user asked for a test restore: one volume-down press, a check that the
                 reported level followed, then one volume-up press to undo it ({@link #startTest}).
 
    Restores press in batches. After each batch settles, {@link StepModel#check} (or
    {@link StepModel#checkUp}) confirms the level moved by about one amplifier step per press;
    anything else stops the restore. Raising is more careful than lowering: a 1-press probe
    first, bulk batches a step short, only before anything was lowered in the same restore,
    and never while muted. Each restore also has a press budget and a batch cap. Two suspicious stops in a
    row pause automatic restore until the user resumes it in the app ({@link VolumeStore}).
 
    Background: see docs/research/DESIGN.md and the TEST_PLAN results log. On the Hisense/PS100
    setup the DAC loses power in standby and reports 100 ~1 s after hotplug; the ARC route
    flaps for ~5 s afterwards.
 
    All methods run on one thread (the main thread on Android).

    Review/Audit log:

    Dec 5 2026 nbrideau
    
    Notes:
    Wow 
*/
final class VolumeGuard {

    /** The Android side: time, scheduling, the music stream and the ARC route. */
    interface Env {
        /** Monotonic time in ms (elapsedRealtime: since boot). */
        long now();
        void post(Runnable r, long delayMs);
        void cancel(Runnable r);
        int current();
        int max();
        /** The ARC/eARC output in use, or null if audio isn't going to one. */
        Arc arc();
        boolean interactive();
        /** One relative volume-down press on the music stream (a CEC key press on ARC). */
        void pressDown();
        /** One relative volume-up press on the music stream (a CEC key press on ARC). */
        void pressUp();
        /** The music stream is muted: a volume-up press would unmute it. */
        boolean muted();
    }

    /** Persistent state; {@link VolumeStore} on Android. */
    interface Store {
        int getSaved(int max);
        /** False until a level has been saved (fresh install). */
        boolean hasSaved();
        void setSaved(int volume);
        StepModel loadModel(String key);
        void saveModel(String key, StepModel m);
        /** Forgets the step calibration for a link, so it's measured again. */
        void resetModel(String key);
        /** The amplifier last seen on a link ({@link Arc#amp}), or null. */
        String lastAmp(String key);
        void setLastAmp(String key, String amp);
        boolean restoreEnabled();
        boolean restoreAllowed();
        /** The user allows volume-up presses (restores from below, the test's undo). */
        boolean raiseEnabled();
        boolean addStrike(String reason);
        void clearStrikes();
        String pausedReason();
        void setLastTest(String result, String message);
        void setLastRoute(String route);
    }

    /** The on-screen volume; {@link VolumeOsd} on Android. */
    interface Display {
        void show(int volume, int max);
        /** "Restoring to {@code target}", with the bar at {@code current}; called again as it moves. */
        void showRestoring(int target, int current, int max);
        void hide();
        /** Hides it and lets go of its window (the window's owner is going away). */
        void detach();
    }

    /** The event log; {@link EventLog} on Android. */
    interface Log {
        void d(String msg);
        void i(String msg);
        void w(String msg);
    }

    /** An ARC/eARC output, without the Android type ({@link ArcRoute#arc}). */
    static final class Arc {
        /** The link: TV port and type. The step model is stored under it. */
        final String key;
        final String description;
        final boolean earc;
        /**
         * The amplifier on the link, from what it reports about itself ({@link ArcRoute#amp}),
         * or null while it hasn't reported yet. Two amps that report the same audio formats
         * look the same.
         */
        final String amp;

        Arc(String key, String description, boolean earc) {
            this(key, description, earc, null);
        }

        Arc(String key, String description, boolean earc, String amp) {
            this.key = key;
            this.description = description;
            this.earc = earc;
            this.amp = amp;
        }
    }

    enum State { TRACKING, ARMED, RESTORING, TESTING }

    /** Poll interval while restoring. */
    static final long RESTORE_TICK_MS = 200;
    /**
     * Armed with the screen on: how often to check whether media went back to ARC. Switching
     * the output back (U12: {@code cmd hdmi_control setarc on}) can leave the ARC device
     * connected throughout, so no device-added callback says so.
     */
    static final long ROUTE_POLL_MS = 2000;
    /** Level must stay put (nothing left to press) this long before we trust the route again. */
    static final long RESTORE_STABLE_MS = 3000;
    /** Give up restoring after this long (e.g. DAC switched off). */
    static final long RESTORE_MAX_MS = 60_000;
    /**
     * A single change bigger than this is a DAC reset, not a key press. Generous so that
     * coalesced reports while the user holds a key aren't mistaken for a reset.
     */
    static final int JUMP_LIMIT = StepModel.RESET_JUMP;
    /** Batches per restore. A good one needs 1-3 (probe, bulk, correction). */
    static final int MAX_BATCHES = 8;
    /** Amplifier resets (jumps back up) tolerated within one restore. */
    static final int MAX_RESETS = 1;
    /**
     * Gap between volume presses. Each is a CEC <User Control Pressed>/<Release>;
     * the DAC applies every press but its <Report Audio Status> lags 2-3 presses behind.
     */
    static final long STEP_INTERVAL_MS = 400;
    /**
     * Before re-checking after our presses, the reported level must have stopped changing
     * for this long. The PS100 queues rapid presses and its reports lag up to ~3 s, so a
     * fixed delay after the last press is not enough (TEST_PLAN, 4th wake test).
     */
    static final long SETTLE_MS = 2500;
    /**
     * Right after wake the TV keeps ARC in FULL volume behaviour: the stream reads a fake 100
     * and a volume key only moves that local index by 1, never reaching the DAC. About
     * 0.3-1 s after the ARC device is (re)added, the TV switches to absolute volume and pulls
     * the DAC's real level (<Give Audio Status>). Only then are readings and presses
     * meaningful (TEST_PLAN, 5th wake test).
     */
    static final long ARC_TRUST_DELAY_MS = 1500;
    /** A reading must be unchanged this long before we plan presses from it. */
    static final long READING_STABLE_MS = 1000;
    /** After screen-on, wait this long for an ARC-added event before trusting readings anyway. */
    static final long ARC_ADD_WAIT_MS = 8000;
    /**
     * A first start this soon after boot counts as "launch on boot" and shows "Restoring".
     * Covers the ~5 min Hisense boot block (TEST_PLAN U7, U11) with margin.
     */
    static final long BOOT_ANNOUNCE_WINDOW_MS = 10 * 60_000;
    /** A test restore that hasn't settled by now is reported as failed. */
    static final long TEST_MAX_MS = 15_000;

    private final Env env;
    private final Store store;
    private final Display osd;
    private final Log log;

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
    /** False until the first {@link #onStart}. */
    private boolean started;
    /**
     * The current restore came from a repeat start (app opened, accessibility bound): if it
     * presses nothing, its state changes are debug, since a no-op there is routine.
     */
    private boolean quietRestore;

    /** Step calibration for the amplifier link {@link #modelKey}. */
    private StepModel model = new StepModel();
    private String modelKey;
    /** Reading when the current batch was planned, presses sent in it so far, and its direction. */
    private int batchBefore;
    private int batchPresses;
    private boolean batchUp;
    /**
     * Per restore: something was pressed down, so no raising from here on. A down batch lands
     * at or above the target by design; below it means someone else changed the level.
     */
    private boolean lowered;
    /** Per restore: up batches planned (the first is a 1-press probe), and "muted" logged. */
    private int upBatches;
    private boolean mutedLogged;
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
    /** Test restore: the result, waiting for the undo press to settle; null before that. */
    private StepModel.Result testResult;
    private int testAfter;

    VolumeGuard(Env env, Store store, Display osd, Log log) {
        this.env = env;
        this.store = store;
        this.osd = osd;
        this.log = log;
    }

    State state() {
        return state;
    }

    // --- events -----------------------------------------------------------------------

    /**
     * A start request from {@code source}: boot, the accessibility service binding, the app
     * being opened, or the system restarting the service. Restores if the screen is on.
     */
    void onStart(String source) {
        Arc arc = env.arc();
        if (arc != null) useModelFor(arc);
        // The route is logged when it changes (useModelFor), not on every start. Later starts
        // (app opened, accessibility bound) are debug: any restore they trigger logs its own
        // state change.
        String msg = "start (" + source + "); saved=" + saved() + " current=" + env.current()
                + " screen " + (env.interactive() ? "on" : "off") + (arc == null ? " no ARC" : "")
                + (!store.restoreEnabled() ? " restore OFF (display only)"
                : store.pausedReason() != null ? " restore PAUSED: " + store.pausedReason() : "");
        if (started) log.d(msg); else log.i(msg);
        // Say "Restoring" only for the start that follows a boot (BootReceiver, accessibility
        // bind, or a manual launch while the Hisense boot block held us off). Opening the app
        // later still runs a silent restore.
        // Fresh install: there's no level of the user's to go back to, so the current one is
        // it. Restoring to the default instead lowered the volume the first time the app was
        // opened, before the user had chosen anything (B5).
        if (!store.hasSaved() && arc != null && env.interactive() && env.current() >= 0) {
            store.setSaved(env.current());
            log.i("no saved level yet: keeping " + env.current());
        }
        boolean boot = !started && env.now() < BOOT_ANNOUNCE_WINDOW_MS;
        boolean repeat = started;
        started = true;
        if (env.interactive()) startRestore("start: " + source, boot, repeat);
    }

    void onScreenOff() {
        log.i("screen off; current=" + env.current());
        setState(State.ARMED, "screen off");
        osd.hide();
        restoringShown = false;
    }

    void onScreenOn() {
        log.i("screen on; current=" + env.current());
        awaitingArcAdd = true;
        startRestore("screen on", true);
    }

    void onArcAdded(Arc arc) {
        log.d("ARC added: " + arc.description + "; current=" + env.current()
                + " interactive=" + env.interactive());
        useModelFor(arc);
        lastArcAddedAt = env.now();
        awaitingArcAdd = false;
        if (env.interactive()) startRestore("ARC added", false);
    }

    void onArcRemoved() {
        log.d("ARC removed; state=" + state);
        // Route flaps during reconnect; only arm if we were tracking.
        if (state == State.TRACKING || state == State.TESTING) setState(State.ARMED, "ARC removed");
    }

    /** {@code VOLUME_CHANGED_ACTION} for the music stream. */
    void onVolumeChanged(int prev, int now) {
        lastVolumeEventAt = env.now();
        if (now < 0 || env.arc() == null) return;
        switch (state) {
            case RESTORING:
                log.d("report " + prev + "->" + now + " while restoring");
                restoreTick(); // react immediately instead of waiting for the next poll
                break;
            case ARMED:
            case TESTING:
                log.d("ignored change " + prev + "->" + now + " while " + state);
                break;
            case TRACKING:
                if (prev >= 0 && now - prev > JUMP_LIMIT && now > saved()) {
                    log.w("jump " + prev + "->" + now + " looks like a DAC reset");
                    startRestore("jump", false);
                    return;
                }
                if (now != saved()) {
                    store.setSaved(now);
                    log.i("learned volume " + now);
                }
                // The user's own presses give a reference step for checking our restores.
                Arc arc = env.arc();
                if (prev >= 0 && arc != null) {
                    useModelFor(arc);
                    if (model.learnUser(now - prev)) {
                        store.saveModel(modelKey, model);
                        log.i("smallest user step now " + model.minUserDelta);
                    }
                }
                osd.show(now, env.max());
                break;
        }
    }

    /**
     * The system's own volume pop-up has just opened ({@link VolumeKeyService} sees it). The
     * volume has already changed, but {@code VOLUME_CHANGED_ACTION} gets to us ~450 ms later
     * (Android 14 holds broadcasts for normal processes), so show ours now. Display only:
     * learning, jump checks and restores still wait for the broadcast, which shows the same
     * value again. Fires once per burst of presses, when the system pop-up opens.
     */
    void onSystemVolumeUi() {
        if (state != State.TRACKING || env.arc() == null) return;
        int now = env.current();
        // A jump this big is a DAC reset, not a key press: the broadcast decides what to do.
        if (now < 0 || now - saved() > JUMP_LIMIT) return;
        osd.show(now, env.max());
        return;
    }

    /** The accessibility overlay window went away with its service. */
    void onOverlayHostLost() {
        osd.detach();
    }

    /** The host is going away: stop all callbacks. */
    void stop() {
        env.cancel(restoreLoop);
        env.cancel(testLoop);
        env.cancel(routeWatch);
        osd.detach();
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
            restoreDeadlineExtendedAt = env.now();
            log.d("already restoring; ignoring trigger: " + why);
            return;
        }
        restoreStartedAt = env.now();
        restoreDeadlineExtendedAt = restoreStartedAt;
        stableSince = 0;
        observeLogged = false;
        pendingSteps = 0;
        batchPresses = 0;
        restorePresses = 0;
        batches = 0;
        resets = 0;
        lowered = false;
        upBatches = 0;
        mutedLogged = false;
        quietRestore = quiet;
        setState(State.RESTORING, why, quiet);
        env.cancel(restoreLoop);
        env.post(restoreLoop, 0);
    }

    private final Runnable restoreLoop = new Runnable() {
        @Override
        public void run() {
            if (state != State.RESTORING) return;
            restoreTick();
            if (state == State.RESTORING) env.post(this, RESTORE_TICK_MS);
        }
    };

    private void restoreTick() {
        long now = env.now();
        if (now - restoreDeadlineExtendedAt > RESTORE_MAX_MS) {
            // Normal if the amplifier is off. Suspicious only if we pressed without settling.
            stopRestore("timeout after " + restorePresses + " press(es)", restorePresses > 0);
            return;
        }
        // Track when the reading last moved, on every tick, so the stability checks below
        // see changes that happen while other gates are closed.
        int current = env.current();
        if (current != lastSeenVolume) {
            lastSeenVolume = current;
            lastSeenVolumeChangeAt = now;
            // The bar follows the level on its way to the target; the text stays put.
            if (restoringShown) osd.showRestoring(saved(), current, env.max());
        }
        Arc arc = env.arc();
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
        // Relative CEC key presses only. Do NOT use setStreamVolume: the TV sends it as
        // <Set Audio Volume Level>, which the SMSL PS100 ACKs but ignores, leaving the TV's
        // index out of sync with the real DAC level (TEST_PLAN, U4b).
        if (pendingSteps > 0) {
            if (now - lastWriteAt < STEP_INTERVAL_MS) return;
            if (batchUp && env.muted()) {
                // Muted since the batch was planned: volume-up would unmute. Judge what was sent.
                pendingSteps = 0;
                return;
            }
            lastWriteAt = now;
            pendingSteps--;
            batchPresses++;
            restorePresses++;
            log.d("press " + (batchUp ? "up" : "down") + " at " + current + "; " + pendingSteps + " left");
            if (batchUp) {
                env.pressUp();
            } else {
                lowered = true;
                env.pressDown();
            }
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
        useModelFor(arc);
        // Here and not on ARC added: the route has settled and the amp has reported itself.
        checkAmp(arc);
        // Down to the target on the current estimate, never past it; a correction batch
        // follows if it lands a step above. Unknown amp: one probe press.
        int down = model.plan(current, target);
        // Up: only if the user allows it, only before anything was lowered in this restore,
        // and never while muted. The
        // first up batch is a 1-press probe (is the reading really the amp's?), later ones
        // stop a step short and a 1-press batch finishes.
        int up = lowered || !store.raiseEnabled() ? 0 : model.planUp(current, target);
        if (up > 0 && env.muted()) {
            if (!mutedLogged) {
                mutedLogged = true;
                log.i("muted: not raising " + current + " to " + target);
            }
            up = 0;
        }
        if (up > 0) up = upBatches == 0 ? 1 : StepModel.approachUp(up);
        if ((down > 0 || up > 0) && !store.restoreAllowed()) {
            if (!observeLogged) {
                observeLogged = true;
                log.i("restore " + (store.restoreEnabled() ? "paused" : "off")
                        + ": leaving " + current + " (saved " + target + ")");
            }
        } else if (down > 0 || up > 0) {
            if (++batches > MAX_BATCHES) {
                stopRestore("not at target after " + MAX_BATCHES + " batches", true);
                return;
            }
            int left = model.budget(env.max(), resets) - restorePresses;
            if (left <= 0) {
                stopRestore("press budget used up (" + restorePresses + ")", true);
                return;
            }
            batchUp = up > 0;
            if (batchUp) upBatches++;
            pendingSteps = Math.min(batchUp ? up : down, left);
            batchBefore = current;
            batchPresses = 0;
            log.i("restoring " + current + " -> " + target + ": " + pendingSteps
                    + " step(s) " + (batchUp ? "up" : "down") + " (" + model + ")");
            stableSince = 0;
            return;
        }
        if (stableSince == 0) {
            stableSince = now;
        } else if (now - stableSince >= RESTORE_STABLE_MS) {
            if (!observeLogged) store.clearStrikes(); // not when we only observed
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
        StepModel.Result r = batchUp
                ? model.checkUp(batchBefore, current, presses, env.max())
                : model.check(batchBefore, current, presses);
        String line = "batch: " + presses + " press(es) " + (batchUp ? "up" : "down") + " moved "
                + batchBefore + " -> " + current + ": " + r;
        if (r == StepModel.Result.OK) {
            if (!model.learn(Math.abs(current - batchBefore), presses)) {
                line += ", a press looks dropped: not learned";
            }
            store.saveModel(modelKey, model);
        }
        log.i(line);
        switch (r) {
            case TOO_LARGE:
                // Raising: more than the presses explain, so probably an amplifier reset among
                // them. Count it like one, which also gives the budget room to come back down.
                if (batchUp && ++resets > MAX_RESETS) {
                    stopRestore("amplifier reset more than " + MAX_RESETS + " time(s)", false);
                    return false;
                }
                return true;
            case OK:
            case AT_FLOOR:
            case AT_CEILING:
                return true; // re-plan from the new reading (learned only if OK)
            case RESET:
                if (++resets > MAX_RESETS) {
                    stopRestore("amplifier reset more than " + MAX_RESETS + " time(s)", false);
                    return false;
                }
                return true;
            case ROSE:
                stopRestore("level rose during restore; someone else is adjusting", false);
                return false;
            case FELL:
                stopRestore("level fell while raising; someone else is adjusting", false);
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
        log.w("restore stopped: " + why);
        if (suspicious && store.addStrike(why)) {
            log.w("automatic restore PAUSED after " + VolumeStore.MAX_STRIKES
                    + " suspicious stops in a row; resume it in the app");
        }
        setState(env.arc() != null ? State.TRACKING : State.ARMED, "restore stopped");
        endRestoringDisplay();
    }

    /** Switches calibration to the given amplifier link, loading it if it changed. */
    private void useModelFor(Arc arc) {
        if (arc.key.equals(modelKey)) return;
        modelKey = arc.key;
        model = store.loadModel(arc.key);
        store.setLastRoute(arc.description);
        log.i("route " + arc.description + (arc.earc ? " (eARC: untested)" : "") + "; " + model);
    }

    /**
     * Notices a different amplifier on the link: the step model belonged to the old one, so
     * it's reset and measured again (one probe press on the next restore, or the test). The
     * first amp seen on a link is only recorded, so an update keeps its calibration.
     */
    private void checkAmp(Arc arc) {
        if (arc.amp == null) return; // not reported yet: nothing to compare
        String known = store.lastAmp(arc.key);
        if (arc.amp.equals(known)) return;
        store.setLastAmp(arc.key, arc.amp);
        if (known == null) {
            log.i("amplifier on " + arc.description + ": " + arc.amp);
            return;
        }
        log.i("amplifier changed on " + arc.description + ": was " + known + ", now " + arc.amp
                + "; step model reset (was " + model + "), measured again on this restore");
        store.resetModel(arc.key);
        model = store.loadModel(arc.key);
        modelKey = arc.key;
        return;
    }

    private void showRestoring() {
        if (restoringShown) return;
        restoringShown = true;
        osd.showRestoring(saved(), env.current(), env.max());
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
     * Then one volume-up press puts the level back (not when it rose by itself, while muted,
     * or with raising switched off); the saved level is left alone throughout. Returns null if the test started, else
     * why it can't run now. {@code listener} runs when the result is in
     * {@link VolumeStore#lastTestResult}.
     */
    String startTest(Runnable listener) {
        if (state == State.TESTING) return "A test is already running.";
        if (!env.interactive()) return "The screen is off.";
        // The route before the state: on the TV speakers the guard may be armed, or restoring
        // (waiting for an ARC that isn't coming), and "busy" would send the user away to wait.
        Arc arc = env.arc();
        if (arc == null) return "Audio isn't going to an HDMI ARC/eARC device.";
        if (state != State.TRACKING) return "Busy restoring the volume. Try again in a few seconds.";
        long now = env.now();
        if (!readingsTrusted(now) || now - lastSeenVolumeChangeAt < READING_STABLE_MS
                || now - lastVolumeEventAt < SETTLE_MS) {
            return "The volume is still changing. Try again in a few seconds.";
        }
        int before = env.current();
        if (before <= 0) return "The volume is at 0. Turn it up a little first.";
        useModelFor(arc);
        checkAmp(arc);
        testBefore = before;
        testStartedAt = now;
        testListener = listener;
        testResult = null;
        lastSeenVolume = before;
        lastSeenVolumeChangeAt = now;
        setState(State.TESTING, "test restore from " + before);
        lastWriteAt = now;
        env.pressDown();
        env.post(testLoop, RESTORE_TICK_MS);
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
            long now = env.now();
            if (state != State.TESTING) {
                finishTest(null, "Interrupted (" + state + "). Run it again with the screen on.");
                return;
            }
            int cur = env.current();
            if (cur != lastSeenVolume) {
                lastSeenVolume = cur;
                lastSeenVolumeChangeAt = now;
            }
            boolean settled = now - Math.max(lastWriteAt,
                    Math.max(lastVolumeEventAt, lastSeenVolumeChangeAt)) >= SETTLE_MS;
            if (!settled && now - testStartedAt < TEST_MAX_MS) {
                env.post(this, RESTORE_TICK_MS);
                return;
            }
            if (testResult != null) {
                // The undo press has settled (or timed out).
                log.i("test: undo press moved " + testAfter + " -> " + cur);
                setState(State.TRACKING, "test done");
                osd.show(cur, env.max());
                finishTest(testResult, describeTest(testResult, testBefore, testAfter)
                        + " Volume-up pressed once to put it back.");
                return;
            }
            StepModel.Result r = model.check(testBefore, cur, 1);
            log.i("test: 1 press moved " + testBefore + " -> " + cur + ": " + r);
            if (r == StepModel.Result.OK) {
                model.learn(testBefore - cur, 1);
                store.saveModel(modelKey, model);
            }
            if (r != StepModel.Result.ROSE && r != StepModel.Result.RESET && !env.muted()
                    && store.raiseEnabled()) {
                // Undo, and stay in TESTING so the undo isn't learned as the user's level.
                testResult = r;
                testAfter = cur;
                testStartedAt = now;
                lastWriteAt = now;
                env.pressUp();
                env.post(this, RESTORE_TICK_MS);
                return;
            }
            setState(State.TRACKING, "test done");
            osd.show(cur, env.max());
            finishTest(r, describeTest(r, testBefore, cur)
                    + (store.raiseEnabled() ? "" : " Press volume-up to undo."));
        }
    };

    private void finishTest(StepModel.Result r, String message) {
        env.cancel(testLoop);
        if (r == null) log.w("test: " + message);
        store.setLastTest(r == null ? "INTERRUPTED" : r.name(), message);
        Runnable l = testListener;
        testListener = null;
        if (l != null) l.run();
    }

    private static String describeTest(StepModel.Result r, int before, int after) {
        String moved = "1 press: " + before + " -> " + after + ". ";
        switch (r) {
            case OK:
                if (before - after == 1) {
                    return moved + "Probably works, but check your amplifier's own display went"
                            + " down one step. A change of 1 is normal for an amp with 100 steps,"
                            + " and also what a TV that doesn't report the amp's level does.";
                }
                return moved + "Works: the TV reports your amplifier's real volume, so restores"
                        + " can bring it back to your level.";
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
            if (quiet) log.d(msg); else log.i(msg);
        }
        state = next;
        if (next != State.RESTORING) env.cancel(restoreLoop);
        env.cancel(routeWatch);
        if (next == State.ARMED && env.interactive()) env.post(routeWatch, ROUTE_POLL_MS);
        return;
    }

    /** Armed with the screen on: picks up media going back to ARC with no device-added event. */
    private final Runnable routeWatch = new Runnable() {
        @Override
        public void run() {
            if (state != State.ARMED || !env.interactive()) return;
            Arc arc = env.arc();
            if (arc == null) {
                env.post(this, ROUTE_POLL_MS);
                return;
            }
            log.i("media back on " + arc.description + " with no device-added event");
            onArcAdded(arc);
            return;
        }
    };

    private int saved() {
        return store.getSaved(env.max());
    }
}
