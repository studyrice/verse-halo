package dev.versehalo;

import com.google.gson.*;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

/**
 * English translations of Korean, Japanese and Chinese lines, from Google or a service the user has a key for,
 * and their romanization, from Google.
 */
final class Translate {
    static final String[] NAMES = {"Google", "Gemini", "Claude", "OpenAI", "DeepL"};
    private static final int GOOGLE = 0, GEMINI = 1, CLAUDE = 2, OPENAI = 3, DEEPL = 4;
    private static final String PROMPT = "The input is a JSON array of consecutive lines from one song. "
        + "Translate each into natural English, using the whole song for context and keeping its tone and slang. "
        + "Reply with only a JSON array of strings: one translation per input line, same order, same length.";
    private static final HttpClient HTTP = HttpClient.newHttpClient();
    private static final ExecutorService EXEC = Executors.newSingleThreadExecutor(r -> Spotify.daemon(r, "versehalo-translate"));
    private static final Map<String, String> DONE = new ConcurrentHashMap<>();
    private static final Set<String> ASKED = ConcurrentHashMap.newKeySet();
    private static final Map<String, String> LATIN = new ConcurrentHashMap<>();
    private static final Set<String> ASKED_LATIN = ConcurrentHashMap.newKeySet();
    private static final long[] pausedUntil = new long[NAMES.length];
    static volatile String problem = "";
    static Path dir; // where the key files are

    static String get(String text) { return DONE.get(text); }

    static String romanized(String text) { return LATIN.get(text); }

    /** Romanized if that is ready, asking for it the first time; otherwise the text as it is. */
    static String latin(String text) {
        String done = LATIN.get(text);
        if (done != null) return done;
        if (ASKED_LATIN.add(text)) { // asked once, so a failure is not retried every frame
            String from = language(text, "zh-CN");
            if (from != null) EXEC.execute(() -> romanize(List.of(text), from));
        }
        return text;
    }

    static Path keyFile(int service) {
        return dir.resolve("versehalo-" + NAMES[service].toLowerCase(Locale.ROOT) + "-key.txt");
    }

    /** Translates again, for when the service or a key changes. */
    static void reset() {
        DONE.clear();
        ASKED.clear();
        LATIN.clear();
        ASKED_LATIN.clear();
        Arrays.fill(pausedUntil, 0);
        problem = "";
    }

    /** Queues the lines not asked about yet. All the work happens off the drawing thread. */
    static void song(List<Lrc.Line> lines) {
        if (lines == queued) return; // still waiting: don't pile up retries behind a slow request
        queued = lines;
        EXEC.execute(() -> {
            try { scan(lines); }
            finally { queued = null; }
        });
    }
    private static volatile List<Lrc.Line> queued;

    private static void scan(List<Lrc.Line> lines) {
        // kana means Japanese, so its kanji-only lines are not mistaken for Chinese
        String lang = lines.stream().anyMatch(line -> kana(line.text())) ? "ja" : "zh-CN";
        Map<String, List<String>> fresh = new HashMap<>(), sounds = new HashMap<>(); // by language
        for (Lrc.Line line : lines) {
            String text = line.text(), from = language(text, lang);
            if (from == null) continue;
            if (Halo.cfg.translate && ASKED.add(text)) fresh.computeIfAbsent(from, k -> new ArrayList<>()).add(text);
            if (Halo.cfg.romanizeLyrics && ASKED_LATIN.add(text)) sounds.computeIfAbsent(from, k -> new ArrayList<>()).add(text);
        }
        // romanized first: it is one quick service. Lines go together, 50 at a time as DeepL takes no more
        sounds.forEach((from, texts) -> {
            for (List<String> part : parts(texts))
                if (!romanize(part, from)) ASKED_LATIN.removeAll(part); // try again at the next scan
        });
        fresh.forEach((from, texts) -> {
            for (List<String> part : parts(texts)) fetch(part, from);
        });
    }

    private static List<List<String>> parts(List<String> texts) {
        List<List<String>> out = new ArrayList<>();
        for (int i = 0; i < texts.size(); i += 50) out.add(texts.subList(i, Math.min(texts.size(), i + 50)));
        return out;
    }

    /** The language to ask for, or null if the text is not Korean, Japanese or Chinese. */
    private static String language(String text, String hanOnly) {
        if (has(text, Character.UnicodeScript.HANGUL)) return "ko";
        if (kana(text)) return "ja";
        return has(text, Character.UnicodeScript.HAN) ? hanOnly : null;
    }

