package dev.versehalo;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

/** Drag the song card, or drag anywhere else to shift the lyrics. Scroll to resize. */
final class EditScreen extends Screen {
    private boolean onCard;

    EditScreen() { super(Component.literal("Move Verse Halo")); }

    @Override
    protected void init() {
        addRenderableWidget(Button.builder(Component.literal("Reset"), b -> {
            Halo.Config c = Halo.cfg;
            c.cardX = c.cardY = -1; c.shiftX = c.shiftY = 0; c.cardScale = c.size = 100;
        }).bounds(width / 2 - 105, height - 70, 100, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Done"), b -> onClose())
            .bounds(width / 2 + 5, height - 70, 100, 20).build());
    }

    // no blur, so the card and lyrics stay sharp while moving them
    public void extractBackground(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {}

    @Override
    public boolean mouseClicked(MouseButtonEvent e, boolean doubleClick) {
        if (super.mouseClicked(e, doubleClick)) return true;
        onCard = Halo.overCard(e.x(), e.y());
        if (onCard) { // start from where it is drawn, which may differ from the saved spot
            Halo.cfg.cardX = (double) Halo.boxX / width;
            Halo.cfg.cardY = (double) Halo.boxY / height;
        }
        return true;
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent e, double dx, double dy) {
        Halo.Config c = Halo.cfg;
        if (onCard) {
            c.cardX = Math.clamp(c.cardX + dx / width, 0, 0.95);
            c.cardY = Math.clamp(c.cardY + dy / height, 0, 0.95);
        } else {
            c.shiftX = Math.clamp(c.shiftX + dx / width, -0.6, 0.6);
            c.shiftY = Math.clamp(c.shiftY + dy / height, -0.6, 0.6);
        }
        return true;
    }

    @Override
    public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        int step = vertical > 0 ? 10 : -10;
        if (Halo.overCard(x, y)) Halo.cfg.cardScale = Math.clamp(Halo.cfg.cardScale + step, 40, 250);
        else Halo.cfg.size = Math.clamp(Halo.cfg.size + step, 50, 200);
        return true;
    }

    @Override
    public void onClose() {
        Halo.save();
        super.onClose();
    }

    @Override
    public boolean isPauseScreen() { return false; }
}
