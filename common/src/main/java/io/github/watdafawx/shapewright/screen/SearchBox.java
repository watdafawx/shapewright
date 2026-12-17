package io.github.watdafawx.shapewright.screen;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import io.github.watdafawx.shapewright.client.kit.KitEditBox;
import io.github.watdafawx.shapewright.client.kit.KitTheme;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.Nullable;

/** Every search field of the mod's screens: a right click clears it. */
public class SearchBox extends KitEditBox {

    public SearchBox(Font font, int x, int y, int w, int h, Component hint) {
        super(KitTheme::get, font, x, y, w, h, hint);
        setHint(hint);
        setMaxLength(100);
    }

    private @Nullable Tooltip help;

    /** For a field searched the way {@link io.github.watdafawx.shapewright.utilities.ItemQuery} reads: says how. */
    public SearchBox explainSyntax() {
        help = Tooltip.create(Component.translatable("shapewright.screen.search_syntax"));
        return this;
    }

    @Override
    public void renderWidget(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        // Under the pointer only: a focused field shows its tooltip after arrow keys too, over what was found
        if (help != null) setTooltip(isHovered() ? help : null);
        super.renderWidget(g, mouseX, mouseY, partialTick);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button == 1 && isMouseOver(mouseX, mouseY)) {
            setValue("");
            return true; // the screen gives it the focus
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }
}