    private static boolean romanize(List<String> texts, String from) {
        if (System.currentTimeMillis() < pausedUntil[GOOGLE]) return false;
        try {
            var r = Lyrics.send(HTTP, google("rm", texts, from).build(), 60);
            if (r.statusCode() != 200) {
                pausedUntil[GOOGLE] = System.currentTimeMillis() + 600_000;
                return false;
            }
            String[] latin = sound(r.body()).split("\n");
            if (latin.length == texts.size() || texts.size() == 1) {
                for (int i = 0; i < texts.size(); i++) {
                    String line = texts.size() == 1 ? String.join(" ", latin).strip() : latin[i].strip();
                    if (!line.isEmpty()) LATIN.put(texts.get(i), line);
                }
                return true;
            }
            for (String text : texts) if (!romanize(List.of(text), from)) return false; // lines came back merged
            return true;
        } catch (Exception e) {
            pausedUntil[GOOGLE] = System.currentTimeMillis() + 30_000; // probably offline
            return false;
        }
    }

    /** The source text in Latin letters: the fourth item of the entries in the first list. */
    static String sound(String body) {
        StringBuilder all = new StringBuilder();
        for (JsonElement piece : JsonParser.parseString(body).getAsJsonArray().get(0).getAsJsonArray()) {
            JsonArray p = piece.getAsJsonArray();
            if (p.size() > 3 && !p.get(3).isJsonNull()) all.append(p.get(3).getAsString());
        }
        return all.toString().strip();
    }

    private static boolean kana(String s) {
        return has(s, Character.UnicodeScript.HIRAGANA) || has(s, Character.UnicodeScript.KATAKANA);
    }

    private static boolean has(String s, Character.UnicodeScript script) {
        return s.codePoints().anyMatch(c -> Character.UnicodeScript.of(c) == script);
    }

    private static void fetch(List<String> texts, String from) {
        int chosen = Math.floorMod(Halo.cfg.translator, NAMES.length);
        List<String> english = chosen == GOOGLE ? null : ask(chosen, texts, from);
        if (english == null) english = ask(GOOGLE, texts, from); // also the fallback for a bad key or a limit
        if (english == null) { ASKED.removeAll(texts); return; }
        for (int i = 0; i < english.size(); i++) {
            String line = english.get(i).strip();
            if (!line.isEmpty() && !line.equalsIgnoreCase(texts.get(i))) DONE.put(texts.get(i), line);
        }
    }

    /** One translation per text, or null if this service could not give that. */
    private static List<String> ask(int service, List<String> texts, String from) {
        if (System.currentTimeMillis() < pausedUntil[service]) return null;
        try {
            String key = service == GOOGLE ? "" : Files.readString(keyFile(service)).strip();
            var r = Lyrics.send(HTTP, request(service, key, texts, from), 60);
            if (r.statusCode() != 200) {
                pausedUntil[service] = System.currentTimeMillis() + 600_000; // bad key or rate limit
                problem = NAMES[service] + " translation failed (" + r.statusCode() + ")";
                return null;
            }
            List<String> english = parse(service, r.body(), texts.size());
            if (english.size() == texts.size()) {
                if (service == Math.floorMod(Halo.cfg.translator, NAMES.length)) problem = "";
                return english;
            }
            if (service != GOOGLE) {
                problem = NAMES[service] + " sent an unusable answer";
                return null;
            }
            List<String> single = new ArrayList<>(); // Google merged lines: do them one at a time
            for (String text : texts) {
                List<String> one = ask(service, List.of(text), from);
                if (one == null) return null;
                single.addAll(one);
            }
            return single;
        } catch (NoSuchFileException e) { problem = "No " + NAMES[service] + " key saved"; }
        catch (Exception e) {
            pausedUntil[service] = System.currentTimeMillis() + 30_000; // probably offline
            problem = NAMES[service] + " translation failed"; // no details: they could hold the key
        }
        return null;
    }

