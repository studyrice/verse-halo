package dev.versehalo;

import com.mojang.blaze3d.platform.InputConstants;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.*;
import java.util.function.*;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

/** A sidebar of categories with rows of switches, choices and sliders. */
final class SettingsScreen extends Screen {
    private static final String[] TABS = {"General", "Color", "Effects", "Position", "Song card", "Translation", "Lyrics", "Music"};
    private static final int ACCENT = 0xFF3D5AFE, PANEL = 0xF0181A22, SIDE = 0xF0111218, ROW = 0xFF232632,
        HOVER = 0xFF2D3140, TEXT = 0xFFF2F3F7, MUTED = 0xFF9296A8, W = 400, H = 248, SIDE_W = 104, ROW_H = 22, SHOWN = 9;
    private static final Runnable RELOAD = () -> Spotify.refetch = true; // look for lyrics again
    private static int tab;
    private int scroll;
    private String note = "";
    private Row dragging;
    private float zoom = 1; // undoes the GUI Scale setting; the menu is laid out in its own units
    private float px = 1; // screen pixels per menu unit
    private float tabAt = tab; // where the tab highlight is while gliding
    private float shown; // 0 to 1: the rows of a newly opened tab sliding in
    private static final Map<String, String> HELP = Map.ofEntries(
        help("Lyrics", "Show or hide the floating lyrics"), help("Follow view", "Lyrics move with your camera"),
        help("Hide when zoomed", "No lyrics while you zoom in"), help("Earlier by (ms)", "Raise this if the words run late"),
        help("Mood colors", "Color by the mood of the words"), help("Album colors", "Color from the cover art"),
        help("Color", "Your own lyric color"), help("Color the text", "Tint the letters, not just the glow"),
        help("Chroma", "Rainbow colors that move"), help("Unsung words %", "How bright words are before they're sung"),
        help("Glow", "Light around the words"), help("Outline", "A dark edge for bright skies"),
        help("Backdrop", "A strip behind each row"), help("Wavy", "Letters ride a wave"),
        help("Bounce", "The sung word hops"), help("Fly-in words", "Words drop into place"),
        help("Sparks", "Pixels rise off the sung word"), help("Chorus pop", "Lines sung 3+ times hit harder"),
        help("Shrink old lines away", "Finished lines drift off"), help("Emphasis on held words", "Stress long notes"),
        help("Line placement", "Where each new line appears"), help("Position", "Which side of you lines sit on"),
        help("Move on screen", "Drag the lyrics and card around"), help("Card glow and bars", "Cover glow and bouncing bars"),
        help("Next song card", "Preview of the queued song"), help("HD cover", "Sharp art instead of pixel art"),
        help("Translation", "English under other languages"), help("Romanized lyrics", "How it sounds, in Latin letters"),
        help("Translator", "Google is free; others need your key"), help("Lyrics source", "This one is tried first"));

    private static Map.Entry<String, String> help(String label, String text) { return Map.entry(label, text); }
    private final Map<String, Float> knobs = new HashMap<>(); // the same for each switch
    private long lastFrame;

    /** A switch has on, a slider has get and set, anything else is a button showing value. */
    private record Row(String label, Supplier<String> value, Runnable click, Runnable back, BooleanSupplier on,
                       int min, int max, int step, IntSupplier get, IntConsumer set) {}

    SettingsScreen() { super(Component.literal("Verse Halo")); }

    private static Row toggle(String label, BooleanSupplier on, Runnable flip) {
        return new Row(label, null, flip, null, on, 0, 0, 0, null, null);
    }

    private static Row button(String label, Supplier<String> value, Runnable click) {
        return new Row(label, value, click, null, null, 0, 0, 0, null, null);
    }

    private static Row cycle(String label, String[] names, IntSupplier get, IntConsumer set) {
        return new Row(label, () -> names[Math.floorMod(get.getAsInt(), names.length)],
            () -> set.accept(Math.floorMod(get.getAsInt() + 1, names.length)),
            () -> set.accept(Math.floorMod(get.getAsInt() - 1, names.length)), null, 0, 0, 0, null, null);
    }

