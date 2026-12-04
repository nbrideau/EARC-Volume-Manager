package io.github.nbrideau.earcvolume;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.media.AudioManager;
import android.os.SystemClock;
import android.util.Log;
import android.view.KeyEvent;

/**
 * Debug-only: tries one volume-DOWN method per broadcast so we can see which
 * app-level API reaches the amp over CEC (TEST_PLAN U4b). Never raises volume.
 *
 *   adb shell am broadcast -n io.github.nbrideau.earcvolume/.ProbeReceiver \
 *       -a io.github.nbrideau.earcvolume.PROBE --ei method N
 */
public class ProbeReceiver extends BroadcastReceiver {
    private static final String TAG = "EarcVolume";
    private static final int FLAG_FROM_KEY = 0x1000; // hidden AudioManager.FLAG_FROM_KEY

    @Override
    public void onReceive(Context context, Intent intent) {
        AudioManager am = context.getSystemService(AudioManager.class);
        int method = intent.getIntExtra("method", -1);
        int before = am.getStreamVolume(AudioManager.STREAM_MUSIC);
        String name;
        try {
            switch (method) {
                case 1:
                    name = "adjustStreamVolume FROM_KEY|SHOW_UI";
                    am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER,
                            FLAG_FROM_KEY | AudioManager.FLAG_SHOW_UI);
                    break;
                case 2:
                    name = "adjustSuggestedStreamVolume FROM_KEY|SHOW_UI";
                    am.adjustSuggestedStreamVolume(AudioManager.ADJUST_LOWER,
                            AudioManager.USE_DEFAULT_STREAM_TYPE, FLAG_FROM_KEY | AudioManager.FLAG_SHOW_UI);
                    break;
                case 3: {
                    name = "dispatchMediaKeyEvent VOLUME_DOWN";
                    long t = SystemClock.uptimeMillis();
                    am.dispatchMediaKeyEvent(new KeyEvent(t, t, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_VOLUME_DOWN, 0));
                    am.dispatchMediaKeyEvent(new KeyEvent(t, t + 50, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_VOLUME_DOWN, 0));
                    break;
                }
                case 4:
                    name = "setStreamVolume current-6 SHOW_UI";
                    am.setStreamVolume(AudioManager.STREAM_MUSIC, Math.max(0, before - 6), AudioManager.FLAG_SHOW_UI);
                    break;
                case 5:
                    name = "adjustStreamVolume flags=0";
                    am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, 0);
                    break;
                default:
                    Log.w(TAG, "probe: unknown method " + method);
                    return;
            }
            Log.i(TAG, "probe " + method + " (" + name + ") sent, before=" + before);
        } catch (Throwable e) {
            Log.e(TAG, "probe " + method + " threw", e);
        }
    }
}
