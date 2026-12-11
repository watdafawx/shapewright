package io.github.watdafawx.shapewright.hud;

import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * The hammer's whole HUD at one moment: one short row above the hotbar and a few lines of text over it.
 * Nothing goes anywhere else on screen; that belongs to minimaps, block tooltips and the rest of a modpack.
 *
 * @param cells    the row: tools, materials, or what something costs
 * @param selected highlighted cell, -1 for none
 * @param button   a style being chosen, shown instead of the row
 * @param lines    text over the row, nearest first
 */
public record HudModel(List<Cell> cells, int selected, @Nullable Component button, List<Line> lines) {

    public record Cell(ItemStack stack, @Nullable String count) {}

    public record Line(Component text, Tone tone, float alpha) {
        public Line(Component text, Tone tone) {
            this(text, tone, 1f);
        }
    }

    public enum Tone { PLAIN, NETWORK, GOOD, BAD, QUIET }
}
