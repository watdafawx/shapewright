package io.github.watdafawx.shapewright;

import io.github.watdafawx.shapewright.editor.BlockBox;
import io.github.watdafawx.shapewright.editor.client.EditorSession;
import io.github.watdafawx.shapewright.utilities.KeyBindings;
import io.github.watdafawx.shapewright.utilities.QuietBlocks;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.glfw.GLFW;

import java.util.List;

import static io.github.watdafawx.shapewright.WorldEditorTest.*;

/** Real window buttons, server-world assertions, one undo per operation. */
final class OpsEditorTest {
    private static final BlockBox CUBE = new BlockBox(new BlockPos(900, GROUND + 1, 200), new BlockPos(904, GROUND + 5, 204));
    private static final BlockPos STAIR = new BlockPos(907, GROUND + 1, 200);

    static SelfTest.Seq scenario() {
        int[] scale = {0};
        SelfTest.Seq seq = new SelfTest.Seq("editor-ops");
        seq.onServerRun(p -> {
            p.server.getGameRules().getRule(GameRules.RULE_RANDOMTICKING).set(0, p.server);
            p.setGameMode(GameType.CREATIVE);
            p.teleportTo(p.serverLevel(), 902.5, GROUND + 12, 190.5, 0, 35);
            p.getAbilities().flying = true; p.onUpdateAbilities();
            for (BlockPos at : BlockPos.betweenClosed(new BlockPos(898, GROUND + 1, 198), new BlockPos(916, GROUND + 8, 208))) {
                QuietBlocks.put(p.serverLevel(), at, Blocks.AIR.defaultBlockState(), null);
            }
            for (BlockPos at : BlockPos.betweenClosed(CUBE.min(), CUBE.max())) QuietBlocks.put(p.serverLevel(), at, Blocks.STONE.defaultBlockState(), null);
            QuietBlocks.put(p.serverLevel(), STAIR, Blocks.OAK_STAIRS.defaultBlockState().setValue(StairBlock.HALF, Half.TOP), null);
            QuietBlocks.put(p.serverLevel(), STAIR.east(), Blocks.OAK_PLANKS.defaultBlockState(), null);
            // Contain fluid so later vanilla flow cannot interfere with the next operation.
            BlockPos pond = new BlockPos(911, GROUND + 1, 201);
            for (var side : net.minecraft.core.Direction.values()) {
                if (side != net.minecraft.core.Direction.UP) QuietBlocks.put(p.serverLevel(), pond.relative(side), Blocks.STONE.defaultBlockState(), null);
            }
        }).waitTicks(SelfTest.SETTLE).run(() -> {
            scale[0] = mc().options.guiScale().get();
            mc().getWindow().setWindowed(1280, 720);
            mc().options.guiScale().set(3); mc().resizeDisplay();
            mc().player.getAbilities().flying = true;
            mc().getToasts().clear(); mc().gui.getChat().clearMessages(false);
            EditorSession.select(CUBE);
            key(KeyBindings.openWorldEditor.getKey().getValue());
        }).waitTicks(20).run(() -> {
            EditorSession.camera().place(new Vec3(903, GROUND + 12, 190), 0, 35);
            key(GLFW.GLFW_KEY_1);
            if (has("adjust.closed")) press("adjust.closed");
        }).waitTicks(5).screenshotStep("ops-adjust-small")
                .check("adjust-buttons-fit", OpsEditorTest::fit)
                .run(() -> press("ops.title")).waitTicks(5).screenshotStep("ops-window-small")
                .check("operation-buttons-fit", OpsEditorTest::fit)
                .run(() -> operation("hollow")).waitTicks(30)
                .check("hollow-keeps-one-block-skin", () -> expectCount(CUBE, Blocks.AIR, 27))
                .run(() -> press("undo")).waitTicks(30)
                .check("hollow-single-undo", () -> expectCount(CUBE, Blocks.STONE, 125))
                .run(() -> press("redo")).waitTicks(30)
                .run(() -> { press("ops.title"); operation("holes"); }).waitTicks(30)
                .check("holes-filled", () -> expectCount(CUBE, Blocks.STONE, 125))
                .run(() -> press("undo")).waitTicks(30)
                .check("hole-fill-single-undo", () -> expectCount(CUBE, Blocks.AIR, 27))
                .run(() -> {
                    EditorSession.select(new BlockBox(STAIR, STAIR.east()));
                    press("ops.title"); operation("add"); operation("palette");
                }).waitTicks(30)
                .check("palette-button-applies", () -> expectCount(new BlockBox(STAIR, STAIR.east()), Blocks.SPRUCE_PLANKS, 1))
                .run(() -> press("undo")).waitTicks(30)
                .run(() -> { press("ops.title"); operation("family"); }).waitTicks(30)
                .check("family-keeps-stair-half", () -> SelfTest.onServer(p -> {
                    var state = p.serverLevel().getBlockState(STAIR);
                    return state.is(Blocks.SPRUCE_STAIRS) && state.getValue(StairBlock.HALF) == Half.TOP
                            ? List.of() : List.of("family lost stair type or half: " + state);
                })).run(() -> press("undo")).waitTicks(30)
                .check("family-single-undo", () -> expectCount(new BlockBox(STAIR, STAIR), Blocks.OAK_STAIRS, 1));
        BlockPos air = new BlockPos(911, GROUND + 1, 201);
        seq.run(() -> { EditorSession.select(new BlockBox(air, air)); press("ops.title"); operation("water"); })
                .waitTicks(20).check("water", () -> expectCount(new BlockBox(air, air), Blocks.WATER, 1))
                .run(() -> press("undo")).waitTicks(20)
                .run(() -> { press("ops.title"); operation("lava"); }).waitTicks(20)
                .check("lava", () -> expectCount(new BlockBox(air, air), Blocks.LAVA, 1))
                .run(() -> press("undo")).waitTicks(20)
                .onServerRun(p -> {
                    QuietBlocks.put(p.serverLevel(), air.above(2), Blocks.GLASS.defaultBlockState(), null);
                    QuietBlocks.put(p.serverLevel(), air.above(3), Blocks.SAND.defaultBlockState(), null);
                }).waitTicks(8)
                // Let sand's placement tick finish while supported, then remove support quietly.
                .onServerRun(p -> QuietBlocks.put(p.serverLevel(), air.above(2), Blocks.AIR.defaultBlockState(), null))
                .run(() -> { EditorSession.select(new BlockBox(air, air.above(3))); press("ops.title"); operation("gravity"); })
                .waitTicks(20).check("gravity", () -> expectCount(new BlockBox(air, air), Blocks.SAND, 1))
                // The undo restores sand at its original height; keep later physics from moving it again.
                .onServerRun(p -> QuietBlocks.put(p.serverLevel(), air.above(2), Blocks.GLASS.defaultBlockState(), null))
                .run(() -> press("undo")).waitTicks(20)
                .check("gravity-single-undo", () -> expectCount(new BlockBox(air.above(3), air.above(3)), Blocks.SAND, 1))
                .onServerRun(p -> QuietBlocks.put(p.serverLevel(), air.below(), Blocks.STONE.defaultBlockState(), null))
                .run(() -> { EditorSession.select(new BlockBox(air, air)); press("ops.title"); operation("snow"); })
                .waitTicks(20).check("snow", () -> expectCount(new BlockBox(air, air), Blocks.SNOW, 1))
                .run(() -> press("undo")).waitTicks(20)
                .check("snow-single-undo", () -> expectCount(new BlockBox(air, air), Blocks.AIR, 1))
                .run(() -> {
                    key(GLFW.GLFW_KEY_ESCAPE); key(GLFW.GLFW_KEY_ESCAPE);
                    mc().options.guiScale().set(scale[0]); mc().resizeDisplay();
                });
        return seq;
    }

