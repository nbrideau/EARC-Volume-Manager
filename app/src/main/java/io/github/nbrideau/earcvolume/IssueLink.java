package io.github.nbrideau.earcvolume;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;



/**
    Builds a "new device report" link with the diagnostics filled in, short enough for a QR
    code a phone scans quickly. It opens the issue form
    {@code .github/ISSUE_TEMPLATE/device-report.yml}; GitHub prefills a form field from the
    query parameter named after its id ({@link #FIELD}). The TV sends nothing: the user scans
    it, reads the issue on their phone, and decides whether to submit. No Android dependencies
    (unit-tested).
 
    <p>Every character counts: QR size grows with the link, and a big code is slow to scan
    from across a room. So the events are condensed ({@link #condense}) and only characters
    that a query string can't carry are escaped ({@link #enc}).
   
    Review/Audit log:

    Dec 5 2026 nbrideau
    
    Notes:
    Glad I didn't write this. This is the type of stuff that takes the fun out of coding.
*/
final class IssueLink {
    static final String NEW_ISSUE = "https://github.com/nbrideau/EARC-Volume-Manager/issues/new";
    static final String TEMPLATE = "device-report.yml";
    /** The form's diagnostics textarea id. Rendered as a code block, so no fences needed. */
    static final String FIELD = "diagnostics";
    /** The form's TV input id. Prefilled with brand and model; the user can refine it. */
    static final String TV_FIELD = "tv";
    /**
     * Longest link we put in a QR code. 1200 bytes is a version 25 code (121 modules with
     * the quiet zone), 5 px per module in the diagnostics screen's 310dp frame on a 1080p TV.
     * 1000 scanned within a second; the old 1800 (version 31, 141 modules) took several.
     */
    static final int MAX_URL = 1200;

    /** EventLog line: date, time to the second, level, message. Uptime and millis dropped. */
    private static final Pattern EVENT = Pattern.compile(
            "^(\\d{4}-\\d\\d-\\d\\d) (\\d\\d:\\d\\d:\\d\\d)\\.\\d+ up=\\S+ (\\w) (.*)$"); // LOL
    /** Characters left as-is besides letters and digits: legal in a query value (RFC 3986). */
    private static final String SAFE = "-._~!$'()*,;:@/?=";
    private static final char[] HEX = "0123456789ABCDEF".toCharArray();

    private IssueLink() {}

    /** One condensed event. {@code date} is null for continuation lines (stack traces). */
    static final class Line {
        final String date;
        final String head;
        final String msg;
        int count = 1;

        Line(String date, String head, String msg) {
            this.date = date;
            this.head = head;
            this.msg = msg;
        }

        @Override
        public String toString() {
            return head + msg + (count > 1 ? " (x" + count + ")" : "");
        }
    }

    /**
     * {@code events} oldest first. Debug lines are dropped, then the newest that fit within
     * {@code maxUrl} are kept.
     */
    static String build(String title, String tv, String report, List<String> events, int maxUrl) {
        List<Line> all = condense(events);
        String url = url(title, tv, body(report, ""));
        for (int k = 1; k <= all.size(); k++) {
            String next = url(title, tv, body(report, render(all.subList(all.size() - k, all.size()))));
            if (next.length() > maxUrl) break;
            url = next;
        }
        return url;
    }

    /**
     * Drops debug lines, shortens the timestamp to {@code HH:MM:SS} (the date is printed once
     * per day by {@link #render}), omits the level for info lines, and folds a message
     * repeated back to back into one line with a count.
     */
    static List<Line> condense(List<String> events) {
        List<Line> out = new ArrayList<>();
        for (String e : events) {
            if (e.isEmpty()) continue;
            Matcher m = EVENT.matcher(e);
            if (!m.matches()) {
                out.add(new Line(null, "", e));
                continue;
            }
            String level = m.group(3);
            if ("D".equals(level)) continue;
            Line last = out.isEmpty() ? null : out.get(out.size() - 1);
            if (last != null && m.group(1).equals(last.date) && m.group(4).equals(last.msg)) {
                last.count++;
                continue;
            }
            out.add(new Line(m.group(1), m.group(2) + ("I".equals(level) ? " " : " " + level + " "),
                    m.group(4)));
        }
        return out;
    }

    /** One line per event, with a {@code [yyyy-mm-dd]} line wherever the date changes. */
    static String render(List<Line> lines) {
        StringBuilder b = new StringBuilder();
        String day = null;
        for (Line l : lines) {
            if (l.date != null && !l.date.equals(day)) {
                day = l.date;
                b.append('[').append(day).append("]\n");
            }
            b.append(l).append('\n');
        }
        return b.toString();
    }

    static String body(String report, String events) {
        StringBuilder b = new StringBuilder(report.trim()).append('\n');
        if (!events.isEmpty()) b.append("\nRecent events:\n").append(events);
        return b.toString();
    }

    private static String url(String title, String tv, String body) {
        return NEW_ISSUE + "?template=" + TEMPLATE + "&title=" + enc(title)
                + "&" + TV_FIELD + "=" + enc(tv) + "&" + FIELD + "=" + enc(body);
    }

    /**
     * Query-value encoding that escapes only what it must ({@code & + # %}, quotes, newlines,
     * non-ASCII...). Space becomes {@code +}. URLEncoder escapes far more ({@code : / , ( ) =}),
     * which made the link about a fifth longer.
     */
    static String enc(String s) {
        StringBuilder b = new StringBuilder(s.length() + 16);
        for (byte x : s.getBytes(StandardCharsets.UTF_8)) {
            int c = x & 0xFF;
            if (c == ' ') {
                b.append('+');
            } else if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')
                    || SAFE.indexOf(c) >= 0) {
                b.append((char) c);
            } else {
                b.append('%').append(HEX[c >> 4]).append(HEX[c & 0xF]);
            }
        }
        return b.toString();
    }
}
