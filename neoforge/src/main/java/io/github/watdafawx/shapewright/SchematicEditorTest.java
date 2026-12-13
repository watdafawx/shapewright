package io.github.watdafawx.shapewright;

import io.github.watdafawx.shapewright.editor.BlockBox;
import io.github.watdafawx.shapewright.editor.client.EditorSession;
import io.github.watdafawx.shapewright.screen.SchematicLibraryScreen;
import io.github.watdafawx.shapewright.shape.SchematicLibrary;
import io.github.watdafawx.shapewright.shape.SchematicWriter;
import io.github.watdafawx.shapewright.shape.ShapeGenerator.Cell;
import io.github.watdafawx.shapewright.utilities.KeyBindings;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.glfw.GLFW;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static io.github.watdafawx.shapewright.WorldEditorTest.GROUND;
import static io.github.watdafawx.shapewright.WorldEditorTest.click;
import static io.github.watdafawx.shapewright.WorldEditorTest.expectBox;
import static io.github.watdafawx.shapewright.WorldEditorTest.expectCount;
import static io.github.watdafawx.shapewright.WorldEditorTest.key;
import static io.github.watdafawx.shapewright.WorldEditorTest.mc;
import static io.github.watdafawx.shapewright.WorldEditorTest.press;
import static io.github.watdafawx.shapewright.WorldEditorTest.screen;

/**
 * A schematic from the library pasted in the world editor: picked on the library's screen, turned, mirrored
 * or flipped, and put down, once in each format. The server world is the judge.
 */
final class SchematicEditorTest {

    /** The block clicked to stand the schematic on: clear of the handles where it first turns up. */
    private static final BlockPos ON = new BlockPos(600, GROUND, 214);
    private static final Vec3 VIEW = new Vec3(600.5, GROUND + 12, 196);
    private static final String FOLDER = "editor_library";

    private SchematicEditorTest() {}

    static SelfTest.Seq scenario() {
        SelfTest.Seq seq = new SelfTest.Seq("editor-library");
        // Where the row of three lands turned a quarter, and where it lands as it was saved
        BlockPos turned = ON.above().north(), saved = ON.above().west();
        BlockBox turnedBox = new BlockBox(turned, turned.south(2).above());
        BlockBox savedBox = new BlockBox(saved, saved.east(2).above());
        seq.onServerRun(p -> {
                    p.server.getGameRules().getRule(GameRules.RULE_RANDOMTICKING).set(0, p.server);
                    p.setGameMode(GameType.CREATIVE);
                    p.teleportTo(p.serverLevel(), 600.5, GROUND + 8, 194.5, 0, 45);
                    p.getAbilities().flying = true;
                    p.onUpdateAbilities();
                })
                .waitTicks(SelfTest.SETTLE)
                .run(() -> {
                    fixtures();
                    mc().player.getAbilities().flying = true;
                    mc().getToasts().clear();
                    mc().gui.getChat().clearMessages(false);
                    EditorSession.select(null);
                    key(KeyBindings.openWorldEditor.getKey().getValue());
                })
                .waitTicks(10)
                .run(() -> EditorSession.camera().place(VIEW, 0, 45))
                .waitTicks(40)
                .screenshotStep("editor-library-button")
                // --- .schem, turned -----------------------------------------------------------------------
                .run(() -> press("schematic"))
                .waitTicks(20)
                .screenshotStep("editor-library-screen")
                .run(() -> pick(FOLDER + "/house"))
                .waitTicks(10)
                .check("picking-returns-to-the-editor-and-places-nothing", () -> {
                    List<String> f = new ArrayList<>(expectCount(new BlockBox(turned.offset(-8, 0, -8),
                            turned.offset(8, 1, 8)), Blocks.GOLD_BLOCK, 0));
                    if (!EditorSession.isOpen() || mc().screen == null
                            || !mc().screen.getTitle().getString().equals(WorldEditorTest.text("title"))) {
                        f.add("not back in the editor");
                    }
                    return f;
                })
                .run(() -> click(Vec3.atBottomCenterOf(ON).add(0, 1, 0)))
                .run(() -> key(GLFW.GLFW_KEY_R))
                .waitTicks(10)
                .screenshotStep("editor-library-ghost")
                .run(() -> key(GLFW.GLFW_KEY_ENTER))
                .waitTicks(30)
                .screenshotStep("editor-library-pasted")
                .check("turned-schematic-is-there", () -> {
                    List<String> f = new ArrayList<>(expect(turned, Blocks.GOLD_BLOCK.defaultBlockState()));
                    f.addAll(expect(turned.above(), Blocks.STONE.defaultBlockState()));
                    f.addAll(expect(turned.south(), stairs(Direction.SOUTH, Half.BOTTOM)));
                    f.addAll(expect(turned.south(2), log(Direction.Axis.Z)));
                    f.addAll(expectBox(turnedBox));
                    return f;
                })
                .run(() -> press("undo"))
                .waitTicks(30)
                .check("one-undo-takes-it-away", () -> expectCount(turnedBox, Blocks.AIR, 6))
                // --- .nbt, mirrored, with its air ---------------------------------------------------------
                .onServerRun(p -> p.serverLevel().setBlockAndUpdate(saved.above(), Blocks.DIRT.defaultBlockState()))
                .run(() -> {
                    EditorSession.select(null);
                    press("schematic");
                })
                .waitTicks(10)
                .run(() -> pick(FOLDER + "/house.nbt"))
                .waitTicks(10)
                .run(() -> click(Vec3.atBottomCenterOf(ON).add(0, 1, 0)))
                .run(() -> key(GLFW.GLFW_KEY_M))
                .run(() -> press("paste.air"))
                .waitTicks(10)
                .screenshotStep("editor-library-mirrored-ghost")
                .run(() -> press("paste"))
                .waitTicks(30)
                .check("mirrored-schematic-is-there", () -> {
                    List<String> f = new ArrayList<>(expect(saved.east(2), Blocks.GOLD_BLOCK.defaultBlockState()));
                    f.addAll(expect(saved.east(2).above(), Blocks.STONE.defaultBlockState()));
                    f.addAll(expect(saved.east(), stairs(Direction.WEST, Half.BOTTOM)));
                    f.addAll(expect(saved, log(Direction.Axis.X)));
                    f.addAll(expect(saved.above(), Blocks.AIR.defaultBlockState()));
                    return f;
                })
                .run(() -> press("undo"))
                .waitTicks(30)
                .check("undo-brings-back-what-the-air-cleared", () -> expect(saved.above(), Blocks.DIRT.defaultBlockState()))
                .onServerRun(p -> p.serverLevel().setBlockAndUpdate(saved.above(), Blocks.AIR.defaultBlockState()))
                // --- .litematic, upside down --------------------------------------------------------------
                .run(() -> {
                    EditorSession.select(null);
                    press("schematic");
                })
                .waitTicks(10)
                .run(() -> pick(FOLDER + "/house.litematic"))
                .waitTicks(10)
                .run(() -> click(Vec3.atBottomCenterOf(ON).add(0, 1, 0)))
                // Left on by the last paste
                .run(() -> press("paste.air"))
                .run(() -> key(GLFW.GLFW_KEY_U))
                .waitTicks(10)
                .run(() -> key(GLFW.GLFW_KEY_ENTER))
                .waitTicks(30)
                .screenshotStep("editor-library-flipped")
                .check("flipped-schematic-is-there", () -> {
                    List<String> f = new ArrayList<>(expect(saved.above(), Blocks.GOLD_BLOCK.defaultBlockState()));
                    f.addAll(expect(saved, Blocks.STONE.defaultBlockState()));
                    f.addAll(expect(saved.east().above(), stairs(Direction.EAST, Half.TOP)));
                    f.addAll(expect(saved.east(2).above(), log(Direction.Axis.X)));
                    return f;
                })
                .run(() -> press("undo"))
                .waitTicks(30)
                .check("undo-takes-the-flipped-one", () -> expectCount(savedBox, Blocks.AIR, 6))
                .run(() -> {
                    EditorSession.select(null);
                    EditorSession.close();
                });
        return seq;
    }

