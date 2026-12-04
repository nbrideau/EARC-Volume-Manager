package io.github.nbrideau.earcvolume;

import android.app.Application;
import android.os.SystemClock;

/** Sets up the event log before any component runs, and records each process start. */
public class EarcVolumeApp extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        EventLog.init(this);
        // Uptime at process start shows how long a vendor boot block held the app off.
        EventLog.i("process start, " + SystemClock.elapsedRealtime() / 1000 + " s after boot, version "
                + BuildConfig.VERSION_NAME + " (" + BuildConfig.VERSION_CODE + ")");
    }
}
