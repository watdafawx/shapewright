package io.github.watdafawx.shapewright.screen;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.List;

/**
 * The walls around the player, as {@link FloorDesignerScreen#forRoom} takes them: one entry per block seen. Looks out level in
 * every direction, from the ground to above the head, and takes the first solid block; nothing in the open.
 */
final class RoomSample {

    private static final int REACH = 40, DIRECTIONS = 48, HEIGHTS = 4;
    /** Seen blocks needed before it counts as a room: a third of the directions at one height. */
    private static final int ENOUGH = DIRECTIONS / 3;

    private RoomSample() {}

    static List<Item> around(Player player) {
        Level level = player.level();
        List<Item> seen = new ArrayList<>();
        BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();
        for (int dy = 0; dy < HEIGHTS; dy++) {
            double y = player.getY() + dy + 0.5;
            for (int i = 0; i < DIRECTIONS; i++) {
                double a = Math.PI * 2 * i / DIRECTIONS, dx = Math.cos(a), dz = Math.sin(a);
                for (double t = 0.5; t < REACH; t += 0.5) {
                    at.set(player.getX() + dx * t, y, player.getZ() + dz * t);
                    if (!level.hasChunkAt(at)) break;
                    BlockState st = level.getBlockState(at);
                    if (st.isAir() || !st.isCollisionShapeFullBlock(level, at)) continue;
                    if (st.getBlock().asItem() instanceof BlockItem item) seen.add(item);
                    break;
                }
            }
        }
        return seen.size() >= ENOUGH ? seen : List.of();
    }
}
