package io.github.watdafawx.shapewright.client.kit;

import io.github.watdafawx.foxui.GuiKitTheme;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.Nullable;

/**
 * The mod's own text colours. In Light mode and under Frosted Glass they are the theme's contrast-solved colours, unchanged: a glass
 * panel over a bright world is too light for fixed tones. In solid Dark, text is near-white, never dark grey on a dark panel:
 * <ul>
 *   <li>primary {@code #F5F7FA}: labels, values, titles</li>
 *   <li>secondary {@code #CBD5E1}: captions, hints, the muted line under a title</li>
 *   <li>placeholder {@code #94A3B8}: an empty field's hint</li>
 *   <li>disabled {@code #737D90}: text of something switched off</li>
 * </ul>
 * Selection ink is the theme's: dark on AE2's light-blue face, solid or glass.
 *
 * <p>Nothing here caches: every call reads the current theme, so the display cog restyles an open screen at once.
 */
public final class KitText {
    public static final int PRIMARY = 0xFFF5F7FA;
    public static final int SECONDARY = 0xFFCBD5E1;
    public static final int PLACEHOLDER = 0xFF94A3B8;
    public static final int DISABLED = 0xFF737D90;

    private KitText() {
    }

    private static GuiKitTheme theme() {
        return KitTheme.get();
    }

    /** Whether the fixed tones above are used for this theme, instead of its own colours. */
    private static boolean ownTones(GuiKitTheme t) {
        return t.dark && !t.glass;
    }

    public static int primary() {
        return primary(theme());
    }

    static int primary(GuiKitTheme t) {
        return ownTones(t) ? PRIMARY : t.text;
    }

    public static int secondary() {
        return secondary(theme());
    }

    static int secondary(GuiKitTheme t) {
        return ownTones(t) ? SECONDARY : t.muted;
    }

    public static int placeholder() {
        GuiKitTheme t = theme();
        return ownTones(t) ? PLACEHOLDER : t.fieldHint;
    }

    public static int disabled() {
        GuiKitTheme t = theme();
        return ownTones(t) ? DISABLED : t.btnDisabledText;
    }

    /** Text on a list row: selection ink on the picked row, the primary colour otherwise. */
    public static int rowText(boolean selected) {
        return rowText(theme(), selected);
    }

    static int rowText(GuiKitTheme t, boolean selected) {
        if (selected) return t.rowSelText;
        return ownTones(t) ? PRIMARY : t.rowText;
    }

    /** Secondary text on a list row. */
    public static int rowMuted(boolean selected) {
        return rowMuted(theme(), selected);
    }

    static int rowMuted(GuiKitTheme t, boolean selected) {
        if (selected) return t.rowSelText;
        return ownTones(t) ? SECONDARY : t.rowMuted;
    }

    public static int rowText() {
        return rowText(false);
    }

    public static int rowMuted() {
        return rowMuted(false);
    }

    /** A coloured text (an accent) drawn on a picked row: adjusted until it reads on the selection face. */
    public static int onSelection(int color) {
        GuiKitTheme t = theme();
        return GuiKitTheme.ensureContrast(color, t.rowSelBg, 4.6);
    }

    /** {@code color}, nudged until it has {@code ratio} contrast on {@code background}. */
    public static int solved(int color, int background, double ratio) {
        return GuiKitTheme.ensureContrast(color, background, ratio);
    }

    // ---- empty text fields ----
    // The kit's field draws its hint in the theme's own colour; in solid Dark the mod draws it in the placeholder colour instead.

    /** True when this field's empty-state hint is drawn here (solid Dark, hint set, empty, unfocused) rather than by the kit field. */
    public static boolean ownsPlaceholder(EditBox box, GuiKitTheme t, @Nullable Component hint) {
        return ownTones(t) && hint != null && box.isVisible() && box.getValue().isEmpty() && !box.isFocused();
    }

    /** Draws the hint the way the kit field does (4 px in, centred, clipped to the box), in the placeholder colour. */
    public static void drawPlaceholder(EditBox box, GuiGraphics g, Font font, Component hint) {
        int x = box.getX(), y = box.getY(), w = box.getWidth(), h = box.getHeight();
        g.enableScissor(x + 2, y + 1, x + w - 2, y + h - 1);
        g.drawString(font, font.plainSubstrByWidth(hint.getString(), Math.max(4, w - 8)), x + 4, y + (h - 8) / 2, PLACEHOLDER, false);
        g.disableScissor();
    }
}
