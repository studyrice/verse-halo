package dev.versehalo;

import com.google.gson.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

/** Reads the current song from a media player on this PC on Linux, Windows or macOS. */
final class Spotify {
    record Song(String id, String title, String artist, long progress, long duration, long at, boolean playing, List<Lrc.Line> lines, String credit, int[] art) {
        long now() { return progress + (playing ? System.currentTimeMillis() - at : 0); }
    }
    static volatile Song song;
    static volatile String status = "Waiting for a player";

    static volatile boolean refetch; // set when the lyric settings change

    // lyrics load on their own thread: trying several sources can take a while
    private static final ExecutorService LOADER = Executors.newSingleThreadExecutor(r -> daemon(r, "versehalo-lyrics"));
    private static volatile String wanted = "";
    private static volatile Lyrics.Found loaded; // for the wanted song; null while searching

    private static volatile Process helper;
    private static volatile String macApp = ""; // which app the macOS helper is reporting

    static Thread daemon(Runnable task, String name) {
        Thread t = new Thread(task, name);
        t.setDaemon(true);
        return t;
    }

    private static String artUrl = ""; // the last cover address tried, and how often
    private static int artTries;

    static void start() {
        String os = System.getProperty("os.name").toLowerCase(Locale.ROOT);
        Runnable source = os.startsWith("windows") || os.startsWith("mac") ? () -> run(os.startsWith("mac")) : Spotify::linux;
        daemon(source, "versehalo").start();
        Runtime.getRuntime().addShutdownHook(new Thread(() -> { if (helper != null) helper.destroy(); }));
    }

    /** Sends "play-pause", "next" or "previous" to the player, without holding up the game. */
    static void control(String action) {
        daemon(() -> {
            try {
                String os = System.getProperty("os.name").toLowerCase(Locale.ROOT);
                if (os.startsWith("windows")) { // the running helper reads it
                    Process p = helper;
                    if (p == null) return;
                    p.getOutputStream().write((action + "\n").getBytes(StandardCharsets.UTF_8));
                    p.getOutputStream().flush();
                } else if (os.startsWith("mac")) {
                    if (macApp.isEmpty()) return; // don't launch a player just to skip
                    String verb = action.equals("play-pause") ? "playpause" : action + " track";
                    new ProcessBuilder("/usr/bin/osascript", "-e", "tell application \"" + macApp + "\" to " + verb).start();
                } else new ProcessBuilder("playerctl", "--player=spotify,%any", action).start();
            } catch (Exception e) { status = "Error: " + e.getMessage(); }
        }, "versehalo-control").start();
    }

    /** Runs the Windows or macOS helper and reads it line by line, restarting it if it stops. */
    private static void run(boolean mac) {
        Path script = null;
        while (true) {
            try {
                if (script == null || !Files.exists(script)) script = unpack(mac ? "mac.js" : "smtc.ps1");
                String[] command = mac ? new String[] {"/usr/bin/osascript", "-l", "JavaScript", script.toString()}
                    : new String[] {"powershell.exe", "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass", "-File", script.toString()};
                helper = new ProcessBuilder(command)
                    .redirectError(ProcessBuilder.Redirect.DISCARD).start();
                try (var reader = helper.inputReader(StandardCharsets.UTF_8)) {
                    for (String line; (line = reader.readLine()) != null; ) update(JsonParser.parseString(line).getAsJsonObject());
                }
                if (!status.startsWith("Error")) status = "Error: media helper stopped";
            } catch (Exception e) { status = "Error: " + e.getMessage(); }
            try { Thread.sleep(5000); } catch (InterruptedException e) { return; }
        }
    }

    private static Path unpack(String name) throws java.io.IOException {
        Path script = Files.createTempFile("versehalo", name.substring(name.indexOf('.')));
        script.toFile().deleteOnExit();
        try (var in = Spotify.class.getResourceAsStream("/versehalo/" + name)) {
            Files.copy(in, script, StandardCopyOption.REPLACE_EXISTING);
        }
        return script;
    }