    private static Row slider(String label, int min, int max, int step, IntSupplier get, IntConsumer set) {
        return new Row(label, null, null, null, null, min, max, step, get, set);
    }

    private List<Row> rows() {
        Halo.Config c = Halo.cfg;
        return switch (tab) {
            case 0 -> List.of(
                toggle("Lyrics", () -> c.on, () -> c.on = !c.on),
                toggle("Follow view", () -> c.follow, () -> c.follow = !c.follow),
                toggle("Hide when zoomed", () -> c.hideZoom, () -> c.hideZoom = !c.hideZoom),
                slider("Earlier by (ms)", -3000, 3000, 50, () -> c.offset, v -> c.offset = v));
            case 1 -> List.of(
                toggle("Mood colors", () -> c.moodColor, () -> c.moodColor = !c.moodColor),
                toggle("Album colors", () -> c.albumColor, () -> c.albumColor = !c.albumColor),
                cycle("Color", Halo.COLOR_NAMES, () -> c.color, v -> { c.color = v; c.albumColor = c.moodColor = false; }),
                toggle("Color the text", () -> c.tint, () -> c.tint = !c.tint),
                toggle("Chroma", () -> c.chroma, () -> c.chroma = !c.chroma),
                slider("Red", 0, 255, 1, () -> c.red, v -> { c.red = v; custom(); }),
                slider("Green", 0, 255, 1, () -> c.green, v -> { c.green = v; custom(); }),
                slider("Blue", 0, 255, 1, () -> c.blue, v -> { c.blue = v; custom(); }),
                slider("Unsung words %", 5, 100, 5, () -> c.dim, v -> c.dim = v));
            case 2 -> List.of(
                cycle("Glow", new String[] {"Off", "Normal", "Bright", "Max"}, () -> c.glowLevel, v -> c.glowLevel = v),
                toggle("Outline", () -> c.outline, () -> c.outline = !c.outline),
                toggle("Text shadow", () -> c.shadow, () -> c.shadow = !c.shadow),
                cycle("Backdrop", new String[] {"Off", "Light", "Dark"}, () -> c.shade, v -> c.shade = v),
                toggle("Wavy", () -> c.wave, () -> c.wave = !c.wave),
                toggle("Bounce", () -> c.bounce, () -> c.bounce = !c.bounce),
                toggle("Fly-in words", () -> c.flyIn, () -> c.flyIn = !c.flyIn),
                toggle("Sparks", () -> c.sparks, () -> c.sparks = !c.sparks),
                toggle("Chorus pop", () -> c.chorusPop, () -> c.chorusPop = !c.chorusPop),
                toggle("Shrink old lines away", () -> c.shrinkAway, () -> c.shrinkAway = !c.shrinkAway),
                cycle("Emphasis on held words", new String[] {"Off", "Normal", "Strong"}, () -> c.emphasis, v -> c.emphasis = v));
            case 3 -> List.of(
                cycle("Line placement", new String[] {"Set side", "Scattered", "Where you look"}, () -> c.placement, v -> c.placement = v),
                cycle("Position", new String[] {"Front", "Behind", "Left", "Right", "Above"}, () -> c.position, v -> c.position = v),
                slider("Distance", 2, 20, 1, () -> c.distance, v -> c.distance = v),
                slider("Height", -3, 6, 1, () -> c.height, v -> c.height = v),
                slider("Lyric size %", 50, 400, 5, () -> c.size, v -> c.size = v),
                slider("Line spacing", 0, 32, 1, () -> c.spacing, v -> c.spacing = v),
                button("Move on screen", () -> c.shiftX != 0 || c.shiftY != 0 ? "Moved" : "Open",
                    () -> { onClose(); Halo.openEdit = true; }),
                button("Reset lyric position", () -> "Reset", () -> { c.shiftX = c.shiftY = 0; c.height = 1; }));
            case 4 -> List.of(
                toggle("Song card", () -> c.card, () -> c.card = !c.card),
                toggle("Horizontal layout", () -> c.wide, () -> c.wide = !c.wide),
                toggle("Time bar", () -> c.timeBar, () -> c.timeBar = !c.timeBar),
                toggle("Card glow and bars", () -> c.cardGlow, () -> c.cardGlow = !c.cardGlow),
                toggle("Media buttons", () -> c.cardControls, () -> c.cardControls = !c.cardControls),
                toggle("Next song card", () -> c.nextCard, () -> c.nextCard = !c.nextCard),
                cycle("Text color", Halo.COLOR_NAMES, () -> c.cardText, v -> c.cardText = v),
                cycle("Time bar color", Halo.COLOR_NAMES, () -> c.barColor, v -> { c.barColor = v; c.albumColor = false; }),
                toggle("Background box", () -> c.cardBack, () -> c.cardBack = !c.cardBack),
                cycle("Background color", Halo.BACK_NAMES, () -> c.backColor, v -> c.backColor = v),
                slider("Background opacity %", 5, 100, 5, () -> c.backAlpha, v -> c.backAlpha = v),
                toggle("Cover art", () -> c.cover, () -> c.cover = !c.cover),
                toggle("HD cover", () -> c.hdCover, () -> c.hdCover = !c.hdCover),
                cycle("Corner", new String[] {"Top left", "Top right", "Bottom left", "Bottom right"}, () -> c.corner,
                    v -> { c.corner = v; c.cardX = c.cardY = -1; }),
                slider("Card size %", 40, 250, 5, () -> c.cardScale, v -> c.cardScale = v));
            case 5 -> {
                int service = Math.floorMod(c.translator, Translate.NAMES.length);
                String prefix = new String[] {"", "", "sk-ant-", "sk-", ""}[service];
                yield List.of(
                    toggle("Translation", () -> c.translate, () -> c.translate = !c.translate),
                    toggle("Romanized lyrics", () -> c.romanizeLyrics, () -> c.romanizeLyrics = !c.romanizeLyrics),
                    toggle("Romanized queue", () -> c.romanizeQueue, () -> c.romanizeQueue = !c.romanizeQueue),
                    cycle("Translator", Translate.NAMES, () -> c.translator, v -> { c.translator = v; note = ""; Translate.reset(); }),
                    button("API key", () -> service == 0 ? "Not needed" : saved(Translate.keyFile(service)), () -> {}),
                    button("Copy your key, then", () -> "Import", () -> {
                        if (service == 0) note = "Google needs no key";
                        else importKey(Translate.keyFile(service), prefix, 20, Translate::reset);
                    }),
                    button("Delete the saved key", () -> "Remove", () -> {
                        if (service > 0) remove(Translate.keyFile(service), Translate::reset);
                    }));
            }
            case 6 -> List.of(
                cycle("Lyrics source", Lyrics.NAMES, () -> c.lyricSource,
                    v -> { c.lyricSource = v; Spotify.refetch = true; }),
                button("Copy an .lrc for this song, then", () -> "Import", this::importLrc),
                button("Delete this song's .lrc", () -> "Remove", () -> {
                    Spotify.Song song = Spotify.song;
                    if (song != null) remove(Lyrics.file(song.title(), song.artist()), RELOAD);
                }),
                button("Spicy key (" + saved(Lyrics.spicyKey()) + "): copy, then", () -> "Import",
                    () -> importKey(Lyrics.spicyKey(), "sl_", 4, RELOAD)),
                button("Delete the Spicy key", () -> "Remove",
                    () -> remove(Lyrics.spicyKey(), RELOAD)),
                button("Musixmatch key (" + saved(Lyrics.musixmatchKey()) + "): copy, then", () -> "Import",
                    () -> importKey(Lyrics.musixmatchKey(), "", 20, RELOAD)),
                button("Delete the Musixmatch key", () -> "Remove",
                    () -> remove(Lyrics.musixmatchKey(), RELOAD)));
            default -> List.of(
                button("Previous song", () -> "<<", () -> Spotify.control("previous")),
                button("Play or pause", () -> Spotify.song != null && Spotify.song.playing() ? "Pause" : "Play",
                    () -> Spotify.control("play-pause")),
                button("Next song", () -> ">>", () -> Spotify.control("next")));
        };
    }

