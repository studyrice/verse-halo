package dev.versehalo;

import com.google.gson.*;
import java.io.IOException;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

/** Reads the current song from a media player on this PC through playerctl (MPRIS). */
final class Spotify {
    record Song(String id, String title, String artist, long progress, long at, boolean playing, List<Lrc.Line> lines, String credit, int[] art) {
        long now() { return progress + (playing ? System.currentTimeMillis() - at : 0); }
    }
    static volatile Song song;
    static volatile String status = "Waiting for a player";

    private record Lyrics(List<Lrc.Line> lines, String credit) {}
    private static Path keyFile;

    private static final HttpClient HTTP = HttpClient.newHttpClient();
    private static final ScheduledExecutorService EXEC = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "versehalo"); t.setDaemon(true); return t;
    });

    static void start(Path spicyKey) {
        keyFile = spicyKey;
        EXEC.scheduleWithFixedDelay(Spotify::poll, 1, 1, TimeUnit.SECONDS);
    }

    private static String enc(String s) { return URLEncoder.encode(s, StandardCharsets.UTF_8); }

    private static void poll() {
        try {
            long at = System.currentTimeMillis();
            // prefers the Spotify app, falls back to any other player (e.g. a browser)
            Process p = new ProcessBuilder("playerctl", "--player=spotify,%any", "metadata", "--format",
                "{{status}}\n{{position}}\n{{mpris:length}}\n{{mpris:trackid}}\n{{mpris:artUrl}}\n{{artist}}\n{{title}}").start();
            if (!p.waitFor(2, TimeUnit.SECONDS)) { p.destroyForcibly(); status = "playerctl timed out"; return; }
            String[] s = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8).split("\n", 7);
            if (p.exitValue() != 0 || s.length < 7 || s[6].isBlank()) { song = null; status = "No player found"; return; }

            String title = s[6].strip(), artist = s[5].strip();
            long progress = micros(s[1]) / 1000, seconds = micros(s[2]) / 1_000_000;
            boolean playing = s[0].equals("Playing");
            String id = title + "|" + artist + "|" + seconds;

            Song old = song;
            Lyrics found = old != null && old.id.equals(id) ? new Lyrics(old.lines, old.credit)
                : find(s[3].strip(), title, artist, seconds);
            List<Lrc.Line> lines = found.lines;
            int[] art = old != null && old.id.equals(id) && old.art != null ? old.art : cover(s[4].strip());
            song = new Song(id, title, artist, progress, at, playing, lines, found.credit, art);
            status = lines.isEmpty() ? "No synced lyrics for this song" : "Connected";
        } catch (IOException e) { status = "Error: " + e.getMessage(); }
        catch (Exception e) { status = "Error: " + e; }
    }

    private static long micros(String s) {
        try { return (long) Double.parseDouble(s.strip()); }
        catch (NumberFormatException e) { return 0; }
    }

    private static List<Lrc.Line> lyrics(String title, String artist, long seconds) throws Exception {
        List<Lrc.Line> lines = lookup(title, artist, seconds);
        // several artists arrive as "A, B": retry with the first one
        if (lines.isEmpty() && artist.contains(", ")) lines = lookup(title, artist.substring(0, artist.indexOf(", ")), seconds);
        return lines;
    }

    private static List<Lrc.Line> lookup(String title, String artist, long seconds) throws Exception {
        var req = HttpRequest.newBuilder(URI.create("https://lrclib.net/api/get?track_name=" + enc(title)
            + "&artist_name=" + enc(artist) + "&duration=" + seconds))
            .header("User-Agent", "VerseHalo/1.0").timeout(java.time.Duration.ofSeconds(10)).build();
        var r = HTTP.send(req, HttpResponse.BodyHandlers.ofString());
        if (r.statusCode() != 200) return List.of();
        JsonElement s = JsonParser.parseString(r.body()).getAsJsonObject().get("syncedLyrics");
        return s == null || s.isJsonNull() ? List.of() : Lrc.parse(s.getAsString());
    }

    static final int ART = 192;

    private static int average(java.awt.image.BufferedImage img, int x, int y) {
        int x0 = x * img.getWidth() / ART, x1 = Math.max(x0 + 1, (x + 1) * img.getWidth() / ART);
        int y0 = y * img.getHeight() / ART, y1 = Math.max(y0 + 1, (y + 1) * img.getHeight() / ART);
        int r = 0, g = 0, b = 0, n = (x1 - x0) * (y1 - y0);
        for (int j = y0; j < y1; j++)
            for (int i = x0; i < x1; i++) {
                int c = img.getRGB(i, j);
                r += c >> 16 & 255; g += c >> 8 & 255; b += c & 255;
            }
        return 0xFF000000 | r / n << 16 | g / n << 8 | b / n;
    }

    private static int[] cover(String url) {
        try {
            var c = URI.create(url).toURL().openConnection();
            c.setConnectTimeout(3000);
            c.setReadTimeout(3000);
            try (var in = c.getInputStream()) {
                var img = javax.imageio.ImageIO.read(in);
                int[] px = new int[ART * ART];
                for (int y = 0; y < ART; y++)
                    for (int x = 0; x < ART; x++)
                        px[y * ART + x] = average(img, x, y);
                return px;
            }
        } catch (Exception e) { return null; } // no art: just the title
    }

    /** Spicy Lyrics if a key is saved, otherwise (or if it has nothing) LRCLIB. */
    private static Lyrics find(String trackId, String title, String artist, long seconds) throws Exception {
        if (Files.exists(keyFile)) {
            try {
                Lyrics spicy = spicy(Files.readString(keyFile).strip(), trackId, title, artist, seconds);
                if (spicy != null) return spicy;
            } catch (Exception ignored) {} // fall back to LRCLIB
        }
        return new Lyrics(lyrics(title, artist, seconds), "");
    }

    private static JsonObject api(String key, String path) throws Exception {
        var req = HttpRequest.newBuilder(URI.create("https://api.spicylyrics.org/v1/" + path))
            .header("Authorization", "Bearer " + key).header("User-Agent", "VerseHalo/1.2")
            .timeout(java.time.Duration.ofSeconds(10)).build();
        var r = HTTP.send(req, HttpResponse.BodyHandlers.ofString());
        if (r.statusCode() != 200) return null;
        return JsonParser.parseString(r.body()).getAsJsonObject().getAsJsonObject("Body");
    }

    private static Lyrics spicy(String key, String trackId, String title, String artist, long seconds) throws Exception {
        // the Spotify app reports ids like /com/spotify/track/<22 chars>
        String id = trackId.substring(trackId.lastIndexOf('/') + 1);
        if (!trackId.contains("spotify") || id.length() != 22) {
            JsonObject found = api(key, "tracks/search?title=" + enc(title) + "&artist=" + enc(artist) + "&duration=" + seconds);
            if (found == null || found.getAsJsonArray("results").isEmpty()) return null;
            JsonObject first = found.getAsJsonArray("results").get(0).getAsJsonObject();
            if (!first.get("tier").getAsString().equals("exact")) return null;
            id = first.get("id").getAsString();
        }
        JsonObject body = api(key, "lyrics/" + enc(id));
        if (body == null || body.get("Type").getAsString().equals("Static")) return null;

        boolean syllables = body.get("Type").getAsString().equals("Syllable");
        List<Lrc.Line> lines = new ArrayList<>();
        for (JsonElement e : body.getAsJsonArray("Content")) {
            JsonObject line = e.getAsJsonObject();
            if (!syllables) {
                lines.add(new Lrc.Line(ms(line, "StartTime"), ms(line, "EndTime"), line.get("Text").getAsString(), List.of()));
                continue;
            }
            JsonObject lead = line.getAsJsonObject("Lead");
            StringBuilder text = new StringBuilder();
            List<Lrc.Syl> syls = new ArrayList<>();
            for (JsonElement x : lead.getAsJsonArray("Syllables")) {
                JsonObject y = x.getAsJsonObject();
                String part = y.get("Text").getAsString();
                text.append(part);
                if (!y.has("IsPartOfWord") || !y.get("IsPartOfWord").getAsBoolean()) text.append(' ');
                syls.add(new Lrc.Syl(part.replace(" ", "").length(), ms(y, "StartTime"), ms(y, "EndTime")));
            }
            lines.add(new Lrc.Line(ms(lead, "StartTime"), ms(lead, "EndTime"), text.toString().strip(), syls));
        }
        return new Lyrics(lines, credit(body));
    }

    private static long ms(JsonObject o, String name) { return Math.round(o.get(name).getAsDouble() * 1000); }

    private static String credit(JsonObject body) {
        String source = body.get("source").getAsString();
        if (source.equals("apple_music")) return "Lyrics: Apple Music via Spicy Lyrics";
        if (source.equals("spotify")) return "Lyrics: Spotify via Spicy Lyrics";
        if (!source.equals("spicy_lyrics")) return "Lyrics: unknown source";
        String out = "Lyrics: Spicy Lyrics";
        JsonObject who = body.getAsJsonObject("UploadAttribution");
        for (String[] role : new String[][] {{"Uploader", "uploaded by"}, {"Maker", "made by"}}) {
            if (who == null || !who.has(role[0])) continue;
            JsonObject p = who.getAsJsonObject(role[0]);
            out += "\n" + role[1] + " " + p.get("username").getAsString() + " - " + p.get("url").getAsString();
        }
        return out;
    }
}
