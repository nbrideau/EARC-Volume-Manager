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
import android.media.AudioAttributes;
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

import java.util.List;

/**
 * Keeps the HDMI ARC/eARC volume at the user's last chosen level.
 *
 * States:
 *  TRACKING  – screen on, route settled: user volume changes are learned and shown.
 *  ARMED     – screen off or ARC gone: changes are ignored (the TV/DAC are tearing down).
 *  RESTORING – after boot, wake or ARC (re)connect: any level above the saved one is
 *              pulled back down until it stays put. Never raises volume.
 *
 * Background: see docs/DESIGN.md and the TEST_PLAN results log. On the Hisense/PS100 setup
 * the DAC loses power in standby and reports 100 ~1 s after hotplug; the ARC route
 * flaps for ~5 s afterwards.
 */
public class VolumeGuardService extends Service {
    private static final String CHANNEL = "guard";

    private static final String ACTION_VOLUME_CHANGED = "android.media.VOLUME_CHANGED_ACTION";
    private static final String EXTRA_STREAM_TYPE = "android.media.EXTRA_VOLUME_STREAM_TYPE";
    private static final String EXTRA_VALUE = "android.media.EXTRA_VOLUME_STREAM_VALUE";
    private static final String EXTRA_PREV_VALUE = "android.media.EXTRA_PREV_VOLUME_STREAM_VALUE";
    private static final int TYPE_HDMI_EARC = 29; // AudioDeviceInfo.TYPE_HDMI_EARC (API 31)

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
    private static final int JUMP_LIMIT = 30;
    /**
     * The PS100 has 16 volume steps; each CEC volume key moves 100/16 = 6.25 on the TV's
     * 0..100 scale (100, 93, 87, 81, 75, 68, ...).
     */
    private static final double DAC_STEP = 100.0 / 16;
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

    /** Set while the service is running. Main thread only. */
    static VolumeGuardService instance;

    enum State { TRACKING, ARMED, RESTORING }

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

    static void start(Context context) {
        ContextCompat.startForegroundService(context, new Intent(context, VolumeGuardService.class));
    }

    @Override
    public void onCreate() {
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
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        startForegroundCompat();
        EventLog.i("service start; saved=" + saved() + " current=" + current()
                + " interactive=" + power.isInteractive() + " arc=" + routeIsArc());
        // Say "Restoring" only for the start that follows a boot (BootReceiver, accessibility
        // bind, or a manual launch while the Hisense boot block held us off). Opening the app
        // later still runs a silent restore.
        boolean boot = !started && SystemClock.elapsedRealtime() < BOOT_ANNOUNCE_WINDOW_MS;
        started = true;
        if (power.isInteractive()) startRestore("service start", boot);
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
            if (!containsArc(added)) return;
            EventLog.d("ARC added; current=" + current() + " interactive=" + power.isInteractive());
            lastArcAddedAt = SystemClock.elapsedRealtime();
            awaitingArcAdd = false;
            if (power.isInteractive()) startRestore("ARC added", false);
        }

        @Override
        public void onAudioDevicesRemoved(AudioDeviceInfo[] removed) {
            if (containsArc(removed)) EventLog.d("ARC removed; state=" + state);
            // Route flaps during reconnect; only arm if we were tracking.
            if (containsArc(removed) && state == State.TRACKING) setState(State.ARMED, "ARC removed");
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
                EventLog.d("ignored change " + prev + "->" + now + " while armed");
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
        if (announce) showRestoring();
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
        pendingSteps = 0;
        setState(State.RESTORING, why);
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
            setState(routeIsArc() ? State.TRACKING : State.ARMED, "restore timeout");
            endRestoringDisplay();
            return;
        }
        // Track when the reading last moved, on every tick, so the stability checks below
        // see changes that happen while other gates are closed.
        int current = audio.getStreamVolume(AudioManager.STREAM_MUSIC);
        if (current != lastSeenVolume) {
            lastSeenVolume = current;
            lastSeenVolumeChangeAt = now;
        }
        if (!routeIsArc()) {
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

        int target = saved();
        if (current > target) {
            // Round up so we land at or just below the target, never above it.
            pendingSteps = Math.max(1, (int) Math.ceil((current - target - 1) / DAC_STEP));
            EventLog.i("restoring " + current + " -> " + target + ": " + pendingSteps + " step(s) down");
            stableSince = 0;
            return;
        }
        if (stableSince == 0) {
            stableSince = now;
        } else if (now - stableSince >= RESTORE_STABLE_MS) {
            setState(State.TRACKING, "restore settled at " + current);
            endRestoringDisplay();
        }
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

    // --- helpers ------------------------------------------------------------------------

    private boolean readingsTrusted(long now) {
        if (awaitingArcAdd && now - restoreStartedAt < ARC_ADD_WAIT_MS) return false;
        return now - lastArcAddedAt >= ARC_TRUST_DELAY_MS;
    }

    private void setState(State next, String why) {
        if (next != state) EventLog.i(state + " -> " + next + " (" + why + ")");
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
        if (Build.VERSION.SDK_INT >= 33) {
            AudioAttributes media = new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA).build();
            List<AudioDeviceInfo> devs = audio.getAudioDevicesForAttributes(media);
            return containsArc(devs.toArray(new AudioDeviceInfo[0]));
        }
        return containsArc(audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS));
    }

    private static boolean containsArc(AudioDeviceInfo[] devices) {
        for (AudioDeviceInfo d : devices) {
            int t = d.getType();
            if (t == AudioDeviceInfo.TYPE_HDMI_ARC || t == TYPE_HDMI_EARC) return true;
        }
        return false;
    }

    private void startForegroundCompat() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(
                CHANNEL, getString(R.string.channel_guard), NotificationManager.IMPORTANCE_MIN));
        Notification n = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_launcher_foreground)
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
