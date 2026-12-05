package io.github.nbrideau.earcvolume;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;
import androidx.core.content.ContextCompat;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.WriterException;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;

import java.util.EnumMap;
import java.util.Map;


/**
    QR codes for links: most TVs have no browser, and this app has no network access anyway.

    Review/Audit log:

    Dec 5 2026 nbrideau
    
    Notes:
*/
final class QrCode {
    private QrCode() {}

    /** Black on white with a quiet zone, at most {@code size} pixels square, or null if it won't fit. */
    static Bitmap bitmap(String text, int size) {
        Map<EncodeHintType, Object> hints = new EnumMap<>(EncodeHintType.class);
        hints.put(EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.L); // densest, fine on a screen
        hints.put(EncodeHintType.MARGIN, 2);
        hints.put(EncodeHintType.CHARACTER_SET, "UTF-8");
        BitMatrix m;
        try {
            // Size 0 gives one pixel per module; we scale it ourselves. ZXing would pad the
            // leftover to the requested size, which can be wider than the quiet zone needs.
            m = new QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, hints);
        } catch (WriterException | IllegalArgumentException e) {
            EventLog.w("QR encode failed for " + text.length() + " chars", e);
            return null;
        }
        // Whole pixels per module, so the result can be a little under size. Uneven modules
        // (some 4 px, some 5) stopped zxing finding a 117-module code on a TV screenshot.
        int n = m.getWidth(); // square
        int scale = Math.max(1, size / n), w = n * scale;
        int[] px = new int[w * w];
        for (int y = 0; y < w; y++) {
            for (int x = 0; x < w; x++) {
                px[y * w + x] = m.get(x / scale, y / scale) ? Color.BLACK : Color.WHITE;
            }
        }
        return Bitmap.createBitmap(px, w, w, Bitmap.Config.ARGB_8888);
    }

    /** A dialog with the link as a QR code and as text. Small enough that the link still fits under it on a TV
     * (the dialog tops out around 380dp of a 540dp screen). */
    static void show(Context c, String title, String url) {
        float dp = c.getResources().getDisplayMetrics().density;
        ImageView img = new ImageView(c);
        img.setImageBitmap(bitmap(url, (int) (200 * dp)));
        img.setBackgroundColor(Color.WHITE); // short links come out a few px under size
        img.setScaleType(ImageView.ScaleType.CENTER);
        TextView text = new TextView(c);
        text.setText(url);
        text.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        text.setTextColor(ContextCompat.getColor(c, R.color.text_secondary));
        text.setGravity(Gravity.CENTER_HORIZONTAL);
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        int pad = (int) (24 * dp);
        box.setPadding(pad, (int) (8 * dp), pad, 0);
        box.addView(img, new LinearLayout.LayoutParams((int) (200 * dp), (int) (200 * dp)));
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        tlp.topMargin = (int) (12 * dp);
        box.addView(text, tlp);
        new MaterialAlertDialogBuilder(c)
                .setTitle(title)
                .setView(box)
                .setPositiveButton(android.R.string.ok, null)
                .show()
                .getButton(AlertDialog.BUTTON_POSITIVE).requestFocus(); // else nothing looks focused
    }
}
