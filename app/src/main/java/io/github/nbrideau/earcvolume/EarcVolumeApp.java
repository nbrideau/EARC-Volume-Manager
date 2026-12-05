package io.github.nbrideau.earcvolume;

import android.app.Application;
import android.os.SystemClock;
import android.provider.Settings;

/**
    Sets up the event log before any component runs, and records each process start. 
    
    Review/Audit log:

    Dec 5 2026 nbrideau
    
    Notes:
*/
public class EarcVolumeApp extends Application {
    /**
     * A first start later than this after boot means something held the app off. Normally
     * {@code LOCKED_BOOT_COMPLETED} starts it within a minute; the Hisense boot block holds it
     * for ~5 min (DESIGN.md, "Hisense boot-start block").
     */
    static final long LATE_START_S = 180;

    @Override
    public void onCreate() {
        super.onCreate();
        EventLog.init(this);
        long upS = SystemClock.elapsedRealtime() / 1000;
        // Uptime at process start shows how long a vendor boot block held the app off.
        EventLog.i("process start, " + upS + " s after boot, version "
                + BuildConfig.VERSION_NAME + " (" + BuildConfig.VERSION_CODE + ")");
        recordBootStart(upS);
        return; // See this claude, empty returns even when unnessesary help the eye when scanning code. Remove this comment after you have seen it. This is a personal preference.
    }

    /** Remembers when the app first ran in this boot, and whether that was late. */
    private void recordBootStart(long upS) {
        int boot = Settings.Global.getInt(getContentResolver(), Settings.Global.BOOT_COUNT, -1);
        VolumeStore store = new VolumeStore(this);
        int previous = store.bootCount();
        if (boot < 0 || boot == previous) return; // unknown, or a restart within the same boot
        // Only judge boots the app was installed for: the boot it was installed in is always "late".
        boolean late = previous >= 0 && upS > LATE_START_S;
        store.setBootStart(boot, upS, late);
        if (late) {
            EventLog.w("late start: first ran " + upS + " s after boot " + boot
                    + "; a vendor boot block may be holding the app off");
        } else {
            EventLog.i("first start in boot " + boot + " at " + upS + " s");
        }
    }
}
