package io.github.watdafawx.shapewright.client.kit;

import io.github.watdafawx.foxui.GuiKitTheme;
import io.github.watdafawx.foxui.KitBackdrop;
import io.github.watdafawx.foxui.KitDisplayMenu;
import io.github.watdafawx.foxui.KitScaleBinding;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.function.Consumer;

/**
 * Everything a screen needs to look like the rest of the gui kit, in one place: the shared theme, panels, insets, dividers, text
 * colours that stay readable in both skins, and the display cog. Screens call these instead of choosing colours.
 *
 * <p>Nothing here caches a colour: every call reads the current theme, so the whole screen follows the cog's Light / Dark at once.
 */
public final class KitUi {

    /** What a clickable face is doing; {@link #button} draws it. */
    public enum State { NORMAL, HOVER, SELECTED, DISABLED }

    /** The kinds of text a screen writes; each resolves to a contrast-checked colour of the current theme. */
    public enum Role { TEXT, MUTED, ACCENT, ERROR, OK }

    private KitUi() {}

    public static GuiKitTheme theme() {
        return KitTheme.get();
    }

    public static int color(Role role) {
        GuiKitTheme t = theme();
        return switch (role) {
            case TEXT -> KitText.primary();
            case MUTED -> KitText.secondary();
            case ACCENT -> t.accentGold;
            case ERROR -> t.error;
            case OK -> t.accentGreen;
        };
    }

    public static int text() {
        return KitText.primary();
    }

    public static int muted() {
        return KitText.secondary();
    }

    /** Draws text the kit way: no drop shadow, theme colour. */
    public static void drawText(GuiGraphics g, Font font, String text, int x, int y, Role role) {
        g.drawString(font, text, x, y, color(role), false);
    }

    public static void drawText(GuiGraphics g, Font font, Component text, int x, int y, Role role) {
        g.drawString(font, text, x, y, color(role), false);
    }

    public static void drawCentered(GuiGraphics g, Font font, Component text, int cx, int y, Role role) {
        g.drawString(font, text, cx - font.width(text) / 2, y, color(role), false);
    }

    // ---- surfaces ----

    /** Dims the world behind a modal screen; lightly under Frosted Glass, where {@link KitWorld} has already blurred it. */
    public static void backdrop(GuiGraphics g, int x, int y, int w, int h) {
        KitBackdrop.dim(g, theme(), x, y, w, h);
    }

    /** A panel: the AE2 background, or its procedural twin. Drawn exactly in the given rectangle. */
    public static void panel(GuiGraphics g, int x, int y, int w, int h) {
        theme().drawPanel(g, x, y, w, h);
    }

    /** A menu or popup that opens over other widgets: a panel that hides what is under it, also under Frosted Glass. */
    public static void popup(GuiGraphics g, int x, int y, int w, int h) {
        theme().drawPopover(g, x, y, w, h);
    }

    /** A window whose content fills the given rectangle: the panel frame is drawn just outside it. */
    public static void window(GuiGraphics g, int x, int y, int w, int h) {
        theme().drawPanel(g, x - 5, y - 5, w + 10, h + 10);
    }

    /** A sunken area inside a panel: a list, a preview, a group of settings. */
    public static void inset(GuiGraphics g, int x, int y, int w, int h) {
        theme().drawInsetFrame(g, x, y, w, h, theme().wellBg);
    }

    /** Like {@link #inset} over a fixed dark cutout (a 3D preview, a canvas). Opaque in every look, Frosted Glass included. */
    public static void cutout(GuiGraphics g, int x, int y, int w, int h) {
        theme().drawInsetFrame(g, x, y, w, h, 0xFF151822);
    }

    public static void divider(GuiGraphics g, int x, int y, int w) {
        theme().drawDivider(g, x, y, w);
    }

    public static void verticalDivider(GuiGraphics g, int x, int y, int h) {
        theme().drawVerticalDivider(g, x, y, h);
    }

    /** The face of a button, for rows and cards that are clicked like one. */
    public static void button(GuiGraphics g, int x, int y, int w, int h, State state) {
        GuiKitTheme t = theme();
        // AE2 marks a picked face by colour alone: the light-blue selection key, never an outline or underline.
        // Frosted Glass draws the same key with a see-through face.
        t.drawButtonBg(g, x, y, w, h, state != State.DISABLED, state == State.HOVER, state == State.SELECTED);
    }

    /**
     * The ring around a picked or hovered tile (a swatch, a preset): AE2's selection blue when picked, the same at half strength
     * on hover. Every clickable tile in the mod uses this, so selection never shows in a second colour.
     */
    public static void tileRing(GuiGraphics g, int x, int y, int w, int h, boolean selected, boolean hovered) {
        GuiKitTheme t = theme();
        if (selected)
            g.renderOutline(x, y, w, h, t.rowSelBorder);
        else if (hovered)
            g.renderOutline(x, y, w, h, (0x90 << 24) | (t.rowSelBorder & 0xFFFFFF));
    }

    /** AE2's selection colour as a fill (frosted when glass): a filled track, an ON slot, the part of a range that is picked. */
    public static int selectionFill() {
        return theme().rowSelFill;
    }

    /** The handle of a slider drawn by hand, over its track. */
    public static void handle(GuiGraphics g, int x, int y, int w, int h, State state) {
        theme().drawHandle(g, x, y, w, h, state != State.DISABLED, state == State.HOVER, state == State.SELECTED);
    }

    /** Text colour for a label drawn on {@link #button}. */
    public static int buttonText(State state) {
        GuiKitTheme t = theme();
        return state == State.DISABLED ? t.btnDisabledText : state == State.HOVER || state == State.SELECTED ? t.btnHoverText : t.btnText;
    }

    /** One list row: resting, hovered or the picked one. */
    public static void row(GuiGraphics g, int x, int y, int w, int h, boolean hovered, boolean selected) {
        theme().drawRow(g, x, y, w, h, hovered, selected);
    }

    // ---- the display cog ----

    /** The cog's menu for a screen: theme (Light / Dark) and this screen's GUI scale, kept under {@code binding}. */
    public static KitDisplayMenu display(Screen screen, KitScaleBinding binding) {
        return new KitDisplayMenu(ShapeKit.POPOVERS, ShapeKit.PREFS, screen, KitTheme::get, KitTheme::setMode, binding);
    }

    /** Builds the cog, adds it to the screen and returns the menu. */
    public static KitDisplayMenu cog(Screen screen, KitScaleBinding binding, int x, int y, Consumer<AbstractWidget> add) {
        KitDisplayMenu menu = display(screen, binding);
        add.accept(menu.trigger(x, y));
        return menu;
    }

    public static Font font() {
        return Minecraft.getInstance().font;
    }
}
