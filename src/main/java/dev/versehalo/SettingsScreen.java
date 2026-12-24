package dev.versehalo;

import java.util.function.IntConsumer;
import java.util.function.IntFunction;
import java.util.function.Supplier;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

final class SettingsScreen extends Screen {
    private static final String[] PLACES = {"Front", "Behind", "Left", "Right", "Above"};
    private static final String[] CORNERS = {"Top left", "Top right", "Bottom left", "Bottom right"};
    private static final String[] GLOWS = {"Off", "Normal", "Bright", "Max"};
    private static final String[] SHADES = {"Off", "Light", "Dark"};
    private int cell;
    private Button colorButton;

    SettingsScreen() { super(Component.literal("Verse Halo")); }

    @Override
    protected void init() {
        Halo.Config c = Halo.cfg;
        cell = 0;
        // switches
        button(() -> "Lyrics: " + onOff(c.on), () -> c.on = !c.on);
        button(() -> "Translation: " + onOff(c.translate), () -> c.translate = !c.translate);
        button(() -> "Follow view: " + onOff(c.follow), () -> c.follow = !c.follow);
        button(() -> "Random spots: " + onOff(c.scatter), () -> c.scatter = !c.scatter);
        button(() -> "Position: " + PLACES[Math.floorMod(c.position, 5)], () -> c.position = Math.floorMod(c.position + 1, 5));
        button(() -> c.shiftX != 0 || c.shiftY != 0 ? "Move on screen (moved!)" : "Move on screen", () -> { onClose(); Halo.openEdit = true; });
        button(() -> "Reset lyric position", () -> { c.shiftX = c.shiftY = 0; c.height = 1; rebuildWidgets(); });
        colorButton = button(() -> "Color: " + Halo.COLOR_NAMES[Math.floorMod(c.color, Halo.COLOR_NAMES.length)],
            () -> c.color = Math.floorMod(c.color + 1, Halo.COLOR_NAMES.length));
        button(() -> "Color text: " + onOff(c.tint), () -> c.tint = !c.tint);
        button(() -> "Chroma: " + onOff(c.chroma), () -> c.chroma = !c.chroma);
        button(() -> "Glow: " + GLOWS[Math.floorMod(c.glowLevel, 4)], () -> c.glowLevel = Math.floorMod(c.glowLevel + 1, 4));
        button(() -> "Outline: " + onOff(c.outline), () -> c.outline = !c.outline);
        button(() -> "Text shadow: " + onOff(c.shadow), () -> c.shadow = !c.shadow);
        button(() -> "Backdrop: " + SHADES[Math.floorMod(c.shade, 3)], () -> c.shade = Math.floorMod(c.shade + 1, 3));
        button(() -> "Wavy: " + onOff(c.wave), () -> c.wave = !c.wave);
        button(() -> "Bounce: " + onOff(c.bounce), () -> c.bounce = !c.bounce);
        button(() -> "Song card: " + onOff(c.card), () -> c.card = !c.card);
        button(() -> "Cover art: " + onOff(c.cover), () -> c.cover = !c.cover);
        button(() -> "Cover quality: " + (c.hdCover ? "HD" : "Pixel"), () -> c.hdCover = !c.hdCover);
        button(() -> "Card corner: " + CORNERS[Math.floorMod(c.corner, 4)], () -> { c.corner = Math.floorMod(c.corner + 1, 4); c.cardX = c.cardY = -1; });
        button(() -> "Hide when zoomed: " + onOff(c.hideZoom), () -> c.hideZoom = !c.hideZoom);
        cell = 24; // sliders start on a new row
        // sliders: lowest, highest, step
        slider(v -> "Size: " + v + "%", 50, 200, 5, c.size, v -> c.size = v);
        slider(v -> "Distance: " + v, 2, 20, 1, c.distance, v -> c.distance = v);
        slider(v -> "Height: " + v, -3, 6, 1, c.height, v -> c.height = v);
        slider(v -> "Line spacing: " + v, 0, 32, 1, c.spacing, v -> c.spacing = v);
        slider(v -> "Unsung words: " + v + "%", 5, 100, 5, c.dim, v -> c.dim = v);
        slider(v -> "Card size: " + v + "%", 40, 250, 5, c.cardScale, v -> c.cardScale = v);
        slider(v -> "Red: " + v, 0, 255, 1, c.red, v -> { c.red = v; custom(); });
        slider(v -> "Green: " + v, 0, 255, 1, c.green, v -> { c.green = v; custom(); });
        slider(v -> "Blue: " + v, 0, 255, 1, c.blue, v -> { c.blue = v; custom(); });
        slider(v -> "Earlier by: " + v + " ms", -3000, 3000, 50, c.offset, v -> c.offset = v);
        cell += 1;
        button(() -> "Done", this::onClose);
        tintColorButton();
    }

    /** Moving a colour slider switches to the custom colour, on the text too. */
    private void custom() {
        Halo.cfg.color = Halo.COLOR_NAMES.length - 1;
        Halo.cfg.tint = true;
        Halo.cfg.chroma = false;
        colorButton.setMessage(Component.literal("Color: Custom"));
        tintColorButton();
    }

    /** The colour button shows the chosen colour as a preview. */
    private void tintColorButton() {
        colorButton.setMessage(colorButton.getMessage().copy().withColor(Halo.color()));
    }

    private static String onOff(boolean b) { return b ? "On" : "Off"; }

    private int cellX() { return width / 2 - 199 + (cell % 3) * 134; }

    private int cellY() { return Math.max(2, height / 2 - 130) + (cell / 3) * 21; }

    private Button button(Supplier<String> label, Runnable click) {
        Button button = Button.builder(Component.literal(label.get()), b -> {
            click.run();
            Halo.save();
            Halo.moved = true;
            b.setMessage(Component.literal(label.get()));
            if (b == colorButton) tintColorButton();
        }).bounds(cellX(), cellY(), 130, 20).build();
        cell++;
        return addRenderableWidget(button);
    }

    private void slider(IntFunction<String> label, int min, int max, int step, int start, IntConsumer set) {
        double at = Math.clamp((start - min) / (double) (max - min), 0.0, 1.0);
        addRenderableWidget(new AbstractSliderButton(cellX(), cellY(), 130, 20, Component.literal(label.apply(start)), at) {
            private int current() { return min + (int) Math.round(value * (max - min) / step) * step; }

            @Override
            protected void updateMessage() { setMessage(Component.literal(label.apply(current()))); }

            @Override
            protected void applyValue() {
                set.accept(current());
                Halo.moved = true; // saved when the screen closes
            }
        });
        cell++;
    }

    @Override
    public void onClose() {
        Halo.save();
        super.onClose();
    }

    @Override
    public boolean isPauseScreen() { return false; }
}
