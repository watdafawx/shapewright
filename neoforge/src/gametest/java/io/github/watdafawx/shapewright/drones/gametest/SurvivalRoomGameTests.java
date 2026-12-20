package io.github.watdafawx.shapewright.drones.gametest;

import io.github.watdafawx.shapewright.buildmode.BuildModeEnum;
import io.github.watdafawx.shapewright.buildmode.BuildSettings;
import io.github.watdafawx.shapewright.buildmode.ModeOptions;
import io.github.watdafawx.shapewright.config.ServerConfig;
import io.github.watdafawx.shapewright.network.PacketHandler;
import io.github.watdafawx.shapewright.network.PlaceBuildModePacket;
import io.github.watdafawx.shapewright.shape.ShapeGenerator.Cell;
import io.github.watdafawx.shapewright.shape.ShapeMaterials;
import io.github.watdafawx.shapewright.shape.ShapeParams;
import io.github.watdafawx.shapewright.shape.ThemedRooms;
import io.github.watdafawx.shapewright.utilities.BuildQueue;
import io.github.watdafawx.shapewright.utilities.UndoManager;
import com.mojang.authlib.GameProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * A survival player builds a shipped themed room (the smallest one, far more blocks than the survival limit of 2,000)
 * with exactly the blocks it takes in stock, and undo gives back exactly what was paid. Real server pipeline: the packet
 * handler, the constraints, the build queue and the undo history.
 */
@GameTestHolder("shapewright")
@PrefixGameTestTemplate(false)
public class SurvivalRoomGameTests {

    /** Far from every other test. */
    private static final int X = 8000, Z = 8000, SURFACE = -61;

    /** How far from the click the area reaches along x and z: half the room (it is centered on the click) and some. */
    private static int[] reach(ThemedRooms.Room room) {
        return new int[]{room.size()[0] / 2 + 10, room.size()[2] / 2 + 10};
    }

    private static ThemedRooms.Room smallest() {
        return ThemedRooms.all().stream().min(java.util.Comparator.comparingInt(r -> r.count(false))).orElseThrow();
    }

    /** The server config a new server has, the build not animated. Returns what to put back. */
    private static String freshConfig() {
        String saved = ServerConfig.INSTANCE.toJson();
        ServerConfig.INSTANCE.copyFrom(new ServerConfig());
        ServerConfig.INSTANCE.animateBuilds = false;
        return saved;
    }

    private static void restore(String saved) {
        ServerConfig.INSTANCE.copyFrom(ServerConfig.fromJson(saved));
    }

