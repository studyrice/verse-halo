package dev.versehalo;

import java.net.*;
import java.net.http.*;
import java.util.*;

/** Checks for the parts that work without the game. Run by "gradlew build". */
public final class SelfTest {
    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }

    public static void main(String[] args) throws Exception {
        var lrc = Lrc.parse("[ti:x]\n[00:30.000][00:01.50] hi\n[00:00.00]作词 : someone\n[00:10.00]");
        check(lrc.size() == 3 && lrc.get(0).start() == 1500 && lrc.get(0).end() == 10000, "repeated and credit lines");
        check(Lrc.parse("[99999999999999999999:00] x").isEmpty(), "huge timestamp");
        check(Lrc.parse("[00:01.00] <00:01.00> hi <00:01.50> you <00:02.00>").get(0).text().equals("hi you"), "word tags");

        var ttml = Lrc.ttml("<tt xmlns:ttm=\"m\"><body><p begin=\"1:02.5\" end=\"64s\"><span begin=\"62.5\" end=\"63\">hel</span>"
            + "<span begin=\"63\" end=\"64\">lo</span><span ttm:role=\"x-bg\">ooh</span></p></body></tt>");
        check(ttml.get(0).text().equals("hello") && ttml.get(0).start() == 62500 && ttml.get(0).syls().size() == 2, "ttml");
        try {
            Lrc.ttml("<!DOCTYPE x [<!ENTITY e SYSTEM \"file:///etc/passwd\">]><tt/>");
            check(false, "DOCTYPE accepted");
        } catch (org.xml.sax.SAXException expected) {}

        check(Lyrics.same("Song (Remastered)", 200, "song", 202), "same song");
        check(!Lyrics.same("Song", 200, "Song", 260) && !Lyrics.same("Song", 200, "Other", 200), "different song");

        check(Translate.parse(0, "[[[\"a\\n\",\"x\"],[\"b\",\"y\"]]]", 2).equals(List.of("a", "b")), "Google answer");
        check(Translate.parse(2, "{\"content\":[{\"type\":\"text\",\"text\":\"```[\\\"a\\\"]```\"}]}", 1)
            .equals(List.of("a")), "Claude answer");
        check(Translate.sound("[[[null,null,null,\"annyeong\"]]]").equals("annyeong"), "romanization");

        check(Mood.color(List.of("I cry alone", "tears and pain"), 60_000) == 0x5C8CFF, "sad");
        check(Mood.color(List.of("party party", "dance"), 60_000) == 0xFF4D4D, "hype");
        check(Mood.color(List.of("the table is here"), 60_000) == -1, "no mood");

        check(Mood.chorus(List.of("la", "la", "la", "verse", "verse", "")).equals(Set.of("la")), "chorus");

        // a server that sends half an answer and goes quiet
        try (var server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            var quiet = new Thread(() -> {
                try (var socket = server.accept()) {
                    socket.getInputStream().read(new byte[4000]);
                    socket.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: 10\r\n\r\nab".getBytes());
                    Thread.sleep(8000);
                } catch (Exception ignored) {}
            });
            quiet.setDaemon(true);
            quiet.start();
            long from = System.nanoTime();
            try {
                Lyrics.send(HttpClient.newHttpClient(),
                    HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.getLocalPort())).build(), 1);
                check(false, "stalled answer accepted");
            } catch (java.util.concurrent.TimeoutException expected) {}
            check(System.nanoTime() - from < 4e9, "stall not cut off");
        }
        System.out.println("Verse Halo checks passed");
        System.exit(0); // don't wait on the web client's threads
    }
}
