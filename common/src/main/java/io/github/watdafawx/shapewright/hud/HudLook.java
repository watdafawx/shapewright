package io.github.watdafawx.shapewright.hud;

import io.github.watdafawx.shapewright.config.ClientConfig;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

import java.util.Locale;

/**
 * The looks the mod's HUD and menus can wear: same layout, different materials. Picked in Visual Settings,
 * or by Alt + right-click with the Wright's Hammer.
 */
public enum HudLook {
    /** The game's own hotbar, button and text. */
    VANILLA(HudSkins.VANILLA),
    /** Map paper and ink. */
    PARCHMENT(HudSkins.PARCHMENT),
    /** Nailed-together planks. */
    WORKBENCH(HudSkins.WORKBENCH),
    /** Just the icons and text. */
    BARE(HudSkins.BARE);

    /** Width of one cell in the row; the row is this times the cells, plus 2. */
    static final int CELL = 20;

    private final HudSkins.Skin skin;

    HudLook(HudSkins.Skin skin) {
        this.skin = skin;
    }

    public String id() {
        return name().toLowerCase(Locale.ROOT);
    }

    public Component displayName() {
        return Component.translatable("shapewright.living.ui.look." + id());
    }

    public static HudLook current() {
        String id = ClientConfig.INSTANCE.getHudLook();
        for (HudLook l : values()) if (l.id().equals(id)) return l;
        return VANILLA;
    }

    public static void select(HudLook look) {
        ClientConfig.INSTANCE.setHudLook(look.id());
    }

    public HudLook next() {
        return values()[(ordinal() + 1) % values().length];
    }

    /** @param clearance how far up from the bottom the hotbar and status bars reach */
    public void draw(GuiGraphics g, Font font, int width, int height, int clearance, HudModel m) {
        int cx = width / 2;
        int top = height - clearance - 25;
        // Big modpacks batch HUD drawing (seen in ATM10), and block icons then end up underneath the slots.
        // Draw whatever is pending first, and the slots before their items.
        g.flush();
        if (m.button() != null) {
            skin.button(g, font, m.button(), cx, top + 1);
        } else if (!m.cells().isEmpty()) {
            int x = cx - (m.cells().size() * CELL + 2) / 2;
            skin.row(g, x, top, m.cells().size(), m.selected());
            g.flush();
            for (int i = 0; i < m.cells().size(); i++) {
                HudModel.Cell c = m.cells().get(i);
                if (c.icon() != null) {
                    c.icon().render(g, x + 3 + i * CELL, top + 3);
                    continue;
                }
                g.renderItem(c.stack(), x + 3 + i * CELL, top + 3);
                if (c.count() != null) g.renderItemDecorations(font, c.stack(), x + 3 + i * CELL, top + 3, c.count());
            }
        }
        // With no row, the text takes its place
        int y = m.button() == null && m.cells().isEmpty() ? top + 8 : top - 13;
        for (HudModel.Line line : m.lines()) {
            if (line.alpha() > 0.15f) skin.text(g, font, line, cx, y);
            y -= 14;
        }
    }
}
