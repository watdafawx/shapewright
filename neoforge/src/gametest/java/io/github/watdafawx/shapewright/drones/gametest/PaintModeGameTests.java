package io.github.watdafawx.shapewright.drones.gametest;

import io.github.watdafawx.shapewright.config.ServerConfig;
import io.github.watdafawx.shapewright.editor.BlockBox;
import io.github.watdafawx.shapewright.editor.Mask;
import io.github.watdafawx.shapewright.editor.server.EditorServer;
import io.github.watdafawx.shapewright.network.EditorBiomeStrokeC2SPacket;
import io.github.watdafawx.shapewright.network.EditorCopyC2SPacket;
import io.github.watdafawx.shapewright.network.EditorScatterC2SPacket;
import io.github.watdafawx.shapewright.network.PacketHandler;
import io.github.watdafawx.shapewright.utilities.BuildQueue;
import io.github.watdafawx.shapewright.utilities.UndoManager;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/**
 * The Paint brush's other two modes, server side. What is scattered is a chest with diamonds under a gold block,
 * copied with a layer of air below; strokes are kept to the meadow's corner with "inside selection".
 */
@GameTestHolder("shapewright")
@PrefixGameTestTemplate(false)
public class PaintModeGameTests {

    private static final int GROUND = 2;
    /** Where the copy is taken from, clear of the columns scattered over. */
    private static final BlockPos SOURCE = new BlockPos(0, GROUND + 2, 0);
    private static final AtomicInteger STROKES = new AtomicInteger(5000);

    private static ServerPlayer creator(GameTestHelper helper, String name) {
        ServerPlayer player = MeGameTests.player(helper, name);
        player.setGameMode(GameType.CREATIVE);
        UndoManager.clearPlayer(player.getUUID());
        EditorServer.forget(player.getUUID());
        return player;
    }

    private static void meadow(GameTestHelper helper) {
        for (int x = 0; x < 8; x++) {
            for (int z = 0; z < 8; z++) {
                helper.setBlock(new BlockPos(x, GROUND - 1, z), Blocks.DIRT);
                helper.setBlock(new BlockPos(x, GROUND, z), Blocks.GRASS_BLOCK);
                for (int y = GROUND + 1; y < 8; y++) helper.setBlock(new BlockPos(x, y, z), Blocks.AIR);
            }
        }
    }

    private static void copy(GameTestHelper helper, ServerPlayer player) {
        helper.setBlock(SOURCE, Blocks.CHEST);
        ((ChestBlockEntity) helper.getBlockEntity(SOURCE)).setItem(0, new ItemStack(Items.DIAMOND, 7));
        helper.setBlock(SOURCE.above(), Blocks.GOLD_BLOCK);
        // Air under it: the copy must still stand on the ground, not one above
        EditorServer.handleCopy(new EditorCopyC2SPacket(new BlockBox(helper.absolutePos(SOURCE.below()),
                helper.absolutePos(SOURCE.above())), 0), player);
    }

    /** Columns 1 to 7 of the meadow. */
    private static BlockBox corner(GameTestHelper helper) {
        return new BlockBox(helper.absolutePos(new BlockPos(1, 0, 1)), helper.absolutePos(new BlockPos(7, 7, 7)));
    }

    private static void scatter(GameTestHelper helper, ServerPlayer player, int spacing, Mask mask) {
        long at = helper.absolutePos(new BlockPos(4, GROUND, 4)).asLong();
        EditorServer.handleScatter(new EditorScatterC2SPacket(STROKES.incrementAndGet(), 10, spacing, true, true, true,
                corner(helper), mask, new long[]{at}, true), player);
        BuildQueue.finish(player.getUUID());
    }

    /** Where the chests stand, each checked for what must hold of every copy. */
    private static List<BlockPos> copies(GameTestHelper helper) {
        List<BlockPos> found = new ArrayList<>();
        for (int x = 1; x < 8; x++) {
            for (int z = 1; z < 8; z++) {
                for (int y = GROUND + 1; y < 8; y++) {
                    BlockPos pos = new BlockPos(x, y, z);
                    if (!helper.getBlockState(pos).is(Blocks.CHEST)) continue;
                    helper.assertTrue(y == GROUND + 1, "a copy not on the ground at " + pos);
                    helper.assertTrue(helper.getBlockState(pos.above()).is(Blocks.GOLD_BLOCK), "half a copy at " + pos);
                    helper.assertTrue(((ChestBlockEntity) helper.getBlockEntity(pos)).isEmpty(),
                            "chest contents were copied to " + pos);
                    found.add(pos);
                }
            }
        }
        return found;
    }

