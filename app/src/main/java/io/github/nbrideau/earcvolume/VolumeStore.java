package io.github.nbrideau.earcvolume;

import android.content.Context;
import android.content.SharedPreferences;

/**
    Persists the user's last chosen ARC/eARC volume, step calibration and the amplifier last
    seen per link, restore
    health, boot-start timing and the volume pop-up's size, in device-protected storage so it is readable before first
    unlock (direct boot).
    
    Review/Audit log:

    Dec 5 2026 nbrideau
    
    Notes:
*/
final class VolumeStore implements VolumeGuard.Store {
    /** Used when nothing is stored yet. Deliberately quiet, never max (DESIGN.md safety rules). */
    static final int DEFAULT_VOLUME = 20;
    /** Restores that stopped for a suspicious reason, in a row, before automatic restore is paused. */
    static final int MAX_STRIKES = 2;

    private static final String PREFS = "volume";
    private static final String KEY_SAVED = "saved_volume";
    private static final String KEY_STRIKES = "restore_strikes";
    private static final String KEY_PAUSED = "restore_paused_reason";
    private static final String KEY_RESTORE_ON = "restore_enabled";
    private static final String KEY_RAISE_ON = "raise_enabled";
    private static final String KEY_ROUTE = "last_route";
    private static final String KEY_BOOT_COUNT = "boot_count";
    private static final String KEY_BOOT_START_S = "boot_start_s";
    private static final String KEY_BOOT_LATE = "boot_late";
    private static final String KEY_TEST_RESULT = "test_result";
    private static final String KEY_TEST_MESSAGE = "test_message";
    private static final String KEY_TEST_AT = "test_at";
    private static final String KEY_SETUP_DONE = "setup_done";
    private static final String KEY_OSD_SIZE = "osd_size";
    private static final String STEP = "step|";
    private static final String SAMPLES = "samples|";
    private static final String WEIGHT = "weight|";
    private static final String USER_DELTA = "user_delta|";
    private static final String AMP = "amp|";

    private final SharedPreferences prefs;

