package io.github.watdafawx.shapewright;

import io.github.watdafawx.shapewright.editor.BlockBox;
import io.github.watdafawx.shapewright.editor.client.EditorSession;
import io.github.watdafawx.shapewright.utilities.KeyBindings;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;

import static io.github.watdafawx.shapewright.WorldEditorTest.*;

/**
 * In-game selftest for the 3D editor brushes (Sculpt Raise/Lower on a wall and overhang ceiling,
 * Roughen, and Melt) around x=1200 in the flat scratch world.
 */
final class SculptEditorTest {

    private static final int X = 1200;

    private SculptEditorTest() {}

    static SelfTest.Seq scenario() {
        SelfTest.Seq seq = new SelfTest.Seq("editor-sculpt");
        seq.onServerRun(p -> {
                    p.server.getGameRules().getRule(GameRules.RULE_RANDOMTICKING).set(0, p.server);
                    p.setGameMode(GameType.CREATIVE);
                    p.teleportTo(p.serverLevel(), X + 0.5, GROUND + 10, 190.5, 0, 20);
                    p.getAbilities().flying = true;
                    p.onUpdateAbilities();
                    buildStructures(p.serverLevel());
                })
                .waitTicks(SelfTest.SETTLE)
                .run(() -> {
                    mc().player.getAbilities().flying = true;
                    mc().getToasts().clear();
                    mc().gui.getChat().clearMessages(false);
                    EditorSession.select(null);
                    key(KeyBindings.openWorldEditor.getKey().getValue());
                })
                .waitTicks(10)
                // --- 1. 3D Sculpt Raise on a vertical stone wall ------------------------------------
                .run(() -> {
                    key(GLFW.GLFW_KEY_3); // Raise
                    EditorSession.camera().place(new Vec3(X + 0.5, GROUND + 5.0, 197.0), 0, 3);
                })
                .waitTicks(10)
                .run(() -> press("sculpt.off")) // Shape: ground -> 3D
                .waitTicks(5)
                .run(() -> {
                    slide("radius", 3, 1, 48);
                    slide("strength", 80, 1, 100);
                    slide("natural", 0, 0, 100);
                })
                .waitTicks(5)
                .run(() -> point(new Vec3(X + 0.5, GROUND + 4.5, 210.0)))
                .waitTicks(10)
                .screenshotStep("sculpt-sphere-preview")
                .run(() -> {
                    double[] at = point(new Vec3(X + 0.5, GROUND + 4.5, 210.0));
                    screen().mouseClicked(at[0], at[1], 0);
                })
                .waitTicks(24)
                .run(() -> {
                    double[] at = point(new Vec3(X + 0.5, GROUND + 4.5, 210.0));
                    screen().mouseReleased(at[0], at[1], 0);
                })
                .waitTicks(30)
                .screenshotStep("sculpt-wall-raised")
                .check("sculpt-raise-pulls-wall-out", () -> {
                    List<String> f = new ArrayList<>();
                    int pulled = count(new BlockBox(new BlockPos(X - 1, GROUND + 3, 208),
                            new BlockPos(X + 1, GROUND + 5, 209)), Blocks.STONE);
                    if (pulled < 4) f.add("only " + pulled + " stone pulled out of the wall");
                    // Must not run away toward the camera (below the overhang ceiling at GROUND + 8)
                    int runaway = count(new BlockBox(new BlockPos(X - 3, GROUND + 1, 200),
                            new BlockPos(X + 3, GROUND + 7, 205)), Blocks.STONE);
                    if (runaway > 0) f.add(runaway + " stone ran away toward the camera");
                    return f;
                })
                .run(() -> press("undo"))
                .waitTicks(30)
                .check("undo-restores-raised-wall", () -> expectCount(new BlockBox(
                        new BlockPos(X - 3, GROUND + 1, 207), new BlockPos(X + 3, GROUND + 7, 209)), Blocks.STONE, 0))
                // --- 2. 3D Sculpt Raise on an overhang ceiling --------------------------------------
                .run(() -> EditorSession.camera().place(new Vec3(X + 0.5, GROUND + 3.0, 200.5), 0, -38))
                .waitTicks(15)
                .run(() -> {
                    double[] at = point(new Vec3(X + 0.5, GROUND + 8.0, 206.5));
                    screen().mouseClicked(at[0], at[1], 0);
                })
                .waitTicks(20)
                .run(() -> {
                    double[] at = point(new Vec3(X + 0.5, GROUND + 8.0, 206.5));
                    screen().mouseReleased(at[0], at[1], 0);
                })
                .waitTicks(30)
                .screenshotStep("sculpt-ceiling-raised")
                .check("sculpt-raise-pulls-ceiling-down", () -> {
                    int stalactite = count(new BlockBox(new BlockPos(X - 1, GROUND + 6, 205),
                            new BlockPos(X + 1, GROUND + 7, 207)), Blocks.STONE);
                    return stalactite >= 3 ? List.of() : List.of("only " + stalactite + " stone pulled from ceiling");
                })
                .run(() -> press("undo"))
                .waitTicks(30)
                .check("undo-restores-ceiling", () -> expectCount(new BlockBox(
                        new BlockPos(X - 3, GROUND + 4, 204), new BlockPos(X + 3, GROUND + 7, 208)), Blocks.STONE, 0))
                // --- 3. 3D Sculpt Lower carves into the vertical wall -------------------------------
                .run(() -> {
                    key(GLFW.GLFW_KEY_4); // Lower (keeps Shape: 3D)
                    EditorSession.camera().place(new Vec3(X + 0.5, GROUND + 5.0, 197.0), 0, 3);
                })
                .waitTicks(15)
                .run(() -> {
                    double[] at = point(new Vec3(X + 0.5, GROUND + 4.5, 210.0));
                    screen().mouseClicked(at[0], at[1], 0);
                })
                .waitTicks(24)
                .run(() -> {
                    double[] at = point(new Vec3(X + 0.5, GROUND + 4.5, 210.0));
                    screen().mouseReleased(at[0], at[1], 0);
                })
                .waitTicks(30)
                .screenshotStep("sculpt-wall-carved")
                .check("sculpt-lower-carves-into-wall", () -> {
                    List<String> f = new ArrayList<>();
                    int carved = count(new BlockBox(new BlockPos(X - 1, GROUND + 3, 210),
                            new BlockPos(X + 1, GROUND + 5, 211)), Blocks.AIR);
                    if (carved < 4) f.add("only " + carved + " blocks carved into the wall");
                    f.addAll(expectCount(one(X, GROUND + 4, 214), Blocks.STONE, 1));
                    return f;
                })
                .run(() -> press("undo"))
                .waitTicks(30)
                .check("undo-restores-carved-wall", () -> expectCount(new BlockBox(
                        new BlockPos(X - 2, GROUND + 2, 210), new BlockPos(X + 2, GROUND + 6, 212)), Blocks.STONE, 5 * 5 * 3))
                // Reset Sculpt back to ground before Smooth tests
                .run(() -> press("sculpt.on"))
                .waitTicks(5)
                // --- 4. Roughen (mode of Smooth) on a flat wall -------------------------------------
                .run(() -> {
                    key(GLFW.GLFW_KEY_5); // Smooth
                    EditorSession.camera().place(new Vec3(X + 20.5, GROUND + 5.5, 197.0), 0, 3);
                })
                .waitTicks(10)
                .run(() -> press("smooth_mode.ground")) // Mode: smooth -> roughen
                .waitTicks(5)
                .run(() -> {
                    slide("radius", 4, 1, 48);
                    slide("strength", 100, 1, 100);
                })
                .waitTicks(5)
                .run(() -> point(new Vec3(X + 20.5, GROUND + 5.5, 210.0)))
                .waitTicks(10)
                .screenshotStep("sculpt-roughen-preview")
                .run(() -> {
                    double[] at = point(new Vec3(X + 20.5, GROUND + 5.5, 210.0));
                    screen().mouseClicked(at[0], at[1], 0);
                    screen().mouseReleased(at[0], at[1], 0);
                })
                .waitTicks(30)
                .screenshotStep("sculpt-roughened")
                .check("roughen-makes-irregular-wall-no-floaters", () -> {
                    List<String> f = new ArrayList<>();
                    int added = count(new BlockBox(new BlockPos(X + 16, GROUND + 1, 207),
                            new BlockPos(X + 24, GROUND + 9, 209)), Blocks.STONE);
                    int carved = count(new BlockBox(new BlockPos(X + 16, GROUND + 1, 210),
                            new BlockPos(X + 24, GROUND + 9, 210)), Blocks.AIR);
                    if (added == 0) f.add("roughen added nothing in front of the wall");
                    if (carved == 0) f.add("roughen carved nothing into the wall");
                    int floaters = SelfTest.onServer(p -> {
                        ServerLevel level = p.serverLevel();
                        int lone = 0;
                        for (BlockPos pos : BlockPos.betweenClosed(X + 15, GROUND + 1, 206, X + 25, GROUND + 10, 213)) {
                            if (!level.getBlockState(pos).is(Blocks.STONE)) continue;
                            boolean attached = false;
                            for (Direction dir : Direction.values()) {
                                if (!level.getBlockState(pos.relative(dir)).isAir()) {
                                    attached = true;
                                    break;
                                }
                            }
                            if (!attached) lone++;
                        }
                        return lone;
                    });
                    if (floaters > 0) f.add(floaters + " floating single stone block(s)");
                    return f;
                })
                .run(() -> press("undo"))
                .waitTicks(30)
                .check("undo-restores-roughened-wall", () -> expectCount(new BlockBox(
                        new BlockPos(X + 16, GROUND + 1, 207), new BlockPos(X + 24, GROUND + 9, 209)), Blocks.STONE, 0))
                // --- 5. Melt (mode of Smooth) wears away a spike, leaves the flat wall --------------
                .run(() -> {
                    press("smooth_mode.roughen"); // Mode: roughen -> melt
                    EditorSession.camera().place(new Vec3(X + 40.5, GROUND + 5.5, 197.0), 0, 3);
                })
                .waitTicks(10)
                .run(() -> slide("radius", 3, 1, 48))
                .waitTicks(5)
                .run(() -> {
                    double[] at = point(new Vec3(X + 40.5, GROUND + 5.5, 207.5));
                    screen().mouseClicked(at[0], at[1], 0);
                })
                .waitTicks(24)
                .run(() -> {
                    double[] at = point(new Vec3(X + 40.5, GROUND + 5.5, 207.5));
                    screen().mouseReleased(at[0], at[1], 0);
                })
                .waitTicks(30)
                .screenshotStep("sculpt-melted")
                .check("melt-removes-spike-keeps-flat-wall", () -> {
                    List<String> f = new ArrayList<>();
                    f.addAll(expectCount(new BlockBox(new BlockPos(X + 40, GROUND + 5, 207),
                            new BlockPos(X + 40, GROUND + 5, 209)), Blocks.AIR, 3));
                    f.addAll(expectCount(new BlockBox(new BlockPos(X + 38, GROUND + 3, 210),
                            new BlockPos(X + 42, GROUND + 7, 210)), Blocks.STONE, 25));
                    return f;
                })
                .run(() -> press("undo"))
                .waitTicks(30)
                .check("undo-restores-melted-spike", () -> expectCount(new BlockBox(
                        new BlockPos(X + 40, GROUND + 5, 207), new BlockPos(X + 40, GROUND + 5, 209)), Blocks.STONE, 3))
                // Reset Smooth mode back to smooth and close the editor
                .run(() -> press("smooth_mode.melt"))
                .waitTicks(5)
                .run(() -> key(GLFW.GLFW_KEY_ESCAPE))
                .waitTicks(5)
                .run(() -> key(GLFW.GLFW_KEY_ESCAPE))
                .waitTicks(10);
        return seq;
    }

