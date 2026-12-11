package io.github.watdafawx.shapewright.living.client;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;

/** What each {@link HudLook} is made of. Only the game's own textures, so resource packs carry through. */
final class HudSkins {

    private static final int CELL = HudLook.CELL;

    interface Skin {
        /** The backing of a row of cells; (x, y) is its top left, 22 high. Items are drawn on top afterwards. */
        void row(GuiGraphics g, int x, int y, int cells, int selected);

        /** One wide choice, 20 high, centred on cx. */
        void button(GuiGraphics g, Font font, Component text, int cx, int y);

        /** A line of text centred on cx. */
        void text(GuiGraphics g, Font font, HudModel.Line line, int cx, int y);
    }

    private HudSkins() {}

    private static ResourceLocation vanilla(String path) {
        return ResourceLocation.withDefaultNamespace(path);
    }

    /** An ARGB colour from 0xRRGGBB and an opacity. Never fully clear: the font would draw that opaque. */
    private static int argb(int rgb, float alpha) {
        return Math.clamp(Math.round(alpha * 255), 5, 255) << 24 | (rgb & 0xFFFFFF);
    }

    private static int bright(HudModel.Tone tone) {
        return switch (tone) {
            case PLAIN -> 0xFFFFFF;
            case NETWORK -> 0x55FFFF;
            case GOOD -> 0x55FF55;
            case BAD -> 0xFF6B6B;
            case QUIET -> 0xB0B0B0;
        };
    }

    // ---- vanilla ------------------------------------------------------------------------------------

    private static final ResourceLocation HOTBAR = vanilla("hud/hotbar"), SELECTION = vanilla("hud/hotbar_selection"),
            BUTTON = vanilla("widget/button_highlighted");

    static final Skin VANILLA = new Skin() {
        @Override
        public void row(GuiGraphics g, int x, int y, int cells, int selected) {
            // The spectator menu's trick: a shorter hotbar, cut from the real one
            int w = cells * CELL + 1;
            g.blitSprite(HOTBAR, 182, 22, 0, 0, x, y, w, 22);
            g.blitSprite(HOTBAR, 182, 22, 181, 0, x + w, y, 1, 22);
            if (selected >= 0) g.blitSprite(SELECTION, x - 1 + selected * CELL, y - 1, 24, 23);
        }

        @Override
        public void button(GuiGraphics g, Font font, Component text, int cx, int y) {
            int w = Math.max(100, font.width(text) + 16);
            g.blitSprite(BUTTON, cx - w / 2, y, w, 20);
            g.drawCenteredString(font, text, cx, y + 6, 0xFFFFFFFF);
        }

        @Override
        public void text(GuiGraphics g, Font font, HudModel.Line line, int cx, int y) {
            int w = font.width(line.text());
            g.drawStringWithBackdrop(font, line.text(), cx - w / 2, y, w, argb(bright(line.tone()), line.alpha()));
        }
    };

    // ---- parchment ----------------------------------------------------------------------------------

    private static final ResourceLocation PAPER = vanilla("textures/map/map_background.png");
    private static final int INK = 0xFF3A2A18, INK_RED = 0xFF9E2A1C;

    /** The map background with its ragged edge kept at the edge, whatever the size. */
    private static void paper(GuiGraphics g, int x, int y, int w, int h) {
        int size = 64, b = 4, inner = size - b * 2, far = size - b;
        tile(g, PAPER, x + b, y + b, w - b * 2, h - b * 2, b, b, inner, inner, size);
        tile(g, PAPER, x + b, y, w - b * 2, b, b, 0, inner, b, size);
        tile(g, PAPER, x + b, y + h - b, w - b * 2, b, b, far, inner, b, size);
        tile(g, PAPER, x, y + b, b, h - b * 2, 0, b, b, inner, size);
        tile(g, PAPER, x + w - b, y + b, b, h - b * 2, far, b, b, inner, size);
        g.blit(PAPER, x, y, 0, 0, b, b, size, size);
        g.blit(PAPER, x + w - b, y, far, 0, b, b, size, size);
        g.blit(PAPER, x, y + h - b, 0, far, b, b, size, size);
        g.blit(PAPER, x + w - b, y + h - b, far, far, b, b, size, size);
    }

    private static void tile(GuiGraphics g, ResourceLocation texture, int x, int y, int w, int h,
                             int u, int v, int uw, int vh, int size) {
        for (int dy = 0; dy < h; dy += vh) {
            for (int dx = 0; dx < w; dx += uw) {
                g.blit(texture, x + dx, y + dy, u, v, Math.min(uw, w - dx), Math.min(vh, h - dy), size, size);
            }
        }
    }

