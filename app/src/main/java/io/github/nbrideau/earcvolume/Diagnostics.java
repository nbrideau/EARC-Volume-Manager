package io.github.nbrideau.earcvolume;

import android.content.Context;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.os.Build;
import android.os.PowerManager;
import android.provider.Settings;

import java.text.DateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * What the app knows about this TV and amplifier, as plain text: shown on the diagnostics
 * screen, put in the "report your TV" QR code, and printed by {@code dumpsys}.
 */
final class Diagnostics {
    private static final String VENDOR_DOCS =
            "https://github.com/nbrideau/EARC-Volume-Manager/blob/main/docs/vendors/";
    /** Brands with a page in docs/vendors/. */
    private static final String[] VENDOR_PAGES = {"hisense"};

    private Diagnostics() {}

    static String report(Context c) {
        AudioManager am = c.getSystemService(AudioManager.class);
        VolumeStore store = new VolumeStore(c);
        int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
        AudioDeviceInfo arc = ArcRoute.current(am);
        StepModel model = arc != null ? store.loadModel(ArcRoute.key(arc)) : null;

        StringBuilder s = new StringBuilder();
        line(s, "App", BuildConfig.VERSION_NAME + " (" + BuildConfig.VERSION_CODE + ")");
        line(s, "Device", Build.MANUFACTURER + " " + Build.MODEL + " (brand " + Build.BRAND + ")");
        line(s, "Android", Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")");
        line(s, "Route", arc != null ? ArcRoute.describe(arc)
                : "not ARC/eARC (last: " + store.lastRoute() + ")");
        line(s, "Volume", am.getStreamVolume(AudioManager.STREAM_MUSIC) + " / " + max
                + ", saved " + store.getSaved(max) + (am.isVolumeFixed() ? ", FIXED" : ""));
        line(s, "Behaviour guess", behaviourGuess(am, store, arc, model));
        line(s, "Step model", model != null ? model.toString() : "n/a");
        String test = store.lastTestResult();
        line(s, "Test restore", test == null ? "not run"
                : test + " at " + time(store.lastTestAt()));
        String paused = store.pausedReason();
        line(s, "Auto restore", !store.restoreEnabled() ? "off (display only)"
                : paused == null ? "on" : "PAUSED: " + paused);
        long bootS = store.bootStartS();
        line(s, "Boot start", bootS < 0 ? "unknown"
                : bootS + " s after boot" + (store.bootLate() ? " (LATE)" : ""));
        line(s, "Display", osdMode(c));
        line(s, "Battery optimised", ignoringBatteryOptimizations(c) ? "no (exempt)" : "yes");
        return s.toString();
    }

    /**
     * Absolute volume (H3 in DESIGN.md) is what the app needs. Android hides the real volume
     * behaviour from apps, so this is inferred from what restores and tests have measured.
     */
    static String behaviourGuess(AudioManager am, VolumeStore store, AudioDeviceInfo arc, StepModel m) {
        if (arc == null) return "n/a (not on ARC/eARC)";
        if (am.isVolumeFixed()) return "fixed volume (unsupported)";
        String test = store.lastTestResult();
        if ("NO_EFFECT".equals(test) || "TOO_SMALL".equals(test) || store.pausedReason() != null) {
            return "full volume? presses don't move the reading (unsupported)";
        }
        if (m != null && m.known() && m.step >= 2) {
            return String.format(Locale.US, "absolute volume (amp reports its level, %.1f per press)", m.step);
        }
        if (m != null && m.known()) return "absolute volume or full volume (1 per press: can't tell)";
        return "unknown: run Test restore";
    }

    static String osdMode(Context c) {
        if (VolumeKeyService.instance != null) return "accessibility overlay";
        if (Settings.canDrawOverlays(c)) return "app overlay";
        return "toast";
    }

    static boolean ignoringBatteryOptimizations(Context c) {
        PowerManager pm = c.getSystemService(PowerManager.class);
        return pm.isIgnoringBatteryOptimizations(c.getPackageName());
    }

    static String vendorPage() {
        String brand = Build.BRAND.toLowerCase(Locale.ROOT);
        for (String v : VENDOR_PAGES) {
            if (brand.contains(v)) return VENDOR_DOCS + v + ".md";
        }
        return VENDOR_DOCS;
    }

    /** Prefilled "new issue" link. Reads the event log: call off the main thread. */
    static String issueLink(Context c) {
        String title = "Device report: " + Build.MANUFACTURER + " " + Build.MODEL
                + ", Android " + Build.VERSION.RELEASE;
        List<String> events = EventLog.tail(300);
        return IssueLink.build(title, report(c), events, IssueLink.MAX_URL);
    }

    private static String time(long ms) {
        return DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(new Date(ms));
    }

    private static void line(StringBuilder s, String key, String value) {
        s.append(key).append(": ").append(value).append('\n');
    }
}
