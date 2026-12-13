package io.github.watdafawx.shapewright.drones.gametest;

import io.github.watdafawx.shapewright.drones.BlueprintParser;
import io.github.watdafawx.shapewright.drones.BlueprintParser.Blueprint;
import io.github.watdafawx.shapewright.drones.schematic.SchematicFormat;
import io.github.watdafawx.shapewright.drones.schematic.SparseCells;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.ByteArrayTag;
import io.github.watdafawx.shapewright.shape.ShapeMaterials;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import net.minecraft.core.Vec3i;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Random;

/** Dev-only: every schematic format reads into the same blueprint, and the sparse storage matches a dense scan. */
@GameTestHolder("shapewright")
@PrefixGameTestTemplate(false)
public class SchematicFormatGameTests {

    private static byte[] gzip(CompoundTag root) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        NbtIo.writeCompressed(root, out);
        return out.toByteArray();
    }

    private static byte[] varints(int... values) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (int v : values) {
            while ((v & ~0x7F) != 0) { out.write((v & 0x7F) | 0x80); v >>>= 7; }
            out.write(v);
        }
        return out.toByteArray();
    }

    private static final BlockState STAIRS = Blocks.OAK_STAIRS.defaultBlockState()
        .setValue(StairBlock.FACING, Direction.EAST).setValue(StairBlock.HALF, Half.TOP);

    /** 3 x 2 x 2: stone in the corner, top stairs above it, the rest air. */
    private static CompoundTag spongeBody(int version) {
        CompoundTag palette = new CompoundTag();
        palette.putInt("minecraft:air", 0);
        palette.putInt("minecraft:oak_stairs[facing=east,half=top,shape=straight,waterlogged=false]", 1);
        palette.putInt("minecraft:stone", 2);
        palette.putInt("othermod:widget[power=3]", 3); // a block this game doesn't have
        // order: x, then z, then y. (0,0,0)=stone, (2,0,1)=unknown, (0,1,0)=stairs.
        int[] cells = new int[3 * 2 * 2];
        cells[0] = 2;
        cells[(0 * 2 + 1) * 3 + 2] = 3;
        cells[(1 * 2 + 0) * 3 + 0] = 1;
        CompoundTag body = new CompoundTag();
        body.putInt("Version", version);
        body.putInt("DataVersion", 3955);
        body.putShort("Width", (short) 3);
        body.putShort("Height", (short) 2);
        body.putShort("Length", (short) 2);
        if (version >= 3) {
            CompoundTag blocks = new CompoundTag();
            blocks.put("Palette", palette);
            blocks.put("Data", new ByteArrayTag(varints(cells)));
            body.put("Blocks", blocks);
        } else {
            body.put("Palette", palette);
            body.putInt("PaletteMax", 4);
            body.put("BlockData", new ByteArrayTag(varints(cells)));
        }
        return body;
    }

    private static void checkSponge(GameTestHelper helper, Blueprint bp) {
        helper.assertTrue(bp.format() == SchematicFormat.SPONGE, "format " + bp.format());
        helper.assertTrue(bp.sizeX() == 3 && bp.sizeY() == 2 && bp.sizeZ() == 2, "size " + bp.dimensions());
        helper.assertTrue(bp.blockCount() == 2, "blocks " + bp.blockCount());
        helper.assertTrue(Blocks.STONE.defaultBlockState().equals(bp.stateAt(bp.cellOf(0, 0, 0))), "stone at 0,0,0: " + bp.stateAt(bp.cellOf(0, 0, 0)));
        helper.assertTrue(STAIRS.equals(bp.stateAt(bp.cellOf(0, 1, 0))), "stairs at 0,1,0: " + bp.stateAt(bp.cellOf(0, 1, 0)));
        helper.assertTrue(bp.stateAt(bp.cellOf(2, 0, 1)) == null, "unknown block should be air");
        helper.assertTrue(bp.unknownCount() == 1 && bp.unknownBlocks().contains("othermod:widget"), "unknown " + bp.unknownBlocks() + " x" + bp.unknownCount());
    }

    @GameTest(template = "empty8")
    public static void spongeV2(GameTestHelper helper) throws IOException {
        checkSponge(helper, BlueprintParser.parse(gzip(spongeBody(2))));
        helper.succeed();
    }

    @GameTest(template = "empty8")
    public static void spongeV3(GameTestHelper helper) throws IOException {
        CompoundTag root = new CompoundTag();
        root.put("Schematic", spongeBody(3));
        checkSponge(helper, BlueprintParser.parse(gzip(root)));
        helper.succeed();
    }

    /** A block this game doesn't have can be replaced; the stand-in keeps the properties it shares. */
    @GameTest(template = "empty8")
    public static void unknownBlockReplaced(GameTestHelper helper) throws IOException {
        byte[] data = gzip(spongeBody(2));
        Blueprint plain = BlueprintParser.parse(data);
        helper.assertTrue(plain.missing().equals(java.util.Map.of("othermod:widget", 1)), "missing " + plain.missing());
        Blueprint bp = BlueprintParser.parse(data, java.util.Map.of("othermod:widget", Blocks.GOLD_BLOCK));
        helper.assertTrue(bp.blockCount() == 3 && bp.unknownCount() == 0 && bp.unknownBlocks().isEmpty(),
            "replaced: " + bp.blockCount() + " blocks, " + bp.unknownCount() + " left out " + bp.unknownBlocks());
        helper.assertTrue(bp.missing().equals(plain.missing()), "still listed so it can be changed: " + bp.missing());
        helper.assertTrue(bp.stateAt(bp.cellOf(2, 0, 1)).is(Blocks.GOLD_BLOCK), "stand-in " + bp.stateAt(bp.cellOf(2, 0, 1)));
        helper.assertTrue(plain.leftOut() != null && plain.leftOut().nextBlock(0) == plain.cellOf(2, 0, 1) && bp.leftOut() == null,
            "where the missing block is, until it is replaced");

        CompoundTag state = new CompoundTag();
        state.putString("Name", "othermod:stairs");
        CompoundTag properties = new CompoundTag();
        properties.putString("facing", "west");
        properties.putString("half", "top");
        properties.putString("glow", "yes");
        state.put("Properties", properties);
        CompoundTag entry = new CompoundTag();
        entry.put("pos", ints(0, 0, 0));
        entry.putInt("state", 0);
        ListTag palette = new ListTag(), blocks = new ListTag();
        palette.add(state);
        blocks.add(entry);
        CompoundTag root = new CompoundTag();
        root.put("size", ints(1, 1, 1));
        root.put("palette", palette);
        root.put("blocks", blocks);
        BlockState stairs = BlueprintParser.parse(gzip(root), java.util.Map.of("othermod:stairs", Blocks.OAK_STAIRS)).stateAt(0);
        helper.assertTrue(stairs.is(Blocks.OAK_STAIRS) && stairs.getValue(StairBlock.FACING) == Direction.WEST
            && stairs.getValue(StairBlock.HALF) == net.minecraft.world.level.block.state.properties.Half.TOP, "stairs " + stairs);

        helper.assertTrue(ShapeMaterials.wallForm("minecraft:pale_oak_wall_sign", Blocks.OAK_SIGN) == Blocks.OAK_WALL_SIGN, "wall sign");
        helper.assertTrue(ShapeMaterials.wallForm("othermod:wall_torch", Blocks.TORCH) == Blocks.WALL_TORCH, "wall torch");
        helper.assertTrue(ShapeMaterials.wallForm("minecraft:pale_oak_sign", Blocks.OAK_SIGN) == Blocks.OAK_SIGN, "standing sign");
        helper.succeed();
    }

    private static ListTag ints(int... values) {
        ListTag list = new ListTag();
        for (int v : values) list.add(net.minecraft.nbt.IntTag.valueOf(v));
        return list;
    }

    @GameTest(template = "empty8")
    public static void structureNbt(GameTestHelper helper) throws IOException {
        helper.setBlock(new BlockPos(1, 1, 1), Blocks.GOLD_BLOCK);
        helper.setBlock(new BlockPos(3, 2, 1), STAIRS);
        helper.setBlock(new BlockPos(2, 1, 4), Blocks.GLASS);
        StructureTemplate template = new StructureTemplate();
        template.fillFromWorld(helper.getLevel(), helper.absolutePos(new BlockPos(1, 1, 1)), new Vec3i(3, 2, 4), false, null);
        byte[] data = gzip(template.save(new CompoundTag()));
        Blueprint bp = BlueprintParser.parse(data);
        helper.assertTrue(bp.format() == SchematicFormat.STRUCTURE, "format " + bp.format());
        helper.assertTrue(bp.blockCount() == 3, "blocks " + bp.blockCount());
        helper.assertTrue(Blocks.GOLD_BLOCK.defaultBlockState().equals(bp.stateAt(bp.cellOf(0, 0, 0))), "gold");
        helper.assertTrue(STAIRS.equals(bp.stateAt(bp.cellOf(2, 1, 0))), "stairs " + bp.stateAt(bp.cellOf(2, 1, 0)));
        helper.assertTrue(Blocks.GLASS.defaultBlockState().equals(bp.stateAt(bp.cellOf(1, 0, 3))), "glass");
        helper.succeed();
    }

    /** Pre-1.13 numeric ids go through vanilla's flattening table and then the newer data fixers. */
    @GameTest(template = "empty8")
    public static void mceditSchematic(GameTestHelper helper) throws IOException {
        int w = 4, h = 1, l = 1;
        byte[] ids = {1, 35, 31, 53};
        byte[] meta = {0, 14, 1, 1}; // stone, red wool, tall grass (now short_grass), oak stairs facing west
        CompoundTag root = new CompoundTag();
        root.putShort("Width", (short) w);
        root.putShort("Height", (short) h);
        root.putShort("Length", (short) l);
        root.putString("Materials", "Alpha");
        root.putByteArray("Blocks", ids);
        root.putByteArray("Data", meta);
        Blueprint bp = BlueprintParser.parse(gzip(root));
        helper.assertTrue(bp.format() == SchematicFormat.MCEDIT, "format " + bp.format());
        helper.assertTrue(bp.blockCount() == 4, "blocks " + bp.blockCount() + " unknown " + bp.unknownBlocks());
        helper.assertTrue(bp.stateAt(bp.cellOf(0, 0, 0)).is(Blocks.STONE), "stone " + bp.stateAt(0));
        helper.assertTrue(bp.stateAt(bp.cellOf(1, 0, 0)).is(Blocks.RED_WOOL), "red wool " + bp.stateAt(1));
        helper.assertTrue(bp.stateAt(bp.cellOf(2, 0, 0)).is(Blocks.SHORT_GRASS), "short grass " + bp.stateAt(2));
        BlockState stairs = bp.stateAt(bp.cellOf(3, 0, 0));
        helper.assertTrue(stairs.is(Blocks.OAK_STAIRS) && stairs.getValue(StairBlock.FACING) == Direction.WEST, "stairs " + stairs);
        helper.succeed();
    }

    /** Litematica files still read exactly as before. */
    @GameTest(template = "empty8")
    public static void litematicStillReads(GameTestHelper helper) throws IOException {
        byte[] data;
        try (var in = SchematicFormatGameTests.class.getResourceAsStream("/aatest/test.litematic")) {
            data = in.readAllBytes();
        }
        Blueprint bp = BlueprintParser.parse(data);
        helper.assertTrue(bp.format() == SchematicFormat.LITEMATIC && bp.blockCount() == 8, "litematic " + bp.format() + " " + bp.blockCount());
        helper.succeed();
    }

    /** Sparse cells against a plain array: every read and the block walk agree, across section edges. */
    @GameTest(template = "empty8")
    public static void sparseCellsMatchDense(GameTestHelper helper) {
        int sx = 70, sy = 37, sz = 53;
        short[] dense = new short[sx * sy * sz];
        java.util.Arrays.fill(dense, SparseCells.AIR);
        SparseCells.Builder builder = new SparseCells.Builder(sx, sy, sz);
        Random random = new Random(42);
        for (int n = 0; n < 3000; n++) {
            // Clustered: most sections stay empty, like a real build.
            int x = random.nextInt(sx), y = random.nextInt(sy), z = random.nextInt(sz);
            if ((x / 16 + z / 16 + y / 16) % 3 != 0) continue;
            short v = (short) random.nextInt(500);
            builder.set(x, y, z, v);
            dense[(y * sz + z) * sx + x] = v;
        }
        builder.set(sx - 1, sy - 1, sz - 1, (short) 7); // the very last cell
        dense[dense.length - 1] = 7;
        SparseCells cells = builder.build();
        for (int i = 0; i < dense.length; i++) {
            if (cells.get(i) != dense[i]) { helper.fail("cell " + i + ": " + cells.get(i) + " vs " + dense[i]); return; }
        }
        int expected = -1;
        for (int i = 0; i < dense.length; i++) {
            if (dense[i] < 0) continue;
            int got = cells.nextBlock(expected + 1);
            if (got != i) { helper.fail("nextBlock after " + expected + ": " + got + " vs " + i); return; }
            expected = i;
        }
        helper.assertTrue(cells.nextBlock(expected + 1) == -1, "walk didn't end");
        helper.succeed();
    }

    @GameTest(template = "empty8")
    public static void rejectsNonSchematics(GameTestHelper helper) throws IOException {
        CompoundTag root = new CompoundTag();
        root.putString("hello", "world");
        try {
            BlueprintParser.parse(gzip(root));
            helper.fail("accepted a non-schematic");
        } catch (IOException expected) {
            helper.succeed();
        }
    }
}
