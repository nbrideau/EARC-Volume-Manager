package io.github.nbrideau.earcvolume;

import android.content.res.ColorStateList;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.app.AppCompatActivity;


/**
    First-run setup: the setup screen's checks, one at a time, in the README's order. Shown
    once after install (and from "Setup guide"). Each step only shows state and offers the
    same actions as the setup screen; skipping is always allowed.
    
    Review/Audit log:

    Dec 5 2026 nbrideau
    
    Notes:
*/
public class SetupWizardActivity extends AppCompatActivity {
    private enum Step { WELCOME, OUTPUT, LEVEL, TEST, DISPLAY, BATTERY, BOOT }

    /** Status refresh while a step is shown: volume, test progress, settings changed elsewhere. */
    private static final long POLL_MS = 500;

    private VolumeStore store;
    private AudioManager am;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable poll = new Runnable() {
        @Override public void run() {
            show(false);
            handler.postDelayed(this, POLL_MS);
        }
    };
    private final Runnable onTestDone = () -> show(true);

    /** The steps shown on this TV: battery only where it can do something. */
    private final List<Step> steps = new ArrayList<>();
    private Step step = Step.WELCOME;
    private TextView progress, title, body, status;
    private ImageView mark;
    private Button action, back, next;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_setup_wizard);
        store = new VolumeStore(this);
        am = getSystemService(AudioManager.class);
        progress = findViewById(R.id.progress);
        title = findViewById(R.id.title);
        body = findViewById(R.id.body);
        status = findViewById(R.id.status);
        mark = findViewById(R.id.mark);
        action = findViewById(R.id.action);
        back = findViewById(R.id.back);
        next = findViewById(R.id.next);
        for (View v : new View[] {action, back, next}) v.setOnFocusChangeListener(SetupActions.GROW_ON_FOCUS);
        back.setOnClickListener(v -> go(-1));
        next.setOnClickListener(v -> go(+1));
        // Back on the remote goes to the previous step; from the first it leaves (shown again next launch).
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override public void handleOnBackPressed() {
                if (steps.indexOf(step) > 0) {
                    go(-1);
                } else {
                    setEnabled(false);
                    getOnBackPressedDispatcher().onBackPressed();
                }
            }
        });
        for (Step st : Step.values()) {
            if (st != Step.BATTERY || SetupActions.batteryOffered(this)) steps.add(st);
        }
        if (savedInstanceState != null) {
            Step saved = Step.valueOf(savedInstanceState.getString("step", Step.WELCOME.name()));
            if (steps.contains(saved)) step = saved;
        }
        EventLog.i("setup wizard opened");
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putString("step", step.name());
    }

    @Override
    protected void onResume() {
        super.onResume();
        show(true);
        handler.postDelayed(poll, POLL_MS);
    }

    @Override
    protected void onPause() {
        handler.removeCallbacks(poll);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        VolumeGuard g = GuardHost.peek();
        if (g != null) g.clearTestListener(onTestDone);
        super.onDestroy();
    }

    private void go(int delta) {
        int i = steps.indexOf(step) + delta;
        if (i >= steps.size()) {
            EventLog.i("setup wizard finished");
            store.setSetupDone();
            finish();
            return;
        }
        if (i < 0) return;
        step = steps.get(i);
        show(true);
    }

    /** Fills in the current step. {@code entering}: also move focus to its first useful button. */
    private void show(boolean entering) {
        int n = steps.size();
        int at = steps.indexOf(step);
        progress.setText("Setup, step " + (at + 1) + " of " + n);
        back.setVisibility(at > 0 ? View.VISIBLE : View.INVISIBLE);

        int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
        AudioDeviceInfo arc = ArcRoute.current(am);
        VolumeGuard g = GuardHost.peek();
        boolean testing = g != null && g.testing();

        // ok: done, Next. Otherwise the step can still be skipped.
        boolean ok;
        int m; // mark drawable
        String t, b, s = null, a = null;
        View.OnClickListener click = null;
        switch (step) {
            case WELCOME:
                ok = true;
                m = R.drawable.ic_mark_info;
                t = "Welcome";
                b = "eARC Volume shows your amplifier's volume on screen, as a number, whenever"
                        + " you change it. It can also bring the amplifier back to your"
                        + " chosen level when the TV wakes.\n\nA"
                        + " few quick steps follow. Use the"
                        + " remote's arrows and OK. You can skip any step and come back later"
                        + " from \"" + getString(R.string.open_wizard) + "\".";
                break;
            case OUTPUT:
                t = "Audio output";
                b = "Your amplifier, soundbar or DAC has to be on the TV's HDMI ARC or eARC port,"
                        + " chosen as the TV's speaker.";
                ok = arc != null;
                if (arc == null) {
                    m = R.drawable.ic_mark_bad;
                    s = "Not HDMI ARC/eARC right now. Connect the amplifier to the HDMI ARC/eARC"
                            + " port and choose it in the TV's sound settings.";
                } else if (ArcRoute.isEarc(arc)) {
                    m = R.drawable.ic_mark_warn;
                    s = "HDMI eARC \"" + arc.getProductName() + "\". eARC hasn't been tested yet:"
                            + " please report how it goes (Diagnostics).";
                } else {
                    m = R.drawable.ic_mark_ok;
                    s = "HDMI ARC \"" + arc.getProductName() + "\"";
                }
                break;
            case LEVEL:
                ok = true;
                m = R.drawable.ic_mark_info;
                t = "Your volume";
                b = "Set the volume you like with the remote, as usual. That's the level the app"
                        + " brings it back to after the TV wakes. Change it whenever you"
                        + " like: the app follows.";
                s = arc == null ? "Waiting for HDMI ARC/eARC (step 2)."
                        : "Saved " + store.getSaved(max) + " of " + max + ", now "
                                + am.getStreamVolume(AudioManager.STREAM_MUSIC) + ".";
                break;
            case TEST: {
                String r = store.lastTestResult();
                t = "Test restore";
                b = "Sends one volume-down press and checks that the TV reports the amplifier's"
                        + " new level, then presses volume-up to put it back (unless raising is"
                        + " off on the setup screen). That's how the app"
                        + " knows it can work on your setup.";
                ok = "OK".equals(r) && !testing;
                if (testing) {
                    m = R.drawable.ic_mark_info;
                    s = "Testing: one volume-down press sent. Watch your amplifier…";
                } else if (r == null) {
                    m = R.drawable.ic_mark_warn;
                    s = "Not run yet.";
                } else {
                    m = ok ? R.drawable.ic_mark_ok
                            : "NO_EFFECT".equals(r) || "TOO_SMALL".equals(r)
                            ? R.drawable.ic_mark_bad : R.drawable.ic_mark_warn;
                    s = store.lastTestMessage();
                }
                a = testing ? "Testing…" : r == null ? "Test restore" : "Test again";
                click = v -> runTest();
                break;
            }
            case DISPLAY: {
                String osd = Diagnostics.osdMode(this);
                t = "Volume display";
                b = "For a proper on-screen volume bar, turn on \"" + getString(R.string.a11y_label)
                        + "\" in Accessibility, then press Back to return here. It does not read"
                        + " your screen.";
                ok = !osd.equals("toast");
                m = ok ? R.drawable.ic_mark_ok : R.drawable.ic_mark_warn;
                s = ok ? "On (" + osd + ")." : "Off: plain pop-up messages only.";
                if (!ok) {
                    a = getString(R.string.open_a11y_settings);
                    click = v -> SetupActions.openAccessibility(this);
                }
                break;
            }
            case BATTERY:
                t = "Battery optimisation";
                b = "Optional. Some TVs stop background apps in standby, and then the volume"
                        + " isn't restored on wake. If yours does, allow the exemption.";
                ok = Diagnostics.ignoringBatteryOptimizations(this);
                m = ok ? R.drawable.ic_mark_ok : R.drawable.ic_mark_info;
                s = ok ? "Exempt: the TV won't put the app to sleep." : "Not exempt (optional).";
                if (!ok) {
                    a = getString(R.string.allow);
                    click = v -> SetupActions.requestBatteryExemption(this);
                }
                break;
            case BOOT:
            default: {
                String page = Diagnostics.vendorPage();
                boolean vendor = page.endsWith(".md");
                t = "Start at boot";
                b = "After a power cut the app has to start soon after the TV does. To check,"
                        + " restart the TV once and open the app again: the \"Start at boot\" row"
                        + " should be green.";
                ok = true;
                long bootS = store.bootStartS();
                boolean onTime = !store.bootLate() && bootS >= 0 && bootS <= EarcVolumeApp.LATE_START_S;
                if (store.bootLate()) {
                    m = R.drawable.ic_mark_bad;
                    s = "Started " + bootS + " s after the last boot: your TV held the"
                            + " app back. Scan the code for the fix.";
                } else if (onTime) {
                    // Measured, so the vendor warning no longer applies (the fix is in, or not needed).
                    m = R.drawable.ic_mark_ok;
                    s = "Started " + bootS + " s after the last boot.";
                } else if (vendor) {
                    m = R.drawable.ic_mark_warn;
                    s = "Your TV's brand is known to hold apps back for minutes after a restart."
                            + " The one-time fix needs a computer with adb: scan the code for it.";
                } else {
                    m = R.drawable.ic_mark_info;
                }
                if (store.bootLate() || (vendor && !onTime)) {
                    a = getString(R.string.how_to_fix);
                    click = v -> QrCode.show(this, getString(R.string.how_to_fix), page);
                }
                break;
            }
        }

        mark.setImageResource(m);
        mark.setImageTintList(ColorStateList.valueOf(getColor(
                m == R.drawable.ic_mark_ok ? R.color.mark_ok
                        : m == R.drawable.ic_mark_bad ? R.color.mark_bad
                        : m == R.drawable.ic_mark_warn ? R.color.mark_warn : R.color.mark_info)));
        title.setText(t);
        body.setText(b);
        status.setText(s);
        status.setVisibility(s != null ? View.VISIBLE : View.GONE);
        boolean last = at == n - 1;
        next.setText(last ? R.string.wizard_finish : ok ? R.string.wizard_next : R.string.wizard_skip);

        boolean hadFocus = action.hasFocus();
        if (a != null) {
            action.setText(a);
            action.setOnClickListener(click);
            action.setVisibility(View.VISIBLE);
            action.setEnabled(!testing);
        } else {
            action.setVisibility(View.GONE);
        }
        // On entering, start on the step's action until it's done; then on Next.
        if (entering || (hadFocus && !action.isEnabled()) || getCurrentFocus() == null) {
            (a != null && !ok && action.isEnabled() ? action : next).requestFocus();
        }
    }

    private void runTest() {
        EventLog.i("user started test restore (setup wizard)");
        String why = GuardHost.guard(this).startTest(onTestDone);
        if (why != null) Toast.makeText(this, why, Toast.LENGTH_LONG).show();
        show(false);
    }
}