    private static void update(JsonObject j) {
        try {
            if (j.has("error")) { status = "Error: " + j.get("error").getAsString(); return; }
            if (j.has("app")) macApp = j.get("app").getAsString();
            String title = j.get("title").getAsString().strip();
            if (title.isEmpty()) { song = null; status = "No player found"; return; }
            String artist = j.get("artist").getAsString().strip();
            long seconds = j.get("duration").getAsLong();
            String id = title + "|" + artist + "|" + seconds;

            Song old = song;
            boolean sameSong = old != null && old.id.equals(id);
            int[] art = sameSong ? old.art : null;
            if (j.has("art")) art = cover(Base64.getDecoder().decode(j.get("art").getAsString()));
            else if (art == null && j.has("artUrl")) {
                String url = j.get("artUrl").getAsString();
                if (!sameSong || !url.equals(artUrl)) { artUrl = url; artTries = 0; }
                if (artTries++ < 5) art = download(url); // then give up rather than retry all song
            }
            if (!sameSong || refetch) {
                refetch = false;
                loaded = null;
                wanted = id;
                String trackId = j.has("trackId") ? j.get("trackId").getAsString() : "";
                LOADER.execute(() -> {
                    if (!id.equals(wanted)) return; // already skipped past
                    Lyrics.Found result = Lyrics.find(trackId, title, artist, seconds, () -> id.equals(wanted));
                    if (id.equals(wanted)) loaded = result;
                });
            }
            Lyrics.Found found = loaded == null ? Lyrics.NONE : loaded;
            song = new Song(id, title, artist, j.get("position").getAsLong(), seconds * 1000, j.get("at").getAsLong(),
                j.get("playing").getAsBoolean(), found.lines(), found.credit(), art);
            status = loaded == null ? "Looking for lyrics"
                : found.lines().isEmpty() ? "No synced lyrics for this song" : "Connected, lyrics from " + found.source();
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
                if (!p.waitFor(2, TimeUnit.SECONDS)) { p.destroyForcibly(); status = "playerctl timed out"; continue; }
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
                update(j);
            } catch (InterruptedException e) { return; }
            catch (Exception e) { status = "Error: " + e.getMessage(); }
        }
    }

    private static long micros(String s) {
        try { return (long) Double.parseDouble(s.strip()); }
        catch (NumberFormatException e) { return 0; }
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

    private static final int MAX_ART_BYTES = 10_000_000, MAX_ART_PIXELS = 4096 * 4096;

    static int[] download(String url) {
        try {
            var uri = URI.create(url);
            if (!List.of("http", "https", "file").contains(uri.getScheme())) return null;
            var c = uri.toURL().openConnection();
            c.setConnectTimeout(3000);
            c.setReadTimeout(3000);
            try (var in = c.getInputStream()) {
                byte[] bytes = in.readNBytes(MAX_ART_BYTES + 1); // a file address could be endless
                return bytes.length > MAX_ART_BYTES ? null : cover(bytes);
            }
        } catch (Exception e) { return null; } // no art: just the title
    }

    static int[] cover(byte[] bytes) {
        try (var in = javax.imageio.ImageIO.createImageInputStream(new java.io.ByteArrayInputStream(bytes))) {
            var reader = javax.imageio.ImageIO.getImageReaders(in).next();
            try {
                reader.setInput(in);
                // the size is checked first: a tiny file can unpack into gigabytes
                if ((long) reader.getWidth(0) * reader.getHeight(0) > MAX_ART_PIXELS) return null;
                var img = reader.read(0);
                int[] px = new int[ART * ART];
                for (int y = 0; y < ART; y++)
                    for (int x = 0; x < ART; x++)
                        px[y * ART + x] = average(img, x, y);
                return px;
            } finally { reader.dispose(); }
        } catch (Exception e) { return null; }
    }
}
