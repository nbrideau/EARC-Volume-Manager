package io.github.nbrideau.earcvolume;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * Persists the user's last chosen ARC/eARC volume in device-protected storage,
 * so it is readable before first unlock (direct boot).
 */
final class VolumeStore {
    /** Used when nothing is stored yet. Deliberately quiet, never max (DESIGN.md safety rules). */
    static final int DEFAULT_VOLUME = 20;

    private static final String PREFS = "volume";
    private static final String KEY_SAVED = "saved_volume";

    private final SharedPreferences prefs;

    VolumeStore(Context context) {
        prefs = context.createDeviceProtectedStorageContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    int getSaved(int max) {
        int v = prefs.getInt(KEY_SAVED, -1);
        if (v < 0 || v > max) return Math.min(DEFAULT_VOLUME, max);
        return v;
    }

    void setSaved(int volume) {
        prefs.edit().putInt(KEY_SAVED, volume).apply();
    }
}