    private static void apart(GameTestHelper helper, List<BlockPos> copies, int spacing) {
        for (BlockPos a : copies) {
            for (BlockPos b : copies) {
                helper.assertTrue(a.equals(b) || Math.max(Math.abs(a.getX() - b.getX()), Math.abs(a.getZ() - b.getZ()))
                        > spacing, "copies closer than " + spacing + ": " + a + " and " + b);
            }
        }
    }

    private static int count(GameTestHelper helper, Block block) {
        int n = 0;
        for (int x = 1; x < 8; x++) {
            for (int z = 1; z < 8; z++) {
                for (int y = GROUND; y < 8; y++) {
                    if (helper.getBlockState(new BlockPos(x, y, z)).is(block)) n++;
                }
            }
        }
        return n;
    }

    @GameTest(template = "empty8", skyAccess = true)
    public static void scatterStandsApartWithoutContents(GameTestHelper helper) {
        ServerPlayer player = creator(helper, "scatter-apart");
        meadow(helper);
        BlockPos planks = new BlockPos(4, GROUND + 1, 4);
        helper.setBlock(planks, Blocks.OAK_PLANKS);
        helper.setBlock(new BlockPos(2, GROUND + 1, 2), Blocks.SHORT_GRASS);
        copy(helper, player);

        scatter(helper, player, 1, Mask.NONE);
        List<BlockPos> first = copies(helper);
        // 7 by 7 packed until nothing fits holds at least this many even with the planks in the way
        helper.assertTrue(first.size() >= 8 && first.size() <= 16, first.size() + " copies");
        apart(helper, first, 1);
        helper.assertBlockPresent(Blocks.OAK_PLANKS, planks);
        helper.assertBlockPresent(Blocks.GRASS_BLOCK, new BlockPos(3, GROUND, 3));

        // A second stroke over the same ground fills gaps at most: never into or onto a copy
        scatter(helper, player, 1, Mask.NONE);
        helper.assertTrue(copies(helper).size() == first.size(), "a later stroke overlapped");
        helper.assertTrue(count(helper, Blocks.GOLD_BLOCK) == first.size(), "stray gold");

        PacketHandler.handleUndo(player, 1);
        BuildQueue.finish(player.getUUID());
        helper.assertTrue(count(helper, Blocks.CHEST) + count(helper, Blocks.GOLD_BLOCK) == 0, "undo left copies");
        helper.assertBlockPresent(Blocks.SHORT_GRASS, new BlockPos(2, GROUND + 1, 2));
        helper.assertBlockPresent(Blocks.OAK_PLANKS, planks);
        PacketHandler.handleRedo(player, 1);
        BuildQueue.finish(player.getUUID());
        helper.assertTrue(copies(helper).size() == first.size(), "redo");
        // The test world is kept between runs
        PacketHandler.handleUndo(player, 1);
        BuildQueue.finish(player.getUUID());

        // Undone copies are forgotten: their places are free again
        scatter(helper, player, 1, Mask.NONE);
        helper.assertTrue(copies(helper).size() >= 8, "undone places stayed taken");
        PacketHandler.handleUndo(player, 1);
        BuildQueue.finish(player.getUUID());
        helper.succeed();
    }

