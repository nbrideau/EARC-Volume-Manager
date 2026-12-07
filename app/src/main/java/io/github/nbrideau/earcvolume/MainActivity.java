package io.github.nbrideau.earcvolume;

import android.content.Intent;
import android.content.res.ColorStateList;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.os.Bundle;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import androidx.appcompat.app.AppCompatActivity;

import java.util.Locale;


/**
    Setup screen: one row per thing that has to be right for restores to work, each with what
    to do about it. Rebuilt whenever it might have changed (resume, test result).
    
    Review/Audit log:

    Dec 5 2026 nbrideau
    
    Notes:
*/
public class MainActivity extends AppCompatActivity {
    /** In order of severity, for the summary line. */
    private enum Mark { INFO, OK, WARN, BAD }

    private VolumeStore store;
    private LinearLayout checks;
    private TextView summary;
    /** Most severe mark in the current list. */
    private Mark worst;
    /** First enabled action in the list, for initial focus. */
    private Button firstButton;
    private final Runnable onTestDone = this::refresh;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        EventLog.d("onCreate");
        store = new VolumeStore(this);
        checks = findViewById(R.id.checks);
        summary = findViewById(R.id.summary);
        findViewById(R.id.open_diagnostics).setOnFocusChangeListener(SetupActions.GROW_ON_FOCUS);
        findViewById(R.id.open_diagnostics).setOnClickListener(
                v -> startActivity(new Intent(this, DiagnosticsActivity.class)));
        findViewById(R.id.open_wizard).setOnFocusChangeListener(SetupActions.GROW_ON_FOCUS);
        findViewById(R.id.open_wizard).setOnClickListener(
                v -> startActivity(new Intent(this, SetupWizardActivity.class)));
        VolumeGuardService.start(this, "app opened");
        if (savedInstanceState == null && !store.setupDone()) {
            startActivity(new Intent(this, SetupWizardActivity.class));
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
    }

    @Override
    protected void onDestroy() {
        VolumeGuard g = GuardHost.peek();
        if (g != null) g.clearTestListener(onTestDone);
        super.onDestroy();
    }

    /** Rebuilds the check rows, the summary line and the focus. */
    private void refresh() {
        Object focused = getCurrentFocus() != null ? getCurrentFocus().getTag() : null;
        checks.removeAllViews();
        firstButton = null;
        worst = Mark.INFO;

        AudioManager am = getSystemService(AudioManager.class);
        int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
        AudioDeviceInfo arc = ArcRoute.current(am);
        boolean restoreOn = store.restoreEnabled();

        restoreRow(restoreOn);
        if (restoreOn) raiseRow();
        outputRow(arc);
        testRow(restoreOn);
        savedLevelRow(am, max, arc);
        displayRow();
        if (SetupActions.batteryOffered(this)) batteryRow();
        bootRow(restoreOn);
        summary.setText(summaryLine(restoreOn, max));
        restoreFocus(focused);
        return;
    }

    private void restoreRow(boolean restoreOn) {
        String paused = store.pausedReason();
        if (!restoreOn) {
            row(Mark.INFO, "Automatic restore", "Off: display only. The app shows the volume but"
                    + " never presses volume keys, so after a wake the amplifier stays wherever"
                    + " it comes up.", getString(R.string.turn_on), v -> setRestore(true));
        } else if (paused == null) {
            row(Mark.OK, "Automatic restore", "On. After the TV wakes, the volume is brought back"
                    + " to your saved level.", getString(R.string.turn_off), v -> confirmTurnOff());
        } else {
            row(Mark.BAD, "Automatic restore", "Paused: " + paused + "\nRun Test restore below. If"
                    + " it works, resume.", getString(R.string.resume_restore), v -> resumeRestore());
        }
        return;
    }

