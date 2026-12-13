package io.github.watdafawx.shapewright;

import io.github.watdafawx.shapewright.buildmode.BuildModeEnum;
import io.github.watdafawx.shapewright.buildmode.BuildModes;
import io.github.watdafawx.shapewright.buildpipeline.BuildPipelineClient;
import io.github.watdafawx.shapewright.screen.BlockPickerScreen;
import io.github.watdafawx.shapewright.screen.MaterialsScreen;
import io.github.watdafawx.shapewright.screen.ShapeGeneratorScreen;
import io.github.watdafawx.shapewright.shape.SchematicLibrary;
import io.github.watdafawx.shapewright.shape.ShapeClientState;
import io.github.watdafawx.shapewright.shape.ShapeParams;
import io.github.watdafawx.shapewright.shape.ShapeType;
import io.github.watdafawx.shapewright.utilities.BlockEntry;
import io.wispforest.owo.ui.component.ButtonComponent;
import io.wispforest.owo.ui.core.Component;
import io.wispforest.owo.ui.core.OwoUIAdapter;
import io.wispforest.owo.ui.core.ParentComponent;
import net.minecraft.SharedConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.BlockState;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * A schematic with blocks from a newer game in the Shape Generator: its previews mark them as missing, they are not
 * built, and Swap in the materials screen picks a block to build instead.
 */
final class ShapeMissingTest {
    private static final String NAME = "EbMissing";

    private ShapeMissingTest() {}

