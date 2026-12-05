package io.github.nbrideau.earcvolume;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;
import android.os.SystemClock;

import androidx.core.content.ContextCompat;

/**
    Foreground service that keeps the process running, so the guard ({@link GuardHost},
    {@link VolumeGuard}) is there for every wake. The guard itself starts without waiting for
    this service: vendor firmware may hold boot-time service starts back (ROADMAP B2).

    Review/Audit log:

    Dec 5 2026 nbrideau
    
    Notes:
*/
public class VolumeGuardService extends Service {
    private static final String CHANNEL = "guard";

    /** A start request this slow to reach onCreate was queued by a vendor boot throttle. */
    private static final long HELD_BACK_WARN_S = 5;

    /** False until the first start command of this process. */
    private boolean started;

    /**
     * Boot timing (ROADMAP B2): when the first start was requested in this process, how long
     * the request call took, and when onCreate began and ended. Logged once by the first
     * onStartCommand, to tell a system delay (request to onCreate) from our own slow setup.
     */
    private static long requestAt, requestMs = -1;
    private long createAt, createMs;

    /**
     * Starts the guard now, in this process (it restores if the screen is on), and asks for
     * the foreground service to keep the process alive. {@code source} goes in the log.
     */
    static void start(Context context, String source) {
        GuardHost.guard(context).onStart(source);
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
        createMs = SystemClock.elapsedRealtime() - createAt;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        long t0 = SystemClock.elapsedRealtime();
        startForegroundCompat();
        if (!started) {
            logStartTiming(t0, SystemClock.elapsedRealtime());
            // Restarted by the system (START_STICKY) in a new process: nothing called start().
            if (requestAt == 0) GuardHost.guard(this).onStart("system restart");
        }
        started = true;
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        // The guard keeps running while the process does; only its protection is gone.
        EventLog.w("service destroyed");
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    /** {@code adb shell dumpsys activity service io.github.nbrideau.earcvolume/.VolumeGuardService [events]} */
    @Override
    protected void dump(java.io.FileDescriptor fd, java.io.PrintWriter out, String[] args) {
        out.println(Diagnostics.report(this));
        out.println("State: " + GuardHost.guard(this).state());
        boolean all = args != null && args.length > 0 && "events".equals(args[0]);
        out.println(all ? "--- event log ---" : "--- last 50 events (add 'events' for all) ---");
        for (String line : EventLog.tail(all ? Integer.MAX_VALUE : 50)) out.println(line);
    }

    /** One line per process; see {@link #requestAt}. All times in ms. */
    private void logStartTiming(long cmdAt, long fgDone) {
        String request = requestAt == 0 ? "request by the system (no start() in this process)"
                : "request call " + requestMs + ", request -> onCreate " + (createAt - requestAt);
        EventLog.i("start timing ms: " + request + ", onCreate " + createMs
                + ", onCreate -> onStartCommand " + (cmdAt - createAt - createMs)
                + ", startForeground " + (fgDone - cmdAt));
        long heldS = requestAt == 0 ? 0 : (createAt - requestAt) / 1000;
        if (heldS >= HELD_BACK_WARN_S) {
            // Expected on Hisense (boot service queue, docs/vendors/hisense.md).
            EventLog.w("service start held back " + heldS + " s by the system; the restore"
                    + " didn't wait for it");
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