    /** Loads the chunks of the area, clears everything above the surface and lays {@code ground} up to it. */
    private static void prepare(ServerLevel level, ThemedRooms.Room room, BlockState ground, int surface) {
        int[] size = room.size();
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int cx = (X - reach(room)[0]) >> 4; cx <= (X + reach(room)[0]) >> 4; cx++)
            for (int cz = (Z - reach(room)[1]) >> 4; cz <= (Z + reach(room)[1]) >> 4; cz++) level.setChunkForced(cx, cz, true);
        for (int x = X - reach(room)[0]; x <= X + reach(room)[0]; x++)
            for (int z = Z - reach(room)[1]; z <= Z + reach(room)[1]; z++) {
                for (int y = level.getMinBuildHeight(); y <= surface; y++) level.setBlock(pos.set(x, y, z), ground, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
                for (int y = surface + 1; y <= surface + size[1] + 8; y++) level.setBlock(pos.set(x, y, z), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
            }
    }

    private static void release(ServerLevel level, ThemedRooms.Room room) {
        int[] size = room.size();
        for (int cx = (X - reach(room)[0]) >> 4; cx <= (X + reach(room)[0]) >> 4; cx++)
            for (int cz = (Z - reach(room)[1]) >> 4; cz <= (Z + reach(room)[1]) >> 4; cz++) level.setChunkForced(cx, cz, false);
    }

    /** What each item of the room costs: one per block. */
    private static Map<Item, Integer> cost(Map<Cell, BlockState> file) {
        Map<Item, Integer> need = new LinkedHashMap<>();
        for (BlockState state : file.values()) {
            Item item = state.getBlock().asItem();
            if (item instanceof BlockItem) need.merge(item, 1, Integer::sum);
        }
        return need;
    }

    /** Items in the inventory plus those lying on the ground around the player (what an undo cannot fit in is dropped). */
    private static Map<Item, Integer> owned(ServerPlayer player, ServerLevel level) {
        Map<Item, Integer> out = new HashMap<>();
        for (int i = 0; i < player.getInventory().getContainerSize(); i++) {
            ItemStack stack = player.getInventory().getItem(i);
            if (!stack.isEmpty()) out.merge(stack.getItem(), stack.getCount(), Integer::sum);
        }
        for (ItemEntity e : level.getEntitiesOfClass(ItemEntity.class, new AABB(player.blockPosition()).inflate(6)))
            out.merge(e.getItem().getItem(), e.getItem().getCount(), Integer::sum);
        return out;
    }

    private static PlaceBuildModePacket place(BlockPos at, ShapeParams shape) {
        return new PlaceBuildModePacket(BuildModeEnum.SHAPE, at, at, null, Direction.UP, Vec3.atCenterOf(at),
                ModeOptions.ActionEnum.FULL, ModeOptions.ActionEnum.CUBE_FULL, ModeOptions.ActionEnum.SHORT_EDGE,
                ModeOptions.ActionEnum.CIRCLE_START_CORNER, BuildSettings.ReplaceMode.ONLY_AIR, false, shape, null);
    }

    /**
     * An inventory with room for every kind of block a room is made of and for any count of each (the real one has 36 slots):
     * the extra slots follow the real ones, so the mod reads and fills them like any other.
     */
    private static final class BigInventory extends Inventory {
        private final List<ItemStack> extra = new ArrayList<>();

        BigInventory(Player player) {
            super(player);
        }

        @Override
        public int getContainerSize() {
            return super.getContainerSize() + extra.size();
        }

        @Override
        public ItemStack getItem(int slot) {
            int base = super.getContainerSize();
            return slot < base ? super.getItem(slot) : extra.get(slot - base);
        }

        @Override
        public void setItem(int slot, ItemStack stack) {
            int base = super.getContainerSize();
            if (slot < base) super.setItem(slot, stack);
            else extra.set(slot - base, stack);
        }

        /** Everything fits: onto a stack of the same kind in the extra slots, or a new one. */
        @Override
        public boolean add(ItemStack stack) {
            for (ItemStack have : extra) {
                if (!ItemStack.isSameItemSameComponents(have, stack)) continue;
                have.grow(stack.getCount());
                stack.setCount(0);
                return true;
            }
            extra.add(stack.copy());
            stack.setCount(0);
            return true;
        }

        void stock(Item item, int count) {
            extra.add(new ItemStack(item, count));
        }
    }

    private static final class Survivor extends FakePlayer {
        private BigInventory big;

        Survivor(ServerLevel level, String name) {
            super(level, new GameProfile(UUID.nameUUIDFromBytes(name.getBytes()), name));
            big = new BigInventory(this);
        }

        @Override
        public Inventory getInventory() {
            return big != null ? big : super.getInventory();
        }
    }

    private static Survivor survivor(GameTestHelper helper, String name, BlockPos at) {
        Survivor player = new Survivor(helper.getLevel(), name);
        player.setGameMode(GameType.SURVIVAL);
        UndoManager.clearPlayer(player.getUUID());
        player.setPos(at.getX() + 0.5, at.getY(), at.getZ() + 0.5);
        return player;
    }

    /** Puts {@code count} of each item in the inventory, in one stack each (bigger than 64: the inventory above allows that). */
    private static void stock(Survivor player, Map<Item, Integer> need) {
        need.forEach((item, count) -> player.big.stock(item, count));
    }

    /** The lowest cell of the file on each axis: the room's lowest corner is where it stands. */
    private static Cell lowest(Map<Cell, BlockState> file) {
        int x = Integer.MAX_VALUE, y = x, z = x;
        for (Cell c : file.keySet()) {
            x = Math.min(x, c.x());
            y = Math.min(y, c.y());
            z = Math.min(z, c.z());
        }
        return new Cell(x, y, z);
    }

    /** Where a cell of the file stands when the room's lowest corner is at {@code corner}. */
    private static BlockPos at(BlockPos corner, Cell low, Cell c) {
        return corner.offset(c.x() - low.x(), c.y() - low.y(), c.z() - low.z());
    }

    /**
     * The lowest x, y and z of what stands from {@code fromY} up, apart from the natural {@code ground} block (found from the
     * world, not from the code that places the room).
     */
    private static BlockPos lowest(ServerLevel level, ThemedRooms.Room room, int fromY, Block ground) {
        int[] size = room.size();
        int[] low = {Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE};
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int x = X - reach(room)[0]; x <= X + reach(room)[0]; x++)
            for (int z = Z - reach(room)[1]; z <= Z + reach(room)[1]; z++)
                for (int y = fromY; y <= fromY + size[1] + 8; y++) {
                    BlockState now = level.getBlockState(pos.set(x, y, z));
                    if (now.isAir() || now.is(ground)) continue;
                    low[0] = Math.min(low[0], x);
                    low[1] = Math.min(low[1], y);
                    low[2] = Math.min(low[2], z);
                }
        return low[0] == Integer.MAX_VALUE ? null : new BlockPos(low[0], low[1], low[2]);
    }

