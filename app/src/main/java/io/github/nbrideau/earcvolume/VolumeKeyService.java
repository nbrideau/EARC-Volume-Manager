package io.github.nbrideau.earcvolume;

import android.accessibilityservice.AccessibilityService;
import android.content.Intent;
import android.util.Log;
import android.view.accessibility.AccessibilityEvent;

/**
 * Optional accessibility service. Enabled by the user in Settings → Accessibility.
 *
 * - Provides a TYPE_ACCESSIBILITY_OVERLAY window for the OSD, which needs no adb grant.
 * - The system binds it after boot, which may start the guard service earlier than the
 *   Hisense boot block allows broadcasts to (TEST_PLAN U11).
 *
 * Volume-key observation was tried and shelved: this TV never passes volume keys to
 * accessibility services. See DESIGN.md, "Shelved: instant feedback from volume keys".
 */
public class VolumeKeyService extends AccessibilityService {
    private static final String TAG = "EarcVolume";

    /** Set while the system has this service bound. Main thread only. */
    static VolumeKeyService instance;

    @Override
    protected void onServiceConnected() {
        instance = this;
        Log.i(TAG, "volume key service connected");
        try {
            // May also be the earliest start after boot; harmless if already running.
            VolumeGuardService.start(this);
        } catch (RuntimeException e) {
            Log.w(TAG, "could not start guard service from accessibility", e);
        }
    }

    @Override
    public boolean onUnbind(Intent intent) {
        disconnect();
        return super.onUnbind(intent);
    }

    @Override
    public void onDestroy() {
        disconnect();
        super.onDestroy();
    }

    private void disconnect() {
        if (instance != this) return;
        instance = null;
        Log.i(TAG, "volume key service disconnected");
        VolumeGuardService guard = VolumeGuardService.instance;
        if (guard != null) guard.onOverlayHostLost();
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
    }

    @Override
    public void onInterrupt() {
    }
}
