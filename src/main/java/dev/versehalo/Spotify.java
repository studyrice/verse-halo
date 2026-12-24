package dev.versehalo;

import com.google.gson.*;
import java.io.IOException;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** Reads the current song from a media player on this PC on Linux, Windows or macOS. */
final class Spotify {
    record Song(String id, String title, String artist, long progress, long at, boolean playing, List<Lrc.Line> lines, String credit, int[] art) {
        long now() { return progress + (playing ? System.currentTimeMillis() - at : 0); }
    }
    static volatile Song song;
    static volatile String status = "Waiting for a player";

    private record Lyrics(List<Lrc.Line> lines, String credit) {}
    private static Path keyFile;
    static volatile boolean refetch; // set when the key changes

    static Path keyFile() { return keyFile; }

    private static final HttpClient HTTP = HttpClient.newHttpClient();
    private static volatile Process helper;

    static void start(Path spicyKey) {
        keyFile = spicyKey;
        String os = System.getProperty("os.name").toLowerCase(Locale.ROOT);
        Runnable source = os.startsWith("windows") || os.startsWith("mac") ? () -> run(os.startsWith("mac")) : Spotify::linux;
        Thread t = new Thread(source, "versehalo"); t.setDaemon(true); t.start();
        Runtime.getRuntime().addShutdownHook(new Thread(() -> { if (helper != null) helper.destroy(); }));
    }

    private static String enc(String s) { return URLEncoder.encode(s, StandardCharsets.UTF_8); }

    /** Runs the PowerShell helper and reads it line by line, restarting it if it stops. */
    private static void run(boolean mac) {
        while (true) {
            try {
                Path script = Files.createTempFile("versehalo", mac ? ".js" : ".ps1");
                script.toFile().deleteOnExit();
                try (var in = Spotify.class.getResourceAsStream(mac ? "/versehalo/mac.js" : "/versehalo/smtc.ps1")) {
                    Files.copy(in, script, StandardCopyOption.REPLACE_EXISTING);
                }
                String[] command = mac ? new String[] {"/usr/bin/osascript", "-l", "JavaScript", script.toString()}
                    : new String[] {"powershell.exe", "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass", "-File", script.toString()};
                helper = new ProcessBuilder(command)
                    .redirectError(ProcessBuilder.Redirect.DISCARD).start();
                try (var reader = helper.inputReader(StandardCharsets.UTF_8)) {
                    for (String line; (line = reader.readLine()) != null; ) update(line);
                }
                if (!status.startsWith("Error")) status = "Error: media helper stopped";
            } catch (Exception e) { status = "Error: " + e.getMessage(); }
            try { Thread.sleep(5000); } catch (InterruptedException e) { return; }
        }
    }

    private static void update(String json) {
        try {
            JsonObject j = JsonParser.parseString(json).getAsJsonObject();
            if (j.has("error")) { status = "Error: " + j.get("error").getAsString(); return; }
            String title = j.get("title").getAsString().strip();
            if (title.isEmpty()) { song = null; status = "No player found"; return; }
            String artist = j.get("artist").getAsString().strip();
            long seconds = j.get("duration").getAsLong();
            String id = title + "|" + artist + "|" + seconds;

            Song old = song;
            boolean sameSong = old != null && old.id.equals(id), same = sameSong && !refetch;
            refetch = false;
            int[] art = sameSong ? old.art : null;
            if (j.has("art")) art = cover(Base64.getDecoder().decode(j.get("art").getAsString()));
            else if (art == null && j.has("artUrl")) art = download(j.get("artUrl").getAsString());
            Lyrics found = same ? new Lyrics(old.lines, old.credit) : find(j.has("trackId") ? j.get("trackId").getAsString() : "", title, artist, seconds);
            song = new Song(id, title, artist, j.get("position").getAsLong(), j.get("at").getAsLong(),
                j.get("playing").getAsBoolean(), found.lines, found.credit, art);
            status = found.lines.isEmpty() ? "No synced lyrics for this song" : "Connected";
        } catch (Exception e) { status = "Error: " + e; }
    }

    /** Linux: asks playerctl once a second. */
    private static void linux() {
        while (true) {
            try {
                Thread.sleep(1000);
                long at = System.currentTimeMillis();
                // prefers the Spotify app, falls back to any other player (e.g. a browser)
                Process p = new ProcessBuilder("playerctl", "--player=spotify,%any", "metadata", "--format",
                    "{{status}}\n{{position}}\n{{mpris:length}}\n{{mpris:trackid}}\n{{mpris:artUrl}}\n{{artist}}\n{{title}}").start();
                if (!p.waitFor(2, java.util.concurrent.TimeUnit.SECONDS)) { p.destroyForcibly(); status = "playerctl timed out"; continue; }
                String[] s = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8).split("\n", 7);
                JsonObject j = new JsonObject();
                boolean found = p.exitValue() == 0 && s.length == 7;
                j.addProperty("title", found ? s[6] : "");
                if (found) {
                    j.addProperty("artist", s[5]);
                    j.addProperty("playing", s[0].equals("Playing"));
                    j.addProperty("position", micros(s[1]) / 1000);
                    j.addProperty("duration", micros(s[2]) / 1_000_000);
                    j.addProperty("trackId", s[3].strip());
                    j.addProperty("artUrl", s[4].strip());
                    j.addProperty("at", at);
                }
                update(j.toString());
            } catch (InterruptedException e) { return; }
            catch (Exception e) { status = "Error: " + e.getMessage(); }
        }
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

    private static int[] download(String url) {
        try {
            var c = URI.create(url).toURL().openConnection();
            c.setConnectTimeout(3000);
            c.setReadTimeout(3000);
            try (var in = c.getInputStream()) { return cover(in.readAllBytes()); }
        } catch (Exception e) { return null; } // no art: just the title
    }

    private static int[] cover(byte[] bytes) {
        try {
            var img = javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(bytes));
            int[] px = new int[ART * ART];
            for (int y = 0; y < ART; y++)
                for (int x = 0; x < ART; x++)
                    px[y * ART + x] = average(img, x, y);
            return px;
        } catch (Exception e) { return null; }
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