    private static int standing(ServerLevel level, Map<Cell, BlockState> file, BlockPos corner) {
        Cell low = lowest(file);
        int n = 0;
        for (Cell c : file.keySet()) if (!level.getBlockState(at(corner, low, c)).isAir()) n++;
        return n;
    }

    /** A few of the blocks still standing, as they stand and as the file has them. */
    private static List<String> leftovers(ServerLevel level, Map<Cell, BlockState> file, BlockPos corner) {
        Cell low = lowest(file);
        List<String> out = new ArrayList<>();
        for (var e : file.entrySet()) {
            BlockPos pos = at(corner, low, e.getKey());
            BlockState now = level.getBlockState(pos);
            if (!now.isAir() && out.size() < 8) out.add(now + " (file: " + e.getValue() + ")");
        }
        return out;
    }

    private static List<String> worldProblems(ServerLevel level, Map<Cell, BlockState> file, BlockPos corner) {
        Cell low = lowest(file);
        int wrong = 0;
        List<String> out = new ArrayList<>();
        for (var e : file.entrySet()) {
            BlockPos pos = at(corner, low, e.getKey());
            if (!level.getBlockState(pos).is(e.getValue().getBlock())) {
                if (wrong++ < 5) out.add(level.getBlockState(pos) + " at " + pos.toShortString() + " instead of " + e.getValue());
            }
        }
        if (wrong > 0) out.add(0, wrong + " of " + file.size() + " blocks are not as in the file");
        return out;
    }

    /** The whole way, on flat ground and without digging. */
    @GameTest(template = "empty8", timeoutTicks = 4000)
    public static void survivalPlayerBuildsAShippedRoom(GameTestHelper helper) {
        ThemedRooms.Room room = smallest();
        String saved = freshConfig();
        ServerLevel level = helper.getLevel();
        try {
            helper.assertTrue(room.count(false) > ServerConfig.INSTANCE.survivalMaxBlocksPlaced,
                    "the room has only " + room.count(false) + " blocks, not more than the survival limit");
            BlockPos at = new BlockPos(X, SURFACE + 1, Z);
            prepare(level, room, Blocks.STONE.defaultBlockState(), SURFACE);
            ShapeParams shape = room.design(false, false, BuildSettings.ReplaceMode.ONLY_AIR);
            Map<Cell, BlockState> file = ShapeMaterials.of(shape);
            Map<Item, Integer> need = cost(file);
            Survivor player = survivor(helper, "survival-room", at);
            stock(player, need);
            helper.assertTrue(owned(player, level).equals(need), "the stock is not what the room costs");

            PacketHandler.handlePlaceBuildMode(place(at, shape), player);
            BuildQueue.finish(player.getUUID());

            BlockPos corner = lowest(level, room, SURFACE + 1, Blocks.STONE);
            helper.assertTrue(corner != null, "no room stands near the click");
            List<String> problems = worldProblems(level, file, corner);
            helper.assertTrue(problems.isEmpty(), "the room is incomplete: " + problems);
            // Paid for every block, and nothing else was taken
            Map<Item, Integer> left = owned(player, level);
            left.values().removeIf(n -> n == 0);
            helper.assertTrue(left.isEmpty(), "blocks left over after paying for the whole room: " + left);

            PacketHandler.handleUndo(player, 1);
            BuildQueue.finish(player.getUUID());
            helper.assertTrue(standing(level, file, corner) == 0, standing(level, file, corner) + " blocks of the room are still there after undo: " + leftovers(level, file, corner));
            Map<Item, Integer> back = owned(player, level);
            helper.assertTrue(back.equals(need), "undo gave back " + back + " but " + need + " was paid");
            helper.succeed();
        } finally {
            restore(saved);
            release(level, room);
        }
    }

    /** Ground that is thick enough for the cellar of any room; natural ground the room may dig. */
    private static final int HILL = -40;