    @GameTest(template = "empty8", skyAccess = true)
    public static void scatterKeepsToMaskClaimsAndLimit(GameTestHelper helper) {
        ServerPlayer player = creator(helper, "scatter-held");
        meadow(helper);
        // Nothing copied: nothing happens
        scatter(helper, player, 0, Mask.NONE);
        helper.assertTrue(count(helper, Blocks.CHEST) == 0, "scattered with nothing copied");

        copy(helper, player);
        for (int x = 5; x < 8; x++) {
            for (int z = 0; z < 8; z++) helper.setBlock(new BlockPos(x, GROUND, z), Blocks.STONE);
        }
        Mask grass = new Mask(List.of(Block.getId(Blocks.GRASS_BLOCK.defaultBlockState())), false, Mask.NO_MIN,
                Mask.NO_MAX, 0, 90, false);
        int claimed = helper.absolutePos(new BlockPos(2, 0, 0)).getX();
        Consumer<BlockEvent.EntityPlaceEvent> claim = event -> {
            if (event.getEntity() == player && event.getPos().getX() <= claimed) event.setCanceled(true);
        };
        NeoForge.EVENT_BUS.addListener(EventPriority.NORMAL, false, BlockEvent.EntityPlaceEvent.class, claim);
        try {
            scatter(helper, player, 0, grass);
        } finally {
            NeoForge.EVENT_BUS.unregister(claim);
        }
        List<BlockPos> placed = copies(helper);
        // Columns 3 and 4 are left, 7 long
        helper.assertTrue(placed.size() == 14, placed.size() + " copies, not 14");
        helper.assertTrue(placed.stream().allMatch(p -> p.getX() == 3 || p.getX() == 4), "off the mask or claimed: " + placed);
        PacketHandler.handleUndo(player, 1);
        BuildQueue.finish(player.getUUID());

        int limit = ServerConfig.INSTANCE.editorMaxBlocks;
        ServerConfig.INSTANCE.editorMaxBlocks = 5;
        try {
            scatter(helper, player, 0, Mask.NONE);
        } finally {
            ServerConfig.INSTANCE.editorMaxBlocks = limit;
        }
        helper.assertTrue(copies(helper).size() == 2, "the limit of 5 blocks let in " + copies(helper).size() + " copies");
        PacketHandler.handleUndo(player, 1);
        BuildQueue.finish(player.getUUID());
        meadow(helper);
        helper.succeed();
    }

    /** The biome of the cube of 4 a block is in, without the blur the game reads biomes through. */
    private static String biome(GameTestHelper helper, BlockPos at) {
        return helper.getLevel().getChunk(at.getX() >> 4, at.getZ() >> 4)
                .getNoiseBiome(at.getX() >> 2, at.getY() >> 2, at.getZ() >> 2)
                .unwrapKey().orElseThrow().location().toString();
    }

    @GameTest(template = "empty8", skyAccess = true)
    public static void biomeStrokeIsOneUndoStep(GameTestHelper helper) {
        ServerPlayer player = creator(helper, "biome-stroke");
        BlockPos a = helper.absolutePos(new BlockPos(3, 3, 3)), b = a.offset(12, 0, 0);
        BlockPos beside = a.offset(0, 0, 12), above = a.above(20);
        String wasA = biome(helper, a), wasB = biome(helper, b), wasBeside = biome(helper, beside), wasAbove = biome(helper, above);
        String set = wasA.equals("minecraft:desert") ? "minecraft:jungle" : "minecraft:desert";
        ResourceLocation id = ResourceLocation.parse(set);
        int stroke = STROKES.incrementAndGet();
        // Two packets of one stroke, the second going back over the first
        EditorServer.handleBiomeStroke(new EditorBiomeStrokeC2SPacket(stroke, id, 2, 8, null, new long[]{a.asLong()},
                false), player);
        EditorServer.handleBiomeStroke(new EditorBiomeStrokeC2SPacket(stroke, id, 2, 8, null,
                new long[]{b.asLong(), a.asLong()}, true), player);
        BuildQueue.finish(player.getUUID());
        helper.assertTrue(biome(helper, a).equals(set), "first dab: " + biome(helper, a));
        helper.assertTrue(biome(helper, b).equals(set), "second dab: " + biome(helper, b));
        helper.assertTrue(biome(helper, beside).equals(wasBeside), "beyond the radius");
        helper.assertTrue(biome(helper, above).equals(wasAbove), "beyond the height");

        PacketHandler.handleUndo(player, 1);
        BuildQueue.finish(player.getUUID());
        helper.assertTrue(biome(helper, a).equals(wasA) && biome(helper, b).equals(wasB),
                "one undo: " + biome(helper, a) + ", " + biome(helper, b));
        PacketHandler.handleRedo(player, 1);
        BuildQueue.finish(player.getUUID());
        helper.assertTrue(biome(helper, b).equals(set), "redo");
        PacketHandler.handleUndo(player, 1);
        BuildQueue.finish(player.getUUID());
        helper.succeed();
    }
}
