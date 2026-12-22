package dev.versehalo;

import java.util.function.Supplier;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

final class SettingsScreen extends Screen {
    private static final String[] PLACES = {"Front", "Behind", "Left", "Right", "Above"};
    private static final String[] CORNERS = {"Top left", "Top right", "Bottom left", "Bottom right"};
    private int row;

    SettingsScreen() { super(Component.literal("Verse Halo")); }

    @Override
    protected void init() {
        Halo.Config c = Halo.cfg;
        row = 0;
        add(() -> "Lyrics: " + onOff(c.on), () -> c.on = !c.on);
        add(() -> "Translation: " + onOff(c.translate), () -> c.translate = !c.translate);
        add(() -> "Move on screen", () -> { onClose(); Halo.openEdit = true; });
        add(() -> "Line spacing: " + c.spacing, () -> c.spacing = c.spacing >= 24 ? 0 : c.spacing + 4);
        add(() -> "Hide when zoomed: " + onOff(c.hideZoom), () -> c.hideZoom = !c.hideZoom);
        add(() -> "Position: " + PLACES[Math.floorMod(c.position, 5)], () -> c.position = Math.floorMod(c.position + 1, 5));
        add(() -> "Color: " + Halo.COLOR_NAMES[Math.floorMod(c.color, 9)], () -> c.color = Math.floorMod(c.color + 1, 9));
        add(() -> "Color text: " + onOff(c.tint), () -> c.tint = !c.tint);
        add(() -> "Chroma: " + onOff(c.chroma), () -> c.chroma = !c.chroma);
        add(() -> "Wavy: " + onOff(c.wave), () -> c.wave = !c.wave);
        add(() -> "Bounce: " + onOff(c.bounce), () -> c.bounce = !c.bounce);
        add(() -> "Glow: " + onOff(c.glow), () -> c.glow = !c.glow);
        add(() -> "Unsung words: " + c.dim + "%", () -> c.dim = c.dim >= 80 ? 5 : c.dim + 15);
        add(() -> "Follow view: " + onOff(c.follow), () -> c.follow = !c.follow);
        add(() -> "Song card: " + onOff(c.card), () -> c.card = !c.card);
        add(() -> "Cover art: " + onOff(c.cover), () -> c.cover = !c.cover);
        add(() -> "Cover quality: " + (c.hdCover ? "HD" : "Pixel"), () -> c.hdCover = !c.hdCover);
        add(() -> "Card corner: " + CORNERS[Math.floorMod(c.corner, 4)], () -> { c.corner = Math.floorMod(c.corner + 1, 4); c.cardX = c.cardY = -1; });
        add(() -> "Size: " + c.size + "%", () -> c.size = c.size >= 200 ? 50 : c.size + 25);
        add(() -> "Distance: " + c.distance, () -> c.distance = c.distance >= 15 ? 3 : c.distance + 2);
        add(() -> "Height: " + c.height, () -> c.height = c.height >= 4 ? -1 : c.height + 1);
        add(() -> "Earlier by: " + c.offset + " ms", () -> c.offset = c.offset >= 1500 ? -1500 : c.offset + 250);
        add(() -> "Done", this::onClose);
    }

    private static String onOff(boolean b) { return b ? "On" : "Off"; }

    private void add(Supplier<String> label, Runnable click) {
        int x = width / 2 - 155 + (row % 2) * 160, y = Math.max(4, height / 2 - 130) + (row / 2) * 22;
        row++;
        addRenderableWidget(Button.builder(Component.literal(label.get()), b -> {
            click.run();
            Halo.save();
            Halo.moved = true;
            b.setMessage(Component.literal(label.get()));
        }).bounds(x, y, 150, 20).build());
    }

    @Override
    public boolean isPauseScreen() { return false; }
}
