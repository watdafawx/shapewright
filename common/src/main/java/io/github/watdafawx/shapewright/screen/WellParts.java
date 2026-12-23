package io.github.watdafawx.shapewright.screen;

import io.github.watdafawx.foxui.KitEditBox;
import io.github.watdafawx.foxui.KitIconButton;
import io.github.watdafawx.foxui.KitInks;
import io.github.watdafawx.shapewright.client.kit.KitText;
import io.github.watdafawx.shapewright.client.kit.KitTheme;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

import java.util.function.IntSupplier;

/** Text colours for wells and rows, the eye icons, and text over a dark preview. */
final class WellParts {
    private WellParts() {}

    private static final KitInks INKS = new KitInks(KitTheme::get, KitText::primary, KitText::secondary);

    static final IntSupplier TEXT = INKS.text, MUTED = INKS.muted, ACCENT = INKS.accent, BLUE = INKS.blue,
            GREEN = INKS.green, RED = INKS.red, VIOLET = INKS.violet;

    /** The colour for a label on a list row, readable on the picked row too. */
    static IntSupplier onRow(boolean selected, IntSupplier color) {
        return INKS.onRow(selected, color);
    }

    // ---- text over a preview: KitUi.cutout is the same dark colour in both themes ----

    static final int CUTOUT_BG = 0xFF151822, CUTOUT_TEXT = 0xFFEDF0F7, CUTOUT_MUTED = 0xFFB8BECD;
    private static final int CUTOUT_SHADE = 0xA0151822;

    static KitEditBox field(Font font, int width, int height) {
        return new KitEditBox(KitTheme::get, font, 0, 0, width, height);
    }

    /** A line of text over a 3D preview, on a dark strip so blocks behind it do not swallow it. */
    static void overPreview(GuiGraphics g, Font font, net.minecraft.util.FormattedCharSequence text, int x, int y, int color) {
        g.fill(x - 2, y - 1, x + font.width(text) + 1, y + 9, CUTOUT_SHADE);
        g.drawString(font, text, x, y, color, false);
    }

    /** An open eye: the shape is shown. */
    static final String[] EYE = {"..#####..", ".#..#..#.", "#..###..#", ".#..#..#.", "..#####.."};
    /** A closed eye: the shape is hidden. */
    static final String[] EYE_CLOSED = {".........", "#.......#", ".##...##.", "#..###..#", "..#...#.."};

    static KitIconButton maskIcon(String[] mask, int size, String tooltip, Runnable action) {
        return KitIconButton.ofMask(KitTheme::get, mask, size, Component.literal(tooltip), action);
    }
}
