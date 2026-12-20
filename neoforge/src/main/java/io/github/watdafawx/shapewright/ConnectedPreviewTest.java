package io.github.watdafawx.shapewright;

import io.github.watdafawx.shapewright.buildmode.BuildModeEnum;
import io.github.watdafawx.shapewright.buildmode.BuildModes;
import io.github.watdafawx.shapewright.palette.BlockColorCache;
import io.github.watdafawx.shapewright.render.BlockModels;
import io.github.watdafawx.shapewright.screen.FloorDesignerScreen;
import io.github.watdafawx.shapewright.screen.PaletteScreen;
import io.github.watdafawx.shapewright.screen.ShapeGeneratorScreen;
import io.github.watdafawx.shapewright.shape.SchematicLibrary;
import io.github.watdafawx.shapewright.shape.SchematicWriter;
import io.github.watdafawx.shapewright.shape.ShapeGenerator.Cell;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.client.model.data.ModelData;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Only runs with a connected texture mod: a preview of such blocks, next to the same blocks placed for real. */
final class ConnectedPreviewTest {

    private static final BlockPos REAL = new BlockPos(716, -60, 700);

    private ConnectedPreviewTest() {}

    static List<BlockState> kinds() {
        List<BlockState> out = new ArrayList<>();
        for (String id : List.of("connectedglass:borderless_glass", "connectedglass:borderless_glass_blue",
                "rechiseled:acacia_planks_beams_connecting", "rechiseled:acacia_planks_brick_pattern_connecting")) {
            BuiltInRegistries.BLOCK.getOptional(ResourceLocation.parse(id)).ifPresent(b -> out.add(b.defaultBlockState()));
        }
        return out;
    }

    /** A 3 x 3 x 3 cube of each kind, side by side. */
    private static Map<Cell, BlockState> cubes() {
        Map<Cell, BlockState> blocks = new HashMap<>();
        List<BlockState> kinds = kinds();
        for (int k = 0; k < kinds.size(); k++)
            for (int x = 0; x < 3; x++) for (int y = 0; y < 3; y++) for (int z = 0; z < 3; z++)
                blocks.put(new Cell(k * 4 + x, y, z), kinds.get(k));
        return blocks;
    }

    static SelfTest.Seq scenario() {
        return new SelfTest.Seq("connected-preview")
                .onServerRun(p -> {
                    SelfTest.clearPlayer(p);
                    p.setGameMode(GameType.CREATIVE);
                    p.getInventory().setItem(0, new ItemStack(Items.STONE, 64));
                    p.teleportTo(p.serverLevel(), 700.5, -60, 700.5, 0, 90);
                    p.setNoGravity(true);
                    cubes().forEach((c, st) -> p.serverLevel().setBlockAndUpdate(REAL.offset(c.x(), c.y(), c.z()), st));
                })
                .waitTicks(30)
                .run(() -> {
                    Minecraft mc = Minecraft.getInstance();
                    Path folder = mc.gameDirectory.toPath().resolve("eb-connected");
                    try {
                        SchematicWriter.write(folder.resolve("EbConnected.schem"), cubes());
                    } catch (IOException e) {
                        throw new java.io.UncheckedIOException(e);
                    }
                    SchematicLibrary.setExtraFolders(List.of(folder));
                    SchematicLibrary.refresh();
                    mc.getToasts().clear();
                    mc.getWindow().setWindowed(1920, 1080);
                    mc.resizeDisplay();
                    mc.player.setXRot(90);
                    SelfTest.holdStone();
                    BuildModes.CLIENT.setBuildMode(BuildModeEnum.SHAPE);
                    io.github.watdafawx.shapewright.shape.ShapeClientState.setActive(io.github.watdafawx.shapewright.shape.ShapeParams
                            .defaults(io.github.watdafawx.shapewright.shape.ShapeType.SCHEMATIC).withSchematic("EbConnected"));
                })
                .waitTicks(40)
                .run(io.github.watdafawx.shapewright.buildpipeline.BuildPipelineClient::togglePreviewLock)
                .waitTicks(40)
                .onServerRun(p -> p.teleportTo(p.serverLevel(), 712.5, -56, 686.5, 0, 12))
                .run(() -> {
                    Minecraft.getInstance().player.setYRot(0);
                    Minecraft.getInstance().player.setXRot(12);
                })
                .waitTicks(60)
                .screenshotStep("connected-preview")
                .check("previews-ask-neighbours", ConnectedPreviewTest::sameAsBuilt)
                .run(io.github.watdafawx.shapewright.buildpipeline.BuildPipelineClient::togglePreviewLock)
                .run(() -> {
                    Minecraft.getInstance().options.guiScale().set(3);
                    Minecraft.getInstance().resizeDisplay();
                    Minecraft.getInstance().setScreen(new ShapeGeneratorScreen());
                })
                .waitTicks(60)
                .screenshotStep("connected-shape-screen")
                .run(() -> {
                    PaletteScreen s = new PaletteScreen(null);
                    Minecraft.getInstance().setScreen(s);
                })
                .waitUntil(() -> !BlockColorCache.isScanning() && !BlockColorCache.colors().isEmpty(), 1200, "the block colors were never read")
                .run(() -> {
                    List<Item> items = new ArrayList<>();
                    for (BlockState st : kinds()) items.add(st.getBlock().asItem());
                    ((PaletteScreen) Minecraft.getInstance().screen).devShowBlocks(items);
                })
                .waitTicks(20)
                .screenshotStep("connected-palette-room")
                .check("palette-slot-controls", () -> ((PaletteScreen) Minecraft.getInstance().screen).devSlotControls())
                .waitTicks(20)
                .screenshotStep("palette-slot-controls-after")
                .run(() -> ((PaletteScreen) Minecraft.getInstance().screen).devShowcasePalette("basic"))
                .waitTicks(20)
                .screenshotStep("palette-basic-cards")
                .run(() -> {
                    FloorDesignerScreen s = new FloorDesignerScreen(null, name -> {});
                    Minecraft.getInstance().setScreen(s);
                    s.devShowcaseSurface("wall3d");
                })
                .waitTicks(20)
                .screenshotStep("surface-designer-3d")
                .run(() -> Minecraft.getInstance().setScreen(null));
    }