    private void raiseRow() {
        if (store.raiseEnabled()) {
            row(Mark.OK, "Raise the volume", "On. If the amplifier wakes quieter than your saved"
                    + " level, it's brought up to it, never above.", getString(R.string.turn_off),
                    v -> setRaise(false));
        } else {
            row(Mark.INFO, "Raise the volume", "Off: the app only brings the volume down. An"
                    + " amplifier that wakes quieter stays quiet.", getString(R.string.turn_on),
                    v -> setRaise(true));
        }
        return;
    }

    private void outputRow(AudioDeviceInfo arc) {
        if (arc == null) {
            String last = store.lastRoute();
            row(Mark.BAD, "Audio output", "Not HDMI ARC/eARC. Connect the amplifier to the TV's"
                    + " HDMI ARC/eARC port and choose it as the TV's speaker."
                    + (last != null ? "\nLast seen: " + last : ""), null, null);
        } else if (ArcRoute.isEarc(arc)) {
            row(Mark.WARN, "Audio output", "HDMI eARC \"" + arc.getProductName() + "\". eARC hasn't"
                    + " been tested yet: please report how it goes (Diagnostics).", null, null);
        } else {
            row(Mark.OK, "Audio output", "HDMI ARC \"" + arc.getProductName() + "\"", null, null);
        }
        return;
    }

    private void testRow(boolean restoreOn) {
        VolumeGuard g = GuardHost.peek();
        boolean testing = g != null && g.testing();
        String test = store.lastTestResult();
        Mark tm;
        String td;
        if (testing) {
            tm = Mark.INFO;
            td = "Testing: one volume-down press sent. Watch your amplifier…";
        } else if (test == null) {
            tm = Mark.WARN;
            td = "Not run yet. Sends one volume-down press and checks that the TV reports the"
                    + " amplifier's new level" + (store.raiseEnabled()
                    ? ", then presses volume-up to put it back." : ".")
                    + " This is how the app knows it can work on your setup.";
        } else {
            tm = "OK".equals(test) ? Mark.OK
                    : "NO_EFFECT".equals(test) || "TOO_SMALL".equals(test) ? Mark.BAD : Mark.WARN;
            td = store.lastTestMessage();
        }
        if (!restoreOn && !testing) {
            tm = Mark.INFO; // only matters if restore is turned on
            td = "Optional with restore off. " + td;
        }
        Button tb = row(tm, "Test restore", td, testing ? "Testing…" : "Test restore", v -> runTest());
        tb.setEnabled(!testing);
        // Start on Test restore, not on the first button: OK on the restore row turns it off.
        if (!testing) firstButton = tb;
        return;
    }

    private void savedLevelRow(AudioManager am, int max, AudioDeviceInfo arc) {
        StringBuilder sl = new StringBuilder("Saved ").append(store.getSaved(max)).append(" of ")
                .append(max).append(", now ").append(am.getStreamVolume(AudioManager.STREAM_MUSIC))
                .append(". Change the volume as usual to set it; the app brings it back to this after a wake.");
        StepModel m = arc != null ? store.loadModel(ArcRoute.key(arc)) : null;
        if (m != null) {
            sl.append("\nAmp step: ").append(m.known()
                    ? String.format(Locale.US, "%.1f per press (measured %d time%s)", m.step, m.samples,
                            m.samples == 1 ? "" : "s")
                    : "not measured yet");
            if (m.known()) sl.append("\nA different amplifier is measured again by itself. If restores"
                    + " stop as a mismatch after a swap, Re-measure.");
        }
        if (m != null && (m.known() || m.minUserDelta > 0)) {
            row(Mark.INFO, "Saved level", sl.toString(), getString(R.string.remeasure),
                    v -> remeasure(ArcRoute.key(arc)));
        } else {
            row(Mark.INFO, "Saved level", sl.toString(), null, null);
        }
        return;
    }

