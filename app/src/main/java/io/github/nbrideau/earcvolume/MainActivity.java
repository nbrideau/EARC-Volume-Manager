package io.github.nbrideau.earcvolume;

import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.media.AudioManager;
import android.os.Bundle;
import android.provider.Settings;
import android.util.Log;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

public class MainActivity extends AppCompatActivity {
    private static final String TAG = "EarcVolume";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        Log.d(TAG, "onCreate");
        findViewById(R.id.open_a11y).setOnClickListener(v -> {
            try {
                startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
            } catch (ActivityNotFoundException e) {
                Log.w(TAG, "no accessibility settings screen", e);
            }
        });
        VolumeGuardService.start(this);
    }

    @Override
    protected void onResume() {
        super.onResume();
        AudioManager am = getSystemService(AudioManager.class);
        int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
        boolean a11y = VolumeKeyService.instance != null;
        String osd = a11y ? "accessibility overlay"
                : Settings.canDrawOverlays(this) ? "app overlay"
                : "toast";
        String status = getString(R.string.app_name)
                + "\n\nGuard service running"
                + "\nSaved volume: " + new VolumeStore(this).getSaved(max)
                + "\nCurrent volume: " + am.getStreamVolume(AudioManager.STREAM_MUSIC) + " / " + max
                + "\nAccessibility service: " + (a11y ? "on" : "off (enable \""
                        + getString(R.string.a11y_label) + "\" in Accessibility)")
                + "\nOn-screen display: " + osd;
        ((TextView) findViewById(R.id.status)).setText(status);
    }
}
