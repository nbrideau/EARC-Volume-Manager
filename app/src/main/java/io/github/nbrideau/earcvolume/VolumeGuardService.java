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
 * Foreground service that hosts {@link VolumeGuard} and connects it to Android: volume and
 * screen broadcasts, ARC device callbacks, volume-down presses and the main-thread handler.
 * The restore logic itself lives in {@link VolumeGuard}.
 */
public class VolumeGuardService extends Service {
    private static final String CHANNEL = "guard";

    private static final String ACTION_VOLUME_CHANGED = "android.media.VOLUME_CHANGED_ACTION";
    private static final String EXTRA_STREAM_TYPE = "android.media.EXTRA_VOLUME_STREAM_TYPE";
    private static final String EXTRA_VALUE = "android.media.EXTRA_VOLUME_STREAM_VALUE";
    private static final String EXTRA_PREV_VALUE = "android.media.EXTRA_PREV_VOLUME_STREAM_VALUE";

    /** A start request this slow to reach onCreate was queued by a vendor boot throttle. */
    private static final long HELD_BACK_WARN_S = 5;

    /** Set while the service is running. Main thread only. */
    static VolumeGuardService instance;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private AudioManager audio;
    private PowerManager power;
    private VolumeStore store;
    private VolumeOsd osd;
    private VolumeGuard guard;
    /** False until the first start command of this process. */
    private boolean started;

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
        guard = new VolumeGuard(env, store, osd, LOG);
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
        if (!started) logStartTiming(t0, SystemClock.elapsedRealtime());
        started = true;
        guard.onStart();
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        EventLog.w("service destroyed");
        if (instance == this) instance = null;
        unregisterReceiver(receiver);
        audio.unregisterAudioDeviceCallback(deviceCallback);
        guard.stop();
        handler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    // --- the guard's view of Android ----------------------------------------------------

    private static final VolumeGuard.Log LOG = new VolumeGuard.Log() {
        @Override public void d(String msg) { EventLog.d(msg); }
        @Override public void i(String msg) { EventLog.i(msg); }
        @Override public void w(String msg) { EventLog.w(msg); }
    };

    private final VolumeGuard.Env env = new VolumeGuard.Env() {
        @Override public long now() { return SystemClock.elapsedRealtime(); }
        @Override public void post(Runnable r, long delayMs) { handler.postDelayed(r, delayMs); }
        @Override public void cancel(Runnable r) { handler.removeCallbacks(r); }
        @Override public int current() { return audio.getStreamVolume(AudioManager.STREAM_MUSIC); }
        @Override public int max() { return audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC); }
        @Override public VolumeGuard.Arc arc() { return ArcRoute.arc(ArcRoute.current(audio)); }
        @Override public boolean interactive() { return power.isInteractive(); }
        @Override public void pressDown() {
            // Relative CEC key press only: never setStreamVolume (TEST_PLAN, U4b).
            audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, 0);
        }
    };

    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            String action = intent.getAction();
            if (Intent.ACTION_SCREEN_OFF.equals(action)) {
                guard.onScreenOff();
            } else if (Intent.ACTION_SCREEN_ON.equals(action)) {
                guard.onScreenOn();
            } else if (ACTION_VOLUME_CHANGED.equals(action)
                    && intent.getIntExtra(EXTRA_STREAM_TYPE, -1) == AudioManager.STREAM_MUSIC) {
                guard.onVolumeChanged(intent.getIntExtra(EXTRA_PREV_VALUE, -1),
                        intent.getIntExtra(EXTRA_VALUE, -1));
            }
        }
    };

    private final AudioDeviceCallback deviceCallback = new AudioDeviceCallback() {
        @Override
        public void onAudioDevicesAdded(AudioDeviceInfo[] added) {
            AudioDeviceInfo arc = ArcRoute.find(added);
            if (arc != null) guard.onArcAdded(ArcRoute.arc(arc));
        }

        @Override
        public void onAudioDevicesRemoved(AudioDeviceInfo[] removed) {
            if (ArcRoute.find(removed) != null) guard.onArcRemoved();
        }
    };

    // --- calls from the app's activities and the accessibility service ------------------

    /** The accessibility overlay window went away with its service. */
    void onOverlayHostLost() {
        guard.onOverlayHostLost();
    }

    /** See {@link VolumeGuard#startTest}; {@code listener} runs on the main thread. */
    String startTest(Runnable listener) {
        return guard.startTest(listener);
    }

    boolean testing() {
        return guard.testing();
    }

    void reloadModel() {
        guard.reloadModel();
    }

    void clearTestListener(Runnable listener) {
        guard.clearTestListener(listener);
    }

    /** {@code adb shell dumpsys activity service io.github.nbrideau.earcvolume/.VolumeGuardService [events]} */
    @Override
    protected void dump(java.io.FileDescriptor fd, java.io.PrintWriter out, String[] args) {
        out.println(Diagnostics.report(this));
        out.println("State: " + guard.state());
        boolean all = args != null && args.length > 0 && "events".equals(args[0]);
        out.println(all ? "--- event log ---" : "--- last 50 events (add 'events' for all) ---");
        for (String line : EventLog.tail(all ? Integer.MAX_VALUE : 50)) out.println(line);
    }

    // --- helpers ------------------------------------------------------------------------

    /** One line per process; see {@link #requestAt}. All times in ms. */
    private void logStartTiming(long cmdAt, long fgDone) {
        String request = requestAt == 0 ? "request by the system (no start() in this process)"
                : "request call " + requestMs + ", request -> onCreate " + (createAt - requestAt);
        EventLog.i("start timing ms: " + request + ", onCreate " + createMs
                + ", onCreate -> onStartCommand " + (cmdAt - createAt - createMs)
                + ", startForeground " + (fgDone - cmdAt));
        long heldS = requestAt == 0 ? 0 : (createAt - requestAt) / 1000;
        if (heldS >= HELD_BACK_WARN_S) {
            EventLog.w("service start held back " + heldS + " s by the system"
                    + " (on Hisense: persist.vt.batch_start, see docs/vendors/hisense.md)");
        }
    }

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