    /** What previews draw for the middle block of a face is what its model makes of its neighbours, not of nothing. */
    private static List<String> sameAsBuilt() {
        List<String> f = new ArrayList<>();
        var mc = Minecraft.getInstance();
        List<BlockState> kinds = kinds();
        for (int k = 0; k < kinds.size(); k++) {
            BlockState st = kinds.get(k);
            BlockPos pos = REAL.offset(k * 4 + 1, 1, 0);
            if (mc.level.getBlockState(pos) != st) { f.add(st + " is not there"); continue; }
            var model = mc.getBlockRenderer().getBlockModel(st);
            for (var layer : BlockModels.INSTANCE.layers(st, pos, mc.level)) {
                var alone = new Recorder();
                for (var q : model.getQuads(st, Direction.NORTH, RandomSource.create(st.getSeed(pos)), ModelData.EMPTY, layer))
                    alone.add(q.getVertices());
                var drawn = new Recorder();
                var pose = new com.mojang.blaze3d.vertex.PoseStack();
                BlockModels.INSTANCE.render(st, pos, mc.level, pose, drawn, true, RandomSource.create(), layer);
                SelfTest.log("connected-preview: " + st.getBlock() + " " + layer + ": alone " + alone.uvs + ", drawn " + drawn.uvs);
                if (drawn.uvs.isEmpty()) f.add(st.getBlock() + ": nothing drawn");
                else if (drawn.uvs.equals(alone.uvs)) f.add(st.getBlock() + ": drawn as if it stood alone");
            }
        }
        return f;
    }

    /** Keeps the texture coordinates it is given. */
    private static final class Recorder implements com.mojang.blaze3d.vertex.VertexConsumer {
        final List<String> uvs = new ArrayList<>();

        void add(int[] quad) {
            int stride = quad.length / 4;
            for (int v = 0; v < 4; v++)
                setUv(Float.intBitsToFloat(quad[v * stride + 4]), Float.intBitsToFloat(quad[v * stride + 5]));
        }

        @Override public com.mojang.blaze3d.vertex.VertexConsumer addVertex(float x, float y, float z) { return this; }
        @Override public com.mojang.blaze3d.vertex.VertexConsumer setColor(int r, int g, int b, int a) { return this; }
        @Override public com.mojang.blaze3d.vertex.VertexConsumer setUv(float u, float v) {
            uvs.add(String.format(java.util.Locale.ROOT, "%.5f/%.5f", u, v));
            return this;
        }
        @Override public com.mojang.blaze3d.vertex.VertexConsumer setUv1(int u, int v) { return this; }
        @Override public com.mojang.blaze3d.vertex.VertexConsumer setUv2(int u, int v) { return this; }
        @Override public com.mojang.blaze3d.vertex.VertexConsumer setNormal(float x, float y, float z) { return this; }
    }
}
