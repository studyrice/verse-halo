package dev.versehalo;

import java.util.*;
import java.util.regex.*;

/** Parses "[mm:ss.xx] text" synced lyrics. */
public final class Lrc {
    /** A timed piece of a word; chars excludes spaces. */
    public record Syl(int chars, long start, long end) {}
    public record Line(long start, long end, String text, List<Syl> syls) {}
    private static final Pattern P = Pattern.compile("^\\[(\\d+):(\\d+(?:\\.\\d+)?)\\](.*)$");

    public static List<Line> parse(String lrc) {
        List<Line> raw = new ArrayList<>();
        for (String s : lrc.split("\\R")) {
            Matcher m = P.matcher(s.trim());
            if (!m.matches()) continue;
            long t = Long.parseLong(m.group(1)) * 60000 + Math.round(Double.parseDouble(m.group(2)) * 1000);
            raw.add(new Line(t, 0, m.group(3).trim(), List.of()));
        }
        List<Line> out = new ArrayList<>();
        for (int i = 0; i < raw.size(); i++) {
            long end = i + 1 < raw.size() ? raw.get(i + 1).start : raw.get(i).start + 5000;
            out.add(new Line(raw.get(i).start, end, raw.get(i).text, List.of()));
        }
        return out;
    }
}