    /** A wall 5 wide and 3 high: cobblestone, three unknown trapdoors along the top and two unknown moss blocks. */
    private static void writeFixture(Path file) {
        CompoundTag palette = new CompoundTag();
        palette.putInt("minecraft:cobblestone", 0);
        palette.putInt("minecraft:pale_oak_trapdoor[facing=north,half=bottom,open=true]", 1);
        palette.putInt("minecraft:pale_moss_block", 2);
        byte[] cells = {0, 0, 0, 0, 0, 0, 2, 0, 2, 0, 1, 0, 1, 0, 1};
        CompoundTag root = new CompoundTag();
        root.putInt("Version", 2);
        root.putInt("DataVersion", SharedConstants.getCurrentVersion().getDataVersion().getVersion());
        root.putShort("Width", (short) 5);
        root.putShort("Height", (short) 3);
        root.putShort("Length", (short) 1);
        root.put("Palette", palette);
        root.putByteArray("BlockData", cells);
        try {
            Files.createDirectories(file.getParent());
            NbtIo.writeCompressed(root, file);
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    private static ButtonComponent button(ParentComponent parent, String label) {
        for (Component child : parent.children()) {
            if (child instanceof ButtonComponent b && b.getMessage().getString().equals(label)) return b;
            if (child instanceof ParentComponent p) {
                ButtonComponent found = button(p, label);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static void click(double x, double y) {
        var screen = Minecraft.getInstance().screen;
        screen.mouseClicked(x, y, 0);
        screen.mouseReleased(x, y, 0);
    }

    private static List<String> counts(int missing, int built) {
        int shown = BuildPipelineClient.previewMissingBlocks(), placed = BuildPipelineClient.anchorBlockCount();
        return shown == missing && placed == built ? List.of() : List.of("missing " + shown + ", to build " + placed);
    }

    static SelfTest.Seq scenario() {
        Path[] folder = {null};
        int[] savedScale = {0};
        Map<BlockPos, BlockState> expected = new HashMap<>();
        List<BlockPos> absent = new ArrayList<>();
        List<String> f = new ArrayList<>();
        return new SelfTest.Seq("shape-missing")
                .onServerRun(p -> {
                    SelfTest.clearPlayer(p);
                    p.setGameMode(GameType.CREATIVE);
                    p.getInventory().setItem(0, new ItemStack(Items.STONE, 64));
                    p.teleportTo(p.serverLevel(), 9400.5, -60, 9400.5, 0, 12);
                })
                .waitTicks(40)
                .run(() -> {
                    Minecraft mc = Minecraft.getInstance();
                    savedScale[0] = mc.options.guiScale().get();
                    mc.getToasts().clear();
                    mc.getWindow().setWindowed(1920, 1080);
                    mc.options.guiScale().set(2);
                    mc.resizeDisplay();
                    folder[0] = mc.gameDirectory.toPath().resolve("eb-missing-test");
                    writeFixture(folder[0].resolve(NAME + ".schem"));
                    SchematicLibrary.setExtraFolders(List.of(folder[0]));
                    mc.player.getInventory().selected = 0;
                    mc.player.setYRot(0);
                    mc.player.setXRot(12);
                    BuildModes.CLIENT.setBuildMode(BuildModeEnum.SHAPE);
                    ShapeClientState.setActive(ShapeParams.defaults(ShapeType.SCHEMATIC).withSchematic(NAME));
                })
                .waitTicks(40)
                .run(BuildPipelineClient::togglePreviewLock)
                .waitTicks(30)
                .check("shape-missing-world", () -> counts(5, 10))
                .run(() -> {
                    BuildPipelineClient.clearAnchor();
                    Minecraft.getInstance().setScreen(new ShapeGeneratorScreen());
                })
                .waitTicks(40)
                .screenshotStep("shape-missing-generator")
                .run(() -> {
                    var adapter = (OwoUIAdapter<?>) Minecraft.getInstance().screen.children().getFirst();
                    ButtonComponent materials = button(adapter.rootComponent, I18n.get("shapewright.screen.materials"));
                    if (materials == null) SelfTest.fail("shape-missing-open", "no Materials button");
                    else materials.onPress();
                })
                .waitTicks(10)
                .check("shape-missing-materials", () -> Minecraft.getInstance().screen instanceof MaterialsScreen
                        ? List.of() : List.of("screen is " + Minecraft.getInstance().screen))
                .run(() -> {
                    // Swap on the first row: creative without AE2, so the panel is at most 560 wide
                    var screen = Minecraft.getInstance().screen;
                    int w = Math.min(screen.width - 16, 560), h = Math.min(screen.height - 16, 400);
                    click((screen.width - w) / 2.0 + w - 24, (screen.height - h) / 2.0 + 48 + 8);
                })
                .waitTicks(10)
                .check("shape-missing-picker", () -> Minecraft.getInstance().screen instanceof BlockPickerScreen
                        ? List.of() : List.of("screen is " + Minecraft.getInstance().screen))
                .run(() -> {
                    var screen = Minecraft.getInstance().screen;
                    int w = Math.min(screen.width - 16, 700), h = Math.min(screen.height - 16, 460);
                    click((screen.width - w) / 2.0 + 6 + 9, (screen.height - h) / 2.0 + 42 + 9);
                })
                .waitTicks(20)
                .screenshotStep("shape-missing-swapped")
                // Back to the generator and "Use shape", the way a player keeps any edit made there
                .run(() -> Minecraft.getInstance().screen.onClose())
                .waitTicks(10)
                .run(() -> {
                    var adapter = (OwoUIAdapter<?>) Minecraft.getInstance().screen.children().getFirst();
                    ButtonComponent use = button(adapter.rootComponent, I18n.get("shapewright.screen.use_shape"));
                    if (use == null) SelfTest.fail("shape-missing-use", "no Use shape button");
                    else use.onPress();
                    var swaps = ShapeClientState.getActive().substitutions();
                    if (!swaps.containsKey("minecraft:pale_oak_trapdoor")) SelfTest.fail("shape-missing-swap", "swaps " + swaps);
                })
                .waitTicks(20)
                .run(BuildPipelineClient::togglePreviewLock)
                .waitTicks(30)
                .check("shape-missing-replaced", () -> counts(2, 13))
                .run(() -> {
                    expected.clear();
                    absent.clear();
                    for (var e : BuildPipelineClient.getAnchorBlocks().entrySet()) {
                        BlockEntry entry = e.getValue();
                        if (entry.isValid()) expected.put(e.getKey(), entry.blockState);
                        else absent.add(e.getKey());
                    }
                    BuildPipelineClient.handleRightClick(Minecraft.getInstance());
                })
                .waitTicks(60)
                .onServerRun(p -> {
                    var level = p.serverLevel();
                    int trapdoors = 0;
                    for (var e : expected.entrySet()) {
                        BlockState built = level.getBlockState(e.getKey());
                        if (built.getBlock() != e.getValue().getBlock()) f.add("at " + e.getKey() + " built " + built);
                        if (built.getBlock() instanceof TrapDoorBlock) trapdoors++;
                    }
                    for (BlockPos pos : absent) if (!level.getBlockState(pos).isAir()) f.add("filled a missing spot " + pos);
                    if (trapdoors != 3 || absent.size() != 2) f.add(trapdoors + " trapdoors, " + absent.size() + " missing spots");
                })
                .check("shape-missing-built", () -> f)
                .run(() -> {
                    Minecraft mc = Minecraft.getInstance();
                    mc.options.guiScale().set(savedScale[0]);
                    mc.resizeDisplay();
                    BuildPipelineClient.clearAnchor();
                    BuildModes.CLIENT.setBuildMode(BuildModeEnum.DISABLED);
                    SchematicLibrary.setExtraFolders(List.of());
                });
    }
}
