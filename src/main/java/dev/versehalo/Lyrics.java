package dev.versehalo;

import com.google.gson.*;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

/** Finds synced lyrics: the user's own .lrc files first, then the online sources. */
final class Lyrics {
    record Found(List<Lrc.Line> lines, String credit, String source) {}
    private record Query(String trackId, String title, String artist, long seconds) {}
    private interface Source { Found find(Query q) throws Exception; }

    static final Found NONE = new Found(List.of(), "", "");
    static final String[] NAMES = {"Auto", "Spicy Lyrics", "BiniLyrics", "Unison", "LRCLIB", "Musixmatch", "NetEase", "QQ Music", "Kugou"};
    private static final Source[] SOURCES = {Lyrics::spicy, Lyrics::bini, Lyrics::unison, Lyrics::lrclib,
        Lyrics::musixmatch, Lyrics::netease, Lyrics::qq, Lyrics::kugou}; // Auto's order: NAMES without "Auto"
    private static final HttpClient HTTP = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).build();
    static Path dir; // the config folder

    static Path spicyKey() { return dir.resolve("versehalo-spicy.txt"); }

    static Path musixmatchKey() { return dir.resolve("versehalo-musixmatch-key.txt"); }

    /** Where this song's own lyrics go. */
    static Path file(String title, String artist) { return lrc(artist + " - " + title); }

    private static Path lrc(String name) {
        name = name.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_");
        return dir.resolve("versehalo-lyrics").resolve(name.substring(0, Math.min(name.length(), 80)) + ".lrc");
    }

    /** The chosen source is tried first, then all the others, for as long as the song is wanted. */
    static Found find(String trackId, String title, String artist, long seconds, BooleanSupplier wanted) {
        for (Path own : new Path[] {file(title, artist), lrc(title)}) {
            Found mine = attempt(q -> found(Lrc.parse(Files.readString(own)), "your .lrc file"), null);
            if (mine != null) return mine; // missing, unreadable or not synced: look further
        }
        Query q = new Query(trackId, title, artist, seconds);
        int chosen = Math.floorMod(Halo.cfg.lyricSource, NAMES.length);
        Found found = chosen == 0 ? null : attempt(SOURCES[chosen - 1], q);
        for (int i = 0; found == null && i < SOURCES.length && wanted.getAsBoolean(); i++)
            if (i != chosen - 1) found = attempt(SOURCES[i], q);
        return found == null ? NONE : found;
    }

    private static Found attempt(Source source, Query q) {
        try {
            Found found = source.find(q);
            return found == null || found.lines.isEmpty() ? null : found;
        } catch (Exception e) { return null; } // down, changed or no match: try the next
    }

    private static Found found(List<Lrc.Line> lines, String source) { return new Found(lines, "", source); }

    private static String enc(String s) { return URLEncoder.encode(s, StandardCharsets.UTF_8); }

    /** A request's own timeout stops at the headers; this covers the whole answer. */
    static HttpResponse<String> send(HttpClient client, HttpRequest request, int seconds) throws Exception {
        var pending = client.sendAsync(request, HttpResponse.BodyHandlers.ofString());
        try { return pending.get(seconds, TimeUnit.SECONDS); }
        finally { pending.cancel(true); } // does nothing once it has finished
    }

    /** The body at a web address, or null if the server has nothing. Headers come in name, value pairs. */
    private static String text(String url, String... headers) throws Exception {
        var request = HttpRequest.newBuilder(URI.create(url)).header("User-Agent", "VerseHalo/2.4");
        if (headers.length > 0) request.headers(headers);
        var r = send(HTTP, request.build(), 8);
        return r.statusCode() == 200 ? r.body() : null;
    }

    private static JsonObject json(String url, String... headers) throws Exception {
        return JsonParser.parseString(text(url, headers)).getAsJsonObject();
    }

    private static String decode(String base64) {
        return new String(Base64.getDecoder().decode(base64), StandardCharsets.UTF_8);
    }

    private static String plain(String s) {
        return s.toLowerCase(Locale.ROOT).replaceAll("\\(.*?\\)|\\[.*?\\]|（.*?）| - .*", "").replaceAll("[^\\p{L}\\p{N}]", "");
    }

    /** Whether a search result is this song. Searches often put covers and other songs first. */
    static boolean same(String title, long seconds, String otherTitle, long otherSeconds) {
        String a = plain(title), b = plain(otherTitle);
        return !a.isEmpty() && a.equals(b) && (seconds == 0 || Math.abs(seconds - otherSeconds) <= 4);
    }

    private static Found lrclib(Query q) throws Exception {
        List<Lrc.Line> lines = lrclib(q, q.artist);
        // several artists arrive as "A, B": retry with the first one
        if (lines.isEmpty() && q.artist.contains(", ")) lines = lrclib(q, q.artist.substring(0, q.artist.indexOf(", ")));
        return found(lines, "LRCLIB");
    }

    private static List<Lrc.Line> lrclib(Query q, String artist) throws Exception {
        String body = text("https://lrclib.net/api/get?track_name=" + enc(q.title)
            + "&artist_name=" + enc(artist) + "&duration=" + q.seconds);
        JsonElement s = body == null ? null : JsonParser.parseString(body).getAsJsonObject().get("syncedLyrics");
        return s == null || s.isJsonNull() ? List.of() : Lrc.parse(s.getAsString());
    }

    private static Found bini(Query q) throws Exception {
        JsonObject answer = json("https://lyrics-api.binimum.org/?track=" + enc(q.title) + "&artist=" + enc(q.artist)
            + (q.seconds > 0 ? "&duration=" + q.seconds : ""));
        String url = null;
        for (JsonElement e : answer.getAsJsonArray("results")) {
            JsonObject r = e.getAsJsonObject();
            if (!same(q.title, q.seconds, r.get("track_name").getAsString(), r.get("duration").getAsLong())) continue;
            boolean words = r.get("timing_type").getAsString().equals("word");
            if (url == null || words) url = r.get("lyricsUrl").getAsString();
            if (words) break;
        }
        return url == null || !url.startsWith("https://") ? null : found(Lrc.ttml(text(url)), "BiniLyrics");
    }

    private static Found unison(Query q) throws Exception {
        JsonObject data = json("https://unison.boidu.dev/lyrics?song=" + enc(q.title) + "&artist=" + enc(q.artist)
            + (q.seconds > 0 ? "&duration=" + q.seconds : "")).getAsJsonObject("data");
        String format = data.get("format").getAsString(), lyrics = data.get("lyrics").getAsString();
        if (format.equals("ttml")) return found(Lrc.ttml(lyrics), "Unison");
        return format.equals("lrc") ? found(Lrc.parse(lyrics), "Unison") : null;
    }

    /** Needs the user's own key, on a Musixmatch plan that includes synced lyrics. */
    private static Found musixmatch(Query q) throws Exception {
        if (!Files.exists(musixmatchKey())) return null;
        JsonObject subtitle = json("https://api.musixmatch.com/ws/1.1/matcher.subtitle.get?q_track=" + enc(q.title)
                + "&q_artist=" + enc(q.artist) + "&apikey=" + enc(Files.readString(musixmatchKey()).strip()))
            .getAsJsonObject("message").getAsJsonObject("body").getAsJsonObject("subtitle");
        return new Found(Lrc.parse(subtitle.get("subtitle_body").getAsString()),
            "Lyrics powered by www.musixmatch.com", "Musixmatch");
    }

    // ponytail: NetEase, QQ and Kugou have no public API; these are their apps' addresses and can change
    private static Found netease(Query q) throws Exception {
        JsonObject answer = json("https://music.163.com/api/search/get/web?type=1&limit=8&s=" + enc(q.title + " " + q.artist),
            "Referer", "https://music.163.com/");
        for (JsonElement e : answer.getAsJsonObject("result").getAsJsonArray("songs")) {
            JsonObject s = e.getAsJsonObject();
            if (!same(q.title, q.seconds, s.get("name").getAsString(), s.get("duration").getAsLong() / 1000)) continue;
            JsonObject lyric = json("https://music.163.com/api/song/lyric?lv=-1&id=" + s.get("id").getAsLong(),
                "Referer", "https://music.163.com/");
            return found(Lrc.parse(lyric.getAsJsonObject("lrc").get("lyric").getAsString()), "NetEase");
        }
        return null;
    }

    private static Found qq(Query q) throws Exception {
        JsonObject answer = json("https://c.y.qq.com/splcloud/fcgi-bin/smartbox_new.fcg?format=json&key="
            + enc(q.title + " " + q.artist), "Referer", "https://y.qq.com/");
        for (JsonElement e : answer.getAsJsonObject("data").getAsJsonObject("song").getAsJsonArray("itemlist")) {
            JsonObject s = e.getAsJsonObject();
            // this search gives no length, so the artist has to match instead
            String singer = plain(s.get("singer").getAsString());
            if (!same(q.title, 0, s.get("name").getAsString(), 0) || singer.isEmpty()
                    || !plain(q.artist).contains(singer)) continue;
            JsonObject lyric = json("https://c.y.qq.com/lyric/fcgi-bin/fcg_query_lyric_new.fcg?format=json&g_tk=5381&songmid="
                + enc(s.get("mid").getAsString()), "Referer", "https://y.qq.com/");
            return found(Lrc.parse(decode(lyric.get("lyric").getAsString())), "QQ Music");
        }
        return null;
    }

    private static Found kugou(Query q) throws Exception {
        JsonObject answer = json("https://mobilecdn.kugou.com/api/v3/search/song?page=1&pagesize=8&keyword="
            + enc(q.title + " " + q.artist));
        for (JsonElement e : answer.getAsJsonObject("data").getAsJsonArray("info")) {
            JsonObject s = e.getAsJsonObject();
            long seconds = s.get("duration").getAsLong();
            if (!same(q.title, q.seconds, s.get("songname").getAsString(), seconds)) continue;
            JsonArray candidates = json("https://krcs.kugou.com/search?ver=1&man=yes&client=mobi&duration=" + seconds * 1000
                + "&hash=" + enc(s.get("hash").getAsString())).getAsJsonArray("candidates");
            JsonObject c = candidates.get(0).getAsJsonObject();
            JsonObject file = json("https://lyrics.kugou.com/download?ver=1&client=pc&fmt=lrc&charset=utf8&id="
                + enc(c.get("id").getAsString()) + "&accesskey=" + enc(c.get("accesskey").getAsString()));
            return found(Lrc.parse(decode(file.get("content").getAsString())), "Kugou");
        }
        return null;
    }

    private static JsonObject api(String key, String path) throws Exception {
        String answer = text("https://api.spicylyrics.org/v1/" + path, "Authorization", "Bearer " + key);
        return answer == null ? null : JsonParser.parseString(answer).getAsJsonObject().getAsJsonObject("Body");
    }

    /** Needs the user's own key. */
    private static Found spicy(Query q) throws Exception {
        if (!Files.exists(spicyKey())) return null;
        String key = Files.readString(spicyKey()).strip();
        String trackId = q.trackId, title = q.title, artist = q.artist;
        long seconds = q.seconds;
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
        return new Found(lines, credit(body), "Spicy Lyrics");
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