    private static boolean has(String key) {
        return screen().children().stream().anyMatch(c -> c instanceof AbstractWidget w && w.getMessage().getString().equals(text(key)));
    }

    private static void operation(String key) {
        for (int i = 0; i < 16; i++) screen().mouseScrolled(0, 0, 0, 1);
        for (int i = 0; i < 16; i++) {
            if (has("ops." + key)) {
                for (var child : screen().children()) {
                    if (child instanceof AbstractWidget w && w.getMessage().getString().equals(text("ops." + key))) {
                        double x = w.getX() + w.getWidth() / 2.0, y = w.getY() + w.getHeight() / 2.0;
                        screen().mouseClicked(x, y, 0); screen().mouseReleased(x, y, 0);
                        return;
                    }
                }
            }
            screen().mouseScrolled(0, 0, 0, -1);
        }
        SelfTest.fail("editor-ops", "missing operation " + key);
    }

    private static List<String> fit() {
        for (var child : screen().children()) {
            if (child instanceof AbstractWidget w && w.visible && (w.getX() < 0 || w.getY() < 0
                    || w.getX() + w.getWidth() > screen().width || w.getY() + w.getHeight() > screen().height)) {
                return List.of("offscreen button: " + w.getMessage().getString());
            }
        }
        return List.of();
    }
}
