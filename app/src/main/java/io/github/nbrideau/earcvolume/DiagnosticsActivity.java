package io.github.nbrideau.earcvolume;

import android.graphics.Bitmap;
import android.os.Bundle;
import android.view.View;
import android.widget.ImageView;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

import java.util.List;


/**
    What the app knows about this setup, the recent event log (readable on release builds,
    where {@code run-as} doesn't work), and a QR code that opens a prefilled GitHub issue on
    the user's phone. Nothing leaves the TV: the app has no network permission.

    Review/Audit log:

    Dec 5 2026 nbrideau
    
    Notes:
*/
public class DiagnosticsActivity extends AppCompatActivity {
    /** Event lines shown on screen. The full log is in {@code dumpsys} (see VolumeGuardService). */
    private static final int SHOWN_EVENTS = 200;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_diagnostics);
        TextView text = findViewById(R.id.diag_text);
        ImageView qr = findViewById(R.id.diag_qr);
        text.setText(R.string.loading);
        int size = (int) (310 * getResources().getDisplayMetrics().density);

        new Thread(() -> {
            String report = Diagnostics.report(this);
            List<String> events = EventLog.tail(SHOWN_EVENTS);
            String link = Diagnostics.issueLink(this);
            Bitmap bmp = QrCode.bitmap(link, size);
            StringBuilder s = new StringBuilder(report).append("\nRecent events (newest last):\n");
            for (String e : events) s.append(e).append('\n');
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                text.setText(s);
                qr.setImageBitmap(bmp);
                // Start at the newest events.
                ScrollView scroll = findViewById(R.id.diag_scroll);
                scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));
            });
            EventLog.d("diagnostics shown; issue link " + link.length() + " chars");
        }, "diagnostics").start();
    }
}
