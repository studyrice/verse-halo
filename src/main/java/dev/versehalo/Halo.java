package dev.versehalo;

import com.google.gson.Gson;
import com.mojang.blaze3d.platform.InputConstants;
import java.nio.file.*;
import java.util.*;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents;
import net.fabricmc.loader.api.FabricLoader;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.phys.Vec3;

public class Halo implements ClientModInitializer {
    private static final double PIXEL = 0.045; // blocks per font pixel
    static final float UI_SCALE = 3; // the card and menu are sized as at GUI Scale 3, whatever it is set to
    private static final Gson GSON = new Gson();
    static Config cfg = new Config();
    static volatile boolean moved, openEdit;
    static int boxX, boxY, boxW, boxH; // where the card was last drawn
    // The HUD's size and GUI Scale, read only while no screen is open. Some mods (BetterScreens) switch
    // the scale for their screens while the HUD behind is still drawn at the normal one.
    private static int hudW, hudH;
    private static float hudScale;

    static boolean overCard(double x, double y) {
        return x >= boxX && x <= boxX + boxW && y >= boxY && y <= boxY + boxH;
    }

    /** The field of view actually being drawn, so zoom is followed. Falls back to the option. */
    private static double fov(Minecraft mc) {
        if (!noCameraFov) try {
            if (cameraMethod == null) cameraMethod = mc.gameRenderer.getClass().getMethod("mainCamera");
            Object camera = cameraMethod.invoke(mc.gameRenderer);
            if (fovMethod == null) {
                fovMethod = camera.getClass().getDeclaredMethod("getFov");
                fovMethod.setAccessible(true);
            }
            return ((Number) fovMethod.invoke(camera)).doubleValue();
        } catch (NoSuchMethodException e) { noCameraFov = true; }
        catch (ReflectiveOperationException e) {} // this frame only
        return mc.options.fov().get();
    }
    private static boolean noCameraFov;
    private static Path cfgFile;
    private Vec3 eye, fwd, rgt, up;
    private double focal, unit;
    private final Map<Long, Double> lifts = new HashMap<>(); // where each line is while gliding up
    private long lastFrame, songSince;
    private double followYaw; // trails the real view a little, so following lines don't jerk
    private boolean openGui;
    private final Map<Long, Anchor> anchors = new HashMap<>();
    private String songId = "";
    private List<Lrc.Line> scanned;
    private long rescan;
    private static final Map<String, Layout> WRAPS = new HashMap<>();
    private static final Map<String, Glyphs> GLYPHS = new HashMap<>();
    private static java.lang.reflect.Method cameraMethod, fovMethod;
    private int[] accentArt;
    private static int accent = -1; // the cover's strongest color, or -1 if it has none
    private static int mood = -1; // the song's mood color, or -1 if none stands out
    private List<Lrc.Line> moodLines;
    private long moodAt;
    private Set<String> chorus = Set.of();
    private static final int BLOCKS = 24; // detail of the pixel style
    private final Cover cover = new Cover("cover"), nextCover = new Cover("next_cover");
    // where the card's media buttons were last drawn, in card units from the card's corner
    private static float buttonsX, buttonsY, buttonScale;
    private static long buttonsDrawn;

    /** Where a line sits, and which way its rows stack. */
    private record Anchor(Vec3 pos, Vec3 up) {
        Vec3 raised(double blocks) { return pos.add(up.scale(blocks)); }
    }
    private record Row(String text, String[] words) {}
    private record Layout(List<Row> rows, int letters) {}
    /** A word's letters, and how far into the word each starts; the last entry is its width. */
    private record Glyphs(String[] letters, int[] at) {
        int width() { return at[letters.length]; }
    }
    private static final Vec3 UPRIGHT = new Vec3(0, 1, 0);

    static final class Config {
        boolean on = true, card = true, follow = false;
        boolean translate = true, cover = true, chroma = false, wave = false, bounce = true, tint = false;
        int position = 0, corner = 0, dim = 35, spacing = 8, cardScale = 100;
        boolean hideZoom = true, hdCover = true, shadow = true;
        boolean outline = true;
        boolean albumColor = true, moodColor = true, flyIn = true, sparks = true;
        boolean chorusPop = true, shrinkAway = true, cardGlow = true;
        // the settings menu's own look
        int uiTheme = 0, uiAccent = 0, uiOpacity = 94, uiRound = 6, uiSize = 100, uiX = 0, uiY = 0;
        boolean uiSidebarRight = false, uiAnimate = true, uiHelp = true, uiNowPlaying = true;
        int shade = 0; // backdrop: 0 off, 1 light, 2 dark
        boolean wide = true, timeBar = true, cardBack = true;
        boolean cardControls = true, nextCard = true;
        boolean romanizeLyrics = true, romanizeQueue = true;
        int cardText = 8, barColor = 1, backColor = 0, backAlpha = 55;
        int placement = 0; // 0 set side, 1 scattered, 2 where you look
        int translator = 0; // index into Translate.NAMES
        int lyricSource = 0; // index into Lyrics.NAMES
        int emphasis = 1; // 0 off, 1 normal, 2 strong
        int red = 255, green = 110, blue = 200;
        int glowLevel = 2; // 0 off, 1 normal, 2 bright, 3 max
        double cardX = -1, cardY = -1, shiftX = 0, shiftY = 0;
        int size = 100, distance = 7, height = 1, offset = 0, color = 0;
    }

