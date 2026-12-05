package io.github.nbrideau.earcvolume;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.provider.Settings;
import android.view.View;

import androidx.appcompat.app.AlertDialog;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

/**
    Setup actions shared by the setup screen and the first-run wizard.
    
    Review/Audit log:

    Dec 5 2026 nbrideau
    
    Notes:
*/
final class SetupActions {
    /** Focus is mainly shown by the button filling light grey; a slight grow helps across the room. */
    static final View.OnFocusChangeListener GROW_ON_FOCUS = (view, has) ->
            view.animate().scaleX(has ? 1.05f : 1f).scaleY(has ? 1.05f : 1f).setDuration(120);

    private SetupActions() {}

    static void openAccessibility(Activity a) {
        if (!tryStart(a, new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))) {
            explain(a, "Open Settings > Accessibility on the TV and turn on \""
                    + a.getString(R.string.a11y_label) + "\".");
        }
    }

    @SuppressLint("BatteryLife") // not on Play; restoring on wake is the app's whole job
    static void requestBatteryExemption(Activity a) {
        Intent ask = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                Uri.parse("package:" + a.getPackageName()));
        if (realScreen(a, ask) && tryStart(a, ask)) return;
        Intent list = new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS);
        if (realScreen(a, list) && tryStart(a, list)) return;
        explain(a, "This TV has no screen for it. It's optional: on the TVs tested so far the"
                + " volume is restored without it. To allow it anyway, from a computer with adb:\n\n"
                + "adb shell dumpsys deviceidle whitelist +" + a.getPackageName());
    }

    /**
     * False if nothing handles {@code i}, or only a stub: Android TV Settings answers both
     * battery intents with {@code EmptyStubActivity}, which closes at once and does nothing
     * (Hisense, Android 14).
     * If it does nothing remove this feature from the screen. Note it in planned.
     */
    private static boolean realScreen(Activity a, Intent i) {
        ResolveInfo r = a.getPackageManager().resolveActivity(i, 0);
        if (r == null || r.activityInfo == null) return false;
        if (r.activityInfo.name.contains("Stub")) {
            EventLog.i("only a stub for " + i.getAction() + ": " + r.activityInfo.name);
            return false;
        }
        return true;
    }

    static boolean tryStart(Activity a, Intent i) {
        try {
            a.startActivity(i);
            return true;
        } catch (ActivityNotFoundException | SecurityException e) {
            EventLog.w("no activity for " + i.getAction(), e);
            return false;
        }
    }

    static void explain(Activity a, String text) {
        new MaterialAlertDialogBuilder(a).setMessage(text)
                .setPositiveButton(android.R.string.ok, null).show()
                .getButton(AlertDialog.BUTTON_POSITIVE).requestFocus(); // else nothing looks focused
    }
}
