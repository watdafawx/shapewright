package io.github.watdafawx.shapewright.drones.gametest;

import io.github.watdafawx.shapewright.editor.*;
import io.github.watdafawx.shapewright.editor.server.EditorServer;
import io.github.watdafawx.shapewright.network.*;
import io.github.watdafawx.shapewright.utilities.BuildQueue;
import io.github.watdafawx.shapewright.utilities.QuietBlocks;
import io.github.watdafawx.shapewright.utilities.UndoManager;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.state.properties.*;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@GameTestHolder("shapewright")
@PrefixGameTestTemplate(false)
public class EditorOpsGameTests {
    private static final BlockPos LOW = new BlockPos(1, 2, 1), HIGH = new BlockPos(5, 6, 5), CENTER = new BlockPos(3, 4, 3);

    private static ServerPlayer player(GameTestHelper h, String name) {
        ServerPlayer p = MeGameTests.player(h, name);
        p.setGameMode(GameType.CREATIVE);
        UndoManager.clearPlayer(p.getUUID());
        for (BlockPos at : BlockPos.betweenClosed(new BlockPos(0, 1, 0), new BlockPos(7, 7, 7))) put(h, at, Blocks.AIR.defaultBlockState());
        return p;
    }

    private static void put(GameTestHelper h, BlockPos at, BlockState state) {
        QuietBlocks.put(h.getLevel(), h.absolutePos(at), state, null);
    }

    private static BlockBox box(GameTestHelper h, BlockPos a, BlockPos b) {
        return new BlockBox(h.absolutePos(a), h.absolutePos(b));
    }

    private static EditRequest op(GameTestHelper h, EditOp op) {
        return EditRequest.operation(box(h, LOW, HIGH), op, Blocks.GOLD_BLOCK.defaultBlockState());
    }

    private static void edit(ServerPlayer p, EditRequest r) {
        EditorServer.handleEdit(r, p);
        BuildQueue.finish(p.getUUID());
    }

    private static Map<BlockPos, BlockState> snapshot(GameTestHelper h) {
        Map<BlockPos, BlockState> out = new LinkedHashMap<>();
        for (BlockPos at : BlockPos.betweenClosed(new BlockPos(0, 1, 0), new BlockPos(7, 7, 7))) {
            out.put(at.immutable(), h.getBlockState(at));
        }
        return out;
    }

    private static void undone(GameTestHelper h, ServerPlayer p, Map<BlockPos, BlockState> before) {
        var after = snapshot(h);
        PacketHandler.handleUndo(p, 1); BuildQueue.finish(p.getUUID());
        h.assertTrue(snapshot(h).equals(before), "one undo must restore every state");
        PacketHandler.handleRedo(p, 1); BuildQueue.finish(p.getUUID());
        h.assertTrue(snapshot(h).equals(after), "redo must restore every result");
    }

