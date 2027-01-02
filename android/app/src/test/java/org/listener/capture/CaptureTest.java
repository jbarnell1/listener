package org.listener.capture;

import static org.junit.Assert.*;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import org.junit.Test;

public class CaptureTest {
    private final ArrayList<byte[]> clips = new ArrayList<>();
    private final ArrayList<Boolean> flags = new ArrayList<>();
    private final Segmenter gate = new Segmenter((bytes, flag) -> { clips.add(bytes); flags.add(flag); });

    @Test public void migrationIsExplicitAndStaysOnTheSameTailnet() {
        String original = "https://old.demo.ts.net/listener";
        String target = "https://lab.demo.ts.net:10116/listener";
        String url = Protocol.endpoint(original);
        assertEquals(Protocol.endpoint(target), Protocol.migrated(url, original, target));
        assertEquals(url, Protocol.migrated(url, "", ""));
        assertEquals(url, Protocol.migrated(url, target, original));
        assertEquals(url, Protocol.migrated(url, original, "https://lab.other.ts.net/listener"));
        assertEquals(url, Protocol.migrated(url, original, target + "/other"));
    }

    @Test public void lowBatteryHoldsThenReleasesWithoutFlapping() {
        assertFalse(Limits.batteryHold(false, 21, false));
        assertTrue(Limits.batteryHold(false, 20, false));
        assertTrue(Limits.batteryHold(true, 20, true));   // charging, still too low
        assertTrue(Limits.batteryHold(true, 21, false));  // not enough to spare
        assertFalse(Limits.batteryHold(true, 21, true));
        assertFalse(Limits.batteryHold(true, 25, false));
        assertTrue(Limits.batteryHold(true, -1, false));  // unknown level changes nothing
    }

    @Test public void remindersSurviveOfflineEditsAndLateReplies() {
        Reminders r = new Reminders();
        r.add("a", " Corner  market ", "Lemons");
        r.add("b", "Library", "Return books");
        assertEquals("Lemons", r.at(Arrays.asList("corner market")).get(0).text);
        // "c" is added and "b" finished while a request holding only "a" and "b" is in flight.
        ArrayList<String> sent = new ArrayList<>(r.added.keySet());
        r.add("c", "Library", "Ask about story hour");
        r.finish("b");
        r.confirm(sent, new ArrayList<>(), Arrays.asList(new Reminders.Item("a", "Corner market", "Lemons"),
                new Reminders.Item("b", "Library", "Return books")));
        assertEquals(2, r.list().size());
        assertEquals("Ask about story hour", r.at(Arrays.asList("Library")).get(0).text);
        assertTrue(r.done.contains("b"));     // still to be sent
        r.confirm(Arrays.asList("c"), Arrays.asList("b"), Arrays.asList(
                new Reminders.Item("a", "Corner market", "Lemons"),
                new Reminders.Item("c", "Library", "Ask about story hour")));
        assertTrue(r.added.isEmpty() && r.done.isEmpty());
        assertEquals(2, r.list().size());
    }

    @Test public void spokenPlaceNamesMatchWithoutGuessing() {
        assertTrue(Reminders.same("The Corner Market", "corner market"));
        assertTrue(Reminders.same("Sam\u2019s Hardware", "Sams hardware"));
        assertFalse(Reminders.same("the store", "Corner market"));
        Reminders r = new Reminders();
        r.add("a", "the store", "Lemons");
        assertTrue(r.at(Arrays.asList("Corner market")).isEmpty());
        assertEquals(1, r.at(Arrays.asList("Corner market", "store")).size());
    }

    @Test public void anItemShowsOnceADayAndNewOnesStillShow() {
        long hour = 3600_000L, now = 1000 * hour;
        List<Reminders.Item> here = Arrays.asList(new Reminders.Item("a", "p", "x"), new Reminders.Item("b", "p", "y"));
        Map<String, Long> shown = new HashMap<>();
        shown.put("a", now - 3 * hour);
        assertEquals("b", Reminders.due(here, shown, now).get(0).key);
        assertEquals(1, Reminders.due(here, shown, now).size());
        assertEquals(2, Reminders.due(here, shown, now + 20 * hour).size());
    }

    @Test public void oneArrivalPerVisit() {
        long hour = 3600_000L, now = 100 * hour;
        assertTrue(Reminders.arrived(now, 0));
        assertFalse(Reminders.arrived(now, now - hour));
        assertTrue(Reminders.arrived(now, now - 2 * hour));
        assertTrue(Reminders.arrived(now, now + hour)); // the clock was set back
    }

