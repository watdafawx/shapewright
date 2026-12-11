package io.github.watdafawx.shapewright.living.client;

import io.github.watdafawx.shapewright.living.Kind;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.jetbrains.annotations.Nullable;

import java.util.Locale;

/** The Wright's Hammer's tools, in tool bar order. */
public enum Tool {
    WALL(Kind.WALL, Items.STONE_BRICKS, 0xFFE8B931),
    FENCE(Kind.FENCE, Items.OAK_FENCE, 0xFFE8B931),
    STAIRS(Kind.STAIRS, Items.QUARTZ_STAIRS, 0xFFE8B931),
    BRIDGE(Kind.BRIDGE, Items.SPRUCE_SLAB, 0xFFE8B931),
    OPENING(null, Items.OAK_DOOR, 0xFF4FD1E8),
    GRAB(null, Items.LEAD, 0xFF4FD1E8),
    STYLE(null, Items.BRUSH, 0xFF4FD1E8),
    REMOVE(null, Items.BARRIER, 0xFFF0524F);

    /** What a drawing tool draws; null for the tools that work on finished builds. */
    public final @Nullable Kind kind;
    private final Item icon;
    /** ARGB accent: gold draws, cyan edits, red takes down. */
    public final int color;

    Tool(@Nullable Kind kind, Item icon, int color) {
        this.kind = kind;
        this.icon = icon;
        this.color = color;
    }

    public boolean draws() {
        return kind != null;
    }

    public ItemStack icon() {
        return new ItemStack(icon);
    }

    public String nameKey() {
        return "shapewright.living.ui.tool." + name().toLowerCase(Locale.ROOT);
    }

    public Tool next(int step) {
        Tool[] all = values();
        return all[Math.floorMod(ordinal() + step, all.length)];
    }
}
