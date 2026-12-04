package io.github.nbrideau.earcvolume;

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
        VolumeGuardService.start(this);
    }

    @Override
    protected void onResume() {
        super.onResume();
        AudioManager am = getSystemService(AudioManager.class);
        int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
        String status = getString(R.string.app_name)
                + "\n\nGuard service running"
                + "\nSaved volume: " + new VolumeStore(this).getSaved(max)
                + "\nCurrent volume: " + am.getStreamVolume(AudioManager.STREAM_MUSIC) + " / " + max
                + "\nOn-screen display: " + (Settings.canDrawOverlays(this) ? "overlay" : "toast (grant overlay via adb)");
        ((TextView) findViewById(R.id.status)).setText(status);
    }
}
