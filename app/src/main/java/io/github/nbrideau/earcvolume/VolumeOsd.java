package io.github.nbrideau.earcvolume;

import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.TypedArray;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.Log;
import android.util.TypedValue;
import android.view.ContextThemeWrapper;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;


/**
    Small, non-focusable on-screen volume indicator, bottom centre. Colours come from the
    device's own theme (Theme.DeviceDefault): primary text colour for text and icon,
    floating-surface colour (made semi-transparent) for the background, and the system
    progress bar in the device accent colour.
 
    <pre>
      ┌──────────────────────────────────────┐
      │ 🔊            Volume 31              │
      │         ▕██████░░░░░░░░░░░░▏         │
      └──────────────────────────────────────┘
    </pre>
    UI mockup in a code block? I like it - nbrideau
    
    Window, in order of preference:
    1. accessibility overlay, when {@link VolumeKeyService} is enabled (no adb needed);
    2. application overlay, when SYSTEM_ALERT_WINDOW is granted
       (adb: appops set &lt;pkg&gt; SYSTEM_ALERT_WINDOW allow);
    3. Toast.
   
    Review/Audit log:

    Dec 5 2026 nbrideau
    
    Notes:
*/
final class VolumeOsd implements VolumeGuard.Display {
    private static final long HIDE_DELAY_MS = 2500;
    /** Background opacity applied to the theme's surface colour (0-255). */
    private static final int BG_ALPHA = 0xD0;

    private final Context context;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable hide = this::hide;

    private LinearLayout view;
    private ImageView icon;
    private TextView label;
    private ProgressBar bar;
    /** The window manager the view is attached to, or null. */
    private WindowManager attachedTo;

    VolumeOsd(Context context) {
        // The device theme, not the app's, so the OSD looks like the system's own.
        this.context = new ContextThemeWrapper(context, android.R.style.Theme_DeviceDefault);
    }

    /** Normal display: the target volume. Hides itself after a moment. */
    @Override
    public void show(int volume, int max) {
        display(context.getString(R.string.osd_volume, volume), volume, max, true);
    }

    /**
     * Shown while a restore is running: "Restoring to {@code target}" with the bar (and icon) at
     * the {@code current} level, so repeat calls show progress. Stays up until the next
     * {@link #show} or {@link #hide}.
     */
    @Override
    public void showRestoring(int target, int current, int max) {
        display(context.getString(R.string.osd_restoring, target), Math.max(current, 0), max, false);
    }

    boolean isShowing() {
        return attachedTo != null;
    }

    @Override
    public void hide() {
        handler.removeCallbacks(hide);
        if (attachedTo == null) return;
        try {
            attachedTo.removeViewImmediate(view);
        } catch (RuntimeException e) {
            // The accessibility service's window token dies with the service.
            EventLog.w("overlay remove failed", e);
        }
        attachedTo = null;
    }

    private void display(String text, int volume, int max, boolean autoHide) {
        WindowManager wm;
        int type;
        VolumeKeyService a11y = VolumeKeyService.instance;
        if (a11y != null) {
            wm = a11y.getSystemService(WindowManager.class);
            type = WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY;
        } else if (Settings.canDrawOverlays(context)) {
            wm = context.getSystemService(WindowManager.class);
            type = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY;
        } else {
            Toast.makeText(context, text, Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            ensureView();
            label.setText(text);
            icon.setImageResource(volume <= 0 ? R.drawable.ic_osd_volume_off
                    : volume * 2 < max ? R.drawable.ic_osd_volume_down
                    : R.drawable.ic_osd_volume_up);
            bar.setMax(max);
            bar.setProgress(volume);
            if (attachedTo != wm) {
                hide();
                wm.addView(view, layoutParams(type));
                attachedTo = wm;
            }
            handler.removeCallbacks(hide);
            if (autoHide) handler.postDelayed(hide, HIDE_DELAY_MS);
        } catch (RuntimeException e) {
            EventLog.w("overlay failed, using toast", e);
            attachedTo = null;
            Toast.makeText(context, text, Toast.LENGTH_SHORT).show();
        }
    }

    private void ensureView() {
        if (view != null) return;
        TypedArray a = context.obtainStyledAttributes(new int[] {
                android.R.attr.textColorPrimary, android.R.attr.colorBackgroundFloating});
        ColorStateList fg = a.getColorStateList(0);
        int surface = a.getColor(1, 0xFF202020);
        a.recycle();
        if (fg == null) fg = ColorStateList.valueOf(0xFFE8E8E8);
        int iconSize = dp(36);
        view = new LinearLayout(context);
        view.setOrientation(LinearLayout.HORIZONTAL);
        view.setGravity(Gravity.CENTER_VERTICAL);
        view.setPadding(dp(20), dp(14), dp(20), dp(14));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor((surface & 0x00FFFFFF) | (BG_ALPHA << 24));
        bg.setCornerRadius(dp(12));
        view.setBackground(bg);

        // Left: icon.
        icon = new ImageView(context);
        icon.setImageResource(R.drawable.ic_osd_volume_up);
        icon.setImageTintList(fg);
        view.addView(icon, new LinearLayout.LayoutParams(iconSize, iconSize));

        // Middle: centred text above the bar.
        LinearLayout column = new LinearLayout(context);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setGravity(Gravity.CENTER_HORIZONTAL);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(dp(280),
                LinearLayout.LayoutParams.WRAP_CONTENT);
        clp.leftMargin = dp(12);
        clp.rightMargin = dp(12);
        view.addView(column, clp);

        label = new TextView(context);
        label.setTextColor(fg);
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        label.setGravity(Gravity.CENTER_HORIZONTAL);
        column.addView(label, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        bar = new ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(12));
        blp.topMargin = dp(8);
        column.addView(bar, blp);

        // Right: empty space as wide as the icon, so the text is centred in the window.
        view.addView(new View(context), new LinearLayout.LayoutParams(iconSize, iconSize));
    }

    private WindowManager.LayoutParams layoutParams(int type) {
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        lp.y = dp(48);
        return lp;
    }

    private int dp(int v) {
        return Math.round(v * context.getResources().getDisplayMetrics().density);
    }
}
