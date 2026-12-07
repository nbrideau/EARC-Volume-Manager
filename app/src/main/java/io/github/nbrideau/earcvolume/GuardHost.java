package io.github.nbrideau.earcvolume;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.media.AudioDeviceCallback;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;

import androidx.core.content.ContextCompat;



/**
    Owns the process's one {@link VolumeGuard} and connects it to Android: volume and screen
    broadcasts, ARC device callbacks, volume key presses and the main-thread handler.
 
    It lives in the process, not in {@link VolumeGuardService}, so a restore can start as
    soon as the process does (boot broadcast, accessibility bind). Vendor firmware may hold
    the service itself back: Hisense queues boot-time service starts for ~15 s (ROADMAP B2).
    The service is still started, to keep the process in the foreground. Main thread only.
   
    Review/Audit log:

    Dec 5 2026 nbrideau
    
    Notes:
*/
final class GuardHost {
    private static final String ACTION_VOLUME_CHANGED = "android.media.VOLUME_CHANGED_ACTION";
    private static final String EXTRA_STREAM_TYPE = "android.media.EXTRA_VOLUME_STREAM_TYPE";
    private static final String EXTRA_VALUE = "android.media.EXTRA_VOLUME_STREAM_VALUE";
    private static final String EXTRA_PREV_VALUE = "android.media.EXTRA_PREV_VOLUME_STREAM_VALUE";

    private static GuardHost instance;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final AudioManager audio;
    private final PowerManager power;
    final VolumeGuard guard;
    private final VolumeOsd osd;

    /** The process's guard, set up and listening on first use. */
    static VolumeGuard guard(Context context) {
        if (instance == null) instance = new GuardHost(context.getApplicationContext());
        return instance.guard;
    }

    /** The guard's volume pop-up, for previews; null if the guard isn't set up. */
    static VolumeOsd osd() {
        return instance == null ? null : instance.osd;
    }

    /** The guard if it has been set up, else null. */
    static VolumeGuard peek() {
        return instance == null ? null : instance.guard;
    }

    private GuardHost(Context app) {
        audio = app.getSystemService(AudioManager.class);
        power = app.getSystemService(PowerManager.class);
        osd = new VolumeOsd(app);
        guard = new VolumeGuard(env, new VolumeStore(app), osd, LOG);

        IntentFilter f = new IntentFilter();
        f.addAction(ACTION_VOLUME_CHANGED);
        f.addAction(Intent.ACTION_SCREEN_ON);
        f.addAction(Intent.ACTION_SCREEN_OFF);

        // Protected system broadcasts; only the system can send them.
        ContextCompat.registerReceiver(app, receiver, f, ContextCompat.RECEIVER_EXPORTED);
        audio.registerAudioDeviceCallback(deviceCallback, handler);
    }

    private static final VolumeGuard.Log LOG = new VolumeGuard.Log() {
        @Override public void d(String msg) { EventLog.d(msg); }
        @Override public void i(String msg) { EventLog.i(msg); }
        @Override public void w(String msg) { EventLog.w(msg); }
    };

    private final VolumeGuard.Env env = new VolumeGuard.Env() {
        @Override public long now() { return SystemClock.elapsedRealtime(); }
        @Override public void post(Runnable r, long delayMs) { handler.postDelayed(r, delayMs); }
        @Override public void cancel(Runnable r) { handler.removeCallbacks(r); }
        @Override public int current() { return audio.getStreamVolume(AudioManager.STREAM_MUSIC); }
        @Override public int max() { return audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC); }
        @Override public VolumeGuard.Arc arc() { return ArcRoute.arc(ArcRoute.current(audio)); }
        @Override public boolean interactive() { return power.isInteractive(); }
        @Override public void pressDown() {
            // Relative CEC key press only: never setStreamVolume (TEST_PLAN, U4b).
            audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, 0);
        }
        @Override public void pressUp() {
            audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, 0);
            return;
        }
        @Override public boolean muted() { return audio.isStreamMute(AudioManager.STREAM_MUSIC); }
    };

    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            String action = intent.getAction();
            if (Intent.ACTION_SCREEN_OFF.equals(action)) {
                guard.onScreenOff();
            } else if (Intent.ACTION_SCREEN_ON.equals(action)) {
                guard.onScreenOn();
            } else if (ACTION_VOLUME_CHANGED.equals(action)
                    && intent.getIntExtra(EXTRA_STREAM_TYPE, -1) == AudioManager.STREAM_MUSIC) {
                guard.onVolumeChanged(intent.getIntExtra(EXTRA_PREV_VALUE, -1),
                        intent.getIntExtra(EXTRA_VALUE, -1));
            }
        }
    };

    private final AudioDeviceCallback deviceCallback = new AudioDeviceCallback() {
        @Override
        public void onAudioDevicesAdded(AudioDeviceInfo[] added) {
            AudioDeviceInfo arc = ArcRoute.find(added);
            if (arc != null) guard.onArcAdded(ArcRoute.arc(arc));
        }

        @Override
        public void onAudioDevicesRemoved(AudioDeviceInfo[] removed) {
            if (ArcRoute.find(removed) != null) guard.onArcRemoved();
        }
    };
}
