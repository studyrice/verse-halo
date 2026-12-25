package dev.versehalo;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.*;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.*;

/** Parses synced lyrics: "[mm:ss.xx] text" (LRC) and Apple-style TTML, which also times words. */
public final class Lrc {
    /** A timed piece of a word; chars excludes spaces. */
    public record Syl(int chars, long start, long end) {}
    public record Line(long start, long end, String text, List<Syl> syls) {}
    private static final String TIME = "(\\d{1,4}):(\\d{1,2}(?:\\.\\d{1,6})?)"; // bounded: the file is from a stranger
    private static final Pattern STAMP = Pattern.compile("\\[" + TIME + "\\]");
    private static final Pattern WORD_TIME = Pattern.compile("\\s*<" + TIME + ">\\s*"); // "enhanced" LRC
    private static final Pattern CREDIT = Pattern.compile("^(作词|作曲|编曲|制作人|詞|曲)\\s*[:：].*"); // Chinese sites add these

    public static List<Line> parse(String lrc) {
        List<Line> raw = new ArrayList<>();
        for (String s : lrc.split("\\R")) {
            s = s.strip();
            Matcher m = STAMP.matcher(s);
            List<Long> times = new ArrayList<>(); // a repeated line can carry several
            int end = 0;
            while (m.find(end) && m.start() == end) {
                times.add(Long.parseLong(m.group(1)) * 60000 + Math.round(Double.parseDouble(m.group(2)) * 1000));
                end = m.end();
            }
            String text = WORD_TIME.matcher(s.substring(end)).replaceAll(" ").strip();
            if (!CREDIT.matcher(text).matches()) for (long t : times) raw.add(new Line(t, 0, text, List.of()));
        }
        raw.sort(Comparator.comparingLong(Line::start));
        List<Line> out = new ArrayList<>();
        for (int i = 0; i < raw.size(); i++) {
            long end = i + 1 < raw.size() ? raw.get(i + 1).start : raw.get(i).start + 5000;
            out.add(new Line(raw.get(i).start, end, raw.get(i).text, List.of()));
        }
        return out;
    }

    public static List<Line> ttml(String xml) throws Exception {
        var factory = DocumentBuilderFactory.newInstance();
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true); // the file is from a stranger
        var builder = factory.newDocumentBuilder();
        builder.setErrorHandler(new org.xml.sax.helpers.DefaultHandler()); // still throws, without printing
        var doc = builder.parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
        List<Line> out = new ArrayList<>();
        NodeList rows = doc.getElementsByTagName("p");
        for (int i = 0; i < rows.getLength(); i++) {
            Element p = (Element) rows.item(i);
            if (!p.hasAttribute("begin")) continue; // untimed lyrics
            StringBuilder text = new StringBuilder();
            List<Syl> syls = new ArrayList<>();
            walk(p, text, syls);
            String line = text.toString().strip().replaceAll("\\s+", " ");
            out.add(new Line(time(p.getAttribute("begin")), time(p.getAttribute("end")), line, syls));
        }
        return out;
    }

    private static void walk(Element e, StringBuilder text, List<Syl> syls) {
        for (Node n = e.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof org.w3c.dom.Text t) text.append(t.getData());
            else if (n instanceof Element span && !span.hasAttribute("ttm:role")) { // skips backing vocals and translations
                if (!span.hasAttribute("begin")) { walk(span, text, syls); continue; }
                String part = span.getTextContent();
                text.append(part);
                syls.add(new Syl(part.replaceAll("\\s", "").length(), time(span.getAttribute("begin")), time(span.getAttribute("end"))));
            }
        }
    }

    /** "1:02:03.4", "2:03.4", "3.4" or "3.4s", in milliseconds. */
    private static long time(String s) {
        double seconds = 0;
        for (String part : s.replace("s", "").split(":")) seconds = seconds * 60 + Double.parseDouble(part);
        return Math.round(seconds * 1000);
    }
}