    private static void buildStructures(ServerLevel level) {
        // Clear working area above ground
        for (BlockPos pos : BlockPos.betweenClosed(X - 8, GROUND + 1, 198, X + 50, GROUND + 14, 216)) {
            level.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState());
        }
        // Structure 1: vertical stone cliff (z=210..214) + overhang ceiling (y=GROUND+8..9, z=204..209)
        for (BlockPos pos : BlockPos.betweenClosed(X - 4, GROUND + 1, 210, X + 4, GROUND + 9, 214)) {
            level.setBlockAndUpdate(pos, Blocks.STONE.defaultBlockState());
        }
        for (BlockPos pos : BlockPos.betweenClosed(X - 4, GROUND + 8, 204, X + 4, GROUND + 9, 209)) {
            level.setBlockAndUpdate(pos, Blocks.STONE.defaultBlockState());
        }
        // Structure 2: flat stone wall for Roughen
        for (BlockPos pos : BlockPos.betweenClosed(X + 16, GROUND + 1, 210, X + 24, GROUND + 9, 213)) {
            level.setBlockAndUpdate(pos, Blocks.STONE.defaultBlockState());
        }
        // Structure 3: flat stone wall + 3-block spike sticking out north for Melt
        for (BlockPos pos : BlockPos.betweenClosed(X + 36, GROUND + 1, 210, X + 44, GROUND + 9, 213)) {
            level.setBlockAndUpdate(pos, Blocks.STONE.defaultBlockState());
        }
        for (int z = 207; z <= 209; z++) {
            level.setBlockAndUpdate(new BlockPos(X + 40, GROUND + 5, z), Blocks.STONE.defaultBlockState());
        }
    }
}