    /** Gold, stairs facing east and a log along x in a row east, with stone on the gold, in every format. */
    private static void fixtures() {
        Map<Cell, BlockState> house = new LinkedHashMap<>();
        house.put(new Cell(0, 0, 0), Blocks.GOLD_BLOCK.defaultBlockState());
        house.put(new Cell(1, 0, 0), stairs(Direction.EAST, Half.BOTTOM));
        house.put(new Cell(2, 0, 0), log(Direction.Axis.X));
        house.put(new Cell(0, 1, 0), Blocks.STONE.defaultBlockState());
        try {
            for (String ext : new String[]{".schem", ".nbt", ".litematic"}) {
                SchematicWriter.write(SchematicLibrary.EXPORT_FOLDER.resolve(FOLDER).resolve("house" + ext), house);
            }
        } catch (IOException e) {
            SelfTest.fail("editor-library", "cannot write the fixtures: " + e);
        }
    }

    private static BlockState stairs(Direction facing, Half half) {
        return Blocks.OAK_STAIRS.defaultBlockState().setValue(StairBlock.FACING, facing).setValue(StairBlock.HALF, half);
    }

    private static BlockState log(Direction.Axis axis) {
        return Blocks.OAK_LOG.defaultBlockState().setValue(RotatedPillarBlock.AXIS, axis);
    }

    private static List<String> expect(BlockPos at, BlockState state) {
        BlockState got = SelfTest.onServer(p -> p.serverLevel().getBlockState(at));
        return got == state ? List.of() : List.of(got + " at " + at.toShortString() + ", not " + state);
    }

    /** Clicks a card of the library screen, then its Use button. */
    private static void pick(String name) {
        if (!(screen() instanceof SchematicLibraryScreen library)) {
            SelfTest.fail("editor-library", "the library did not open: " + screen());
            return;
        }
        int index = library.shownNames().indexOf(name);
        if (index < 0) {
            SelfTest.fail("editor-library", name + " is not listed in " + library.shownNames());
            return;
        }
        int[] card = library.cardCenter(index);
        library.mouseClicked(card[0], card[1], 0);
        library.mouseReleased(card[0], card[1], 0);
        String use = Component.translatable("shapewright.library.use").getString();
        for (var child : library.children()) {
            if (child instanceof AbstractWidget w && w.getMessage().getString().equals(use)) {
                library.mouseClicked(w.getX() + w.getWidth() / 2.0, w.getY() + w.getHeight() / 2.0, 0);
                return;
            }
        }
        SelfTest.fail("editor-library", "no Use button");
    }
}