    private void importLrc() {
        Spotify.Song song = Spotify.song;
        String text = minecraft.keyboardHandler.getClipboard();
        if (song == null) note = "Play the song first";
        else if (Lrc.parse(text).isEmpty()) note = "The clipboard doesn't hold synced lyrics";
        else {
            try {
                Path file = Lyrics.file(song.title(), song.artist());
                Files.createDirectories(file.getParent());
                Files.writeString(file, text);
                Spotify.refetch = true;
                note = "Lyrics imported";
            } catch (Exception e) { note = "Could not save the lyrics"; }
        }
    }

    private static String saved(Path key) { return Files.exists(key) ? "Saved" : "None"; }

    /** The rows on screen; long tabs scroll with the mouse wheel. */
    private List<Row> visible(List<Row> all) {
        return all.subList(scroll, Math.min(all.size(), scroll + SHOWN));
    }

    @Override
    public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        if (dragging == null) scroll = Math.clamp(scroll - (int) Math.signum(vertical), 0, Math.max(0, rows().size() - SHOWN));
        return true;
    }

    /** Reads a key from the clipboard, so it never goes through chat or the game log. */
    private void importKey(Path file, String prefix, int shortest, Runnable changed) {
        String key = minecraft.keyboardHandler.getClipboard().strip();
        // a key for one service must not be saved, and then sent, as another's
        boolean wrong = !prefix.equals("sl_") && key.startsWith("sl_") || !prefix.equals("sk-ant-") && key.startsWith("sk-ant-");
        if (wrong || !key.startsWith(prefix) || key.length() < shortest || key.contains("://")
                || key.chars().anyMatch(ch -> ch <= ' ' || ch > '~')) {
            note = "The clipboard doesn't hold a key for this";
            return;
        }
        try {
            Files.writeString(file, key);
            try { Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-------")); }
            catch (UnsupportedOperationException windows) {} // the user folder is already private there
            changed.run();
            note = "Key imported";
        } catch (Exception e) { note = "Could not save the key"; }
    }

    private void remove(Path file, Runnable changed) {
        try {
            Files.deleteIfExists(file);
            changed.run();
            note = "Removed";
        } catch (Exception e) { note = "Could not remove it"; }
    }

    private static void custom() {
        Halo.cfg.color = Halo.COLOR_NAMES.length - 1;
        Halo.cfg.tint = true;
        Halo.cfg.chroma = false;
        Halo.cfg.albumColor = false;
        Halo.cfg.moodColor = false;
    }

    private int left() { return ((int) (width / zoom) - W) / 2; }

    private int top() { return ((int) (height / zoom) - H) / 2; }

    private static boolean in(double mx, double my, int x, int y, int w, int h) {
        return mx >= x && mx < x + w && my >= y && my < y + h;
    }

    private void box(GuiGraphicsExtractor g, float x, float y, float w, float h, int color) {
        Halo.round(g, x, y, w, h, Math.min(6, h / 2), color, px);
    }

    private void label(GuiGraphicsExtractor g, String text, int x, int y, int color) {
        g.text(font, text, x, y, color, false);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
        super.extractRenderState(g, mouseX, mouseY, delta);
        // same size at any GUI Scale, but never bigger than the window
        zoom = Math.min(Halo.UI_SCALE / (float) minecraft.getWindow().getGuiScale(),
            Math.min(width / (W + 8f), height / (H + 8f)));
        px = zoom * (float) minecraft.getWindow().getGuiScale();
        long now = System.nanoTime();
        float glide = Math.min(1, (now - lastFrame) / 1e9f * 16);
        lastFrame = now;
        tabAt += (tab - tabAt) * glide;
        shown += (1 - shown) * glide;
        int mx = (int) (mouseX / zoom), my = (int) (mouseY / zoom);
        g.pose().pushMatrix();
        g.pose().scale(zoom);
        int x = left(), y = top(), cx = x + SIDE_W + 8, cw = W - SIDE_W - 16;
        box(g, x, y, W, H, PANEL);
        box(g, x, y, SIDE_W, H, SIDE);
        label(g, "VERSE HALO", x + 12, y + 12, TEXT);
        float at = y + 34 + tabAt * 20;
        box(g, x + 6, at, SIDE_W - 12, 18, ACCENT);
        box(g, x + 2, at + 4, 2, 10, TEXT);
        for (int i = 0; i < TABS.length; i++) {
            int ty = y + 34 + i * 20;
            if (i != tab && in(mx, my, x + 6, ty, SIDE_W - 12, 18)) box(g, x + 6, ty, SIDE_W - 12, 18, HOVER);
            label(g, TABS[i], x + 13, ty + 5, i == tab ? TEXT : MUTED);
        }
        label(g, TABS[tab], cx + 2, y + 12, TEXT);
        label(g, "x", x + W - 16, y + 11, MUTED);
        List<Row> all = rows(); // built once per frame: it checks the key files
        if (all.size() > SHOWN) { // scrollbar
            float track = SHOWN * ROW_H - 3, thumb = track * SHOWN / all.size();
            box(g, x + W - 6, y + 30, 3, track, ROW);
            box(g, x + W - 6, y + 30 + (track - thumb) * scroll / (all.size() - SHOWN), 3, thumb, ACCENT);
        }
        nowPlaying(g, x + 6, y + H - 38);
        String help = "";
        cx += Math.round((1 - shown) * 12);

        List<Row> rows = visible(all);
        for (int i = 0; i < rows.size(); i++) {
            Row row = rows.get(i);
            int ry = y + 30 + i * ROW_H, end = cx + cw - 8;
            boolean hovered = in(mx, my, cx, ry, cw, ROW_H - 3);
            if (hovered) help = HELP.getOrDefault(row.label(), "");
            box(g, cx, ry, cw, ROW_H - 3, hovered ? HOVER : ROW);
            label(g, row.label(), cx + 8, ry + 6, TEXT);
            if (row.on() != null) { // switch
                boolean on = row.on().getAsBoolean();
                float to = on ? 1 : 0, was = knobs.getOrDefault(row.label(), to), slid = was + (to - was) * glide;
                knobs.put(row.label(), slid);
                box(g, end - 22, ry + 4, 22, 11, on ? ACCENT : 0xFF4A4E5E);
                box(g, end - 20 + 11 * slid, ry + 6, 7, 7, TEXT);
            } else if (row.get() != null) { // slider
                int v = row.get().getAsInt(), from = end - 100;
                int fill = (int) (100 * Math.clamp((v - row.min()) / (double) (row.max() - row.min()), 0, 1));
                box(g, from, ry + 8, 100, 3, 0xFF4A4E5E);
                box(g, from, ry + 8, Math.max(3, fill), 3, ACCENT);
                box(g, from + fill - 4.5f, ry + 5, 9, 9, TEXT);
                String number = String.valueOf(v);
                label(g, number, from - 8 - font.width(number), ry + 6, MUTED);
            } else {
                String value = row.value().get();
                int bw = buttonWidth(row, value);
                box(g, end - bw, ry + 2, bw, 15, ACCENT);
                label(g, value, end - bw / 2 - font.width(value) / 2, ry + 6, TEXT);
                if (row.back() != null) { // a choice: it goes both ways
                    label(g, "<", end - bw + 5, ry + 6, TEXT);
                    label(g, ">", end - 5 - font.width(">"), ry + 6, TEXT);
                }
            }
        }
        if (tab == 1) box(g, x + W - 44, y + 9, 18, 12, 0xFF000000 | Halo.color());
        // one line at the bottom: what just happened, else what the hovered row does, else about the tab
        String hint = !note.isEmpty() ? note : !help.isEmpty() ? help
            : tab == 7 ? "Change keys in Options, Controls"
            : tab == 6 ? (Spotify.song == null ? "Nothing playing" : Spotify.status)
            : tab == 5 ? (Translate.problem.isEmpty() ? "Without a working key, Google is used" : Translate.problem)
            : all.stream().anyMatch(r -> r.back() != null) ? "Click < or > to step through choices" : "";
        label(g, hint, x + SIDE_W + 10, y + H - 13, MUTED);
        if (tab == 7) upNext(g, cx + 2, y + 34 + rows.size() * ROW_H, cw - 4);
        g.pose().popMatrix();
    }

    private int buttonWidth(Row row, String value) { return Math.max(56, font.width(value) + (row.back() != null ? 28 : 12)); }

    /** The current song, at the foot of the sidebar. */
    private void nowPlaying(GuiGraphicsExtractor g, int x, int y) {
        Spotify.Song song = Spotify.song;
        if (song == null) return;
        box(g, x, y, SIDE_W - 12, 32, ROW);
        box(g, x + 4, y + 6, 2, 20, 0xFF000000 | Halo.color());
        label(g, fit(song.title(), SIDE_W - 26), x + 10, y + 7, TEXT);
        label(g, fit(song.artist(), SIDE_W - 26), x + 10, y + 18, MUTED);
    }

    private String fit(String text, int width) {
        if (font.width(text) <= width) return text;
        while (!text.isEmpty() && font.width(text + "...") > width)
            text = text.substring(0, text.offsetByCodePoints(text.length(), -1));
        return text + "...";
    }

    /** The queue, under the music buttons. */
    private void upNext(GuiGraphicsExtractor g, int x, int y, int width) {
        List<UpNext.Song> songs = UpNext.songs;
        label(g, "Up next", x, y, TEXT);
        if (songs.isEmpty()) {
            label(g, !UpNext.problem.isEmpty() ? UpNext.problem
                : UpNext.connected ? "Nothing queued" : "Needs the Spicetify script (see README)", x, y + 12, MUTED);
        }
        for (int i = 0; i < songs.size(); i++) {
            UpNext.Song next = songs.get(i);
            String song = (i + 1) + ". " + Halo.queueText(next.title())
                + (next.artist().isEmpty() ? "" : " - " + Halo.queueText(next.artist()));
            label(g, fit(song, width), x, y + 12 + i * 11, MUTED);
        }
    }

    private void slide(Row row, double mouseX) {
        double mx = mouseX / zoom;
        int from = left() + W - 16 - 100;
        double at = Math.clamp((mx - from) / 100.0, 0.0, 1.0);
        row.set().accept(row.min() + (int) Math.round(at * (row.max() - row.min()) / row.step()) * row.step());
        Halo.moved = true;
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent e, boolean doubleClick) {
        if (e.button() != InputConstants.MOUSE_BUTTON_LEFT) return super.mouseClicked(e, doubleClick);
        int x = left(), y = top(), cx = x + SIDE_W + 8, cw = W - SIDE_W - 16;
        double mx = e.x() / zoom, my = e.y() / zoom;
        if (in(mx, my, x + W - 22, y + 6, 18, 18)) { onClose(); return true; }
        for (int i = 0; i < TABS.length; i++)
            if (in(mx, my, x + 6, y + 34 + i * 20, SIDE_W - 12, 18)) { if (tab != i) shown = 0; tab = i; scroll = 0; note = ""; return true; }
        List<Row> rows = visible(rows());
        for (int i = 0; i < rows.size(); i++) {
            if (!in(mx, my, cx, y + 30 + i * ROW_H, cw, ROW_H - 3)) continue;
            Row row = rows.get(i);
            if (row.set() != null) slide(dragging = row, e.x());
            else {
                // the left arrow of a choice steps back; anywhere else steps on
                int end = cx + cw - 8;
                boolean back = row.back() != null && mx < end - buttonWidth(row, row.value().get()) + 16
                    && mx >= end - buttonWidth(row, row.value().get());
                (back ? row.back() : row.click()).run();
                Halo.save();
                Halo.moved = true;
            }
            return true;
        }
        return super.mouseClicked(e, doubleClick);
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent e, double dx, double dy) {
        if (dragging == null) return super.mouseDragged(e, dx, dy);
        slide(dragging, e.x());
        return true;
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent e) {
        if (dragging != null) { dragging = null; Halo.save(); }
        return super.mouseReleased(e);
    }

    @Override
    public void onClose() {
        Halo.save();
        super.onClose();
    }

    @Override
    public boolean isPauseScreen() { return false; }
}
