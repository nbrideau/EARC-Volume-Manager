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
    
    The window stays attached once added and is hidden by making the view invisible, so a
    pop-up is a text change rather than a new window. It is removed only when the size or
    the window manager changes, or when the accessibility service goes away.

    Comes in sizes ({@link Size}), picked on the setup screen; Compact is about half the
    standard one. The size is read on every show, so a change applies to the next pop-up.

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
    /**
     * Pop-up sizes, in the order the setup screen lists them. Stored by {@link #name()}, so
     * rename the label freely but not the constant. All lengths in dp, text in sp.
     */
    enum Size {
        STANDARD("Standard", 20, 14, 36, 280, 22, 12, 8, 12, 48),
        COMPACT("Compact", 14, 8, 24, 150, 15, 6, 4, 10, 40);

        final String label;
        final int padH, padV, icon, column, textSp, bar, barGap, corner, bottom;

        Size(String label, int padH, int padV, int icon, int column, int textSp, int bar,
                int barGap, int corner, int bottom) {
            this.label = label;
            this.padH = padH;
            this.padV = padV;
            this.icon = icon;
            this.column = column;
            this.textSp = textSp;
            this.bar = bar;
            this.barGap = barGap;
            this.corner = corner;
            this.bottom = bottom;
        }

        /** The stored name as a size; Standard for null or anything unknown. */
        static Size from(String name) {
            for (Size z : values()) if (z.name().equals(name)) return z;
            return STANDARD;
        }
    }

    private static final long HIDE_DELAY_MS = 2500;
    /** Background opacity applied to the theme's surface colour (0-255). */
    private static final int BG_ALPHA = 0xD0;

    private final Context context;
    private final VolumeStore store;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable hide = this::hide;

    private LinearLayout view;
    private ImageView icon;
    private TextView label;
    private ProgressBar bar;
    /** The size {@link #view} was built at. */
    private Size builtSize;
    /** The window manager the view is attached to, or null. */
    private WindowManager attachedTo;
    /** True while the attached view is visible. */
    private boolean visible;

    VolumeOsd(Context context) {
        // The device theme, not the app's, so the OSD looks like the system's own.
        this.context = new ContextThemeWrapper(context, android.R.style.Theme_DeviceDefault);
        this.store = new VolumeStore(context);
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
        return attachedTo != null && visible;
    }

    /** Hides the pop-up; its window stays attached, ready for the next one. */
    @Override
    public void hide() {
        handler.removeCallbacks(hide);
        if (view != null) view.setVisibility(View.INVISIBLE);
        visible = false;
        return;
    }

    /** Removes the window, e.g. when the accessibility service that owns it goes away. */
    @Override
    public void detach() {
        hide();
        if (attachedTo == null) return;
        try {
            attachedTo.removeViewImmediate(view);
        } catch (RuntimeException e) {
            // The accessibility service's window token dies with the service.
            EventLog.w("overlay remove failed", e);
        }
        attachedTo = null;
        return;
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
            Size size = store.osdSize();
            if (view != null && size != builtSize) {
                detach(); // re-added below at the new size
                view = null;
            }
            ensureView(size);
            label.setText(text);
            icon.setImageResource(volume <= 0 ? R.drawable.ic_osd_volume_off
                    : volume * 2 < max ? R.drawable.ic_osd_volume_down
                    : R.drawable.ic_osd_volume_up);
            bar.setMax(max);
            bar.setProgress(volume);
            if (attachedTo != wm) {
                detach();
                wm.addView(view, layoutParams(type, builtSize));
                attachedTo = wm;
            }
            view.setVisibility(View.VISIBLE);
            visible = true;
            handler.removeCallbacks(hide);
            if (autoHide) handler.postDelayed(hide, HIDE_DELAY_MS);
        } catch (RuntimeException e) {
            EventLog.w("overlay failed, using toast", e);
            attachedTo = null;
            visible = false;
            Toast.makeText(context, text, Toast.LENGTH_SHORT).show();
        }
        return;
    }

    private void ensureView(Size z) {
        if (view != null) return;
        builtSize = z;
        TypedArray a = context.obtainStyledAttributes(new int[] {
                android.R.attr.textColorPrimary, android.R.attr.colorBackgroundFloating});
        ColorStateList fg = a.getColorStateList(0);
        int surface = a.getColor(1, 0xFF202020);
        a.recycle();
        if (fg == null) fg = ColorStateList.valueOf(0xFFE8E8E8);
        int iconSize = dp(z.icon);
        view = new LinearLayout(context);
        view.setOrientation(LinearLayout.HORIZONTAL);
        view.setGravity(Gravity.CENTER_VERTICAL);
        view.setPadding(dp(z.padH), dp(z.padV), dp(z.padH), dp(z.padV));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor((surface & 0x00FFFFFF) | (BG_ALPHA << 24));
        bg.setCornerRadius(dp(z.corner));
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
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(dp(z.column),
                LinearLayout.LayoutParams.WRAP_CONTENT);
        clp.leftMargin = dp(z.padV);
        clp.rightMargin = dp(z.padV);
        view.addView(column, clp);

        label = new TextView(context);
        label.setTextColor(fg);
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, z.textSp);
        label.setGravity(Gravity.CENTER_HORIZONTAL);
        column.addView(label, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        bar = new ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(z.bar));
        blp.topMargin = dp(z.barGap);
        column.addView(bar, blp);

        // Right: empty space as wide as the icon, so the text is centred in the window.
        view.addView(new View(context), new LinearLayout.LayoutParams(iconSize, iconSize));
        return;
    }

    private WindowManager.LayoutParams layoutParams(int type, Size z) {
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        lp.y = dp(z.bottom);
        return lp;
    }

    private int dp(int v) {
        return Math.round(v * context.getResources().getDisplayMetrics().density);
    }
}