    static final Skin PARCHMENT = new Skin() {
        @Override
        public void row(GuiGraphics g, int x, int y, int cells, int selected) {
            paper(g, x - 2, y - 1, cells * CELL + 6, 24);
            if (selected < 0) return;
            int sx = x + 1 + selected * CELL;
            g.fill(sx, y + 1, sx + CELL, y + 21, 0x409E2A1C);
            g.fill(sx + 3, y + 20, sx + CELL - 3, y + 22, INK_RED);
        }

        @Override
        public void button(GuiGraphics g, Font font, Component text, int cx, int y) {
            int w = Math.max(100, font.width(text) + 18);
            paper(g, cx - w / 2, y - 1, w, 22);
            g.drawString(font, text, cx - font.width(text) / 2, y + 6, INK, false);
        }

        @Override
        public void text(GuiGraphics g, Font font, HudModel.Line line, int cx, int y) {
            int w = font.width(line.text());
            paper(g, cx - w / 2 - 6, y - 3, w + 12, 14);
            int color = switch (line.tone()) {
                case PLAIN -> INK;
                case NETWORK -> 0xFF1F4E79;
                case GOOD -> 0xFF2E6B22;
                case BAD -> INK_RED;
                case QUIET -> 0xFF6E5838;
            };
            g.drawString(font, line.text(), cx - w / 2, y, color, false);
        }
    };

    // ---- workbench ----------------------------------------------------------------------------------

    private static final ResourceLocation DARK = vanilla("textures/block/dark_oak_planks.png"),
            OAK = vanilla("textures/block/oak_planks.png"), SPRUCE = vanilla("textures/block/spruce_planks.png");

    private static void board(GuiGraphics g, ResourceLocation wood, int x, int y, int w, int h) {
        g.fill(x - 1, y - 1, x + w + 1, y + h + 1, 0xFF1C1106);
        tile(g, wood, x, y, w, h, 0, 0, 16, 16, 16);
        g.fill(x, y, x + w, y + 1, 0x50FFFFFF);
        g.fill(x, y + h - 1, x + w, y + h, 0x70000000);
    }

    static final Skin WORKBENCH = new Skin() {
        @Override
        public void row(GuiGraphics g, int x, int y, int cells, int selected) {
            board(g, DARK, x - 1, y - 1, cells * CELL + 4, 24);
            for (int i = 0; i < cells; i++) {
                // Pale hollows, or dark woods vanish into the board
                g.fill(x + 2 + i * CELL, y + 2, x + 20 + i * CELL, y + 20, 0x48F6EBD0);
                g.fill(x + 2 + i * CELL, y + 2, x + 20 + i * CELL, y + 3, 0x90000000);
            }
            if (selected < 0) return;
            g.renderOutline(x + 1 + selected * CELL, y + 1, CELL, 20, 0xFFF0C75A);
            g.renderOutline(x + selected * CELL, y, CELL + 2, 22, 0xFF9A7226);
        }

        @Override
        public void button(GuiGraphics g, Font font, Component text, int cx, int y) {
            int w = Math.max(100, font.width(text) + 18);
            board(g, OAK, cx - w / 2, y, w, 20);
            g.drawString(font, text, cx - font.width(text) / 2, y + 6, 0xFF2B1B0A, false);
        }

        @Override
        public void text(GuiGraphics g, Font font, HudModel.Line line, int cx, int y) {
            int w = font.width(line.text());
            board(g, SPRUCE, cx - w / 2 - 5, y - 2, w + 10, 12);
            int rgb = line.tone() == HudModel.Tone.PLAIN ? 0xF6EBD0 : bright(line.tone());
            g.drawString(font, line.text(), cx - w / 2, y, argb(rgb, line.alpha()), true);
        }
    };

    // ---- bare ---------------------------------------------------------------------------------------

    static final Skin BARE = new Skin() {
        @Override
        public void row(GuiGraphics g, int x, int y, int cells, int selected) {
            if (selected >= 0) g.fill(x + 5 + selected * CELL, y + 21, x + 17 + selected * CELL, y + 22, 0xFFFFFFFF);
        }

        @Override
        public void button(GuiGraphics g, Font font, Component text, int cx, int y) {
            g.drawCenteredString(font, text, cx, y + 8, 0xFFFFFFFF);
        }

        @Override
        public void text(GuiGraphics g, Font font, HudModel.Line line, int cx, int y) {
            g.drawString(font, line.text(), cx - font.width(line.text()) / 2, y, argb(bright(line.tone()), line.alpha()), true);
        }
    };
}