    @GameTest(template = "empty8")
    public static void editorOpsPaletteAndFamily(GameTestHelper h) {
        ServerPlayer p = player(h, "ops-palette");
        BlockState stair = Blocks.OAK_STAIRS.defaultBlockState().setValue(StairBlock.FACING, Direction.EAST)
                .setValue(StairBlock.HALF, Half.TOP).setValue(StairBlock.WATERLOGGED, true);
        put(h, LOW, stair);
        put(h, LOW.east(), Blocks.OAK_PLANKS.defaultBlockState());
        put(h, LOW.south(), Blocks.SPRUCE_PLANKS.defaultBlockState());
        put(h, LOW.above(), Blocks.STRIPPED_OAK_LOG.defaultBlockState().setValue(RotatedPillarBlock.AXIS, Direction.Axis.X));
        put(h, CENTER, Blocks.OAK_DOOR.defaultBlockState().setValue(DoorBlock.OPEN, true));
        put(h, CENTER.above(), Blocks.OAK_DOOR.defaultBlockState().setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER).setValue(DoorBlock.OPEN, true));
        var before = snapshot(h);
        edit(p, EditRequest.family(box(h, LOW, HIGH), Blocks.OAK_PLANKS, Blocks.SPRUCE_PLANKS));
        h.assertTrue(h.getBlockState(LOW) == Blocks.SPRUCE_STAIRS.withPropertiesOf(stair), "family lost stair state");
        h.assertBlockPresent(Blocks.SPRUCE_PLANKS, LOW.east());
        h.assertTrue(h.getBlockState(LOW.above()).is(Blocks.STRIPPED_SPRUCE_LOG)
                && h.getBlockState(LOW.above()).getValue(RotatedPillarBlock.AXIS) == Direction.Axis.X, "log axis lost");
        h.assertTrue(h.getBlockState(CENTER).is(Blocks.SPRUCE_DOOR) && h.getBlockState(CENTER).getValue(DoorBlock.OPEN), "door state lost");
        undone(h, p, before);
        PacketHandler.handleUndo(p, 1); BuildQueue.finish(p.getUUID());
        var palette = new Palette(List.of(pair(Blocks.OAK_PLANKS, Blocks.SPRUCE_PLANKS), pair(Blocks.SPRUCE_PLANKS, Blocks.OAK_PLANKS)));
        BlockPos mid = h.absolutePos(new BlockPos(3, 0, 3));
        // The selection contains both sides: every plank must still be swapped only once.
        EditorServer.handleSymmetry(new EditorSymmetryC2SPacket(new Symmetry(Symmetry.Mode.HALF_TURN,
                2 * mid.getX() + 1, 2 * mid.getZ() + 1)), p);
        edit(p, EditRequest.palette(box(h, LOW, HIGH), palette));
        h.assertBlockPresent(Blocks.SPRUCE_PLANKS, LOW.east());
        h.assertBlockPresent(Blocks.OAK_PLANKS, LOW.south());
        undone(h, p, before);
        EditorServer.handleSymmetry(new EditorSymmetryC2SPacket(Symmetry.NONE), p);
        h.succeed();
    }

    private static Palette.Pair pair(Block from, Block to) {
        return new Palette.Pair(BuiltInRegistries.BLOCK.getKey(from), BuiltInRegistries.BLOCK.getKey(to));
    }

    @GameTest(template = "empty8")
    public static void editorOpsHollowAndHoles(GameTestHelper h) {
        ServerPlayer p = player(h, "ops-interior");
        for (BlockPos at : BlockPos.betweenClosed(LOW, HIGH)) put(h, at, Blocks.STONE.defaultBlockState());
        var before = snapshot(h);
        edit(p, op(h, EditOp.HOLLOW));
        int air = 0;
        for (BlockPos at : BlockPos.betweenClosed(LOW, HIGH)) if (h.getBlockState(at).isAir()) air++;
        h.assertTrue(air == 27, "5-cube must keep 98-block skin, got " + air + " air");
        undone(h, p, before);
        before = snapshot(h);
        // Air-only mask must not turn the walls into openings during the flood.
        Mask mask = new Mask(List.of(Block.getId(Blocks.AIR.defaultBlockState())), false, Mask.NO_MIN, Mask.NO_MAX, 0, 90, false);
        edit(p, op(h, EditOp.HOLES).withMask(mask));
        h.assertBlockPresent(Blocks.GOLD_BLOCK, CENTER);
        h.assertBlockPresent(Blocks.STONE, LOW);
        undone(h, p, before);
        PacketHandler.handleUndo(p, 1); BuildQueue.finish(p.getUUID());
        put(h, new BlockPos(1, 4, 3), Blocks.AIR.defaultBlockState());
        edit(p, op(h, EditOp.HOLES));
        h.assertBlockPresent(Blocks.AIR, CENTER);
        h.succeed();
    }

    @GameTest(template = "empty8")
    public static void editorOpsFluidsShapeMaskAndSymmetry(GameTestHelper h) {
        ServerPlayer p = player(h, "ops-fluids");
        put(h, LOW, Blocks.OAK_SLAB.defaultBlockState());
        put(h, LOW.above(), Blocks.STONE.defaultBlockState());
        var before = snapshot(h);
        // A disconnected shaped selection, mirrored about the middle of the plot.
        Voxels v = new Voxels();
        BlockPos a = h.absolutePos(LOW), b = h.absolutePos(LOW.south(2));
        v.add(a.getX(), a.getY(), a.getZ()); v.add(b.getX(), b.getY(), b.getZ());
        long[] cubes = v.cubeKeys(); long[][] words = new long[cubes.length][];
        for (int i = 0; i < cubes.length; i++) words[i] = v.cubeWords(cubes[i]);
        EditorServer.handleSelection(new EditorSelectionC2SPacket(7701, 0, 1, cubes, words), p);
        BlockPos mid = h.absolutePos(new BlockPos(4, 0, 4)), prev = h.absolutePos(new BlockPos(3, 0, 3));
        Symmetry symmetry = new Symmetry(Symmetry.Mode.HALF_TURN, mid.getX() + prev.getX() + 1, mid.getZ() + prev.getZ() + 1);
        EditorServer.handleSymmetry(new EditorSymmetryC2SPacket(symmetry), p);
        edit(p, op(h, EditOp.WATER).withSelection(7701));
        h.assertTrue(h.getBlockState(LOW).getValue(BlockStateProperties.WATERLOGGED), "slab not waterlogged");
        h.assertBlockPresent(Blocks.WATER, LOW.south(2));
        h.assertBlockPresent(Blocks.AIR, LOW.south());
        h.assertBlockPresent(Blocks.AIR, LOW.east());
        h.assertTrue(h.getLevel().getBlockState(symmetry.images().getFirst().at(a)).is(Blocks.WATER), "symmetry missing");
        undone(h, p, before);
        EditorServer.handleSymmetry(new EditorSymmetryC2SPacket(Symmetry.NONE), p);
        PacketHandler.handleUndo(p, 1); BuildQueue.finish(p.getUUID());
        edit(p, op(h, EditOp.LAVA).withMask(new Mask(List.of(), false, a.getY(), a.getY(), 0, 90, false)));
        h.assertBlockPresent(Blocks.LAVA, LOW.east());
        h.assertBlockPresent(Blocks.OAK_SLAB, LOW);
        h.assertBlockPresent(Blocks.AIR, LOW.east().above());
        undone(h, p, before);
        h.succeed();
    }

    @GameTest(template = "empty8")
    public static void editorOpsGravityAndSnow(GameTestHelper h) {
        ServerPlayer p = player(h, "ops-gravity");
        put(h, new BlockPos(2, 5, 2), Blocks.SAND.defaultBlockState());
        put(h, new BlockPos(2, 6, 2), Blocks.GRAVEL.defaultBlockState());
        var before = snapshot(h);
        edit(p, op(h, EditOp.GRAVITY));
        h.assertBlockPresent(Blocks.SAND, new BlockPos(2, 2, 2));
        h.assertBlockPresent(Blocks.GRAVEL, new BlockPos(2, 3, 2));
        h.assertBlockPresent(Blocks.AIR, new BlockPos(2, 1, 2));
        undone(h, p, before);
        PacketHandler.handleUndo(p, 1); BuildQueue.finish(p.getUUID());
        edit(p, op(h, EditOp.GRAVITY).withMask(new Mask(List.of(), false,
                h.absolutePos(new BlockPos(2, 3, 2)).getY(), Mask.NO_MAX, 0, 90, false)));
        h.assertBlockPresent(Blocks.SAND, new BlockPos(2, 3, 2));
        h.assertBlockPresent(Blocks.GRAVEL, new BlockPos(2, 4, 2));
        h.assertBlockPresent(Blocks.AIR, new BlockPos(2, 2, 2));
        undone(h, p, before);
        for (BlockPos at : BlockPos.betweenClosed(LOW, HIGH)) put(h, at, Blocks.AIR.defaultBlockState());
        put(h, LOW, Blocks.STONE.defaultBlockState());
        before = snapshot(h);
        edit(p, op(h, EditOp.SNOW));
        h.assertBlockPresent(Blocks.SNOW, LOW.above());
        h.assertBlockPresent(Blocks.AIR, LOW.above(2));
        undone(h, p, before);
        h.succeed();
    }

    @GameTest(template = "empty8")
    public static void editorOpsWaterKeepsChestAndRejectsDoubleSlab(GameTestHelper h) {
        ServerPlayer p = player(h, "ops-water-container");
        put(h, LOW, Blocks.CHEST.defaultBlockState());
        ((ChestBlockEntity) h.getBlockEntity(LOW)).setItem(2, new ItemStack(Items.DIAMOND, 7));
        put(h, LOW.east(), Blocks.OAK_SLAB.defaultBlockState().setValue(SlabBlock.TYPE, SlabType.DOUBLE));
        edit(p, op(h, EditOp.WATER));
        h.assertTrue(h.getBlockState(LOW).getValue(BlockStateProperties.WATERLOGGED), "chest not waterlogged");
        h.assertTrue(((ChestBlockEntity) h.getBlockEntity(LOW)).getItem(2).getCount() == 7, "waterlogging lost inventory");
        h.assertTrue(!h.getBlockState(LOW.east()).getValue(BlockStateProperties.WATERLOGGED), "double slab accepted water");
        PacketHandler.handleUndo(p, 1); BuildQueue.finish(p.getUUID());
        h.assertTrue(((ChestBlockEntity) h.getBlockEntity(LOW)).getItem(2).getCount() == 7, "undo lost inventory");
        PacketHandler.handleRedo(p, 1); BuildQueue.finish(p.getUUID());
        h.assertTrue(((ChestBlockEntity) h.getBlockEntity(LOW)).getItem(2).getCount() == 7, "redo lost inventory");
        h.succeed();
    }

    @GameTest(template = "empty8")
    public static void editorOpsFamilyKeepsPairedSelectionAndMirrorsDoors(GameTestHelper h) {
        ServerPlayer p = player(h, "ops-paired-family");
        BlockPos mid = h.absolutePos(new BlockPos(4, 0, 4)), prev = h.absolutePos(new BlockPos(3, 0, 3));
        Symmetry symmetry = new Symmetry(Symmetry.Mode.HALF_TURN, mid.getX() + prev.getX() + 1, mid.getZ() + prev.getZ() + 1);
        var image = symmetry.images().getFirst();
        BlockState lower = Blocks.OAK_DOOR.defaultBlockState().setValue(DoorBlock.OPEN, true);
        BlockState upper = lower.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER);
        put(h, LOW, lower); put(h, LOW.above(), upper);
        QuietBlocks.put(h.getLevel(), image.at(h.absolutePos(LOW)), lower, null);
        QuietBlocks.put(h.getLevel(), image.at(h.absolutePos(LOW.above())), upper, null);
        var before = snapshot(h);
        edit(p, EditRequest.family(box(h, LOW, LOW), Blocks.OAK_PLANKS, Blocks.SPRUCE_PLANKS));
        h.assertTrue(snapshot(h).equals(before), "family changed a door cut by the selection");
        EditorServer.handleSymmetry(new EditorSymmetryC2SPacket(symmetry), p);
        edit(p, EditRequest.family(box(h, LOW, LOW.above()), Blocks.OAK_PLANKS, Blocks.SPRUCE_PLANKS));
        h.assertBlockPresent(Blocks.SPRUCE_DOOR, LOW);
        h.assertBlockPresent(Blocks.SPRUCE_DOOR, LOW.above());
        h.assertTrue(h.getLevel().getBlockState(image.at(h.absolutePos(LOW))).is(Blocks.SPRUCE_DOOR), "mirrored lower door missing");
        h.assertTrue(h.getLevel().getBlockState(image.at(h.absolutePos(LOW.above()))).is(Blocks.SPRUCE_DOOR), "mirrored upper door missing");
        undone(h, p, before);
        EditorServer.handleSymmetry(new EditorSymmetryC2SPacket(Symmetry.NONE), p);
        h.succeed();
    }
}
