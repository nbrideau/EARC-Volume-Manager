package io.github.nbrideau.earcvolume;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.WriterException;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;

import java.util.EnumMap;
import java.util.Map;

/** QR codes for links: most TVs have no browser, and this app has no network access anyway. */
final class QrCode {
    private QrCode() {}

    /** Black on white with a quiet zone, {@code size} pixels square, or null if it won't fit. */
    static Bitmap bitmap(String text, int size) {
        Map<EncodeHintType, Object> hints = new EnumMap<>(EncodeHintType.class);
        hints.put(EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.L); // densest, fine on a screen
        hints.put(EncodeHintType.MARGIN, 2);
        hints.put(EncodeHintType.CHARACTER_SET, "UTF-8");
        BitMatrix m;
        try {
            // Size 0 gives one pixel per module. Scaling it ourselves fills the whole size;
            // ZXing only scales by whole numbers and pads the rest with white, which on a
            // long link can leave the code at three quarters of the space.
            m = new QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, hints);
        } catch (WriterException | IllegalArgumentException e) {
            EventLog.w("QR encode failed for " + text.length() + " chars", e);
            return null;
        }
        int n = m.getWidth(); // square
        int w = Math.max(n, size); // nearest-neighbour; modules may differ by a pixel, scanners don't mind
        int[] px = new int[w * w];
        for (int y = 0; y < w; y++) {
            for (int x = 0; x < w; x++) {
                px[y * w + x] = m.get(x * n / w, y * n / w) ? Color.BLACK : Color.WHITE;
            }
        }
        return Bitmap.createBitmap(px, w, w, Bitmap.Config.ARGB_8888);
    }

    /** A dialog with the link as a QR code and as text. */
    static void show(Context c, String title, String url) {
        int size = (int) (360 * c.getResources().getDisplayMetrics().density);
        ImageView img = new ImageView(c);
        img.setImageBitmap(bitmap(url, size));
        TextView text = new TextView(c);
        text.setText(url);
        text.setPadding(0, 16, 0, 0);
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (24 * c.getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad, pad, 0);
        box.addView(img);
        box.addView(text);
        new AlertDialog.Builder(c)
                .setTitle(title)
                .setView(box)
                .setPositiveButton(android.R.string.ok, null)
                .show();
    }
}
