package io.github.nbrideau.earcvolume;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.net.URLDecoder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public class IssueLinkTest {
    @Test
    public void shortensEventLines() {
        assertEquals("16:39:58 up=4835 I restore settled at 25",
                IssueLink.shorten("2026-12-04 16:39:58.722 up=4835.2 I restore settled at 25"));
        assertNull(IssueLink.shorten("2026-12-04 16:39:58.722 up=4835.2 D press down at 93"));
        assertEquals("  at Foo.bar(Foo.java:1)", IssueLink.shorten("  at Foo.bar(Foo.java:1)"));
        assertNull(IssueLink.shorten(""));
    }

    @Test
    public void keepsNewestEventsWithinLimit() throws Exception {
        List<String> events = new ArrayList<>();
        for (int i = 0; i < 500; i++) {
            events.add("2026-12-04 10:00:00.000 up=" + i + ".0 I event number " + i);
        }
        String url = IssueLink.build("Device report", "App: 0.1.0\n", events, IssueLink.MAX_URL);
        assertTrue(url.length() <= IssueLink.MAX_URL);
        assertTrue(url.startsWith(IssueLink.NEW_ISSUE
                + "?template=device-report.yml&title=Device+report&diagnostics="));
        String body = URLDecoder.decode(url.substring(url.indexOf("&diagnostics=") + 13), "UTF-8");
        assertTrue(body.contains("App: 0.1.0"));
        assertTrue(body.endsWith("event number 499\n"));
        assertFalse(body.contains("event number 0\n"));
    }

    @Test
    public void dropsDebugLinesAndWorksWithNoEvents() throws Exception {
        String url = IssueLink.build("t", "r", Arrays.asList(
                "2026-12-04 10:00:00.000 up=1.0 D noisy"), IssueLink.MAX_URL);
        String body = URLDecoder.decode(url.substring(url.indexOf("&diagnostics=") + 13), "UTF-8");
        assertFalse(body.contains("noisy"));
        assertFalse(body.contains("Recent events"));
    }
}
