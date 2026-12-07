package io.github.nbrideau.earcvolume;

import android.content.Context;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.os.Build;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.format.DateFormat;

import java.util.Date;
import java.util.List;
import java.util.Locale;


/**
    What the app knows about this TV and amplifier, as plain text: shown on the diagnostics
    screen, put in the "report your TV" QR code, and printed by {@code dumpsys}.
    
    Review/Audit log:

    Dec 5 2026 nbrideau
    
    Notes:
    Not important: Static single vendor string array is fine for pre release with or no network permission promise but it bothers me.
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
        line(s, "Amplifier", ampLine(store, arc));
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
        line(s, "Raise volume", store.raiseEnabled() ? "on" : "off (lower only)");
        long bootS = store.bootStartS();
        line(s, "Boot start", bootS < 0 ? "unknown"
                : bootS + " s after boot" + (store.bootLate() ? " (LATE)" : ""));
        line(s, "Display", osdMode(c) + ", " + store.osdSize().label.toLowerCase(Locale.ROOT) + " size");
        line(s, "Battery optimised", ignoringBatteryOptimizations(c) ? "no (exempt)" : "yes");
        return s.toString();
    }

    /**
     * The same facts as {@link #report}, packed into six lines for the issue link, where
     * every character makes the QR code bigger. Still meant to be read by a person.
     */
    static String summary(Context c) {
        AudioManager am = c.getSystemService(AudioManager.class);
        VolumeStore store = new VolumeStore(c);
        int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
        AudioDeviceInfo arc = ArcRoute.current(am);
        StepModel model = arc != null ? store.loadModel(ArcRoute.key(arc)) : null;
        String test = store.lastTestResult();
        String paused = store.pausedReason();
        long bootS = store.bootStartS();
        String guess = behaviourGuess(am, store, arc, model);
        int cut = guess.indexOf(" (");
        if (cut > 0) guess = guess.substring(0, cut); // the step is on its own line

        StringBuilder s = new StringBuilder();
        s.append("App ").append(BuildConfig.VERSION_NAME).append(" (").append(BuildConfig.VERSION_CODE)
                .append("), Android ").append(Build.VERSION.RELEASE).append(" (API ")
                .append(Build.VERSION.SDK_INT).append(")\n");
        s.append("TV ").append(Build.BRAND).append(" / ").append(Build.MANUFACTURER).append(' ')
                .append(Build.MODEL).append('\n');
        s.append("Route ").append(arc != null ? ArcRoute.describe(arc)
                : "none (last " + store.lastRoute() + ")")
                .append("; amp ").append(ampLine(store, arc)).append('\n');
        s.append("Volume ").append(am.getStreamVolume(AudioManager.STREAM_MUSIC)).append('/').append(max)
                .append(", saved ").append(store.getSaved(max)).append(am.isVolumeFixed() ? ", FIXED" : "")
                .append("; restore ").append(!store.restoreEnabled() ? "off" : paused == null ? "on"
                        : "PAUSED: " + paused).append(store.raiseEnabled() ? "" : ", no raise")
                .append("; test ").append(test == null ? "not run"
                        : test + " " + DateFormat.format("MM-dd HH:mm", store.lastTestAt()))
                .append('\n');
        s.append("Model ").append(model != null ? model : "n/a").append("; ").append(guess).append('\n');
        s.append("Boot ").append(bootS < 0 ? "unknown" : "+" + bootS + " s" + (store.bootLate() ? " LATE" : ""))
                .append("; display ").append(osdMode(c))
                .append("; battery ").append(ignoringBatteryOptimizations(c) ? "exempt" : "optimised")
                .append('\n');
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
        // Test passed but the step was forgotten since (Re-measure, or a new amp link).
        if ("OK".equals(test)) return "probably absolute volume: Test restore passed, step reset since; re-measured on the next restore";
        return "unknown: run Test restore";
    }

    /** What the amp reports about itself, else the last one recorded on this link. */
    private static String ampLine(VolumeStore store, AudioDeviceInfo arc) {
        if (arc == null) return "n/a";
        String now = ArcRoute.amp(arc);
        if (now != null) return now;
        String last = store.lastAmp(ArcRoute.key(arc));
        return last != null ? "not reported (last " + last + ")" : "not reported";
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
        String tv = Build.BRAND + " " + Build.MODEL;
        List<String> events = EventLog.tail(300);
        return IssueLink.build("Device report: " + tv, tv, summary(c), events, IssueLink.MAX_URL);
    }

    private static String time(long ms) {
        return java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT).format(new Date(ms));
    }

    private static void line(StringBuilder s, String key, String value) {
        s.append(key).append(": ").append(value).append('\n');
    }
}