    VolumeStore(Context context) {
        prefs = context.createDeviceProtectedStorageContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    @Override
    public int getSaved(int max) {
        int v = prefs.getInt(KEY_SAVED, -1);
        if (v < 0 || v > max) return Math.min(DEFAULT_VOLUME, max);
        return v;
    }

    @Override
    public boolean hasSaved() {
        return prefs.getInt(KEY_SAVED, -1) >= 0;
    }

    @Override
    public void setSaved(int volume) {
        prefs.edit().putInt(KEY_SAVED, volume).apply();
    }

    // --- step calibration, per amplifier link (ArcRoute.key) ----------------------------

    @Override
    public StepModel loadModel(String key) {
        int samples = prefs.getInt(SAMPLES + key, 0);
        // Older versions stored no weight: count each batch as one press, so new data wins.
        return new StepModel(prefs.getFloat(STEP + key, 0f), samples,
                prefs.getInt(WEIGHT + key, Math.min(samples, StepModel.MAX_HISTORY_PRESSES)),
                prefs.getInt(USER_DELTA + key, 0));
    }

    /** Forgets the step and user-press reference, e.g. after swapping amplifiers. */
    @Override
    public void resetModel(String key) {
        prefs.edit().remove(STEP + key).remove(SAMPLES + key).remove(WEIGHT + key)
                .remove(USER_DELTA + key).apply();
    }

    @Override
    public String lastAmp(String key) {
        return prefs.getString(AMP + key, null);
    }

    @Override
    public void setLastAmp(String key, String amp) {
        prefs.edit().putString(AMP + key, amp).apply();
        return;
    }

    @Override
    public void saveModel(String key, StepModel m) {
        prefs.edit()
                .putFloat(STEP + key, (float) m.step)
                .putInt(SAMPLES + key, m.samples)
                .putInt(WEIGHT + key, m.weight)
                .putInt(USER_DELTA + key, m.minUserDelta)
                .apply();
    }

    // --- restore on/off (the user's choice; the pause below is the app's) ---------------

    /** Off = display only: the app shows and learns the volume but never presses keys. */
    @Override
    public boolean restoreEnabled() {
        return prefs.getBoolean(KEY_RESTORE_ON, true);
    }

    void setRestoreEnabled(boolean on) {
        prefs.edit().putBoolean(KEY_RESTORE_ON, on).apply();
    }

    /** Off = lower only: an amp that wakes quieter stays quiet, and the test doesn't undo its press. */
    @Override
    public boolean raiseEnabled() {
        return prefs.getBoolean(KEY_RAISE_ON, true);
    }

    void setRaiseEnabled(boolean on) {
        prefs.edit().putBoolean(KEY_RAISE_ON, on).apply();
    }

    /** Automatic restore may press keys: switched on and not paused. */
    @Override
    public boolean restoreAllowed() {
        return restoreEnabled() && pausedReason() == null;
    }

    // --- restore health ------------------------------------------------------------------

    /** Records a suspicious stop. Returns true if this pauses automatic restore. */
    @Override
    public boolean addStrike(String reason) {
        int strikes = prefs.getInt(KEY_STRIKES, 0) + 1;
        SharedPreferences.Editor e = prefs.edit().putInt(KEY_STRIKES, strikes);
        boolean pause = strikes >= MAX_STRIKES;
        if (pause) e.putString(KEY_PAUSED, reason);
        e.apply();
        return pause;
    }

    @Override
    public void clearStrikes() {
        if (prefs.getInt(KEY_STRIKES, 0) != 0) prefs.edit().putInt(KEY_STRIKES, 0).apply();
    }

    /** Why automatic restore is paused, or null if it isn't. */
    @Override
    public String pausedReason() {
        return prefs.getString(KEY_PAUSED, null);
    }

    void resume() {
        prefs.edit().remove(KEY_PAUSED).putInt(KEY_STRIKES, 0).apply();
    }

    // --- test restore --------------------------------------------------------------------

    @Override
    public void setLastTest(String result, String message) {
        prefs.edit()
                .putString(KEY_TEST_RESULT, result)
                .putString(KEY_TEST_MESSAGE, message)
                .putLong(KEY_TEST_AT, System.currentTimeMillis())
                .apply();
    }

    /** {@link StepModel.Result} name or "INTERRUPTED" of the last test restore, or null. */
    String lastTestResult() {
        return prefs.getString(KEY_TEST_RESULT, null);
    }

    String lastTestMessage() {
        return prefs.getString(KEY_TEST_MESSAGE, null);
    }

    /** Wall-clock time of the last test restore, or 0. */
    long lastTestAt() {
        return prefs.getLong(KEY_TEST_AT, 0);
    }

    // --- volume pop-up ------------------------------------------------------------------

    VolumeOsd.Size osdSize() {
        return VolumeOsd.Size.from(prefs.getString(KEY_OSD_SIZE, null));
    }

    void setOsdSize(VolumeOsd.Size size) {
        prefs.edit().putString(KEY_OSD_SIZE, size.name()).apply();
        return;
    }

    // --- first-run setup wizard ----------------------------------------------------------

    boolean setupDone() {
        return prefs.getBoolean(KEY_SETUP_DONE, false);
    }

    void setSetupDone() {
        prefs.edit().putBoolean(KEY_SETUP_DONE, true).apply();
    }

    // --- diagnostics ---------------------------------------------------------------------

    @Override
    public void setLastRoute(String route) {
        prefs.edit().putString(KEY_ROUTE, route).apply();
    }

    String lastRoute() {
        return prefs.getString(KEY_ROUTE, null);
    }

    /** Boot count of the last boot this app ran in, or -1. */
    int bootCount() {
        return prefs.getInt(KEY_BOOT_COUNT, -1);
    }

    void setBootStart(int bootCount, long uptimeS, boolean late) {
        prefs.edit()
                .putInt(KEY_BOOT_COUNT, bootCount)
                .putLong(KEY_BOOT_START_S, uptimeS)
                .putBoolean(KEY_BOOT_LATE, late)
                .apply();
    }

    /** Seconds after boot that the app first started in the last recorded boot, or -1. */
    long bootStartS() {
        return prefs.getLong(KEY_BOOT_START_S, -1);
    }

    boolean bootLate() {
        return prefs.getBoolean(KEY_BOOT_LATE, false);
    }
}
