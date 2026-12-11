package io.github.watdafawx.shapewright.hud;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;

/**
 * What the mod's menus are made of, in whichever {@link HudLook} is picked. Vanilla uses the game's own button
 * sprites, so resource packs carry through. Text on all of them is light.
 */
public final class MenuSkin {

    public enum State { NORMAL, HOVER, SELECTED, DISABLED }

    private static final ResourceLocation BUTTON = sprite("widget/button"), BUTTON_HOVER = sprite("widget/button_highlighted"),
            BUTTON_OFF = sprite("widget/button_disabled");
    private static final ResourceLocation SEPARATOR = sprite("textures/gui/header_separator.png");
    private static final int BRASS = 0xFFF0C75A, YELLOW = 0xFFFFFF55;

    private MenuSkin() {}

    private static ResourceLocation sprite(String path) {
        return ResourceLocation.withDefaultNamespace(path);
    }

    /** Dims the world behind a menu. */
    public static void backdrop(GuiGraphics g, int x, int y, int w, int h) {
        int color = switch (HudLook.current()) {
            case VANILLA, BARE -> 0xB0000000;
            case PARCHMENT -> 0xC0140C04;
            case WORKBENCH -> 0xC0100A04;
        };
        g.fill(x, y, x + w, y + h, color);
    }

    /** A dialog. Frames are drawn just outside the given rectangle. */
    public static void window(GuiGraphics g, int x, int y, int w, int h) {
        switch (HudLook.current()) {
            case VANILLA -> {
                g.fill(x, y, x + w, y + h, 0xE8141414);
                g.renderOutline(x - 1, y - 1, w + 2, h + 2, 0xFF8B8B8B);
                g.renderOutline(x - 2, y - 2, w + 4, h + 4, 0xFF000000);
            }
            case PARCHMENT -> {
                HudSkins.paper(g, x - 6, y - 6, w + 12, h + 12);
                g.fill(x, y, x + w, y + h, 0xF22B1F12);
            }
            case WORKBENCH -> {
                HudSkins.board(g, HudSkins.DARK, x - 5, y - 5, w + 10, h + 10);
                g.fill(x, y, x + w, y + h, 0xE8140C04);
            }
            case BARE -> g.fill(x, y, x + w, y + h, 0xA0000000);
        }
    }

    /** A dialog with its title and button bars ruled off. */
    public static void window(GuiGraphics g, int x, int y, int w, int h, int headerH, int footerH) {
        window(g, x, y, w, h);
        divider(g, x, y + headerH, w);
        divider(g, x, y + h - footerH, w);
    }

    public static void divider(GuiGraphics g, int x, int y, int w) {
        switch (HudLook.current()) {
            case VANILLA -> g.blit(SEPARATOR, x, y, 0, 0, w, 2, 32, 2);
            case PARCHMENT -> g.fill(x, y, x + w, y + 1, 0xFF8A6A40);
            case WORKBENCH -> HudSkins.tile(g, HudSkins.SPRUCE, x, y, w, 2, 0, 0, 16, 16, 16);
            case BARE -> g.fill(x, y, x + w, y + 1, 0x40FFFFFF);
        }
    }

    /** A sunken area inside a menu: a list, a preview, a group of settings. */
    public static void inset(GuiGraphics g, int x, int y, int w, int h) {
        int fill = 0x80000000;
        int rim = switch (HudLook.current()) {
            case VANILLA -> 0xFF555555;
            case PARCHMENT -> 0xFF8A6A40;
            case WORKBENCH -> 0xFF6B4A26;
            case BARE -> 0x30FFFFFF;
        };
        g.fill(x, y, x + w, y + h, fill);
        g.renderOutline(x, y, w, h, rim);
    }

    public static void button(GuiGraphics g, int x, int y, int w, int h, State state) {
        switch (HudLook.current()) {
            case VANILLA -> {
                g.blitSprite(state == State.DISABLED ? BUTTON_OFF
                        : state == State.NORMAL ? BUTTON : BUTTON_HOVER, x, y, w, h);
                if (state == State.SELECTED) g.fill(x + 3, y + h - 3, x + w - 3, y + h - 2, YELLOW);
            }
            case PARCHMENT -> {
                HudSkins.paper(g, x, y, w, h);
                g.fill(x + 1, y + 1, x + w - 1, y + h - 1, switch (state) {
                    case NORMAL -> 0xD04A3018;
                    case HOVER -> 0xB06E4A24;
                    case SELECTED -> 0xD0902A1A;
                    case DISABLED -> 0xE0332C22;
                });
            }
            case WORKBENCH -> {
                HudSkins.board(g, state == State.DISABLED ? HudSkins.DARK : HudSkins.SPRUCE, x + 1, y + 1, w - 2, h - 2);
                if (state == State.HOVER) g.fill(x + 1, y + 1, x + w - 1, y + h - 1, 0x38FFE0A0);
                if (state == State.SELECTED) g.renderOutline(x, y, w, h, BRASS);
            }
            case BARE -> {
                g.fill(x, y, x + w, y + h, switch (state) {
                    case NORMAL -> 0x28FFFFFF;
                    case HOVER, SELECTED -> 0x58FFFFFF;
                    case DISABLED -> 0x10FFFFFF;
                });
                if (state == State.SELECTED) g.fill(x + 3, y + h - 2, x + w - 3, y + h - 1, 0xFFFFFFFF);
            }
        }
    }
}
