package io.github.watdafawx.shapewright.drones.construction;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * Catches the items that drop in the world while a drone breaks a block - a chest's contents, a modded machine's
 * inventory, the loot some blocks spawn themselves - so they can go into the ME network instead of lying on the ground.
 * Only items that appear during the break, right around that block, are caught. Server thread only.
 */
public final class DropCapture {

    private DropCapture() {}

    /** How far around the broken block spawned items are caught (covers the other half of a door or bed too). */
    private static final double RADIUS = 2.0;

    @Nullable private static Level level;
    @Nullable private static AABB area;
    @Nullable private static List<ItemStack> captured;

    /**
     * Runs {@code action} (a block break) and returns every item it dropped near {@code pos}. Nested calls (a break
     * that breaks another block) share the outer capture.
     */
    public static List<ItemStack> capture(Level world, BlockPos pos, Runnable action) {
        if (captured != null) { // already capturing: widen the area to this block too and let the outer call collect
            AABB more = new AABB(pos).inflate(RADIUS);
            area = area == null ? more : area.minmax(more);
            action.run();
            return List.of();
        }
        List<ItemStack> items = new ArrayList<>();
        level = world;
        area = new AABB(pos).inflate(RADIUS);
        captured = items;
        try {
            action.run();
        } finally {
            level = null;
            area = null;
            captured = null;
        }
        return items;
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onEntityJoin(EntityJoinLevelEvent event) {
        List<ItemStack> into = captured;
        if (into == null || event.loadedFromDisk() || event.getLevel() != level) return;
        if (!(event.getEntity() instanceof ItemEntity item) || area == null || !area.contains(item.position())) return;
        ItemStack stack = item.getItem();
        if (!stack.isEmpty()) into.add(stack.copy());
        event.setCanceled(true);
    }
}
