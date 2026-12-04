package io.github.nbrideau.earcvolume;

import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Builds a "new device report" link with the diagnostics filled in, short enough for a QR
 * code a phone can scan across the room. It opens the issue form
 * {@code .github/ISSUE_TEMPLATE/device-report.yml}; GitHub prefills a form field from the
 * query parameter named after its id ({@link #FIELD}). The TV sends nothing: the user scans it, reads the issue
 * on their phone, and decides whether to submit. No Android dependencies (unit-tested).
 */
final class IssueLink {
    static final String NEW_ISSUE = "https://github.com/nbrideau/EARC-Volume-Manager/issues/new";
    static final String TEMPLATE = "device-report.yml";
    /** The form's diagnostics textarea id. Rendered as a code block, so no fences needed. */
    static final String FIELD = "diagnostics";
    /** Longest link we put in a QR code. ~1800 bytes is a version 30-ish code, fine on a TV screen. */
    static final int MAX_URL = 1800;

    private static final Pattern EVENT = Pattern.compile(
            "^\\d{4}-\\d\\d-\\d\\d (\\d\\d:\\d\\d:\\d\\d)\\.\\d+ up=(\\d+)(?:\\.\\d+)? (\\w) (.*)$");

    private IssueLink() {}

    /**
     * {@code events} oldest first. Debug lines are dropped, then the newest that fit within
     * {@code maxUrl} are kept.
     */
    static String build(String title, String report, List<String> events, int maxUrl) {
        List<String> kept = new ArrayList<>();
        String url = url(title, body(report, kept));
        for (int i = events.size() - 1; i >= 0; i--) {
            String e = shorten(events.get(i));
            if (e == null) continue;
            kept.add(0, e);
            String next = url(title, body(report, kept));
            if (next.length() > maxUrl) {
                kept.remove(0);
                break;
            }
            url = next;
        }
        return url;
    }

    /** {@code 16:39:58 up=4835 I message}, or null for debug lines. Unparsed lines pass through. */
    static String shorten(String line) {
        Matcher m = EVENT.matcher(line);
        if (!m.matches()) return line.isEmpty() ? null : line;
        if ("D".equals(m.group(3))) return null;
        return m.group(1) + " up=" + m.group(2) + " " + m.group(3) + " " + m.group(4);
    }

    static String body(String report, List<String> events) {
        StringBuilder b = new StringBuilder(report.trim()).append('\n');
        if (!events.isEmpty()) {
            b.append("\nRecent events:\n");
            for (String e : events) b.append(e).append('\n');
        }
        return b.toString();
    }

    private static String url(String title, String body) {
        return NEW_ISSUE + "?template=" + TEMPLATE + "&title=" + enc(title)
                + "&" + FIELD + "=" + enc(body);
    }

    private static String enc(String s) {
        try {
            return URLEncoder.encode(s, "UTF-8");
        } catch (UnsupportedEncodingException e) {
            throw new AssertionError(e);
        }
    }
}