    private void displayRow() {
        String osd = Diagnostics.osdMode(this);
        if (osd.equals("toast")) {
            row(Mark.WARN, "Volume display", "Plain pop-up messages only. For a proper volume"
                    + " display, turn on \"" + getString(R.string.a11y_label) + "\" in"
                    + " Accessibility. It does not read your screen.",
                    getString(R.string.open_a11y_settings), v -> SetupActions.openAccessibility(this));
        } else {
            row(Mark.OK, "Volume display", "On (" + osd + "). Pick a pop-up size to see it.", null, null);
            sizeChoice();
        }
        return;
    }

    /** Turns the last row's action into the pop-up size drop-down. Picking a size shows it. */
    private void sizeChoice() {
        View r = checks.getChildAt(checks.getChildCount() - 1);
        VolumeOsd.Size[] sizes = VolumeOsd.Size.values();
        String[] labels = new String[sizes.length];
        for (int i = 0; i < sizes.length; i++) labels[i] = sizes[i].label;
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, R.layout.choice_item, labels);
        adapter.setDropDownViewResource(R.layout.choice_dropdown_item);

        Spinner sp = r.findViewById(R.id.choice);
        sp.setAdapter(adapter);
        sp.setSelection(store.osdSize().ordinal(), false); // before the listener: no false pick
        sp.setVisibility(View.VISIBLE);
        sp.setTag("Volume display"); // to restore focus after a rebuild
        sp.setOnFocusChangeListener(SetupActions.GROW_ON_FOCUS);
        sp.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) {
                setOsdSize(sizes[pos]);
                return;
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
                return;
            }
        });
        return;
    }

    private void setOsdSize(VolumeOsd.Size size) {
        if (size == store.osdSize()) return;
        EventLog.i("user set the volume pop-up size to " + size.label);
        store.setOsdSize(size);
        previewOsd();
        return;
    }

    /** Shows the pop-up at the current volume, unless a restore or test owns it right now. */
    private void previewOsd() {
        VolumeGuard g = GuardHost.peek();
        VolumeOsd osd = GuardHost.osd();
        if (g == null || osd == null || g.state() == VolumeGuard.State.RESTORING
                || g.state() == VolumeGuard.State.TESTING) return;
        AudioManager am = getSystemService(AudioManager.class);
        osd.show(am.getStreamVolume(AudioManager.STREAM_MUSIC),
                am.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
        return;
    }

    private void batteryRow() {
        if (Diagnostics.ignoringBatteryOptimizations(this)) {
            row(Mark.OK, "Battery optimisation", "Exempt: the TV won't put the app to sleep.", null, null);
        } else {
            row(Mark.INFO, "Battery optimisation", "Not exempt. Optional: only needed if your TV"
                    + " stops background apps in standby and the volume isn't restored on wake.",
                    getString(R.string.allow), v -> SetupActions.requestBatteryExemption(this));
        }
        return;
    }

    private void bootRow(boolean restoreOn) {
        long bootS = store.bootStartS();
        if (store.bootLate()) {
            row(restoreOn ? Mark.BAD : Mark.WARN, "Start at boot", "Started " + bootS + " s after the last boot. Your TV"
                    + " held the app back, so the volume wasn't restored right away.",
                    getString(R.string.how_to_fix), v -> QrCode.show(this,
                            getString(R.string.how_to_fix), Diagnostics.vendorPage()));
        } else if (bootS < 0 || bootS > EarcVolumeApp.LATE_START_S) {
            row(Mark.INFO, "Start at boot", "Not checked yet. Restart the TV once, then come back.",
                    null, null);
        } else {
            row(Mark.OK, "Start at boot", "Started " + bootS + " s after the last boot.", null, null);
        }
        return;
    }

    /** The line under the title, from the most severe row. */
    private String summaryLine(boolean restoreOn, int max) {
        return worst == Mark.BAD ? "Something needs fixing before restores can work."
                : worst == Mark.WARN ? "Working, with a suggestion or two below."
                : !restoreOn ? "Showing the volume. Automatic restore is off."
                : "All set. Keeping your volume at " + store.getSaved(max) + ".";
    }

    /** Keeps D-pad focus where it was; on first show, puts it on the first action. */
    private void restoreFocus(Object focused) {
        View v = focused != null ? checks.getRootView().findViewWithTag(focused) : null;
        if (v == null || !v.isEnabled()) v = firstButton;
        if (v == null || !v.isEnabled()) v = findViewById(R.id.open_diagnostics);
        v.requestFocus();
        return;
    }

    private void resumeRestore() {
        EventLog.i("user resumed automatic restore (was paused: " + store.pausedReason() + ")");
        store.resume();
        VolumeGuardService.start(this, "user resumed"); // restore now if needed
        refresh();
        return;
    }

    private void confirmTurnOff() {
        AlertDialog d = new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.turn_off_title)
                .setMessage("The volume display keeps working, but after the TV wakes the"
                        + " amplifier stays at whatever level it comes up at. On some setups"
                        + " that's 100.")
                .setPositiveButton(R.string.turn_off, (di, w) -> setRestore(false))
                .setNegativeButton(android.R.string.cancel, null)
                .show();
        d.getButton(AlertDialog.BUTTON_NEGATIVE).requestFocus(); // OK on the remote shouldn't turn it off
    }

    private void setRestore(boolean on) {
        EventLog.i("user turned automatic restore " + (on ? "on" : "off (display only)"));
        store.setRestoreEnabled(on);
        if (on) VolumeGuardService.start(this, "restore turned on"); // restore now if needed
        refresh();
    }

    private void setRaise(boolean on) {
        EventLog.i("user turned volume raising " + (on ? "on" : "off"));
        store.setRaiseEnabled(on);
        if (on) VolumeGuardService.start(this, "raising turned on"); // restore now if needed
        refresh();
        return;
    }

    private void remeasure(String key) {
        VolumeGuard g = GuardHost.peek();
        if (g != null && g.testing()) return;
        EventLog.i("user reset step calibration for " + key + " (was " + store.loadModel(key) + ")");
        store.resetModel(key);
        if (g != null) g.reloadModel();
        Toast.makeText(this, "Step forgotten. The next restore measures it again, or press"
                + " Test restore now.", Toast.LENGTH_LONG).show();
        refresh();
    }

    private void runTest() {
        EventLog.i("user started test restore");
        String why = GuardHost.guard(this).startTest(onTestDone);
        if (why != null) {
            Toast.makeText(this, why, Toast.LENGTH_LONG).show();
            return;
        }
        refresh();
    }

    /** Adds a check row. Returns its button, or a hidden one if it has none. */
    private Button row(Mark mark, String title, String detail, String action, View.OnClickListener click) {
        View r = getLayoutInflater().inflate(R.layout.check_row, checks, false);
        ImageView m = r.findViewById(R.id.mark);
        m.setImageResource(mark == Mark.OK ? R.drawable.ic_mark_ok : mark == Mark.BAD ? R.drawable.ic_mark_bad
                : mark == Mark.WARN ? R.drawable.ic_mark_warn : R.drawable.ic_mark_info);
        m.setImageTintList(ColorStateList.valueOf(getColor(mark == Mark.OK ? R.color.mark_ok
                : mark == Mark.BAD ? R.color.mark_bad
                : mark == Mark.WARN ? R.color.mark_warn : R.color.mark_info)));
        ((TextView) r.findViewById(R.id.title)).setText(title);
        ((TextView) r.findViewById(R.id.detail)).setText(detail);

        Button b = r.findViewById(R.id.action);
        if (action != null) {
            b.setText(action);
            b.setVisibility(View.VISIBLE);
            b.setTag(title); // to restore focus after a rebuild
            b.setOnClickListener(click);
            b.setOnFocusChangeListener(SetupActions.GROW_ON_FOCUS);
        }
        checks.addView(r);
        if (mark.ordinal() > worst.ordinal()) worst = mark;
        if (action != null && firstButton == null) firstButton = b;
        return b;
    }
}