    @Test public void saturdayAddressIsHttpsWithoutExtras() {
        assertEquals("https://example.org/app", Protocol.origin(" https://example.org/app/ "));
        assertThrows(IllegalArgumentException.class, () -> Protocol.origin("http://example.org"));
    }

    private void frames(int n, int volume) throws Exception {
        short[] samples = new short[Segmenter.FRAME];
        Arrays.fill(samples, (short) volume);
        for (int i = 0; i < n; ++i) gate.push(samples, volume != 0);
    }

    @Test public void silenceAndSingleBumpAreDiscarded() throws Exception {
        frames(30, 0);
        frames(1, 8000);
        frames(40, 0);
        gate.flush();
        assertTrue(clips.isEmpty());
    }

    @Test public void leadInAndTailInPlayableWave() throws Exception {
        frames(20, 0);
        frames(2, 1500);
        frames(15, 0);
        assertTrue(clips.isEmpty());
        frames(1, 0);
        ByteBuffer bytes = ByteBuffer.wrap(clips.get(0)).order(ByteOrder.LITTLE_ENDIAN);
        assertEquals("RIFF", new String(bytes.array(), 0, 4, StandardCharsets.US_ASCII));
        assertEquals(16000, bytes.getInt(24));
        assertEquals(14 * 3200, bytes.getInt(40));
        assertEquals(bytes.capacity() - 8, bytes.getInt(4));
        assertEquals(1500, bytes.getShort(44 + 8 * 3200));
        assertFalse(flags.get(0));
    }

    @Test public void explicitMarkIncludesQuietAudioAndClears() throws Exception {
        gate.remember();
        frames(149, 0);
        assertTrue(clips.isEmpty());
        frames(32, 0); // Let the mark and tail expire.
        frames(3, 500);
        gate.flush();
        gate.flush();
        assertEquals(Arrays.asList(true, false), flags);
    }

    @Test public void longRecordingIsBoundedAndFlushesRemainder() throws Exception {
        frames(930, 2500);
        gate.flush();
        assertEquals(2, clips.size());
        assertEquals(900 * 3200 + 44, clips.get(0).length);
        assertEquals(30 * 3200 + 44, clips.get(1).length);
    }

    @Test public void shortPauseWithinSentenceIsPreserved() throws Exception {
        frames(4, 1000);
        frames(12, 0);
        frames(5, 1000);
        frames(16, 0);
        assertEquals(1, gate.clips());
        assertEquals(25, gate.selected());
        assertEquals(44 + 25 * 3200, clips.get(0).length);
    }

    @Test public void interruptionClearsMarkAndPreRoll() throws Exception {
        gate.remember();
        frames(4, 0);
        gate.interrupt();
        frames(10, 0);
        assertFalse(gate.capturing());
        frames(2, 500);
        gate.flush();
        assertEquals(Arrays.asList(true, false), flags);
        frames(9, 0);
        gate.interrupt();
        frames(2, 250);
        gate.flush();
        assertEquals(44 + 2 * 3200, clips.get(2).length);
    }

    @Test public void trialCountsOnlySelectedFramesWithoutAClipSink() throws Exception {
        Segmenter trial = new Segmenter(null);
        short[] f = new short[Segmenter.FRAME];
        for (int i = 0; i < 600; i++) trial.push(f, i >= 100 && i < 125);
        assertEquals(1, trial.clips());
        assertEquals(37, trial.selected());
    }

    @Test public void matchesServerHmacVector() throws Exception {
        // Independent vector from Python hmac.digest with invented inputs.
        assertEquals("2c2a42aa29b0f9fcd86e8ceef195b49940054cb9167746265a95829a48a6385a",
            Protocol.signature("abc", "1700000000", "RIFFdata".getBytes(StandardCharsets.US_ASCII)));
    }

    @Test public void httpsOnlyPreservesProxyPrefix() {
        assertEquals("https://example.org/listener/ingest", Protocol.endpoint("https://example.org/listener/"));
        assertEquals("https://example.org/ingest", Protocol.endpoint("https://example.org/ingest"));
        for (String bad : new String[]{"http://example.org", "https://x@y.org", "https://x.org?q=1",
                "https:///ingest", "https://x.org/a/../b", "https://x.org/#a"})
            assertThrows(IllegalArgumentException.class, () -> Protocol.endpoint(bad));
    }
}
