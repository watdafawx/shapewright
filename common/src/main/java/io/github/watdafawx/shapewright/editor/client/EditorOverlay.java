package io.github.watdafawx.shapewright.editor.client;

import io.github.watdafawx.shapewright.client.kit.GuiKitTheme;
import io.github.watdafawx.shapewright.client.kit.KitUi;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;

/**
 * What the editor writes over the world and on its panels in the kit's colours: the text tones, the small overlay box that backs
 * writing floating in the scene, and the flat well behind a block slot.
 */
final class EditorOverlay {

    private EditorOverlay() {}

    /** The kinds of text the editor shows; each is a contrast-checked colour of the current theme. */
    enum Tone {
        TEXT, MUTED, ACCENT, LEG;

        /** On a panel of the kit. */
        int onPanel() {
            GuiKitTheme t = KitUi.theme();
            return switch (this) {
                case TEXT -> t.text;
                case MUTED -> t.muted;
                case ACCENT -> t.accentGold;
                case LEG -> t.accentBlue;
            };
        }

        /** On the overlay box drawn over the world. */
        int onOverlay() {
            GuiKitTheme t = KitUi.theme();
            return switch (this) {
                case TEXT -> t.overlayText;
                case MUTED -> t.overlayMuted;
                case ACCENT -> t.overlayAccent;
                case LEG -> GuiKitTheme.ensureContrast(t.dark ? 0xFF7CC8FF : 0xFF16569C, t.overlayBg, 4.8);
            };
        }
    }

    /** The box behind writing over the scene: a snug kit overlay frame. */
    static void box(GuiGraphics g, int x, int y, int w, int h) {
        KitUi.theme().drawOverlayBox(g, x, y, w, h);
    }

    /** One line of writing over the scene, no shadow. */
    static void text(GuiGraphics g, Font font, String text, int x, int y, Tone tone) {
        g.drawString(font, text, x, y, tone.onOverlay(), false);
    }

    /** Text on a panel, no shadow. */
    static void panelText(GuiGraphics g, Font font, String text, int x, int y, Tone tone) {
        g.drawString(font, text, x, y, tone.onPanel(), false);
    }

    /** The flat face of a block slot, which the item is drawn over. Finish with {@link #wellEdge}. */
    static void wellFace(GuiGraphics g, int x, int y, int w, int h, boolean hovered, boolean selected) {
        GuiKitTheme t = KitUi.theme();
        g.fill(x, y, x + w, y + h, selected ? t.rowSelBg : hovered ? t.rowHoverBg : t.wellBg);
    }

    /** The edge of a block slot, drawn after its item. */
    static void wellEdge(GuiGraphics g, int x, int y, int w, int h, boolean selected) {
        GuiKitTheme t = KitUi.theme();
        g.renderOutline(x, y, w, h, selected ? t.rowSelBorder : t.dividerDark);
    }

    /** Text on a block slot's well. */
    static int wellText() {
        return KitUi.theme().rowText;
    }

    static int wellMuted() {
        return KitUi.theme().rowMuted;
    }
}