    static void save() {
        try { // written beside and moved over, so a crash can't leave half a file (which would reset every setting)
            Path next = cfgFile.resolveSibling("versehalo.json.tmp");
            Files.writeString(next, GSON.toJson(cfg));
            Files.move(next, cfgFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        }
        catch (Exception e) { Spotify.status = "Could not save settings"; }
    }

    @Override
    public void onInitializeClient() {
        cfgFile = FabricLoader.getInstance().getConfigDir().resolve("versehalo.json");
        try { cfg = Objects.requireNonNull(GSON.fromJson(Files.readString(cfgFile), Config.class)); }
        catch (Exception ignored) {} // first run or bad file: defaults
        Translate.dir = FabricLoader.getInstance().getConfigDir();
        Lyrics.dir = Translate.dir;
        Spotify.start();
        UpNext.start();
        HudElementRegistry.addLast(Identifier.fromNamespaceAndPath("versehalo", "lyrics"), this::draw);
        var music = KeyMapping.Category.register(Identifier.fromNamespaceAndPath("versehalo", "music"));
        mediaKey(music, "previous", InputConstants.KEY_J);
        mediaKey(music, "play-pause", InputConstants.KEY_K);
        mediaKey(music, "next", InputConstants.KEY_N);
        // the mouse is free whenever a screen such as chat is open, so the card's buttons work there
        ScreenEvents.AFTER_INIT.register((client, screen, width, height) -> {
            if (screen instanceof EditScreen || screen instanceof SettingsScreen) return;
            ScreenMouseEvents.allowMouseClick(screen).register((open, e) ->
                e.button() != InputConstants.MOUSE_BUTTON_LEFT || !pressButton(e.x() * hudW / width, e.y() * hudW / width));
        });
        ClientCommandRegistrationCallback.EVENT.register((d, access) -> d.register(ClientCommands.literal("halo")
            .then(ClientCommands.literal("gui").executes(c -> { openGui = true; return 1; }))
            .then(ClientCommands.literal("toggle").executes(c -> { cfg.on = !cfg.on; save(); return 1; }))
            .then(ClientCommands.literal("play").executes(c -> { Spotify.control("play-pause"); return 1; }))
            .then(ClientCommands.literal("next").executes(c -> { Spotify.control("next"); return 1; }))
            .then(ClientCommands.literal("prev").executes(c -> { Spotify.control("previous"); return 1; }))
            .then(ClientCommands.literal("status").executes(c -> { c.getSource().sendFeedback(Component.literal(Spotify.status
                + (Translate.problem.isEmpty() ? "" : ". " + Translate.problem))); return 1; }))));
    }

    /** A key, changeable in Minecraft's Controls screen, that controls the player. */
    private static void mediaKey(KeyMapping.Category category, String action, int code) {
        KeyMapping key = KeyMappingHelper.registerKeyMapping(
            new KeyMapping("key.versehalo." + action, InputConstants.Type.KEYBOARD, code, category));
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            while (key.consumeClick()) Spotify.control(action);
        });
    }

    private void draw(GuiGraphicsExtractor g, net.minecraft.client.DeltaTracker delta) {
        Minecraft mc = Minecraft.getInstance();
        Spotify.Song s = Spotify.song;
        // opened here, a frame later, so closing chat does not close it again
        if (openGui) { openGui = false; mc.gui.setScreen(new SettingsScreen()); }
        if (!cfg.on || s == null || mc.player == null) return;
        if (mc.gui.screen() == null || hudScale == 0) {
            hudW = g.guiWidth();
            hudH = g.guiHeight();
            hudScale = (float) mc.getWindow().getGuiScale();
        }
        if (!s.id().equals(songId)) { // measurements are redone per song, so a font change is picked up
            songId = s.id(); songSince = System.nanoTime(); anchors.clear(); lifts.clear(); WRAPS.clear(); GLYPHS.clear();
        }

        if (moved) { moved = false; anchors.clear(); }
        if (s.art() != accentArt) { accentArt = s.art(); accent = accentArt == null ? -1 : accent(accentArt); }
        // read again now and then, as translations of the lines arrive
        if (s.lines() != moodLines || System.currentTimeMillis() > moodAt) {
            moodLines = s.lines();
            moodAt = System.currentTimeMillis() + 5000;
            mood = mood(moodLines);
            chorus = Mood.chorus(moodLines.stream().map(Lrc.Line::text).toList());
        }
        card(g, mc, s);
        if (openEdit) { openEdit = false; mc.gui.setScreen(new EditScreen()); }
        double fov = fov(mc);
        if (cfg.hideZoom && fov < mc.options.fov().get() * 0.7) return;
        if ((cfg.translate || cfg.romanizeLyrics) && (s.lines() != scanned || System.currentTimeMillis() > rescan)) {
            scanned = s.lines(); // scanning the whole song is too slow to do every frame
            rescan = System.currentTimeMillis() + 5000;
            Translate.song(scanned);
        }

        // camera basis, once per frame
        float pt = mc.getDeltaTracker().getGameTimeDeltaPartialTick(true);
        double yaw = Math.toRadians(mc.player.getViewYRot(pt)), look = yaw, pitch = Math.toRadians(mc.player.getViewXRot(pt));
        double sy = Math.sin(yaw), cy = Math.cos(yaw), sp = Math.sin(pitch), cp = Math.cos(pitch);
        Vec3 head = mc.player.getEyePosition(pt);
        var view = mc.options.getCameraType();
        if (view.isMirrored()) { yaw += Math.PI; pitch = -pitch; sy = -sy; cy = -cy; sp = -sp; }
        fwd = new Vec3(-sy * cp, -sp, cy * cp);
        rgt = new Vec3(-cy, 0, -sy);
        up = new Vec3(-sy * sp, cp, cy * sp);
        eye = view.isFirstPerson() ? head : head.subtract(fwd.scale(4));
        focal = hudH / 2.0 / Math.tan(Math.toRadians(fov) / 2);

        unit = PIXEL * cfg.size / 100.0;
        long t = s.now() + cfg.offset;
        List<Lrc.Line> showing = new ArrayList<>();
        for (Lrc.Line line : s.lines()) {
            if (t < line.start()) break; // lines are in time order
            if (t <= line.end() + 2500) showing.add(line);
        }
        double lift = 0;
        long frame = System.nanoTime();
        double glide = Math.min(1, (frame - lastFrame) / 1e9 * 12);
        lastFrame = frame;
        followYaw += Math.IEEEremainder(look - followYaw, 2 * Math.PI) * Math.min(1, glide * 0.7);
        double base = unit;
        for (int i = showing.size() - 1; i >= 0; i--) { // newest sits at the anchor, older ones above
            Lrc.Line line = showing.get(i);
            float alpha = Math.min(1f, (t - line.start()) / 250f);
            if (t > line.end()) alpha = 1f - (t - line.end()) / 2500f;
            alpha = Math.clamp(alpha, 0f, 1f);
            alpha = alpha * alpha * (3 - 2 * alpha); // ease in and out
            boolean scattered = cfg.placement == 1;
            unit = base; // placement and stacking use the full size
            Anchor at = cfg.follow ? place(head, followYaw, line)
                : anchors.computeIfAbsent(line.start(), k -> place(head, look, line));
            if (!scattered && i < showing.size() - 1) lift += height(line) + cfg.spacing;
            double shown = lifts.getOrDefault(line.start(), lift);
            shown += (lift - shown) * glide;
            lifts.put(line.start(), shown);
            if (alpha < 0.01f) continue; // invisible: nothing to draw
            float leaving = cfg.shrinkAway ? Math.clamp((t - line.end()) / 2500f, 0f, 1f) : 0;
            Vec3 pos = at.raised(shown * base + leaving * leaving * 0.8);
            unit = base * (1 - 0.3 * leaving);
            line(g, mc, new Anchor(pos, at.up), line, t, alpha);
        }
    }

    private int rowPitch() { return 11 + cfg.spacing / 2; }

    private int height(Lrc.Line line) {
        int h = layout(line.text()).rows().size() * rowPitch();
        for (String below : under(line)) h += layout(below).rows().size() * 9;
        return h;
    }

    /** What goes under a line: how it sounds in Latin letters, then what it means. */
    private static List<String> under(Lrc.Line line) {
        String latin = cfg.romanizeLyrics ? Translate.romanized(line.text()) : null;
        String english = cfg.translate ? Translate.get(line.text()) : null;
        if (latin == null) return english == null ? List.of() : List.of(english);
        return english == null ? List.of(latin) : List.of(latin, english);
    }

    /** Where a line goes right now. It stays there, or with follow view on is worked out again every frame. */
    private Anchor place(Vec3 head, double look, Lrc.Line line) {
        return switch (Math.floorMod(cfg.placement, 3)) {
            case 1 -> scattered(head, look, line);
            case 2 -> { // on the crosshair, with a wrapped line centred on it
                Anchor aim = new Anchor(head.add(fwd.scale(cfg.distance)), up);
                yield new Anchor(aim.raised((height(line) - rowPitch()) / 2.0 * unit), up);
            }
            default -> anchor(head, look);
        };
    }

    /** A random spot for each line, the same one every time for that line, around where you face. */
    private Anchor scattered(Vec3 head, double look, Lrc.Line line) {
        Random random = new Random((songId + line.start()).hashCode() * 0x9E3779B97F4A7C15L);
        double side = (random.nextDouble() - 0.5) * 1.4; // up to 40 degrees left or right
        double rise = random.nextDouble() * 3 - 1.2;
        Anchor a = anchor(head, look + side);
        return new Anchor(a.pos.add(0, rise, 0), UPRIGHT);
    }

    private Anchor anchor(Vec3 head, double yaw) {
        // 0 front, 1 behind, 2 left, 3 right, 4 above
        double turn = yaw + new double[] {0, Math.PI, -Math.PI / 2, Math.PI / 2, 0}[Math.floorMod(cfg.position, 5)];
        boolean above = Math.floorMod(cfg.position, 5) == 4;
        double far = above ? 0 : cfg.distance;
        return new Anchor(head.add(-Math.sin(turn) * far, cfg.height + (above ? 2 : 0), Math.cos(turn) * far), UPRIGHT);
    }

    /** Acts on a click if it landed on one of the card's buttons. */
    private static boolean pressButton(double x, double y) {
        if (System.nanoTime() - buttonsDrawn > 200_000_000) return false; // not on screen
        double across = (x - boxX) / buttonScale - buttonsX, down = (y - boxY) / buttonScale - buttonsY;
        if (down < 0 || down > 13 || Math.abs(across) > 39) return false;
        Spotify.control(across < -13 ? "previous" : across > 13 ? "next" : "play-pause");
        return true;
    }

    /** Previous, play or pause, and next, centred on x. */
    private static void buttons(GuiGraphicsExtractor g, float x, float y, boolean playing, int color, float px) {
        round(g, x - 29, y + 3, 1.5f, 7, 0.5f, color, px);
        triangle(g, x - 27, y + 3, 6, 7, false, color, px);
        if (playing) {
            round(g, x - 3.5f, y + 2, 2.5f, 9, 1, color, px);
            round(g, x + 1, y + 2, 2.5f, 9, 1, color, px);
        } else triangle(g, x - 3, y + 2, 8, 9, true, color, px);
        triangle(g, x + 21, y + 3, 6, 7, true, color, px);
        round(g, x + 27.5f, y + 3, 1.5f, 7, 0.5f, color, px);
    }

    /** A triangle pointing left or right, drawn in screen pixels so its sides are smooth. */
    private static void triangle(GuiGraphicsExtractor g, float x, float y, float w, float h, boolean right, int color, float px) {
        int x0 = Math.round(x * px), columns = Math.round(w * px);
        float middle = (y + h / 2) * px;
        g.pose().pushMatrix();
        g.pose().scale(1 / px);
        for (int i = 0; i < columns; i++) {
            float half = h * px / 2 * (right ? columns - i : i + 1) / columns;
            g.fill(x0 + i, Math.round(middle - half), x0 + i + 1, Math.round(middle + half), color);
        }
        g.pose().popMatrix();
    }

    /** The song that plays next, in the same style as the card but smaller, under or over it. */
    private void nextCard(GuiGraphicsExtractor g, Minecraft mc, float scale, int gap, boolean right, boolean bottom, float slide) {
        List<UpNext.Song> queue = UpNext.songs;
        if (queue.isEmpty()) return;
        UpNext.Song next = queue.get(0);
        int[] art = cfg.cover ? UpNext.art : null;
        int size = art == null ? 0 : 64;
        String header = next.millis() > 0 ? "Up next  " + clock(next.millis()) : "Up next";
        String title = queueText(next.title()), artist = queueText(next.artist());
        int headerW = mc.font.width(header), titleW = mc.font.width(title), artistW = mc.font.width(artist);
        int textW = cfg.card ? Math.max(headerW, Math.max(titleW, artistW)) + 10 : 0, block = cfg.card ? 36 : 0;
        boolean wide = cfg.card && cfg.wide;
        int space = wide && art != null ? 6 : 0;
        int textX = wide ? size + space : (Math.max(size, textW) - textW) / 2;
        int textY = wide ? (Math.max(size, block) - block) / 2 : art != null ? size + 2 : 0;
        int w = wide ? size + space + textW : Math.max(size, textW);
        int h = wide ? Math.max(size, block) : cfg.card ? textY + block : size;
        if (w == 0) return;
        float small = scale * 0.7f, px = cfg.cardScale / 100f * UI_SCALE * 0.7f;
        int x = right ? boxX + boxW - (int) (w * small) : boxX;
        int y = bottom ? boxY - (int) (h * small + gap * scale) : boxY + boxH + (int) (gap * scale);

        g.pose().pushMatrix();
        g.pose().translate(Math.clamp(x, 0, Math.max(0, hudW - (int) (w * small))) + slide, y);
        g.pose().scale(small);
        if (cfg.card) {
            background(g, wide, w, h, textX, textY, textW, block, px);
            int text = palette(cfg.cardText);
            g.text(mc.font, header, wide ? textX + 5 : (w - headerW) / 2, textY + 3,
                0xFF000000 | (fromAlbum() ? accent : palette(cfg.barColor)), true);
            g.text(mc.font, title, wide ? textX + 5 : (w - titleW) / 2, textY + 14, 0xFF000000 | text, true);
            g.text(mc.font, artist, wide ? textX + 5 : (w - artistW) / 2, textY + 24, 0xBB000000 | text, true);
        }
        if (art != null) {
            g.pose().translate(wide ? 0 : (w - size) / 2f, wide ? (h - size) / 2f : 0);
            nextCover.draw(g, mc, art, size);
        }
        g.pose().popMatrix();
    }

    /** A queued song's title or artist, romanized if asked for and ready. */
    static String queueText(String text) { return cfg.romanizeQueue ? Translate.latin(text) : text; }

    private static void background(GuiGraphicsExtractor g, boolean wide, int w, int h, int textX, int textY, int textW, int block, float px) {
        if (!cfg.cardBack) return;
        int back = cfg.backAlpha * 255 / 100 << 24 | backColor();
        if (wide) round(g, -4, -4, w + 8, h + 8, 7, back, px);
        else round(g, textX, textY, textW, block, 6, back, px);
    }

    private void card(GuiGraphicsExtractor g, Minecraft mc, Spotify.Song s) {
        boolean art = cfg.cover && s.art() != null;
        String[] credit = s.credit().isEmpty() ? new String[0] : s.credit().split("\n");
        int size = art ? 64 : 0;
        boolean bar = cfg.card && cfg.timeBar && s.duration() > 0;
        boolean wide = cfg.card && cfg.wide; // cover on the left, everything else beside it
        boolean controls = cfg.card && cfg.cardControls;
        int info = !cfg.card ? 0 : bar ? 42 : 24; // height of title, artist and time bar
        int block = info + (controls ? 14 : 0);
        int titleW = mc.font.width(s.title()), artistW = mc.font.width(s.artist());
        int textW = cfg.card ? Math.max(Math.max(titleW, artistW) + 10,
            Math.max(bar ? wide ? 150 : 100 : 0, controls ? 80 : 0)) : 0;
        int gap = wide && art ? 6 : 0;
        int textX = wide ? size + gap : (Math.max(size, textW) - textW) / 2;
        int textY = wide ? (Math.max(size, block) - block) / 2 : art ? size + 2 : 0;
        int w = wide ? size + gap + textW : Math.max(size, textW);
        int h = wide ? Math.max(size, block) : cfg.card ? textY + block : size;
        float scale = cfg.cardScale / 100f * UI_SCALE / hudScale;
        boxW = (int) (w * scale);
        boxH = (int) (h * scale);
        if (cfg.cardX >= 0) { // dragged in the editor
            boxX = (int) (cfg.cardX * hudW);
            boxY = (int) (cfg.cardY * hudH);
        } else {
            boxX = cfg.corner % 2 == 1 ? hudW - boxW - 6 : 6;
            boxY = cfg.corner >= 2 ? hudH - boxH - 48 : 6;
        }
        // a wider card must not hang off the screen where a narrower one was dragged
        boxX = Math.clamp(boxX, 0, Math.max(0, hudW - boxW - 4));
        boxY = Math.clamp(boxY, 0, Math.max(0, hudH - boxH - 4));
        boolean right = boxX + boxW / 2 > hudW / 2, bottom = boxY > hudH / 2;

        g.pose().pushMatrix();
        float left = 1 - Math.clamp((System.nanoTime() - songSince) / 450e6f, 0f, 1f); // a new song slides in
        float slide = left * left * left * (boxW + 10) * (right ? 1 : -1);
        g.pose().translate(boxX + slide, boxY);
        g.pose().scale(scale);
        float px = cfg.cardScale / 100f * UI_SCALE; // screen pixels per card unit
        if (cfg.card) {
            background(g, wide, w, h, textX, textY, textW, block, px);
            int text = palette(cfg.cardText);
            int titleX = wide ? textX + 5 : (w - titleW) / 2;
            int artistX = wide ? textX + 5 : (w - artistW) / 2;
            g.text(mc.font, s.title(), titleX, textY + 3, 0xFF000000 | text, true);
            g.text(mc.font, s.artist(), artistX, textY + 13, 0xBB000000 | text, true);
            if (bar) timeBar(g, mc, s, textX + 5, textY + 26, textW - 10, text, px);
            if (bar && cfg.cardGlow) equalizer(g, textX + textW / 2f, textY + 39, s.playing(), 0xFF000000 | (fromAlbum() ? accent : palette(cfg.barColor)), px);
            if (controls) {
                buttonsX = textX + textW / 2f;
                buttonsY = textY + info;
                buttonScale = scale;
                buttonsDrawn = System.nanoTime();
                buttons(g, buttonsX, buttonsY, s.playing(), 0xFF000000 | text, px);
            }
        }
        // source credit, required by Spicy Lyrics; stays on even with the song card off
        int y = bottom ? -credit.length * 10 - 4 : h + 6;
        for (String part : credit) {
            g.text(mc.font, part, right ? w - mc.font.width(part) : 0, y, 0xFFBBBBBB, true);
            y += 10;
        }
        if (art) {
            g.pose().translate(wide ? 0 : (w - size) / 2f, wide ? (h - size) / 2f : 0);
            if (cfg.cardGlow) for (int i = 3; i > 0; i--) // soft, in the lyric color
                round(g, -i * 1.5f, -i * 1.5f, size + i * 3, size + i * 3, 5 + i * 1.5f, 0x20000000 | color(), px);
            cover.draw(g, mc, s.art(), size);
        }
        g.pose().popMatrix();
        if (cfg.nextCard) nextCard(g, mc, scale, credit.length * 10 + 12, right, bottom, slide);
    }

    private static void timeBar(GuiGraphicsExtractor g, Minecraft mc, Spotify.Song s, int x, int y, int w, int text, float px) {
        long now = Math.clamp(s.now(), 0, s.duration());
        float done = w * (float) now / s.duration();
        int color = 0xFF000000 | (fromAlbum() ? accent : palette(cfg.barColor));
        round(g, x, y, w, 3, 1.5f, 0x60FFFFFF, px);
        round(g, x, y, Math.max(3, done), 3, 1.5f, color, px);
        round(g, x + done - 2.5f, y - 1, 5, 5, 2.5f, color, px); // handle
        String total = clock(s.duration());
        g.text(mc.font, clock(now), x, y + 6, 0xBB000000 | text, true);
        g.text(mc.font, total, x + w - mc.font.width(total), y + 6, 0xBB000000 | text, true);
    }

    /** A rectangle with smooth round corners, drawn in screen pixels with faded edges. */
    static void round(GuiGraphicsExtractor g, float x, float y, float w, float h, float radius, int color, float px) {
        int x0 = Math.round(x * px), y0 = Math.round(y * px), x1 = Math.round((x + w) * px), y1 = Math.round((y + h) * px);
        int r = Math.max(0, Math.min(Math.round(radius * px), Math.min(x1 - x0, y1 - y0) / 2));
        g.pose().pushMatrix();
        g.pose().scale(1 / px);
        g.fill(x0, y0 + r, x1, y1 - r, color);
        for (int i = 0; i < r; i++) {
            double dy = r - i - 0.5, inset = r - Math.sqrt(r * r - dy * dy);
            int whole = (int) inset;
            int edge = (int) ((color >>> 24) * (1 - (inset - whole))) << 24 | color & 0xFFFFFF;
            for (int row = y0 + i, pass = 0; pass < 2; row = y1 - 1 - i, pass++) {
                g.fill(x0 + whole, row, x0 + whole + 1, row + 1, edge);
                g.fill(x0 + whole + 1, row, x1 - whole - 1, row + 1, color);
                g.fill(x1 - whole - 1, row, x1 - whole, row + 1, edge);
            }
        }
        g.pose().popMatrix();
    }

    /** Five bars between the two times. Decoration: they don't follow the sound. */
    private static void equalizer(GuiGraphicsExtractor g, float x, float bottom, boolean playing, int color, float px) {
        double now = System.currentTimeMillis() / 130.0;
        for (int i = 0; i < 5; i++) {
            float height = playing ? (float) (4 + 3 * Math.sin(now * (1 + i % 3 * 0.35) + i * 1.9)) : 1;
            round(g, x - 9 + i * 4, bottom - height, 2, height, 1, color, px);
        }
    }

    private static String clock(long ms) {
        long seconds = ms / 1000 % 60;
        return ms / 60000 + (seconds < 10 ? ":0" : ":") + seconds;
    }

    private static int block(int[] art, int x, int y, int step) {
        return art[(y * step + step / 2) * Spotify.ART + x * step + step / 2] & 0xFFE0E0E0 | 0x101010;
    }

    /** Draws one card's cover art, preparing it only when the picture changes. */
    private static final class Cover {
        private final Identifier id;
        private int[] uploaded, grouped;
        private final List<int[]> rects = new ArrayList<>();

        Cover(String name) { id = Identifier.fromNamespaceAndPath("versehalo", name); }

        void draw(GuiGraphicsExtractor g, Minecraft mc, int[] art, int size) {
            if (cfg.hdCover) {
                if (art != uploaded) upload(mc, uploaded = art);
                int n = Spotify.ART;
                g.pose().scale((float) size / n);
                g.blit(RenderPipelines.GUI_TEXTURED, id, 0, 0, 0f, 0f, n, n, n, n);
            } else {
                g.pose().scale((float) size / BLOCKS);
                if (art != grouped) group(grouped = art);
                for (int[] r : rects) g.fill(r[0], r[1], r[2], r[3], r[4]);
            }
        }

        private void upload(Minecraft mc, int[] art) {
            int n = Spotify.ART, r = n / 12; // rounded corners
            NativeImage image = new NativeImage(n, n, false);
            for (int i = 0; i < art.length; i++) {
                double dx = Math.max(0, Math.abs(i % n + 0.5 - n / 2.0) - (n / 2.0 - r));
                double dy = Math.max(0, Math.abs(i / n + 0.5 - n / 2.0) - (n / 2.0 - r));
                int solid = (int) (255 * Math.clamp(r + 0.5 - Math.hypot(dx, dy), 0, 1));
                image.setPixel(i % n, i / n, solid << 24 | art[i] & 0xFFFFFF);
            }
            mc.getTextureManager().register(id, new DynamicTexture(() -> "versehalo cover", image));
        }

        /** Groups similar neighbouring pixels into {x1, y1, x2, y2, colour}. */
        private void group(int[] art) {
            rects.clear();
            int n = BLOCKS, step = Spotify.ART / BLOCKS;
            Map<String, int[]> open = new HashMap<>();
            for (int y = 0; y < n; y++) {
                for (int x = 0; x < n; ) {
                    int color = block(art, x, y, step), end = x + 1;
                    while (end < n && block(art, end, y, step) == color) end++;
                    String key = x + "," + end + "," + color;
                    int[] above = open.get(key);
                    if (above != null && above[3] == y) above[3]++;
                    else {
                        int[] r = {x, y, end, y + 1, color};
                        rects.add(r);
                        open.put(key, r);
                    }
                    x = end;
                }
            }
        }
    }

    /** Wrapped rows and the letter count, worked out once per line. */
    private static Layout layout(String text) {
        return WRAPS.computeIfAbsent(text, Halo::wrap);
    }

    private static Layout wrap(String text) {
        List<Row> rows = new ArrayList<>();
        StringBuilder row = new StringBuilder();
        int letters = 0;
        for (String w : text.split(" +")) {
            if (!row.isEmpty() && row.length() + w.length() > 22) { rows.add(row(row)); row.setLength(0); }
            if (!row.isEmpty()) row.append(' ');
            row.append(w);
            letters += w.length();
        }
        rows.add(row(row));
        return new Layout(rows, letters);
    }

    private static Row row(StringBuilder text) {
        String joined = text.toString();
        return new Row(joined, joined.split(" "));
    }

    private static Glyphs glyphs(Minecraft mc, String word) {
        return GLYPHS.computeIfAbsent(word, w -> {
            String[] letters = w.codePoints().mapToObj(Character::toString).toArray(String[]::new);
            int[] at = new int[letters.length + 1];
            for (int i = 0, end = 0; i < letters.length; i++) at[i + 1] = mc.font.width(w.substring(0, end += letters[i].length()));
            return new Glyphs(letters, at);
        });
    }

    private void line(GuiGraphicsExtractor g, Minecraft mc, Anchor a, Lrc.Line line, long t, float alpha) {
        Layout layout = layout(line.text().isEmpty() ? "• • •" : line.text()); // cached
        List<Row> rows = layout.rows();

        // ponytail: LRCLIB only times lines, so words are estimated by length
        int total = layout.letters(), done = 0, index = 0;
        double sung = Math.min(1, (t - line.start()) / Math.max(1.0, (line.end() - line.start()) * 0.9)) * total;
        if (!line.syls().isEmpty()) { // real word timings
            sung = 0;
            for (Lrc.Syl y : line.syls()) sung += y.chars() * Math.clamp((t - y.start()) / (double) Math.max(1, y.end() - y.start()), 0, 1);
        }
        Vec3 away = new Vec3(a.pos.x - eye.x, 0, a.pos.z - eye.z);
        Vec3 right = away.lengthSqr() < 0.25 ? rgt : new Vec3(-away.z, 0, away.x).normalize();
        for (int r = 0; r < rows.size(); r++) {
            double x = -mc.font.width(rows.get(r).text()) / 2.0;
            backdrop(g, a.raised(-r * rowPitch() * unit + (1 - alpha) * 0.3), (int) (-x * 2), alpha);
            for (String w : rows.get(r).words()) {
                int width = glyphs(mc, w).width();
                double fill = Math.clamp((sung - done) / w.length(), 0, 1);
                double pop = cfg.bounce && fill > 0 && fill < 1 ? Math.sin(fill * Math.PI) : 0;
                double mid = (x + width / 2.0) * unit;
                float boost = emphasis(line, t, done, w, total, r == rows.size() - 1 && done + w.length() >= total);
                if (cfg.chorusPop && cfg.emphasis > 0 && fill > 0 && fill < 1 && chorus.contains(line.text()))
                    boost = Math.max(boost, (float) (1 - fill) * (cfg.emphasis == 2 ? 1.6f : 1));
                float in = cfg.flyIn ? Math.clamp((t - line.start() - Math.min(index++ * 45, 400)) / 250f, 0f, 1f) : 1;
                float landed = overshoot(in);
                if (alpha * in >= 0.01f) {
                    Vec3 p = a.raised(-r * rowPitch() * unit + pop * 0.15 + boost * 0.18 + (1 - alpha) * 0.3
                        - (1 - landed) * 6 * unit).add(right.scale(mid));
                    float grow = ((float) (1 + pop * 0.12) + boost * 0.22f) * (0.6f + 0.4f * landed);
                    word(g, mc, p, w, fill, grow, alpha * in, boost);
                }
                done += w.length();
                x += width + mc.font.width(" ");
            }
        }
        double y = -rows.size() * rowPitch() * unit;
        for (String below : under(line)) {
            for (Row row : layout(below).rows()) {
                subtitle(g, mc, a.raised(y + (1 - alpha) * 0.3), row.text(), alpha);
                y -= 9 * unit;
            }
        }
    }

    /** Whether a letter (or "~") comes three or more times in a row, hyphens aside: "soooo", "so-o-o". */
    static boolean stretched(String word) {
        int run = 0, previous = 0;
        for (int i = 0; i < word.length(); i++) {
            int c = Character.toLowerCase(word.charAt(i));
            if (c == '-') continue;
            run = c == previous ? run + 1 : 1;
            previous = c;
            if (run >= 3 && (Character.isLetter(c) || c == '~')) return true;
        }
        return false;
    }

    /** Eases from 0 to 1, going a little past before settling. */
    private static float overshoot(float x) {
        float d = x - 1;
        return 1 + 2.7f * d * d * d + 1.7f * d * d;
    }

    /**
     * How strongly to stress a word right now, for words the singer holds.
     * With word timings this is measured; with line timings only the last word of a slow line is guessed.
     * A word spelled stretched out ("muuuuch") is always stressed.
     */
    private static float emphasis(Lrc.Line line, long t, int from, String word, int total, boolean last) {
        if (cfg.emphasis == 0) return 0;
        int length = word.length();
        boolean dragged = stretched(word);
        long start = -1, end = -1;
        if (!line.syls().isEmpty()) {
            int at = 0;
            for (Lrc.Syl y : line.syls()) {
                if (at + y.chars() > from && at < from + length) {
                    if (start < 0) start = y.start();
                    end = y.end();
                }
                at += y.chars();
            }
            // held: long in total, and slow for the number of letters
            if (!dragged && (end - start < 800 || (end - start) / length < 160)) return 0;
        } else {
            double perLetter = (line.end() - line.start()) / (double) Math.max(1, total);
            if (!dragged && (!last || perLetter < 220 || perLetter > 600)) return 0; // much slower is usually a break
            double sing = (line.end() - line.start()) * 0.9;
            start = line.start() + (long) (sing * from / total);
            end = line.start() + (long) (sing * (from + length) / total);
        }
        if (t < start || t > end + 250) return 0;
        double rise = Math.min(1, (t - start) / 220.0), fall = Math.min(1, (end + 250 - t) / 250.0);
        return (float) (Math.min(rise, fall) * (cfg.emphasis == 2 ? 1.6 : 1));
    }

    static final String[] COLOR_NAMES = {"Purple", "Green", "Pink", "Blue", "Gold", "Red", "Cyan", "Orange", "White", "Custom"}; // Custom must stay right after the presets
    private static final int[] COLORS = {0xB78CFF, 0x1ED760, 0xFF7AB6, 0x5CC8FF, 0xFFC857, 0xFF4D4D, 0x4DFFF0, 0xFF8A33, 0xFFFFFF};

    static final String[] BACK_NAMES = java.util.stream.Stream.concat(
        java.util.stream.Stream.of("Black"), Arrays.stream(COLOR_NAMES)).toArray(String[]::new);

    static int backColor() {
        int i = Math.floorMod(cfg.backColor, BACK_NAMES.length);
        return i == 0 ? 0x101018 : palette(i - 1);
    }

    /** Projects a world point to the screen and draws a glowing, filling word there. */
    private void word(GuiGraphicsExtractor g, Minecraft mc, Vec3 p, String w, double fill, float pop, float alpha, float boost) {
        Glyphs glyphs = glyphs(mc, w);
        String[] letters = glyphs.letters();
        int[] at = glyphs.at();
        int width = glyphs.width();
        Spot spot = push(g, p, pop, width);
        if (spot == null) return;
        int x = -width / 2;
        double sungLetters = fill * letters.length;
        int cut = (int) sungLetters; // letters fully sung
        float part = (float) (sungLetters - cut); // how far into the next one, which fades to sung
        if (!cfg.wave && !cfg.chroma && boost == 0) {
            int split = w.offsetByCodePoints(0, cut);
            if (cut > 0) piece(g, mc, w.substring(0, split), x, -4, true, alpha, 0);
            if (cut < letters.length) {
                piece(g, mc, w.substring(split), x + at[cut], -4, false, alpha, 0);
                if (part > 0) piece(g, mc, letters[cut], x + at[cut], -4, true, alpha * part, 0);
            }
        } else { // letter by letter
            long now = System.currentTimeMillis();
            for (int i = 0; i < letters.length; i++) {
                int left = x + at[i];
                double along = spot.x + left * spot.scale;
                float dy = cfg.wave ? (float) Math.sin(now / 180.0 + along / 25.0) * 2 : 0;
                // a held word ripples upward, letter by letter
                if (boost > 0) dy -= (float) (boost * (1 + Math.sin(now / 140.0 - i * 0.7)));
                float hue = (float) (now % 4000 / 4000.0 + along / 600.0);
                g.pose().pushMatrix();
                g.pose().translate(0, dy); // a fraction of a font pixel at a time, not in steps
                if (boost > 0 && i < cut) halo(g, mc, letters[i], left, -4, argb(alpha * 0.12f * boost, color()));
                piece(g, mc, letters[i], left, -4, i < cut, alpha, hue);
                if (i == cut && part > 0) piece(g, mc, letters[i], left, -4, true, alpha * part, hue);
                g.pose().popMatrix();
            }
        }
        if (cfg.sparks && fill > 0 && fill < 1) sparks(g, x, width, (float) fill, alpha, w.hashCode());
        g.pose().popMatrix();
    }

    /** Eight pixels that rise off the word being sung and fade. Nothing is stored between frames. */
    private static void sparks(GuiGraphicsExtractor g, int x, int width, float fill, float alpha, int seed) {
        for (int i = 0; i < 8; i++) {
            int random = (seed + i) * 0x9E3779B9 >>> 8;
            g.pose().pushMatrix();
            g.pose().translate(x + width * (2 * i + 1) / 16f + (random % 9 - 4) * fill * 2, -4 - fill * (5 + random % 8));
            g.fill(0, 0, 1, 1, argb(alpha * (1 - fill), i % 2 == 0 ? 0xFFFFFF : color()));
            g.pose().popMatrix();
        }
    }

    /** The lyric colour: the song's mood, else the cover's, else the chosen one. */
    static int color() { return fromMood() ? mood : fromAlbum() ? accent : palette(cfg.color); }

    private static boolean fromMood() { return cfg.moodColor && mood >= 0; }

    private static int mood(List<Lrc.Line> lines) {
        List<String> texts = new ArrayList<>();
        long sung = 0;
        for (Lrc.Line line : lines) {
            if (line.text().isEmpty()) continue;
            String english = Translate.get(line.text());
            texts.add(english != null ? english : line.text());
            sung += line.end() - line.start();
        }
        return Mood.color(texts, sung);
    }

    private static boolean fromAlbum() { return cfg.albumColor && accent >= 0; }

    /** The most vivid common hue of the cover, brightened so it reads well. -1 for a black and white cover. */
    static int accent(int[] art) {
        float[] weight = new float[12], x = new float[12], y = new float[12], sat = new float[12], hsb = new float[3];
        int best = 0, samples = 0;
        for (int i = 0; i < art.length; i += 7, samples++) {
            java.awt.Color.RGBtoHSB(art[i] >> 16 & 255, art[i] >> 8 & 255, art[i] & 255, hsb);
            float w = hsb[1] * hsb[2];
            if (hsb[1] < 0.25f || hsb[2] < 0.2f) continue; // grey or nearly black
            int bucket = (int) (hsb[0] * 12) % 12;
            weight[bucket] += w;
            x[bucket] += w * (float) Math.cos(hsb[0] * 2 * Math.PI);
            y[bucket] += w * (float) Math.sin(hsb[0] * 2 * Math.PI);
            sat[bucket] += w * hsb[1];
            if (weight[bucket] > weight[best]) best = bucket;
        }
        if (weight[best] < samples * 0.01f) return -1;
        float hue = (float) (Math.atan2(y[best], x[best]) / (2 * Math.PI));
        return java.awt.Color.HSBtoRGB(hue, Math.clamp(sat[best] / weight[best], 0.45f, 0.8f), 1f) & 0xFFFFFF;
    }

    static int palette(int index) {
        int i = Math.floorMod(index, COLOR_NAMES.length);
        return i < COLORS.length ? COLORS[i] : cfg.red << 16 | cfg.green << 8 | cfg.blue;
    }

    private void piece(GuiGraphicsExtractor g, Minecraft mc, String text, int x, int y, boolean lit, float alpha, float hue) {
        int color = cfg.chroma ? java.awt.Color.HSBtoRGB(hue, 0.6f, 1f) & 0xFFFFFF : color();
        float edge = cfg.outline ? alpha * (lit ? 0.6f : 0.4f) : 0;
        if (!lit) {
            if (edge > 0) ring(g, mc, text, x, y, argb(edge, 0));
            g.text(mc.font, text, x, y, argb(alpha * cfg.dim / 100f, 0xFFFFFF), cfg.shadow);
            return;
        }
        int level = Math.floorMod(cfg.glowLevel, 4);
        // faint halo around crisp, lighter letters, so the letter shapes stay readable
        if (level >= 2) halo(g, mc, text, x, y, argb(alpha * (level == 2 ? 0.08f : 0.13f), color));
        // the inner glow and the black outline cover the same pixels, so they are blended and drawn once
        float glow = level == 0 ? 0 : alpha * (level == 1 ? 0.14f : level == 2 ? 0.2f : 0.28f) * (1 - edge);
        if (glow + edge > 0) ring(g, mc, text, x, y, argb(glow + edge, shade(color, glow / (glow + edge))));
        int pale = (color >> 1 & 0x7F7F7F) + 0x7F7F7F; // halfway to white
        g.text(mc.font, text, x, y, argb(alpha, cfg.chroma ? pale : !cfg.tint ? 0xFFFFFF : fromMood() || fromAlbum() || Math.floorMod(cfg.color, COLOR_NAMES.length) < COLORS.length ? pale : color), cfg.shadow);
    }

    private static int shade(int rgb, float k) {
        return (int) ((rgb >> 16 & 255) * k) << 16 | (int) ((rgb >> 8 & 255) * k) << 8 | (int) ((rgb & 255) * k);
    }

    /** Four copies one pixel out: the inner glow or outline. */
    private static void ring(GuiGraphicsExtractor g, Minecraft mc, String text, int x, int y, int color) {
        g.text(mc.font, text, x - 1, y, color, false);
        g.text(mc.font, text, x + 1, y, color, false);
        g.text(mc.font, text, x, y - 1, color, false);
        g.text(mc.font, text, x, y + 1, color, false);
    }

    /** The outer glow, on the diagonals so that with the inner one it looks round. */
    private static void halo(GuiGraphicsExtractor g, Minecraft mc, String text, int x, int y, int color) {
        for (int i = 0; i < 4; i++) {
            g.pose().pushMatrix();
            g.pose().translate(i % 2 == 0 ? -1.5f : 1.5f, i < 2 ? -1.5f : 1.5f);
            g.text(mc.font, text, x, y, color, false);
            g.pose().popMatrix();
        }
    }

    private record Spot(double x, float scale) {}

    /** Moves the pose to where a world point appears. Returns null, pushing nothing, if it can't be seen. */
    private Spot push(GuiGraphicsExtractor g, Vec3 p, float grow, int width) {
        Vec3 d = p.subtract(eye);
        double z = d.dot(fwd);
        if (z < 1) return null; // behind you
        double x = hudW * (0.5 + cfg.shiftX) + d.dot(rgt) / z * focal;
        double y = hudH * (0.5 + cfg.shiftY) - d.dot(up) / z * focal;
        float scale = (float) (focal / z * unit) * grow;
        if (x < -width * scale || x > hudW + width * scale) return null; // off screen
        g.pose().pushMatrix();
        g.pose().translate((float) x, (float) y);
        g.pose().scale(scale);
        return new Spot(x, scale);
    }

    /** A dark strip behind a row, if the backdrop is on. */
    private void strip(GuiGraphicsExtractor g, int width, float alpha) {
        if (cfg.shade > 0) g.fill(-width / 2 - 5, -6, width / 2 + 5, 6, argb(alpha * (cfg.shade == 1 ? 0.35f : 0.65f), 0));
    }

    private void backdrop(GuiGraphicsExtractor g, Vec3 p, int width, float alpha) {
        if (cfg.shade <= 0 || push(g, p, 1, width) == null) return;
        strip(g, width, alpha);
        g.pose().popMatrix();
    }

    private void subtitle(GuiGraphicsExtractor g, Minecraft mc, Vec3 p, String text, float alpha) {
        int width = mc.font.width(text);
        if (push(g, p, 0.7f, width) == null) return;
        strip(g, width, alpha);
        g.text(mc.font, text, -width / 2, -4, argb(alpha * 0.6f, 0xDDDDDD), true);
        g.pose().popMatrix();
    }

    private static int argb(float a, int rgb) {
        return Math.max(4, (int) (Math.clamp(a, 0f, 1f) * 255)) << 24 | rgb;
    }
}
