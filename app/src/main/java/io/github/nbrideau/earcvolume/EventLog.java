package io.github.nbrideau.earcvolume;

import android.content.Context;
import android.os.SystemClock;
import android.util.Log;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
    Logcat plus a persistent event log, so unattended events (overnight wakes, boots, crashes)
    can be read back later. Logcat alone loses them: this TV only keeps error-level logs by
    default, the ring buffer rolls over, and wireless ADB drops in standby.
 
    The file lives in device-protected storage (writable before first unlock) and rotates at
    {@link #MAX_BYTES} to {@code events.1.log}. Read it with {@code scripts/pull-events.sh}.
    Each line: wall-clock time, uptime in seconds (the wall clock can be wrong right after boot,
    before network time), level, message.
    
    Release builds can't use {@code run-as}, so the log is also readable through the
    diagnostics screen and {@code dumpsys} ({@link #tail}).
   
    Review/Audit log:

    Dec 5 2026 nbrideau
    
    Notes:
    Ewww EventLog.d() .i() .w() ... Not a fan, it can live for now though.
 */
final class EventLog {
    static final String TAG = "EarcVolume";
    static final String FILE = "events.log";
    static final String OLD_FILE = "events.1.log";
    private static final long MAX_BYTES = 1024 * 1024;

    private static final Object lock = new Object();
    private static final ExecutorService writer = Executors.newSingleThreadExecutor();
    private static final SimpleDateFormat TIME =
            new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US);
    private static File dir;

    private EventLog() {}

    /** Safe to call repeatedly from any component; the first call sets up the file. */
    static void init(Context context) {
        synchronized (lock) {
            if (dir != null) return;
            dir = context.createDeviceProtectedStorageContext().getFilesDir();
        }
        Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, e) -> {
            StringWriter trace = new StringWriter();
            e.printStackTrace(new PrintWriter(trace));
            // Synchronous: the process is about to die.
            write(line("E", "crash on " + thread.getName() + ": " + trace));
            if (previous != null) previous.uncaughtException(thread, e);
        });
    }

    static void d(String msg) {
        Log.d(TAG, msg);
        append("D", msg);
    }

    static void i(String msg) {
        Log.i(TAG, msg);
        append("I", msg);
    }

    static void w(String msg) {
        Log.w(TAG, msg);
        append("W", msg);
    }

    static void w(String msg, Throwable t) {
        Log.w(TAG, msg, t);
        append("W", msg + ": " + t);
    }

    /**
     * The last {@code max} lines across both files, oldest first. Waits briefly for queued
     * lines to be written. Reads files: call off the main thread.
     */
    static List<String> tail(int max) {
        try {
            writer.submit(() -> {}).get(2, TimeUnit.SECONDS);
        } catch (Exception ignored) {
            // read what's there
        }
        ArrayDeque<String> lines = new ArrayDeque<>();
        synchronized (lock) {
            if (dir != null) {
                readInto(new File(dir, OLD_FILE), lines, max);
                readInto(new File(dir, FILE), lines, max);
            }
        }
        return new ArrayList<>(lines);
    }

    private static void readInto(File file, ArrayDeque<String> lines, int max) {
        if (!file.exists()) return;
        try (BufferedReader in = new BufferedReader(new InputStreamReader(
                new FileInputStream(file), StandardCharsets.UTF_8))) {
            for (String l; (l = in.readLine()) != null; ) {
                lines.addLast(l);
                if (lines.size() > max) lines.removeFirst();
            }
        } catch (IOException e) {
            Log.e(TAG, "event log read failed", e);
        }
    }

    private static void append(String level, String msg) {
        String line = line(level, msg); // timestamp now, not when the writer gets to it
        writer.execute(() -> write(line));
    }

    private static String line(String level, String msg) {
        String time;
        synchronized (TIME) {
            time = TIME.format(new Date());
        }
        return String.format(Locale.US, "%s up=%.1f %s %s\n",
                time, SystemClock.elapsedRealtime() / 1000.0, level, msg);
    }

    private static void write(String line) {
        synchronized (lock) {
            if (dir == null) return;
            File file = new File(dir, FILE);
            if (file.length() > MAX_BYTES) {
                File old = new File(dir, OLD_FILE);
                //noinspection ResultOfMethodCallIgnored
                old.delete();
                //noinspection ResultOfMethodCallIgnored
                file.renameTo(old);
            }
            try (OutputStream out = new FileOutputStream(file, true)) {
                out.write(line.getBytes(StandardCharsets.UTF_8));
            } catch (IOException e) {
                Log.e(TAG, "event log write failed", e);
            }
        }
    }
}
