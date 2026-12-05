package io.github.nbrideau.earcvolume;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.provider.Settings;
import android.view.View;

import androidx.appcompat.app.AlertDialog;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

/** Setup actions shared by the setup screen and the first-run wizard. */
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
        if (tryStart(a, ask)) return;
        if (tryStart(a, new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))) return;
        explain(a, "This TV has no screen for it. From a computer with adb:\n\n"
                + "adb shell dumpsys deviceidle whitelist +" + a.getPackageName());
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
