package io.github.watdafawx.shapewright;

import io.github.watdafawx.shapewright.editor.BlockBox;
import io.github.watdafawx.shapewright.editor.client.EditorSession;
import io.github.watdafawx.shapewright.screen.BlockPickerScreen;
import io.github.watdafawx.shapewright.utilities.KeyBindings;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.level.block.state.properties.StairsShape;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;

import static io.github.watdafawx.shapewright.WorldEditorTest.*;

/**
 * In-game selftest for smoother ramps and roads with stairs and slabs, around x=2100 in the flat world.
 * Checks panel fit at the smallest GUI size (427x240), clear feedback for materials without steps,
 * Flatten slope gentle (slabs) and steep (stairs) ramps with previews, and a curved climbing Path road
 * with uphill and corner stairs, each undone cleanly in one step.
 */
final class StepsEditorTest {

    private static final int X = 2100;

    private StepsEditorTest() {}

    static SelfTest.Seq scenario() {
        SelfTest.Seq seq = new SelfTest.Seq("editor-steps");
        int[] savedW = {1280}, savedH = {720}, savedScale = {2};

        seq.onServerRun(p -> {
                    p.server.getGameRules().getRule(GameRules.RULE_RANDOMTICKING).set(0, p.server);
                    p.setGameMode(GameType.CREATIVE);
                    p.teleportTo(p.serverLevel(), X + 6.5, GROUND + 14, 186.5, 0, 45);
                    p.getAbilities().flying = true;
                    p.onUpdateAbilities();
                    prepareArea(p.serverLevel());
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
                // --- 1. Smallest GUI size (427x240) layout check for Flatten slope + steps and Path road ---
                .run(() -> {
                    var window = mc().getWindow();
                    savedW[0] = window.getScreenWidth();
                    savedH[0] = window.getScreenHeight();
                    savedScale[0] = mc().options.guiScale().get();
                    window.setWindowed(854, 480);
                    mc().options.guiScale().set(2);
                    mc().resizeDisplay();
                    key(GLFW.GLFW_KEY_2); // Flatten
                    EditorSession.camera().place(new Vec3(X + 6.5, GROUND + 14, 186.5), 0, 45);
                })
                .waitTicks(10)
                .run(() -> press("slope.off"))
                .waitTicks(5)
                .run(() -> press("steps"))
                .waitTicks(10)
                .screenshotStep("steps-flatten-427x240")
                .check("flatten-panel-fits-at-427x240", () -> checkPanelFits("flatten"))
                .run(() -> key(GLFW.GLFW_KEY_0)) // Path (Road)
                .waitTicks(5)
                .run(() -> press("steps"))
                .waitTicks(10)
                .screenshotStep("steps-path-427x240")
                .check("path-panel-fits-at-427x240", () -> checkPanelFits("path"))
                // Default Path mix (Gravel + Coarse Dirt) has no slabs or stairs: check clear warning
                .check("path-warns-when-road-has-no-steps", () -> {
                    Component status = EditorSession.status();
                    if (status == null) return List.of("expected warning status for gravel/coarse dirt road");
                    String msg = status.getString();
                    return msg.toLowerCase().contains("slab") || msg.toLowerCase().contains("stair")
                            ? List.of() : List.of("unexpected status: " + msg);
                })
                // Turn Path steps back off temporarily and restore window size for world tests
                .run(() -> {
                    press("steps");
                    mc().getWindow().setWindowed(savedW[0], savedH[0]);
                    mc().options.guiScale().set(savedScale[0]);
                    mc().resizeDisplay();
                })
                .waitTicks(10)
                // --- 2. Flatten slope: warn when material has no steps (Dirt), then pick Stone Bricks ---
                .run(() -> {
                    key(GLFW.GLFW_KEY_2);
                    press("steps.material");
                })
                .waitTicks(10)
                .run(() -> pickBlock("minecraft:dirt"))
                .waitTicks(10)
                .screenshotStep("steps-no-material-warning")
                .check("flatten-warns-when-material-has-no-steps", () -> {
                    Component status = EditorSession.status();
                    if (status == null) return List.of("expected warning status for dirt");
                    String msg = status.getString();
                    return msg.contains("Dirt") && msg.contains("no slab or stairs")
                            ? List.of() : List.of("unexpected status: " + msg);
                })
                .run(() -> press("steps.material"))
                .waitTicks(10)
                .run(() -> pickBlock("minecraft:stone_bricks"))
                .waitTicks(10)
                // --- 3. Flatten slope 1:2 gentle ramp (slabs + full blocks) ---
                .run(() -> {
                    clearSlopeFrom();
                    EditorSession.camera().place(new Vec3(X + 4.5, GROUND + 26, 204.5), 0, 90);
                    slide("radius", 3, 1, 48);
                    slide("smooth", 0, 0, 100);
                    slide("natural", 0, 0, 100);
                })
                .waitTicks(10)
                // Far end: top of pillar at (X + 8, GROUND + 4, 204)
                .run(() -> click(new Vec3(X + 8.5, GROUND + 5, 204.5)))
                .waitTicks(5)
                .run(() -> point(new Vec3(X + 0.5, GROUND + 1, 204.5)))
                .waitTicks(10)
                .screenshotStep("steps-gentle-ramp-preview");
        addDrag(seq, X, X + 8, GROUND + 1, 204);
        seq.waitTicks(30)
                .run(() -> EditorSession.camera().place(new Vec3(X + 4.5, GROUND + 10, 194.5), 0, 35))
                .waitTicks(10)
                .screenshotStep("steps-gentle-ramp-done")
                .check("gentle-ramp-places-slabs-and-full-blocks", () -> SelfTest.onServer(p -> {
                    ServerLevel level = p.serverLevel();
                    List<String> f = new ArrayList<>();
                    int slabs = 0, fulls = 0, stairs = 0;
                    for (int dx = 0; dx <= 8; dx++) {
                        for (int y = GROUND; y <= GROUND + 5; y++) {
                            BlockState s = level.getBlockState(new BlockPos(X + dx, y, 204));
                            if (s.is(Blocks.STONE_BRICK_SLAB) && s.getValue(SlabBlock.TYPE) == SlabType.BOTTOM) slabs++;
                            else if (s.is(Blocks.STONE_BRICKS)) fulls++;
                            else if (s.is(Blocks.STONE_BRICK_STAIRS)) stairs++;
                        }
                    }
                    if (slabs < 3) f.add("only " + slabs + " stone brick slabs on gentle 1:2 ramp");
                    if (fulls < 3) f.add("only " + fulls + " stone bricks on gentle 1:2 ramp");
                    if (stairs > 0) f.add("unexpected " + stairs + " stairs on gentle 1:2 ramp");
                    return f;
                }))
                .run(() -> press("undo"))
                .waitTicks(30)
                .check("undo-restores-gentle-ramp", () -> expectCount(
                        new BlockBox(new BlockPos(X, GROUND + 1, 201), new BlockPos(X + 7, GROUND + 5, 207)),
                        Blocks.STONE_BRICK_SLAB, 0))
                // --- 4. Flatten slope 1:1 steep ramp (uphill stairs) ---
                .run(() -> {
                    // Clear previous far end and pick steep pillar at (X + 4, GROUND + 4, 214)
                    press("slope.from");
                    EditorSession.camera().place(new Vec3(X + 2.5, GROUND + 22, 214.5), 0, 90);
                })
                .waitTicks(10)
                .run(() -> click(new Vec3(X + 4.5, GROUND + 5, 214.5)))
                .waitTicks(5)
                .run(() -> point(new Vec3(X + 0.5, GROUND + 1, 214.5)))
                .waitTicks(10)
                .screenshotStep("steps-steep-ramp-preview");
        addDrag(seq, X, X + 4, GROUND + 1, 214);
        seq.waitTicks(30)
                .run(() -> EditorSession.camera().place(new Vec3(X + 2.5, GROUND + 10, 204.5), 0, 35))
                .waitTicks(10)
                .screenshotStep("steps-steep-ramp-done")
                .check("steep-ramp-places-uphill-stairs", () -> SelfTest.onServer(p -> {
                    ServerLevel level = p.serverLevel();
                    List<String> f = new ArrayList<>();
                    int eastStairs = 0;
                    for (int dx = 1; dx <= 4; dx++) {
                        BlockState s = level.getBlockState(new BlockPos(X + dx, GROUND + dx, 214));
                        if (s.is(Blocks.STONE_BRICK_STAIRS) && s.getValue(StairBlock.FACING) == Direction.EAST
                                && s.getValue(StairBlock.HALF) == Half.BOTTOM) {
                            eastStairs++;
                        } else {
                            f.add("at dx=" + dx + " got " + s);
                        }
                    }
                    if (eastStairs < 3) f.add("only " + eastStairs + " east-facing stairs on steep ramp");
                    return f;
                }))
                .run(() -> press("undo"))
                .waitTicks(30)
                .check("undo-restores-steep-ramp", () -> expectCount(
                        new BlockBox(new BlockPos(X, GROUND + 1, 211), new BlockPos(X + 3, GROUND + 5, 217)),
                        Blocks.STONE_BRICK_STAIRS, 0))
                // Reset Flatten steps/slope toggles back to off
                .run(() -> {
                    press("steps");
                    press("slope.on");
                })
                .waitTicks(5)
                // --- 5. Path tool: turning climbing road with uphill and corner stairs ---
                .run(() -> {
                    key(GLFW.GLFW_KEY_0); // Path
                    EditorSession.camera().place(new Vec3(X + 28.5, GROUND + 20, 198.5), 0, 50);
                })
                .waitTicks(10)
                .run(() -> {
                    press("steps"); // Steps: ON
                    slide("path.width", 5, 1, 32);
                    slide("path.blend", 0, 0, 16);
                })
                .waitTicks(5)
                // Replace Paint slot 0 with Stone Bricks and clear slot 1
                .run(() -> clickPaintSlot(0))
                .waitTicks(10)
                .run(() -> pickBlock("minecraft:stone_bricks"))
                .waitTicks(10)
                .run(() -> clickPaintSlot(1))
                .waitTicks(10)
                .run(() -> pickNone())
                .waitTicks(10)
                // Add 3 climbing points turning 90 degrees (1:1): (X+22, GROUND, 206) -> (X+27, GROUND+5, 206) -> (X+27, GROUND+10, 211)
                .run(() -> click(new Vec3(X + 22.5, GROUND + 1, 206.5)))
                .run(() -> click(new Vec3(X + 27.5, GROUND + 6, 206.5)))
                .run(() -> click(new Vec3(X + 27.5, GROUND + 11, 211.5)))
                .waitTicks(20)
                .screenshotStep("steps-road-turn-preview")
                .run(() -> press("path.build"))
                .waitTicks(30)
                .screenshotStep("steps-road-turn-done")
                .check("turning-road-places-uphill-and-corner-stairs", () -> SelfTest.onServer(p -> {
                    ServerLevel level = p.serverLevel();
                    List<String> f = new ArrayList<>();
                    int stairs = 0, corners = 0;
                    for (BlockPos pos : BlockPos.betweenClosed(X + 19, GROUND, 203, X + 32, GROUND + 12, 216)) {
                        BlockState s = level.getBlockState(pos);
                        if (s.is(Blocks.STONE_BRICK_STAIRS)) {
                            stairs++;
                            if (s.getValue(StairBlock.SHAPE) != StairsShape.STRAIGHT) corners++;
                        }
                    }
                    if (stairs < 10) f.add("only " + stairs + " stairs on turning road");
                    if (corners < 1) f.add("no corner stairs where the climbing road turns");
                    return f;
                }))
                .run(() -> press("undo"))
                .waitTicks(30)
                .check("undo-restores-turning-road", () -> expectCount(
                        new BlockBox(new BlockPos(X + 19, GROUND + 1, 203), new BlockPos(X + 32, GROUND + 12, 216)),
                        Blocks.STONE_BRICK_STAIRS, 0))
                // Turn Path steps back off and close the editor cleanly
                .run(() -> press("steps"))
                .waitTicks(5)
                .run(() -> key(GLFW.GLFW_KEY_ESCAPE))
                .waitTicks(5)
                .run(() -> key(GLFW.GLFW_KEY_ESCAPE))
                .waitTicks(10);
        return seq;
    }

    private static void prepareArea(ServerLevel level) {
        for (BlockPos pos : BlockPos.betweenClosed(X - 4, GROUND + 1, 198, X + 36, GROUND + 14, 220)) {
            level.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState());
        }
        for (BlockPos pos : BlockPos.betweenClosed(X - 4, GROUND, 198, X + 36, GROUND, 220)) {
            level.setBlockAndUpdate(pos, Blocks.GRASS_BLOCK.defaultBlockState());
        }
        // Pillar for 1:2 gentle ramp far end: (X + 8, GROUND + 4, 204)
        for (int y = GROUND + 1; y <= GROUND + 4; y++) {
            level.setBlockAndUpdate(new BlockPos(X + 8, y, 204),
                    (y == GROUND + 4 ? Blocks.GRASS_BLOCK : Blocks.DIRT).defaultBlockState());
        }
        // Pillar for 1:1 steep ramp far end: (X + 4, GROUND + 4, 214)
        for (int y = GROUND + 1; y <= GROUND + 4; y++) {
            level.setBlockAndUpdate(new BlockPos(X + 4, y, 214),
                    (y == GROUND + 4 ? Blocks.GRASS_BLOCK : Blocks.DIRT).defaultBlockState());
        }
        // Pillars for the turning climbing Path road
        for (int y = GROUND + 1; y <= GROUND + 5; y++) {
            level.setBlockAndUpdate(new BlockPos(X + 27, y, 206),
                    (y == GROUND + 5 ? Blocks.GRASS_BLOCK : Blocks.DIRT).defaultBlockState());
        }
        for (int y = GROUND + 1; y <= GROUND + 10; y++) {
            level.setBlockAndUpdate(new BlockPos(X + 27, y, 211),
                    (y == GROUND + 10 ? Blocks.GRASS_BLOCK : Blocks.DIRT).defaultBlockState());
        }
    }

    private static List<String> checkPanelFits(String name) {
        Screen s = screen();
        if (s == null) return List.of(name + ": no screen");
        List<String> f = new ArrayList<>();
        int bottomBar = s.height - 20;
        for (var child : s.children()) {
            if (!(child instanceof AbstractWidget w) || !w.visible) continue;
            // Skip bottom bar widgets (Stop and Speed slider)
            if (w.getY() >= bottomBar) continue;
            if (w.getY() + w.getHeight() > bottomBar) {
                f.add(name + ": widget '" + w.getMessage().getString() + "' ends at y="
                        + (w.getY() + w.getHeight()) + " overlapping bottom bar at y=" + bottomBar
                        + " (screen " + s.width + "x" + s.height + ")");
            }
            if (w.getX() < 0 || w.getX() + w.getWidth() > s.width) {
                f.add(name + ": widget '" + w.getMessage().getString() + "' runs off horizontally");
            }
        }
        return f;
    }

    private static void clearSlopeFrom() {
        Screen s = screen();
        if (s == null) return;
        String prefix = text("slope.from").split(" ")[0];
        for (var child : s.children()) {
            if (child instanceof AbstractWidget w && w.visible && w.active
                    && w.getMessage().getString().split(" ")[0].equals(prefix)) {
                double x = w.getX() + w.getWidth() / 2.0, y = w.getY() + w.getHeight() / 2.0;
                s.mouseClicked(x, y, 0);
                s.mouseReleased(x, y, 0);
                return;
            }
        }
    }

    private static void addDrag(SelfTest.Seq seq, int fromX, int toX, double y, int z) {
        seq.run(() -> {
            double[] start = point(new Vec3(fromX + 0.5, y, z + 0.5));
            screen().mouseClicked(start[0], start[1], 0);
        }).waitTicks(3);
        for (int x = fromX + 1; x <= toX; x++) {
            int stepX = x;
            seq.run(() -> point(new Vec3(stepX + 0.5, y, z + 0.5))).waitTicks(3);
        }
        seq.run(() -> {
            double[] end = point(new Vec3(toX + 0.5, y, z + 0.5));
            screen().mouseReleased(end[0], end[1], 0);
        });
    }

    private static void click(Vec3 at) {
        double[] p = point(at);
        screen().mouseClicked(p[0], p[1], 0);
        screen().mouseReleased(p[0], p[1], 0);
    }

    /** Clicks the Nth PaintSlot in the Path panel (sorted top to bottom). */
    private static void clickPaintSlot(int index) {
        Screen s = screen();
        List<AbstractWidget> slots = new ArrayList<>();
        for (var child : s.children()) {
            if (child instanceof AbstractWidget w && w.getClass().getSimpleName().equals("PaintSlot")) slots.add(w);
        }
        if (index >= slots.size()) {
            SelfTest.fail("editor-steps", "no PaintSlot " + index);
            return;
        }
        AbstractWidget slot = slots.get(index);
        double x = slot.getX() + slot.getWidth() / 2.0, y = slot.getY() + slot.getHeight() / 2.0;
        s.mouseClicked(x, y, 0);
        s.mouseReleased(x, y, 0);
    }

    /** Types a block id into BlockPickerScreen and clicks the first grid cell. */
    private static void pickBlock(String query) {
        Screen s = screen();
        if (!(s instanceof BlockPickerScreen)) {
            SelfTest.fail("editor-steps", "expected BlockPickerScreen, got " + s);
            return;
        }
        for (var child : s.children()) {
            if (child instanceof EditBox box) {
                box.setValue(query);
                break;
            }
        }
        int panelW = Math.min(s.width - 16, 700);
        int panelH = Math.min(s.height - 16, 460);
        int gridX = (s.width - panelW) / 2 + 6;
        int gridY = (s.height - panelH) / 2 + 42;
        s.mouseClicked(gridX + 10, gridY + 10, 0);
        s.mouseReleased(gridX + 10, gridY + 10, 0);
    }

    private static void pickNone() {
        Screen s = screen();
        if (!(s instanceof BlockPickerScreen)) {
            SelfTest.fail("editor-steps", "expected BlockPickerScreen, got " + s);
            return;
        }
        String none = Component.translatable("shapewright.screen.picker_none").getString();
        for (var child : s.children()) {
            if (child instanceof AbstractWidget w && w.visible && w.getMessage().getString().equals(none)) {
                double x = w.getX() + w.getWidth() / 2.0, y = w.getY() + w.getHeight() / 2.0;
                s.mouseClicked(x, y, 0);
                s.mouseReleased(x, y, 0);
                return;
            }
        }
        SelfTest.fail("editor-steps", "no None button in BlockPickerScreen");
    }
}
