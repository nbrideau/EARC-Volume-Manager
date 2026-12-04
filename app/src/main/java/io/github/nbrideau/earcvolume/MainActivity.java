package io.github.nbrideau.earcvolume;

import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

import java.util.Locale;

public class MainActivity extends AppCompatActivity {
    private static final String VENDOR_DOCS =
            "https://github.com/nbrideau/EARC-Volume-Manager/blob/main/docs/vendors/";
    /** Brands with a page in docs/vendors/. */
    private static final String[] VENDOR_PAGES = {"hisense"};

    private VolumeStore store;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        EventLog.d("onCreate");
        store = new VolumeStore(this);
        findViewById(R.id.open_a11y).setOnClickListener(v -> {
            try {
                startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
            } catch (ActivityNotFoundException e) {
                EventLog.w("no accessibility settings screen", e);
            }
        });
        findViewById(R.id.resume_restore).setOnClickListener(v -> {
            EventLog.i("user resumed automatic restore (was paused: " + store.pausedReason() + ")");
            store.resume();
            VolumeGuardService.start(this); // restore now if needed
            refresh();
        });
        VolumeGuardService.start(this);
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
    }

    private void refresh() {
        AudioManager am = getSystemService(AudioManager.class);
        int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
        boolean a11y = VolumeKeyService.instance != null;
        String osd = a11y ? "accessibility overlay"
                : Settings.canDrawOverlays(this) ? "app overlay"
                : "toast";
        AudioDeviceInfo arc = ArcRoute.current(am);
        String paused = store.pausedReason();

        StringBuilder s = new StringBuilder(getString(R.string.app_name)).append("\n\n");
        s.append(paused == null ? "Automatic restore on" : "Automatic restore PAUSED\n  " + paused);
        s.append("\nSaved volume: ").append(store.getSaved(max));
        s.append("\nCurrent volume: ").append(am.getStreamVolume(AudioManager.STREAM_MUSIC))
                .append(" / ").append(max);
        s.append("\nRoute: ");
        if (arc != null) {
            s.append(ArcRoute.isEarc(arc) ? "HDMI eARC (untested)" : "HDMI ARC");
            StepModel m = store.loadModel(ArcRoute.key(arc));
            s.append("\nAmp step: ").append(m.known()
                    ? String.format(Locale.US, "%.1f per press (from %d restore batches)", m.step, m.samples)
                    : "not measured yet");
        } else {
            String last = store.lastRoute();
            s.append("not ARC/eARC").append(last != null ? " (last: " + last + ")" : "");
        }
        s.append("\nAccessibility service: ").append(a11y ? "on" : "off (enable \""
                + getString(R.string.a11y_label) + "\" in Accessibility)");
        s.append("\nOn-screen display: ").append(osd);
        long bootS = store.bootStartS();
        if (bootS >= 0) {
            s.append("\nLast boot: started ").append(bootS).append(" s after boot");
            if (store.bootLate()) {
                s.append(" (LATE)\n  Your TV kept the app from starting at boot, so the volume"
                        + " wasn't restored right away.\n  Fix: ").append(vendorPage());
            }
        }
        ((TextView) findViewById(R.id.status)).setText(s);
        findViewById(R.id.resume_restore).setVisibility(paused != null ? View.VISIBLE : View.GONE);
    }

    private static String vendorPage() {
        String brand = Build.BRAND.toLowerCase(Locale.ROOT);
        for (String v : VENDOR_PAGES) {
            if (brand.contains(v)) return VENDOR_DOCS + v + ".md";
        }
        return VENDOR_DOCS;
    }
}