    private static int groundLeft(ServerLevel level, ThemedRooms.Room room) {
        int[] size = room.size();
        int n = 0;
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int x = X - reach(room)[0]; x <= X + reach(room)[0]; x++)
            for (int z = Z - reach(room)[1]; z <= Z + reach(room)[1]; z++)
                for (int y = HILL - room.floor() - 2; y <= HILL; y++) if (level.getBlockState(pos.set(x, y, z)).is(Blocks.CLAY)) n++;
        return n;
    }

    /**
     * Set into the ground: the floor and cellar stand where there was natural ground, which the build digs out. A survival
     * player may do that although nobody placed the ground, and every block is still paid.
     */
    @GameTest(template = "empty8", timeoutTicks = 4000)
    public static void survivalPlayerSinksAShippedRoomIntoTheGround(GameTestHelper helper) {
        ThemedRooms.Room room = smallest();
        String saved = freshConfig();
        ServerLevel level = helper.getLevel();
        try {
            helper.assertTrue(ServerConfig.INSTANCE.survivalOnlyPlacedBlocks && ServerConfig.INSTANCE.survivalAllowBreaking, "not the default rules");
            BlockPos at = new BlockPos(X, HILL + 1, Z);
            prepare(level, room, Blocks.CLAY.defaultBlockState(), HILL);
            int before = groundLeft(level, room);
            ShapeParams shape = room.design(false, true, BuildSettings.ReplaceMode.ONLY_AIR);
            Map<Cell, BlockState> file = ShapeMaterials.of(shape);
            Map<Item, Integer> need = cost(file);
            Survivor player = survivor(helper, "survival-room-sunk", at);
            stock(player, need);

            PacketHandler.handlePlaceBuildMode(place(at, shape), player);
            BuildQueue.finish(player.getUUID());

            BlockPos low = lowest(level, room, HILL - room.floor() - 4, Blocks.CLAY);
            helper.assertTrue(low != null, "no room stands near the click");
            BlockPos corner = low;
            helper.assertTrue(corner.getY() + room.floor() == HILL, "the floor is at " + (corner.getY() + room.floor()) + ", the ground's top layer at " + HILL);
            List<String> problems = worldProblems(level, file, corner);
            helper.assertTrue(problems.isEmpty(), "the room set into the ground is incomplete: " + problems);
            helper.assertTrue(groundLeft(level, room) < before, "no ground was dug");
            Map<Item, Integer> left = owned(player, level);
            left.keySet().retainAll(need.keySet());
            left.values().removeIf(n -> n == 0);
            helper.assertTrue(left.isEmpty(), "blocks left over after paying for the whole room: " + left);

            PacketHandler.handleUndo(player, 1);
            BuildQueue.finish(player.getUUID());
            helper.assertTrue(standing(level, file, corner) == 0, standing(level, file, corner) + " blocks of the room are still there after undo: " + leftovers(level, file, corner));
            Map<Item, Integer> back = owned(player, level);
            back.keySet().retainAll(need.keySet());
            helper.assertTrue(back.equals(need), "undo gave back " + back + " but " + need + " was paid");
            helper.succeed();
        } finally {
            restore(saved);
            release(level, room);
        }
    }

    /** With breaking off nothing may be dug: the ground stays whole, and what is not in it is built. */
    @GameTest(template = "empty8", timeoutTicks = 4000)
    public static void survivalPlayerCannotDigWhenBreakingIsOff(GameTestHelper helper) {
        ThemedRooms.Room room = smallest();
        String saved = freshConfig();
        ServerLevel level = helper.getLevel();
        try {
            ServerConfig.INSTANCE.survivalAllowBreaking = false;
            BlockPos at = new BlockPos(X, HILL + 1, Z);
            prepare(level, room, Blocks.CLAY.defaultBlockState(), HILL);
            int before = groundLeft(level, room);
            ShapeParams shape = room.design(false, true, BuildSettings.ReplaceMode.ONLY_AIR);
            Map<Item, Integer> need = cost(ShapeMaterials.of(shape));
            Survivor player = survivor(helper, "survival-room-no-dig", at);
            stock(player, need);

            PacketHandler.handlePlaceBuildMode(place(at, shape), player);
            BuildQueue.finish(player.getUUID());

            helper.assertTrue(groundLeft(level, room) == before, "ground was dug although breaking is off: " + (before - groundLeft(level, room)));
            helper.succeed();
        } finally {
            restore(saved);
            release(level, room);
        }
    }
}
