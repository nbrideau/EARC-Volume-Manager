package io.github.nbrideau.earcvolume;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.net.URLDecoder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public class IssueLinkTest {
    private static String bodyOf(String url) throws Exception {
        return URLDecoder.decode(url.substring(url.indexOf("&diagnostics=") + 13), "UTF-8");
    }

    @Test
    public void condensesEventLines() {
        List<IssueLink.Line> lines = IssueLink.condense(Arrays.asList(
                "2026-12-04 16:39:58.722 up=4835.2 I restore settled at 25",
                "2026-12-04 16:39:59.000 up=4835.5 D press down at 93",
                "2026-12-04 16:40:00.100 up=4836.6 W restore stopped: mismatch",
                "  at Foo.bar(Foo.java:1)",
                "",
                "2026-12-05 08:00:00.000 up=12.0 I screen on; current=31"));
        assertEquals("[2026-12-04]\n"
                + "16:39:58 restore settled at 25\n"
                + "16:40:00 W restore stopped: mismatch\n"
                + "  at Foo.bar(Foo.java:1)\n"
                + "[2026-12-05]\n"
                + "08:00:00 screen on; current=31\n", IssueLink.render(lines));
    }

    @Test
    public void foldsRepeatsOnTheSameDay() {
        List<IssueLink.Line> lines = IssueLink.condense(Arrays.asList(
                "2026-12-04 10:00:00.000 up=1.0 I a11y connected",
                "2026-12-04 10:00:01.000 up=2.0 D noise in between",
                "2026-12-04 10:00:02.000 up=3.0 I a11y connected",
                "2026-12-04 10:00:03.000 up=4.0 I a11y connected",
                "2026-12-05 10:00:03.000 up=4.0 I a11y connected"));
        assertEquals("[2026-12-04]\n10:00:00 a11y connected (x3)\n"
                + "[2026-12-05]\n10:00:03 a11y connected\n", IssueLink.render(lines));
    }

    @Test
    public void encodesOnlyWhatItMust() throws Exception {
        String s = "saved=31 (x2): a/b, \"q\" & 50% +1 #h\nnew é";
        String e = IssueLink.enc(s);
        assertEquals("saved=31+(x2):+a/b,+%22q%22+%26+50%25+%2B1+%23h%0Anew+%C3%A9", e);
        assertEquals(s, URLDecoder.decode(e, "UTF-8"));
    }

    @Test
    public void keepsNewestEventsWithinLimit() throws Exception {
        List<String> events = new ArrayList<>();
        for (int i = 0; i < 500; i++) {
            events.add("2026-12-04 10:00:00.000 up=" + i + ".0 I event number " + i);
        }
        String url = IssueLink.build("Device report", "Acme TV 1", "App 0.1.0\n", events, IssueLink.MAX_URL);
        assertTrue(url.length() <= IssueLink.MAX_URL);
        assertTrue(url.startsWith(IssueLink.NEW_ISSUE
                + "?template=device-report.yml&title=Device+report&tv=Acme+TV+1&diagnostics="));
        String body = bodyOf(url);
        assertTrue(body.contains("App 0.1.0"));
        assertTrue(body.contains("[2026-12-04]\n10:00:00 event number"));
        assertTrue(body.endsWith("event number 499\n"));
        assertFalse(body.contains("event number 0\n"));
    }

    @Test
    public void dropsDebugLinesAndWorksWithNoEvents() throws Exception {
        String url = IssueLink.build("t", "tv", "r", Arrays.asList(
                "2026-12-04 10:00:00.000 up=1.0 D noisy"), IssueLink.MAX_URL);
        String body = bodyOf(url);
        assertFalse(body.contains("noisy"));
        assertFalse(body.contains("Recent events"));
    }
}
