package io.github.watdafawx.shapewright.client.kit;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;

/**
 * A vanilla {@link EditBox} whose text, hint and suggestion are drawn without drop shadow (see
 * {@code EditBoxNoShadowMixin}). Vanilla draws a text field's text with a shadow, which on a light panel puts a dark smear
 * behind dark text. Use this instead of {@code new EditBox(...)} for any field a screen paints its own background for; use
 * {@link KitEditBox} when the field should also draw the AE2 field background.
 */
public class PlainEditBox extends EditBox {
    public PlainEditBox(Font font, int x, int y, int w, int h, Component narration) {
        super(font, x, y, w, h, narration);
    }
}
