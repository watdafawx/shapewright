package io.github.watdafawx.shapewright.screen;

import io.github.watdafawx.foxui.GuiKitTheme;
import io.github.watdafawx.foxui.KitEditBox;
import io.github.watdafawx.foxui.KitIconButton;
import io.github.watdafawx.foxui.KitSprites;
import io.github.watdafawx.shapewright.client.kit.KitText;
import io.github.watdafawx.shapewright.client.kit.KitTheme;
import io.github.watdafawx.shapewright.client.kit.KitUi;
import io.github.watdafawx.foxui.layout.Node;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;

import java.util.HashMap;
import java.util.Map;
import java.util.function.IntSupplier;

/**
 * What the Shape Generator and the Equation Studio need from the gui kit beyond the plain kit widgets: text colours that are readable inside
 * a sunken well (the theme's own text colours are only checked against the panel, which is lighter than the light theme's well),
 * list rows, small icon buttons, a text field with a hint and an error state, and text over a dark preview.
 */
final class WellParts {
    private WellParts() {}

    // ---- text colours ----

    /**
     * Text in a well or on the panel. Dark mode: near-white primary and secondary text (never grey on dark); a picked row is a light
     * face, so a label on it goes through {@link #onRow}. Light mode: the same dark inks as before.
     */
    static final IntSupplier TEXT = () -> KitTheme.get().dark ? KitText.primary() : onWell(0xFFEDF0F7, 0xFF1D1F2C);
    static final IntSupplier MUTED = () -> KitTheme.get().dark ? KitText.secondary() : onWell(0xFF9EA6BC, 0xFF42475B);
    static final IntSupplier ACCENT = () -> onWell(0xFFFFCA4F, 0xFF7C4400);
    static final IntSupplier BLUE = () -> onWell(0xFF7CC8FF, 0xFF16569C);
    static final IntSupplier GREEN = () -> onWell(0xFF6AFF90, 0xFF0E6028);
    static final IntSupplier RED = () -> onWell(0xFFFF9090, 0xFFA21C00);
    static final IntSupplier VIOLET = () -> onWell(0xFFD4B2FF, 0xFF5B2A8C);

    /** Solved colours, by raw colour and background: the solver is a search, and every label asks every frame. */
    private static final Map<Long, Integer> SOLVED = new HashMap<>();

    /** The colour for the theme in use, nudged until it is readable on every surface a well or the panel has. */
    private static int onWell(int forDark, int forLight) {
        GuiKitTheme t = KitTheme.get();
        int raw = t.dark ? forDark : forLight;
        // The worst background: the lightest one for light text, the darkest one for dark text. Dark mode leaves out the picked
        // row (a light face): text on it is dark ink, chosen by onRow, so the rest of the text stays light.
        int a = t.panelBg, b = t.dark ? lighter(t.wellBg, t.rowHoverBg) : t.wellBg;
        boolean aLighter = GuiKitTheme.relativeLuminance(a) > GuiKitTheme.relativeLuminance(b);
        int worst = aLighter == t.dark ? a : b;
        return solved(raw, worst);
    }

    private static int lighter(int a, int b) {
        return GuiKitTheme.relativeLuminance(a) >= GuiKitTheme.relativeLuminance(b) ? a : b;
    }

    private static int solved(int raw, int worst) {
        if (SOLVED.size() > 256) SOLVED.clear();
        return SOLVED.computeIfAbsent((long) raw << 32 | (worst & 0xFFFFFFFFL), k -> GuiKitTheme.ensureContrast(raw, worst, 4.6));
    }

    /**
     * The colour for a label on a list row: as given while the row is plain, and in Dark mode dark ink on the light face of the
     * picked row, solved against that face so an accent (green, red ...) stays readable on it too. Light mode is unchanged.
     */
    static IntSupplier onRow(boolean selected, IntSupplier color) {
        if (!selected) return color;
        return () -> {
            GuiKitTheme t = KitTheme.get();
            if (!t.dark) return color.getAsInt();
            if (color == TEXT || color == MUTED) return t.rowSelText;
            return solved(color.getAsInt(), t.rowSelBg);
        };
    }

    // ---- text over a preview: KitUi.cutout is the same dark colour in both themes ----

    static final int CUTOUT_BG = 0xFF151822, CUTOUT_TEXT = 0xFFEDF0F7, CUTOUT_MUTED = 0xFFB8BECD;
    private static final int CUTOUT_SHADE = 0xA0151822;

    /** A line of text over a 3D preview, on a dark strip so blocks behind it do not swallow it. */
    static void overPreview(GuiGraphics g, Font font, net.minecraft.util.FormattedCharSequence text, int x, int y, int color) {
        g.fill(x - 2, y - 1, x + font.width(text) + 1, y + 9, CUTOUT_SHADE);
        g.drawString(font, text, x, y, color, false);
    }

    // ---- rows ----

    /** Makes {@code box} a list row that can be clicked (left button). */
    static <T extends Node> T row(T box, boolean selected, Runnable action) {
        box.surface((g, x, y, w, h) -> KitUi.row(g, x, y, w, h, box.hovered(), selected));
        box.onClick((mouseX, mouseY, button) -> {
            if (button != 0) return false;
            action.run();
            return true;
        });
        return box;
    }

    // ---- icon buttons ----

    /** An open eye: the shape is shown. */
    static final String[] EYE = {"..#####..", ".#..#..#.", "#..###..#", ".#..#..#.", "..#####.."};
    /** A closed eye: the shape is hidden. */
    static final String[] EYE_CLOSED = {".........", "#.......#", ".##...##.", "#..###..#", "..#...#.."};

    /** A square button with a pixel mask of our own, for a picture the kit has no icon for; the tooltip says what it does. */
    static KitIconButton maskIcon(String[] mask, int size, String tooltip, Runnable action) {
        KitIconButton button = new KitIconButton(KitTheme::get, 0, 0, size, KitSprites.Icon.HELP, Component.literal(tooltip), b -> action.run()) {
            @Override
            protected void renderLabel(GuiGraphics gg, int color, int yOff) {
                KitSprites.drawMask(gg, mask, getX() + (width - mask[0].length()) / 2, getY() + (height - mask.length) / 2 + yOff, color);
            }
        };
        button.setTooltip(Tooltip.create(Component.literal(tooltip)));
        return button;
    }

    // ---- text fields ----

    /** A kit text field with a red frame while what is typed is wrong; a right click clears it when asked to. */
    static class Field extends KitEditBox {
        boolean invalid;
        boolean clearOnRightClick;

        Field(Font font, int width, int height) {
            super(KitTheme::get, font, 0, 0, width, height);
        }

        @Override
        public boolean mouseClicked(double mouseX, double mouseY, int button) {
            if (clearOnRightClick && button == 1 && isMouseOver(mouseX, mouseY)) {
                setValue("");
                return true;
            }
            return super.mouseClicked(mouseX, mouseY, button);
        }

        @Override
        public void renderWidget(GuiGraphics gg, int mouseX, int mouseY, float delta) {
            super.renderWidget(gg, mouseX, mouseY, delta);
            if (invalid) gg.renderOutline(getX(), getY(), getWidth(), getHeight(), KitTheme.get().error);
        }
    }
}
