package dev.versehalo;

import com.google.gson.*;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

/** English translations of Korean, Japanese and Chinese lines, from MyMemory. */
final class Translate {
    private static final HttpClient HTTP = HttpClient.newHttpClient();
    private static final ExecutorService EXEC = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "versehalo-translate"); t.setDaemon(true); return t;
    });
    private static final Map<String, String> DONE = new ConcurrentHashMap<>();
    private static final Set<String> ASKED = ConcurrentHashMap.newKeySet();
    private static volatile long pausedUntil;
    static Path emailFile; // optional: an email raises the daily limit

    static String get(String text) { return DONE.get(text); }

    static void song(List<Lrc.Line> lines) {
        String all = lines.stream().map(Lrc.Line::text).reduce("", String::concat);
        // kana means Japanese, so its kanji-only lines are not mistaken for Chinese
        String lang = has(all, Character.UnicodeScript.HIRAGANA) || has(all, Character.UnicodeScript.KATAKANA) ? "ja" : "zh-CN";
        for (Lrc.Line line : lines) {
            String text = line.text();
            String from = has(text, Character.UnicodeScript.HANGUL) ? "ko"
                : has(text, Character.UnicodeScript.HIRAGANA) || has(text, Character.UnicodeScript.KATAKANA)
                    || has(text, Character.UnicodeScript.HAN) ? lang : null;
            if (from != null && ASKED.add(text)) EXEC.execute(() -> fetch(text, from));
        }
    }

    private static boolean has(String s, Character.UnicodeScript script) {
        return s.codePoints().anyMatch(c -> Character.UnicodeScript.of(c) == script);
    }

    private static void fetch(String text, String from) {
        try {
            if (System.currentTimeMillis() < pausedUntil) { ASKED.remove(text); return; }
            String url = "https://api.mymemory.translated.net/get?q=" + enc(text) + "&langpair=" + enc(from + "|en");
            if (emailFile != null && Files.exists(emailFile)) url += "&de=" + enc(Files.readString(emailFile).strip());
            var r = HTTP.send(HttpRequest.newBuilder(URI.create(url)).timeout(java.time.Duration.ofSeconds(10)).build(),
                HttpResponse.BodyHandlers.ofString());
            JsonObject j = JsonParser.parseString(r.body()).getAsJsonObject();
            if (r.statusCode() != 200 || j.get("responseStatus").getAsInt() != 200) {
                pausedUntil = System.currentTimeMillis() + 3_600_000; // most likely the daily limit
                Spotify.status = "Translation unavailable (daily limit?)";
                ASKED.remove(text);
                return;
            }
            DONE.put(text, j.getAsJsonObject("responseData").get("translatedText").getAsString());
        } catch (Exception e) { ASKED.remove(text); }
    }

    private static String enc(String s) { return URLEncoder.encode(s, StandardCharsets.UTF_8); }
}