    private static HttpRequest request(int service, String key, List<String> texts, String from) {
        JsonArray lines = new JsonArray();
        texts.forEach(lines::add);
        String url, body;
        String[] headers;
        switch (service) {
            case GEMINI -> {
                url = "https://generativelanguage.googleapis.com/v1beta/models/gemini-3.5-flash-lite:generateContent";
                headers = new String[] {"x-goog-api-key", key};
                JsonObject json = new JsonObject(), config = new JsonObject();
                config.addProperty("responseMimeType", "application/json");
                JsonArray contents = new JsonArray();
                contents.add(parts(lines.toString()));
                json.add("systemInstruction", parts(PROMPT));
                json.add("contents", contents);
                json.add("generationConfig", config);
                body = json.toString();
            }
            case CLAUDE -> {
                url = "https://api.anthropic.com/v1/messages";
                headers = new String[] {"x-api-key", key, "anthropic-version", "2023-06-01"};
                JsonObject json = new JsonObject();
                json.addProperty("model", "claude-haiku-5-5");
                json.addProperty("max_tokens", 8000);
                json.addProperty("system", PROMPT);
                JsonArray messages = new JsonArray();
                messages.add(message("user", lines.toString()));
                json.add("messages", messages);
                body = json.toString();
            }
            case OPENAI -> {
                url = "https://api.openai.com/v1/chat/completions";
                headers = new String[] {"Authorization", "Bearer " + key};
                JsonObject json = new JsonObject();
                json.addProperty("model", "gpt-6-luna");
                json.addProperty("reasoning_effort", "none");
                JsonArray messages = new JsonArray();
                messages.add(message("system", PROMPT));
                messages.add(message("user", lines.toString()));
                json.add("messages", messages);
                body = json.toString();
            }
            case DEEPL -> { // free keys end in :fx and have their own address
                url = "https://api" + (key.endsWith(":fx") ? "-free" : "") + ".deepl.com/v2/translate";
                headers = new String[] {"Authorization", "DeepL-Auth-Key " + key};
                JsonObject json = new JsonObject();
                json.add("text", lines);
                json.addProperty("source_lang", from.substring(0, 2).toUpperCase(Locale.ROOT));
                json.addProperty("target_lang", "EN-US");
                json.addProperty("context", String.join("\n", texts));
                body = json.toString();
            }
            default -> { return google("t", texts, from).build(); }
        }
        var request = HttpRequest.newBuilder(URI.create(url)).header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body));
        request.headers(headers);
        return request.build();
    }

    /** ponytail: unofficial free endpoint; if Google closes it, a key is the way. "t" translates, "rm" romanizes. */
    private static HttpRequest.Builder google(String want, List<String> texts, String from) {
        return HttpRequest.newBuilder(URI.create("https://translate.googleapis.com/translate_a/single"))
            .header("Content-Type", "application/x-www-form-urlencoded")
            .POST(HttpRequest.BodyPublishers.ofString("client=gtx&dt=" + want + "&tl=en&sl=" + from + "&q="
                + URLEncoder.encode(String.join("\n", texts), StandardCharsets.UTF_8)));
    }

    /** Gemini's {"parts": [{"text": ...}]}. */
    private static JsonObject parts(String text) {
        JsonObject part = new JsonObject(), out = new JsonObject();
        part.addProperty("text", text);
        JsonArray parts = new JsonArray();
        parts.add(part);
        out.add("parts", parts);
        return out;
    }

    private static JsonObject message(String role, String content) {
        JsonObject m = new JsonObject();
        m.addProperty("role", role);
        m.addProperty("content", content);
        return m;
    }

    static List<String> parse(int service, String body, int count) {
        JsonElement json = JsonParser.parseString(body);
        List<String> out = new ArrayList<>();
        if (service == GOOGLE) { // [[[english, original, ...], ...], ...], one entry per sentence
            StringBuilder all = new StringBuilder();
            for (JsonElement piece : json.getAsJsonArray().get(0).getAsJsonArray())
                all.append(piece.getAsJsonArray().get(0).getAsString());
            String text = all.toString().strip();
            return count == 1 ? List.of(text.replace('\n', ' ')) : List.of(text.split("\n"));
        }
        JsonObject o = json.getAsJsonObject();
        if (service == DEEPL) {
            for (JsonElement t : o.getAsJsonArray("translations")) out.add(t.getAsJsonObject().get("text").getAsString());
            return out;
        }
        StringBuilder text = new StringBuilder();
        if (service == OPENAI) {
            text.append(o.getAsJsonArray("choices").get(0).getAsJsonObject().getAsJsonObject("message").get("content").getAsString());
        } else {
            JsonArray blocks = service == CLAUDE ? o.getAsJsonArray("content")
                : o.getAsJsonArray("candidates").get(0).getAsJsonObject().getAsJsonObject("content").getAsJsonArray("parts");
            for (JsonElement b : blocks) // Claude can also send blocks without text
                if (b.getAsJsonObject().has("text")) text.append(b.getAsJsonObject().get("text").getAsString());
        }
        // tolerate words or a code fence around the array
        String array = text.substring(text.indexOf("["), text.lastIndexOf("]") + 1);
        for (JsonElement line : JsonParser.parseString(array).getAsJsonArray()) out.add(line.getAsString());
        return out;
    }
}
