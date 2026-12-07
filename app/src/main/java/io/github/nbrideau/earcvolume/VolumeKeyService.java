package io.github.nbrideau.earcvolume;

import android.accessibilityservice.AccessibilityService;
import android.content.Intent;
import android.util.Log;
import android.view.accessibility.AccessibilityEvent;

import java.util.Locale;

/**
    Optional accessibility service. Enabled by the user in Settings → Accessibility.
 
    - Provides a TYPE_ACCESSIBILITY_OVERLAY window for the OSD, which needs no adb grant.
    - The system binds it after boot, which may start the guard service earlier than the
      Hisense boot block allows broadcasts to (TEST_PLAN U11).
    - Watches for the system's own volume pop-up opening, so ours can show ~450 ms before
      VOLUME_CHANGED_ACTION arrives (DESIGN.md, "On-screen display").
 
    Volume-key observation was tried and shelved: this TV never passes volume keys to
    accessibility services. See DESIGN.md, "Shelved: instant feedback from volume keys".
   
    Review/Audit log:

    Dec 5 2026 nbrideau
    
    Notes:
*/
public class VolumeKeyService extends AccessibilityService {

    /** Set while the system has this service bound. Main thread only. */
    static VolumeKeyService instance;

    @Override
    protected void onServiceConnected() {
        instance = this;
        EventLog.i("volume key service connected");
        try {
            // May also be the earliest start after boot; harmless if already running.
            VolumeGuardService.start(this, "accessibility");
        } catch (RuntimeException e) {
            EventLog.w("could not start guard service from accessibility", e);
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
        EventLog.i("volume key service disconnected");
        VolumeGuard guard = GuardHost.peek();
        if (guard != null) guard.onOverlayHostLost();
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        // Only systemui window-state events arrive (res/xml/volume_key_service.xml).
        if (event.getEventType() != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return;
        CharSequence cls = event.getClassName();
        if (cls == null || !cls.toString().toLowerCase(Locale.ROOT).contains("volume")) return;
        VolumeGuard guard = GuardHost.peek();
        if (guard != null) guard.onSystemVolumeUi();
        return;
    }

    @Override
    public void onInterrupt() {
    }
}
