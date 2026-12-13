package io.github.watdafawx.shapewright;

import io.github.watdafawx.shapewright.editor.BlockBox;
import io.github.watdafawx.shapewright.editor.client.EditorSession;
import io.github.watdafawx.shapewright.utilities.KeyBindings;
import io.github.watdafawx.shapewright.shape.SchematicLibrary;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.glfw.GLFW;

import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/**
 * The world editor, driven as a player would: the hotkey opens it, a box is dragged on the ground from the
 * air, a face is pulled, and the fill, undo and delete buttons are pressed. The server world is the judge.
 */
final class WorldEditorTest {

    /** Ground of the flat scratch world. */
    private static final int GROUND = -61;
    private static final BlockPos FROM = new BlockPos(200, GROUND, 200), TO = new BlockPos(206, GROUND, 206);
    private static final Vec3 VIEW = new Vec3(203.5, GROUND + 12, 192);

    private WorldEditorTest() {}

    static SelfTest.Seq scenario() {
        SelfTest.Seq seq = new SelfTest.Seq("world-editor");
        Vec3[] stood = {null};
        float[] yaw = {0};
        Vec3[] camera = {null};
        seq.onServerRun(p -> {
                    // Grass under a fill would turn to dirt on a random tick
                    p.server.getGameRules().getRule(GameRules.RULE_RANDOMTICKING).set(0, p.server);
                    p.setGameMode(GameType.CREATIVE);
                    p.teleportTo(p.serverLevel(), 203.5, GROUND + 8, 190.5, 0, 45);
                    p.getAbilities().flying = true;
                    p.onUpdateAbilities();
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
                .check("editor-opens-on-its-key", () -> {
                    List<String> f = new ArrayList<>();
                    if (!EditorSession.isOpen() || mc().screen == null) f.add("the editor did not open");
                    if (!mc().options.hideGui) f.add("the HUD is still on");
                    if (mc().gameRenderer.getMainCamera().isDetached()) f.add("the player's own head is drawn around the view");
                    return f;
                })
                .run(() -> {
                    stood[0] = mc().player.position();
                    EditorSession.camera().place(VIEW, 0, 45);
                })
                .waitTicks(10)
                .check("camera-is-detached", () -> {
                    List<String> f = new ArrayList<>();
                    Vec3 drawn = mc().gameRenderer.getMainCamera().getPosition();
                    if (drawn.distanceTo(VIEW) > 0.01) f.add("the view is at " + drawn + ", not " + VIEW);
                    if (mc().player.position().distanceTo(stood[0]) > 0.5) f.add("the player moved");
                    if (!mc().gameRenderer.getMainCamera().isDetached()) f.add("the player is not drawn from outside");
                    return f;
                })
                .run(() -> {
                    double[] a = top(FROM), b = top(TO);
                    screen().mouseClicked(a[0], a[1], 0);
                    screen().mouseDragged(b[0], b[1], 0, b[0] - a[0], b[1] - a[1]);
                    screen().mouseReleased(b[0], b[1], 0);
                })
                .waitTicks(5)
                .check("drag-selects-ground", () -> expectBox(new BlockBox(FROM, TO)))
                // The middle of the top face, dragged up three blocks
                .run(() -> {
                    Vec3 face = new Vec3(203.5, GROUND + 1, 203.5);
                    double[] a = gui(face), b = gui(face.add(0, 3, 0));
                    screen().mouseClicked(a[0], a[1], 0);
                    screen().mouseDragged(b[0], b[1], 0, b[0] - a[0], b[1] - a[1]);
                    screen().mouseReleased(b[0], b[1], 0);
                })
                .waitTicks(5)
                .check("face-pulled-up", () -> expectBox(new BlockBox(FROM, TO.above(3))))
                .run(() -> press("air_only_toggle"))
                .waitTicks(5)
                .run(() -> press("fill"))
                .waitTicks(30)
                .check("fill-air-only", () -> {
                    List<String> f = new ArrayList<>();
                    int stone = count(new BlockBox(FROM.above(), TO.above(3)), Blocks.STONE);
                    if (stone != 147) f.add(stone + " stone above the ground, not 147");
                    int grass = count(new BlockBox(FROM, TO), Blocks.GRASS_BLOCK);
                    if (grass != 49) f.add("only " + grass + " of 49 grass left");
                    return f;
                })
                .run(() -> press("undo"))
                .waitTicks(30)
                .check("undo-takes-it-back", () -> expectCount(new BlockBox(FROM.above(), TO.above(3)), Blocks.STONE, 0))
                .run(() -> press("redo"))
                .waitTicks(30)
                .check("redo-puts-it-back", () -> expectCount(new BlockBox(FROM.above(), TO.above(3)), Blocks.STONE, 147))
                .check("counts-follow-the-edit", () -> hasButton("delete_count", "196"))
                .run(() -> press("delete"))
                .waitTicks(30)
                .check("delete-empties-the-box", () -> expectCount(new BlockBox(FROM, TO.above(3)), Blocks.AIR, 196))
                .run(() -> press("undo"))
                .waitTicks(30)
                // Right drag turns the view, the wheel flies along the pointer
                .run(() -> {
                    yaw[0] = EditorSession.camera().yaw();
                    camera[0] = EditorSession.camera().position();
                    screen().mouseClicked(300, 100, 1);
                    screen().mouseDragged(340, 100, 1, 40, 0);
                    screen().mouseReleased(340, 100, 1);
                    screen().mouseScrolled(300, 100, 0, 1);
                })
                .waitTicks(5)
                .check("look-and-dolly", () -> {
                    List<String> f = new ArrayList<>();
                    if (Math.abs(EditorSession.camera().yaw() - yaw[0]) < 5) f.add("right drag did not turn the view");
                    if (EditorSession.camera().position().distanceTo(camera[0]) < 0.5) f.add("the wheel did not move the view");
                    return f;
                })
                // Inside the ground: the chunks around must still draw
                .run(() -> EditorSession.camera().place(new Vec3(203.5, GROUND - 1.5, 195), 0, -15))
                .waitTicks(20)
                .screenshotStep("camera-under-ground")
                .run(() -> press("history"))
                .waitTicks(15)
                .screenshotStep("history-over-editor")
                .run(() -> mc().screen.onClose())
                .waitTicks(10)
                .check("history-returns-to-the-editor", () -> {
                    List<String> f = new ArrayList<>();
                    if (!EditorSession.isOpen() || mc().screen == null
                            || !mc().screen.getTitle().getString().equals(text("title"))) f.add("not back in the editor");
                    return f;
                })
                // A big edit: progress shows, the game stays up, one undo
                .run(() -> {
                    EditorSession.select(new BlockBox(new BlockPos(160, GROUND + 1, 210), new BlockPos(239, GROUND + 40, 289)));
                    EditorSession.camera().place(VIEW, 0, 20);
                    key(GLFW.GLFW_KEY_F);
                })
                .waitTicks(30)
                .screenshotStep("big-box-framed")
                .run(() -> press("fill"))
                .waitTicks(8)
                .screenshotStep("big-fill-running")
                .waitTicks(100)
                .check("big-fill", () -> expectCount(big(), Blocks.STONE, 256_000))
                .run(() -> press("undo"))
                .waitTicks(100)
                .check("big-undo", () -> expectCount(big(), Blocks.STONE, 0))
                // --- brushes: a hill with a tree on it, flattened by dragging across it ----------------------
                .onServerRun(p -> hill(p.serverLevel()))
                .run(() -> {
                    EditorSession.select(null);
                    EditorSession.camera().place(new Vec3(240.5, GROUND + 18, 194), 0, 45);
                    key(GLFW.GLFW_KEY_2);
                })
                .waitTicks(30)
                .run(() -> point(new Vec3(240.5, GROUND + 5, 210.5)))
                .waitTicks(10)
                .screenshotStep("flatten-preview")
                .run(() -> {
                    double[] at = point(new Vec3(232.5, GROUND + 1, 210.5));
                    screen().mouseClicked(at[0], at[1], 0);
                });
        for (int x = 233; x <= 247; x++) {
            int to = x;
            seq.run(() -> point(new Vec3(to + 0.5, GROUND + 1, 210.5))).waitTicks(3);
        }
        seq.run(() -> {
                    double[] at = point(new Vec3(247.5, GROUND + 1, 210.5));
                    screen().mouseReleased(at[0], at[1], 0);
                })
                .waitTicks(30)
                .check("flatten-levels-the-hill", () -> {
                    List<String> f = new ArrayList<>(expectCount(new BlockBox(new BlockPos(236, GROUND + 1, 209),
                            new BlockPos(244, GROUND + 8, 211)), Blocks.AIR, 9 * 8 * 3));
                    f.addAll(expectCount(new BlockBox(new BlockPos(236, GROUND, 209), new BlockPos(244, GROUND, 211)),
                            Blocks.GRASS_BLOCK, 27));
                    return f;
                })
                .run(() -> press("undo"))
                .waitTicks(30)
                .check("undo-brings-the-hill-back", () -> {
                    List<String> f = new ArrayList<>(expectCount(one(240, GROUND + 4, 210), Blocks.GRASS_BLOCK, 1));
                    f.addAll(expectCount(one(240, GROUND + 7, 210), Blocks.OAK_LEAVES, 1));
                    return f;
                })
                // Raise: held still on level ground, it keeps building
                .run(() -> key(GLFW.GLFW_KEY_3))
                .waitTicks(5)
                .run(() -> {
                    double[] at = point(new Vec3(228.5, GROUND + 1, 205.5));
                    screen().mouseClicked(at[0], at[1], 0);
                })
                .waitTicks(30)
                .run(() -> {
                    double[] at = point(new Vec3(228.5, GROUND + 1, 205.5));
                    screen().mouseReleased(at[0], at[1], 0);
                })
                .waitTicks(30)
                .screenshotStep("raised")
                .check("raise-builds-up", () -> {
                    int high = SelfTest.onServer(p -> {
                        int y = GROUND;
                        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
                        for (int x = 222; x <= 234; x++) {
                            for (int z = 199; z <= 211; z++) {
                                while (!p.serverLevel().getBlockState(pos.set(x, y + 1, z)).isAir()) y++;
                            }
                        }
                        return y - GROUND;
                    });
                    return high >= 3 ? List.of() : List.of("only " + high + " blocks higher");
                })
                // The pointer did not move, so the brush must not have crept toward the camera
                .check("raise-stays-put", () -> expectCount(new BlockBox(new BlockPos(222, GROUND + 1, 193),
                        new BlockPos(234, GROUND + 3, 197)), Blocks.AIR, 13 * 3 * 5))
                .run(() -> press("undo"))
                .waitTicks(30)
                .check("undo-takes-the-mound-away", () -> expectCount(new BlockBox(new BlockPos(222, GROUND + 1, 199),
                        new BlockPos(232, GROUND + 6, 209)), Blocks.AIR, 11 * 6 * 11))
                // Paint: one dab
                .run(() -> key(GLFW.GLFW_KEY_6))
                .waitTicks(5)
                .run(() -> {
                    double[] at = point(new Vec3(228.5, GROUND + 1, 205.5));
                    screen().mouseClicked(at[0], at[1], 0);
                    screen().mouseReleased(at[0], at[1], 0);
                })
                .waitTicks(30)
                .screenshotStep("painted")
                .check("paint-repaints-the-surface", () -> {
                    int left = count(new BlockBox(new BlockPos(226, GROUND, 203), new BlockPos(230, GROUND, 207)),
                            Blocks.GRASS_BLOCK);
                    return left == 0 ? List.of() : List.of(left + " of the middle 25 are still grass");
                })
                .run(() -> press("undo"))
                .waitTicks(30)
                // --- wand, combine, move and lasso: a wall and a small slab standing apart ------------------
                .onServerRun(p -> wall(p.serverLevel()))
                .run(() -> {
                    key(GLFW.GLFW_KEY_7);
                    EditorSession.camera().place(new Vec3(264, GROUND + 14, 196), 0, 50);
                })
                .waitTicks(30)
                .run(() -> click(new Vec3(262.5, GROUND + 3.5, 210)))
                .waitTicks(5)
                .check("wand-takes-the-wall", () -> expectSize(15))
                .run(() -> press("combine.replace"))
                .run(() -> click(new Vec3(269.5, GROUND + 2, 210.5)))
                .waitTicks(5)
                .check("wand-adds-the-slab", () -> expectSize(19))
                .run(() -> press("combine.add"))
                .run(() -> click(new Vec3(269.5, GROUND + 2, 210.5)))
                .waitTicks(5)
                .check("wand-takes-the-slab-away", () -> expectSize(15))
                // On round to adding: a button shows its new label a frame after the click
                .run(() -> press("combine.subtract"))
                .waitTicks(2)
                .run(() -> press("combine.intersect"))
                .waitTicks(2)
                .run(() -> press("combine.replace"))
                .waitTicks(2)
                .run(() -> click(new Vec3(269.5, GROUND + 2, 210.5)))
                .waitTicks(30)
                .check("both-are-selected", () -> expectSize(19))
                .screenshotStep("wand-mask")
                .run(() -> press("combine.add"))
                .waitTicks(2)
                .run(() -> press("combine.subtract"))
                .waitTicks(2)
                .run(() -> press("combine.intersect"))
                // Only the selected blocks go, though the box around them holds the ground between
                .run(() -> press("delete"))
                .waitTicks(30)
                .check("delete-follows-the-shape", () -> {
                    List<String> f = new ArrayList<>(expectCount(WALL, Blocks.STONE_BRICKS, 0));
                    f.addAll(expectCount(SLAB, Blocks.COBBLESTONE, 0));
                    f.addAll(expectCount(new BlockBox(new BlockPos(260, GROUND, 210), new BlockPos(270, GROUND, 211)),
                            Blocks.GRASS_BLOCK, 22));
                    return f;
                })
                .run(() -> press("undo"))
                .waitTicks(30)
                // Move: the red arrow pulled four blocks along x, so the wall lands partly on itself
                .run(() -> key(GLFW.GLFW_KEY_9))
                .waitTicks(10)
                .screenshotStep("move-gizmo")
                .run(() -> {
                    BlockBox box = EditorSession.selection();
                    Vec3 centre = new Vec3(box.min().getX() + box.sizeX() / 2.0, box.min().getY() + box.sizeY() / 2.0,
                            box.min().getZ() + box.sizeZ() / 2.0);
                    double length = Math.max(1, EditorSession.camera().position().distanceTo(centre) * 0.16);
                    double[] a = gui(centre.add(length * 0.9, 0, 0)), b = gui(centre.add(length * 0.9 + 4, 0, 0));
                    screen().mouseClicked(a[0], a[1], 0);
                    screen().mouseDragged(b[0], b[1], 0, b[0] - a[0], b[1] - a[1]);
                    screen().mouseReleased(b[0], b[1], 0);
                })
                .waitTicks(10)
                .screenshotStep("move-ghost")
                .run(() -> key(GLFW.GLFW_KEY_ENTER))
                .waitTicks(30)
                .check("move-carries-the-shape", () -> {
                    List<String> f = new ArrayList<>(expectCount(shifted(WALL, 4), Blocks.STONE_BRICKS, 15));
                    f.addAll(expectCount(new BlockBox(new BlockPos(260, GROUND + 1, 210), new BlockPos(263, GROUND + 3, 210)),
                            Blocks.AIR, 12));
                    f.addAll(expectCount(shifted(SLAB, 4), Blocks.COBBLESTONE, 4));
                    f.addAll(expectCount(SLAB, Blocks.COBBLESTONE, 0));
                    BlockBox now = EditorSession.selection();
                    if (now.min().getX() != 264) f.add("the selection stayed at " + now.min());
                    return f;
                })
                .run(() -> press("undo"))
                .waitTicks(30)
                .check("undo-brings-them-back", () -> {
                    List<String> f = new ArrayList<>(expectCount(WALL, Blocks.STONE_BRICKS, 15));
                    f.addAll(expectCount(SLAB, Blocks.COBBLESTONE, 4));
                    return f;
                })
                // Turn a copy of the wall alone
                .run(() -> {
                    EditorSession.select(WALL);
                    press("copy");
                })
                .run(() -> {
                    key(GLFW.GLFW_KEY_R);
                    key(GLFW.GLFW_KEY_PAGE_UP);
                    key(GLFW.GLFW_KEY_PAGE_UP);
                    key(GLFW.GLFW_KEY_PAGE_UP);
                })
                .waitTicks(10)
                .screenshotStep("turn-ghost")
                .run(() -> press("apply"))
                .waitTicks(30)
                .check("turned-copy", () -> {
                    List<String> f = new ArrayList<>(expectCount(WALL, Blocks.STONE_BRICKS, 15));
                    f.addAll(expectCount(new BlockBox(new BlockPos(262, GROUND + 4, 208), new BlockPos(262, GROUND + 6, 212)),
                            Blocks.STONE_BRICKS, 15));
                    return f;
                })
                .run(() -> press("undo"))
                .waitTicks(30)
                // Lasso: seen from straight above, a loop inside the slab's outline takes its four tops
                .run(() -> {
                    press("copy");
                    EditorSession.select(null);
                    key(GLFW.GLFW_KEY_8);
                    EditorSession.camera().place(new Vec3(270, GROUND + 14, 211), 0, 90);
                })
                .waitTicks(30)
                .run(() -> {
                    double y = GROUND + 2;
                    Vec3[] corners = {new Vec3(269.2, y, 210.2), new Vec3(270.8, y, 210.2), new Vec3(270.8, y, 211.8),
                            new Vec3(269.2, y, 211.8)};
                    double[] first = gui(corners[0]);
                    screen().mouseClicked(first[0], first[1], 0);
                    for (int i = 1; i < 4; i++) {
                        double[] to = gui(corners[i]);
                        screen().mouseDragged(to[0], to[1], 0, 1, 1);
                    }
                    double[] end = gui(corners[3]);
                    screen().mouseReleased(end[0], end[1], 0);
                })
                .waitTicks(10)
                .screenshotStep("lasso-picked")
                .check("lasso-takes-what-is-in-the-loop", () -> {
                    List<String> f = new ArrayList<>(expectSize(4));
                    f.addAll(expectBox(SLAB));
                    return f;
                })
                // --- copy, cut, paste and save --------------------------------------------------------------
                // The wall is copied and stood, turned, on the ground in the middle of the view
                .run(() -> {
                    key(GLFW.GLFW_KEY_1);
                    EditorSession.select(WALL);
                })
                .waitTicks(5)
                .run(() -> press("clip.copy"))
                .run(() -> EditorSession.camera().place(new Vec3(250.5, GROUND + 14, 225.5), 0, 90))
                .waitTicks(20)
                // A button press pastes at what the pointer is over
                .run(() -> point(new Vec3(250.5, GROUND + 1, 225.5)))
                .waitTicks(5)
                .run(() -> press("paste"))
                .run(() -> key(GLFW.GLFW_KEY_R))
                .waitTicks(10)
                .screenshotStep("paste-ghost")
                .run(() -> key(GLFW.GLFW_KEY_ENTER))
                .waitTicks(30)
                .check("paste-puts-the-copy-down", () -> {
                    BlockBox pasted = new BlockBox(new BlockPos(250, GROUND + 1, 223), new BlockPos(250, GROUND + 3, 227));
                    List<String> f = new ArrayList<>(expectCount(pasted, Blocks.STONE_BRICKS, 15));
                    f.addAll(expectCount(WALL, Blocks.STONE_BRICKS, 15));
                    f.addAll(expectBox(pasted));
                    return f;
                })
                .run(() -> press("undo"))
                .waitTicks(30)
                // Cut takes the slab away, paste brings it here
                .run(() -> EditorSession.select(SLAB))
                .waitTicks(5)
                .run(() -> press("clip.cut"))
                .waitTicks(30)
                .check("cut-takes-it-out", () -> expectCount(SLAB, Blocks.COBBLESTONE, 0))
                .run(() -> press("paste"))
                .waitTicks(5)
                .run(() -> press("paste"))
                .waitTicks(30)
                .check("cut-copy-is-pasted", () -> expectCount(new BlockBox(new BlockPos(249, GROUND + 1, 224),
                        new BlockPos(250, GROUND + 1, 225)), Blocks.COBBLESTONE, 4))
                .run(() -> press("undo"))
                .waitTicks(20)
                .run(() -> press("undo"))
                .waitTicks(30)
                .check("undo-undoes-cut-and-paste", () -> expectCount(SLAB, Blocks.COBBLESTONE, 4))
                .run(() -> {
                    try {
                        Files.deleteIfExists(SchematicLibrary.EXPORT_FOLDER.resolve("editor_test.schem"));
                    } catch (IOException e) {
                        SelfTest.fail("world-editor", "cannot clear the old save: " + e);
                    }
                    EditorSession.select(WALL);
                })
                .waitTicks(5)
                .run(() -> press("save"))
                .waitTicks(5)
                .run(() -> type("save.name", "editor test"))
                .waitTicks(5)
                .screenshotStep("save-row")
                .run(() -> press("save.confirm"))
                .waitTicks(5)
                .check("save-writes-a-schematic", () ->
                        Files.exists(SchematicLibrary.EXPORT_FOLDER.resolve("editor_test.schem")) ? List.of()
                                : List.of("no editor_test.schem"))
                // --- mix, mask and paths --------------------------------------------------------------------
                .onServerRun(p -> mound(p.serverLevel()))
                .run(() -> {
                    key(GLFW.GLFW_KEY_1);
                    EditorSession.select(PATCH);
                    EditorSession.camera().place(new Vec3(292.5, GROUND + 18, 188), 0, 45);
                })
                .waitTicks(20)
                .run(() -> press("air_only"))
                .run(() -> press("mix"))
                .waitTicks(10)
                .screenshotStep("mix-selected")
                .run(() -> press("fill"))
                .waitTicks(30)
                .check("fill-puts-down-the-mix", () -> {
                    int gravel = count(PATCH, Blocks.GRAVEL), dirt = count(PATCH, Blocks.COARSE_DIRT);
                    return gravel > 40 && dirt > 40 && gravel + dirt == 441 ? List.of()
                            : List.of(gravel + " gravel and " + dirt + " coarse dirt of 441");
                })
                .run(() -> press("undo"))
                .waitTicks(30)
                .run(() -> press("mix"))
                .run(() -> press("mask.closed"))
                .waitTicks(5)
                .screenshotStep("mask-open")
                // Nothing at the ground's height may be touched: delete has nothing left to do
                .run(() -> type("mask.min_y", String.valueOf(GROUND + 1)))
                .waitTicks(5)
                .run(() -> press("delete"))
                .waitTicks(30)
                .check("mask-holds-the-ground", () -> expectCount(PATCH, Blocks.GRASS_BLOCK, 441))
                .run(() -> press("mask.clear"))
                .waitTicks(5)
                .run(() -> press("mask.open"))
                // A road over the mound, with a bend
                .run(() -> {
                    key(GLFW.GLFW_KEY_0);
                    EditorSession.camera().place(new Vec3(290, GROUND + 18, 206), 0, 52);
                })
                .waitTicks(20)
                .run(() -> click(new Vec3(282.5, GROUND + 1, 222.5)))
                .run(() -> click(new Vec3(290.5, GROUND + 3, 222.5)))
                .run(() -> click(new Vec3(298.5, GROUND + 1, 228.5)))
                .waitTicks(5)
                // The middle point was clicked on top of the mound: take it down to the ground
                .run(() -> {
                    click(new Vec3(290.5, GROUND + 3.25, 222.5));
                    key(GLFW.GLFW_KEY_PAGE_DOWN);
                    key(GLFW.GLFW_KEY_PAGE_DOWN);
                })
                .waitTicks(20)
                .screenshotStep("road-preview")
                .run(() -> key(GLFW.GLFW_KEY_ENTER))
                .waitTicks(30)
                .screenshotStep("road-built")
                .check("road-is-laid-and-cuts-the-mound", () -> {
                    List<String> f = new ArrayList<>(expectCount(one(290, GROUND + 1, 222), Blocks.AIR, 1));
                    f.addAll(expectCount(one(290, GROUND + 2, 222), Blocks.AIR, 1));
                    f.addAll(expectCount(one(282, GROUND, 222), Blocks.GRASS_BLOCK, 0));
                    f.addAll(expectCount(one(290, GROUND, 222), Blocks.GRASS_BLOCK, 0));
                    return f;
                })
                .run(() -> press("undo"))
                .waitTicks(30)
                .check("undo-takes-the-road-up", () -> {
                    List<String> f = new ArrayList<>(expectCount(one(290, GROUND + 2, 222), Blocks.GRASS_BLOCK, 1));
                    f.addAll(expectCount(one(282, GROUND, 222), Blocks.GRASS_BLOCK, 1));
                    return f;
                })
                // A sagging tube between two points of the ground, lifted
                .run(() -> press("path.mode.road"))
                .waitTicks(5)
                .run(() -> click(new Vec3(282.5, GROUND + 1, 232.5)))
                .run(() -> {
                    for (int i = 0; i < 5; i++) key(GLFW.GLFW_KEY_PAGE_UP);
                })
                .run(() -> click(new Vec3(298.5, GROUND + 1, 232.5)))
                .run(() -> {
                    for (int i = 0; i < 5; i++) key(GLFW.GLFW_KEY_PAGE_UP);
                })
                .waitTicks(20)
                .screenshotStep("tube-preview")
                .run(() -> press("path.build"))
                .waitTicks(30)
                .check("tube-hangs-between-its-points", () -> {
                    int blocks = count(new BlockBox(new BlockPos(282, GROUND + 1, 231), new BlockPos(298, GROUND + 7, 233)),
                            Blocks.AIR);
                    int placed = 17 * 7 * 3 - blocks;
                    return placed >= 17 ? List.of() : List.of("only " + placed + " blocks in the tube");
                })
                .run(() -> press("undo"))
                .waitTicks(30)
                .run(() -> press("path.mode.tube"))
                .run(() -> key(GLFW.GLFW_KEY_6))
                .waitTicks(10)
                .screenshotStep("paint-panel")
                // World gen: a hole in the ground and a block above it, far from the other work
                .onServerRun(p -> damage(p.serverLevel()))
                .run(() -> {
                    key(GLFW.GLFW_KEY_1);
                    EditorSession.select(DAMAGED);
                    EditorSession.camera().place(new Vec3(248, GROUND + 22, 228), 0, 45);
                })
                .waitTicks(20)
                .run(() -> press("regen.closed"))
                .waitTicks(5)
                .run(() -> press("regen.go"))
                .waitTicks(100)
                .screenshotStep("regenerated")
                .check("world-gen-puts-the-ground-back", () -> restored())
                .run(() -> press("undo"))
                .waitTicks(30)
                .check("undo-reopens-the-hole", () -> expectCount(DAMAGED, Blocks.GOLD_BLOCK, 1))
                .run(() -> press("regen.area.selection"))
                .waitTicks(10)
                .screenshotStep("regen-chunks-outline")
                .run(() -> press("regen.go"))
                .waitTicks(150)
                .check("whole-chunks-are-regenerated", () -> restored())
                .run(() -> press("undo"))
                .waitTicks(60)
                .run(() -> press("regen.area.chunks"))
                .run(() -> press("regen.open"))
                // The selection itself: grown, shrunk and thinned, in the air where nothing is touched
                .run(() -> {
                    key(GLFW.GLFW_KEY_1);
                    EditorSession.select(AIRY);
                })
                .waitTicks(5)
                .run(() -> press("adjust.closed"))
                .waitTicks(5)
                .screenshotStep("adjust-open")
                .run(() -> press("adjust.grow"))
                .check("grow-adds-a-block-all-round", () -> expectSize(125))
                .run(() -> press("adjust.shrink"))
                .check("shrink-takes-it-off", () -> expectBox(AIRY))
                .run(() -> press("adjust.shell"))
                .check("shell-is-hollow", () -> expectSize(26))
                .run(() -> EditorSession.select(AIRY))
                .run(() -> press("adjust.edges"))
                .check("edges-are-the-frame", () -> expectSize(20))
                .run(() -> EditorSession.select(AIRY))
                .run(() -> press("adjust.floor"))
                .check("floor-is-the-bottom", () -> expectSize(9))
                .run(() -> press("adjust.open"))
                // Freehand: a ball of radius 3 pressed onto flat ground, from straight above
                .run(() -> {
                    EditorSession.select(null);
                    key(GLFW.GLFW_KEY_8);
                    EditorSession.camera().place(new Vec3(250.5, GROUND + 14, 200.5), 0, 90);
                })
                .waitTicks(30)
                .run(() -> press("lasso_draw.loop"))
                .run(() -> point(new Vec3(250.5, GROUND + 1, 200.5)))
                .waitTicks(10)
                .run(() -> click(new Vec3(250.5, GROUND + 1, 200.5)))
                .waitTicks(10)
                .screenshotStep("freehand-picked")
                .check("freehand-takes-the-ball", () -> expectSize(108))
                .run(() -> press("surface"))
                .run(() -> EditorSession.select(null))
                .run(() -> click(new Vec3(250.5, GROUND + 1, 200.5)))
                .check("freehand-surface-only", () -> expectSize(37))
                // New selection, then add, then take away
                .run(() -> press("combine.replace"))
                .waitTicks(3)
                .run(() -> press("combine.add"))
                .waitTicks(3)
                .run(() -> click(new Vec3(250.5, GROUND + 1, 200.5)))
                .check("freehand-takes-away", () -> expectSize(0))
                .run(() -> press("combine.subtract"))
                .waitTicks(3)
                .run(() -> press("combine.intersect"))
                .waitTicks(3)
                .run(() -> press("surface"))
                .run(() -> press("lasso_draw.brush"))
                // Symmetry: the line goes through the block in the middle of the view, x = 270
                .run(() -> {
                    key(GLFW.GLFW_KEY_1);
                    EditorSession.select(null);
                    EditorSession.camera().place(new Vec3(270.5, GROUND + 20, 250.5), 0, 90);
                })
                .waitTicks(20)
                .run(() -> press("symmetry.none"))
                .waitTicks(3)
                .run(() -> {
                    EditorSession.select(new BlockBox(new BlockPos(265, GROUND + 1, 250), new BlockPos(266, GROUND + 1, 250)));
                    EditorSession.camera().place(new Vec3(270.5, GROUND + 14, 236), 0, 45);
                })
                .waitTicks(20)
                .run(() -> press("fill"))
                .waitTicks(30)
                .screenshotStep("symmetry-filled")
                .check("fill-is-mirrored", () -> {
                    List<String> f = new ArrayList<>(expectCount(MIRRORED, Blocks.STONE, 4));
                    f.addAll(expectCount(one(274, GROUND + 1, 250), Blocks.STONE, 1));
                    f.addAll(expectCount(one(275, GROUND + 1, 250), Blocks.STONE, 1));
                    return f;
                })
                .run(() -> press("undo"))
                .waitTicks(30)
                .check("undo-takes-both-sides", () -> expectCount(MIRRORED, Blocks.STONE, 0))
                // On round to quarter turns
                .run(() -> press("symmetry.none"))
                .waitTicks(3)
                .run(() -> press("symmetry.none"))
                .waitTicks(3)
                .run(() -> press("symmetry.none"))
                .waitTicks(3)
                .run(() -> press("symmetry.none"))
                .waitTicks(3)
                .run(() -> EditorSession.select(one(272, GROUND + 1, 250)))
                .waitTicks(5)
                .run(() -> press("fill"))
                .waitTicks(30)
                .screenshotStep("symmetry-quarters")
                .check("fill-is-turned-four-ways", () -> {
                    List<String> f = new ArrayList<>(expectCount(MIRRORED, Blocks.STONE, 4));
                    f.addAll(expectCount(one(270, GROUND + 1, 252), Blocks.STONE, 1));
                    f.addAll(expectCount(one(268, GROUND + 1, 250), Blocks.STONE, 1));
                    f.addAll(expectCount(one(270, GROUND + 1, 248), Blocks.STONE, 1));
                    return f;
                })
                .run(() -> press("undo"))
                .waitTicks(30)
                .run(() -> press("symmetry.none"))
                .waitTicks(3)
                .check("symmetry-is-off-again", () -> hasButton("symmetry.none", ""))
                // Stacking: a single block, stepped on by its own width the way the camera looks (south)
                .onServerRun(p -> p.serverLevel().setBlockAndUpdate(STACK, Blocks.GOLD_BLOCK.defaultBlockState()))
                .run(() -> {
                    key(GLFW.GLFW_KEY_1);
                    EditorSession.select(new BlockBox(STACK, STACK));
                    EditorSession.camera().place(new Vec3(280.5, GROUND + 14, 236), 0, 45);
                })
                .waitTicks(20)
                .run(() -> key(GLFW.GLFW_KEY_9))
                .waitTicks(5)
                .run(() -> press("beside"))
                .run(() -> slide("copies", 4, 1, 32))
                .waitTicks(10)
                .screenshotStep("stack-ghost")
                .run(() -> key(GLFW.GLFW_KEY_ENTER))
                .waitTicks(30)
                .check("four-are-stacked", () -> expectCount(new BlockBox(STACK, STACK.south(4)), Blocks.GOLD_BLOCK, 5))
                .run(() -> press("undo"))
                .waitTicks(30)
                // Draining water let into the ground
                .onServerRun(p -> {
                    for (BlockPos pos : BlockPos.betweenClosed(POND.min(), POND.max())) {
                        p.serverLevel().setBlockAndUpdate(pos, Blocks.WATER.defaultBlockState());
                    }
                })
                .run(() -> {
                    key(GLFW.GLFW_KEY_1);
                    EditorSession.select(POND);
                })
                .waitTicks(10)
                .run(() -> press("adjust.closed"))
                .waitTicks(5)
                .screenshotStep("drain-button")
                .run(() -> press("drain"))
                .waitTicks(30)
                .check("the-water-is-gone", () -> expectCount(POND, Blocks.AIR, 3))
                .run(() -> press("undo"))
                .waitTicks(30)
                .check("undo-brings-the-water-back", () -> expectCount(POND, Blocks.WATER, 3))
                // Counting: the pond and one block of the grass beside it
                .run(() -> EditorSession.select(new BlockBox(POND.min(), POND.max().east())))
                .waitTicks(10)
                .run(() -> press("analyze"))
                .waitTicks(10)
                .screenshotStep("analyze")
                .check("water-and-grass-are-counted", () -> {
                    List<String> missing = new ArrayList<>(hasRow(Blocks.WATER, 3));
                    missing.addAll(hasRow(Blocks.GRASS_BLOCK, 1));
                    return missing;
                })
                .run(() -> clickRow(Blocks.WATER))
                .waitTicks(5)
                .check("a-row-sets-up-replace", () -> EditorSession.replaceFrom() == Blocks.WATER && EditorSession.isOpen()
                        ? List.of() : List.of("replace is " + EditorSession.replaceFrom()))
                .run(() -> EditorSession.select(POND))
                .waitTicks(5)
                // A ramp: from the top of a block of earth 8 high, down to the flat 16 away
                .onServerRun(p -> {
                    for (BlockPos pos : BlockPos.betweenClosed(249, GROUND + 1, 269, 251, GROUND + 8, 271)) {
                        p.serverLevel().setBlockAndUpdate(pos,
                                (pos.getY() == GROUND + 8 ? Blocks.GRASS_BLOCK : Blocks.DIRT).defaultBlockState());
                    }
                })
                .run(() -> {
                    EditorSession.select(null);
                    key(GLFW.GLFW_KEY_2);
                    EditorSession.camera().place(new Vec3(258.5, GROUND + 34, 270.5), 0, 90);
                })
                .waitTicks(20)
                .run(() -> press("slope.off"))
                .waitTicks(5)
                .run(() -> slide("radius", 4, 1, 48))
                .run(() -> slide("smooth", 0, 0, 100))
                .run(() -> slide("natural", 0, 0, 100))
                .run(() -> click(new Vec3(250.5, GROUND + 9, 270.5)))
                .waitTicks(5)
                .run(() -> point(new Vec3(266.5, GROUND + 1, 270.5)))
                .waitTicks(10)
                .screenshotStep("slope-preview")
                .run(() -> {
                    double[] at = point(new Vec3(266.5, GROUND + 1, 270.5));
                    screen().mouseClicked(at[0], at[1], 0);
                })
                .waitTicks(3)
                .run(() -> point(new Vec3(264.5, GROUND + 1, 270.5)))
                .waitTicks(3)
                .run(() -> point(new Vec3(262.5, GROUND + 1, 270.5)))
                .waitTicks(3)
                .run(() -> point(new Vec3(260.5, GROUND + 1, 270.5)))
                .waitTicks(3)
                .run(() -> point(new Vec3(258.5, GROUND + 1, 270.5)))
                .waitTicks(3)
                .run(() -> point(new Vec3(256.5, GROUND + 1, 270.5)))
                .waitTicks(3)
                .run(() -> point(new Vec3(254.5, GROUND + 1, 270.5)))
                .waitTicks(3)
                .run(() -> point(new Vec3(252.5, GROUND + 1, 270.5)))
                .waitTicks(3)
                .run(() -> {
                    double[] at = point(new Vec3(252.5, GROUND + 1, 270.5));
                    screen().mouseReleased(at[0], at[1], 0);
                })
                .waitTicks(30)
                .screenshotStep("slope-done")
                .check("the-ramp-steps-down", () -> {
                    List<String> f = new ArrayList<>(expectCount(one(254, GROUND + 6, 270), Blocks.GRASS_BLOCK, 1));
                    f.addAll(expectCount(one(258, GROUND + 4, 270), Blocks.GRASS_BLOCK, 1));
                    f.addAll(expectCount(one(258, GROUND + 5, 270), Blocks.AIR, 1));
                    f.addAll(expectCount(one(262, GROUND + 2, 270), Blocks.GRASS_BLOCK, 1));
                    return f;
                })
                .run(() -> press("undo"))
                .waitTicks(30)
                .check("undo-takes-the-ramp-away", () -> expectCount(one(258, GROUND + 4, 270), Blocks.AIR, 1))
                .run(() -> press("slope.on"))
                .run(() -> key(GLFW.GLFW_KEY_1))
                // A desert in the middle of the flat
                .run(() -> {
                    EditorSession.select(BADLANDS);
                    EditorSession.camera().place(new Vec3(232.5, GROUND + 40, 270.5), 0, 90);
                })
                .waitTicks(20)
                .run(() -> press("biome"))
                .waitTicks(5)
                .run(() -> type("biome.search", "desert"))
                .waitTicks(5)
                .screenshotStep("biome-list")
                .run(() -> clickNamed(Component.translatable("biome.minecraft.desert").getString()))
                .waitTicks(30)
                .screenshotStep("biome-set")
                .check("the-client-sees-a-desert", () -> {
                    var biome = mc().level.getBiome(BADLANDS.min().offset(8, 3, 8));
                    return biome.is(net.minecraft.world.level.biome.Biomes.DESERT)
                            ? List.of() : List.of("biome is " + biome.unwrapKey().map(k -> k.location()).orElse(null));
                })
                .run(() -> press("undo"))
                .waitTicks(30)
                .check("undo-gives-the-old-biome-back", () -> mc().level.getBiome(BADLANDS.min().offset(8, 3, 8))
                        .is(net.minecraft.world.level.biome.Biomes.DESERT) ? List.of("still a desert") : List.of())
                .run(() -> press("adjust.open"))
                // Back to selecting for the rest
                .run(() -> {
                    key(GLFW.GLFW_KEY_1);
                    EditorSession.select(big());
                })
                .waitTicks(10)
                .run(() -> press("goto"))
                .waitTicks(20)
                .check("go-there-brings-the-player", () -> {
                    List<String> f = new ArrayList<>();
                    Vec3 eye = mc().player.getEyePosition(), view = EditorSession.camera().position();
                    if (eye.distanceTo(view) > 1.5) f.add("player's eye at " + eye + ", camera at " + view);
                    return f;
                })
                // Escape steps back: first the selection, then the editor
                .run(() -> key(GLFW.GLFW_KEY_ESCAPE))
                .waitTicks(5)
                .check("escape-clears-the-selection", () -> {
                    List<String> f = new ArrayList<>();
                    if (EditorSession.selection() != null) f.add("still selected");
                    if (!EditorSession.isOpen()) f.add("closed at once");
                    return f;
                })
                .run(() -> key(GLFW.GLFW_KEY_ESCAPE))
                .waitTicks(10)
                .check("escape-closes-and-restores", () -> {
                    List<String> f = new ArrayList<>();
                    if (EditorSession.isOpen() || mc().screen != null) f.add("the editor is still up");
                    if (mc().options.hideGui) f.add("the HUD stayed off");
                    Vec3 drawn = mc().gameRenderer.getMainCamera().getPosition();
                    if (drawn.distanceTo(mc().player.getEyePosition()) > 1) f.add("the view did not return to the player");
                    return f;
                });
        return seq;
    }

    /** A 5 wide, 3 high wall of bricks, and a 2 by 2 slab of cobble beside it. */
    private static final BlockBox WALL = new BlockBox(new BlockPos(260, GROUND + 1, 210), new BlockPos(264, GROUND + 3, 210));
    private static final BlockBox SLAB = new BlockBox(new BlockPos(269, GROUND + 1, 210), new BlockPos(270, GROUND + 1, 211));

    private static void wall(ServerLevel level) {
        BlockPos.betweenClosed(WALL.min(), WALL.max())
                .forEach(pos -> level.setBlockAndUpdate(pos, Blocks.STONE_BRICKS.defaultBlockState()));
        BlockPos.betweenClosed(SLAB.min(), SLAB.max())
                .forEach(pos -> level.setBlockAndUpdate(pos, Blocks.COBBLESTONE.defaultBlockState()));
    }

    private static BlockBox shifted(BlockBox box, int x) {
        return box.move(x, 0, 0);
    }

    private static void click(Vec3 at) {
        double[] gui = gui(at);
        screen().mouseClicked(gui[0], gui[1], 0);
        screen().mouseReleased(gui[0], gui[1], 0);
    }

    private static List<String> expectSize(long blocks) {
        var region = EditorSession.region();
        long got = region == null ? 0 : region.size();
        return got == blocks ? List.of() : List.of(got + " blocks selected, not " + blocks);
    }

    private static final BlockBox PATCH = new BlockBox(new BlockPos(282, GROUND, 196), new BlockPos(302, GROUND, 216));

    private static final BlockBox MIRRORED = new BlockBox(new BlockPos(262, GROUND + 1, 242), new BlockPos(278, GROUND + 1, 258));

    private static final BlockPos STACK = new BlockPos(280, GROUND + 1, 250);

    private static final BlockBox BADLANDS = new BlockBox(new BlockPos(224, GROUND - 3, 262), new BlockPos(239, GROUND + 6, 277));

    private static final BlockBox POND = new BlockBox(new BlockPos(284, GROUND, 250), new BlockPos(286, GROUND, 250));

    private static final BlockBox AIRY = new BlockBox(new BlockPos(340, GROUND + 10, 210), new BlockPos(342, GROUND + 12, 212));

    private static final BlockBox DAMAGED = new BlockBox(new BlockPos(248, GROUND, 248), new BlockPos(251, GROUND + 1, 251));

    private static void damage(ServerLevel level) {
        level.setBlockAndUpdate(new BlockPos(249, GROUND, 249), Blocks.AIR.defaultBlockState());
        level.setBlockAndUpdate(new BlockPos(250, GROUND + 1, 250), Blocks.GOLD_BLOCK.defaultBlockState());
    }

    private static List<String> restored() {
        List<String> f = new ArrayList<>(expectCount(DAMAGED, Blocks.GRASS_BLOCK, 16));
        f.addAll(expectCount(DAMAGED, Blocks.GOLD_BLOCK, 0));
        return f;
    }

    /** A two high hump where the road is to go. */
    private static void mound(ServerLevel level) {
        for (int x = 288; x <= 292; x++) {
            for (int z = 220; z <= 224; z++) {
                level.setBlockAndUpdate(new BlockPos(x, GROUND + 1, z), Blocks.DIRT.defaultBlockState());
                level.setBlockAndUpdate(new BlockPos(x, GROUND + 2, z), Blocks.GRASS_BLOCK.defaultBlockState());
            }
        }
    }

    /** Types into the editor's text field of that name. */
    private static void type(String key, String value) {
        for (var child : screen().children()) {
            if (child instanceof net.minecraft.client.gui.components.EditBox field
                    && field.getMessage().getString().equals(text(key))) {
                field.setValue(value);
                return;
            }
        }
        SelfTest.fail("world-editor", "no field " + key);
    }

    private static AbstractWidget row(Block block) {
        String name = block.getName().getString() + " ";
        for (var child : screen().children()) {
            if (child instanceof AbstractWidget w && w.getMessage().getString().startsWith(name)) return w;
        }
        return null;
    }

    private static List<String> hasRow(Block block, int count) {
        AbstractWidget row = row(block);
        String want = block.getName().getString() + " " + count;
        return row != null && row.getMessage().getString().equals(want) ? List.of()
                : List.of("no row \"" + want + "\"" + (row == null ? "" : ", but " + row.getMessage().getString()));
    }

    private static void clickNamed(String name) {
        for (var child : screen().children()) {
            if (child instanceof AbstractWidget w && w.getMessage().getString().equals(name)) {
                screen().mouseClicked(w.getX() + w.getWidth() / 2.0, w.getY() + w.getHeight() / 2.0, 0);
                return;
            }
        }
        SelfTest.fail("world-editor", "nothing called " + name);
    }

    private static void clickRow(Block block) {
        AbstractWidget row = row(block);
        if (row == null) {
            SelfTest.fail("world-editor", "no row for " + block);
            return;
        }
        double x = row.getX() + row.getWidth() / 2.0, y = row.getY() + row.getHeight() / 2.0;
        screen().mouseClicked(x, y, 0);
    }

    /** Clicks a slider where a value of it lies. */
    private static void slide(String key, int value, int min, int max) {
        String label = text(key).split(" ")[0];
        for (var child : screen().children()) {
            if (child instanceof net.minecraft.client.gui.components.AbstractSliderButton slider
                    && slider.getMessage().getString().startsWith(label)) {
                double x = slider.getX() + 4 + (slider.getWidth() - 8) * (value - min) / (double) (max - min);
                double y = slider.getY() + slider.getHeight() / 2.0;
                screen().mouseClicked(x, y, 0);
                screen().mouseReleased(x, y, 0);
                return;
            }
        }
        SelfTest.fail("world-editor", "no slider " + key);
    }

    /** A mound of dirt under grass, with a small tree on top. */
    private static void hill(ServerLevel level) {
        for (int x = -5; x <= 5; x++) {
            for (int z = -5; z <= 5; z++) {
                int high = (int) Math.round(Math.max(0, 4.4 - Math.sqrt(x * x + z * z)));
                for (int y = 0; y <= high; y++) {
                    level.setBlockAndUpdate(new BlockPos(240 + x, GROUND + y, 210 + z),
                            (y == high ? Blocks.GRASS_BLOCK : Blocks.DIRT).defaultBlockState());
                }
            }
        }
        for (int y = 5; y <= 6; y++) level.setBlockAndUpdate(new BlockPos(240, GROUND + y, 210), Blocks.OAK_LOG.defaultBlockState());
        level.setBlockAndUpdate(new BlockPos(240, GROUND + 7, 210), Blocks.OAK_LEAVES.defaultBlockState()
                .setValue(LeavesBlock.PERSISTENT, true));
    }

    /** Moves the game's idea of the pointer onto a point of the world. @return it in GUI coordinates */
    private static double[] point(Vec3 at) {
        double[] gui = gui(at);
        var window = mc().getWindow();
        try {
            for (var axis : new String[]{"xpos", "ypos"}) {
                var field = net.minecraft.client.MouseHandler.class.getDeclaredField(axis);
                field.setAccessible(true);
                field.setDouble(mc().mouseHandler, axis.equals("xpos")
                        ? gui[0] * window.getScreenWidth() / window.getGuiScaledWidth()
                        : gui[1] * window.getScreenHeight() / window.getGuiScaledHeight());
            }
        } catch (ReflectiveOperationException e) {
            SelfTest.fail("world-editor", "cannot place the pointer: " + e);
        }
        return gui;
    }

    private static BlockBox one(int x, int y, int z) {
        return new BlockBox(new BlockPos(x, y, z), new BlockPos(x, y, z));
    }

    private static Minecraft mc() {
        return Minecraft.getInstance();
    }

    private static Screen screen() {
        return mc().screen;
    }

    private static BlockBox big() {
        return new BlockBox(new BlockPos(160, GROUND + 1, 210), new BlockPos(239, GROUND + 40, 289));
    }

    /** A key tapped through the game's own keyboard handler. */
    private static void key(int key) {
        long window = mc().getWindow().getWindow();
        mc().keyboardHandler.keyPress(window, key, 0, GLFW.GLFW_PRESS, 0);
        mc().keyboardHandler.keyPress(window, key, 0, GLFW.GLFW_RELEASE, 0);
    }

    /** A point of the world in GUI coordinates. */
    private static double[] gui(Vec3 point) {
        double[] at = EditorSession.project(point);
        if (at == null) return new double[]{0, 0};
        return new double[]{(at[0] + 1) / 2 * screen().width, (1 - at[1]) / 2 * screen().height};
    }

    private static double[] top(BlockPos block) {
        return gui(new Vec3(block.getX() + 0.5, block.getY() + 1, block.getZ() + 0.5));
    }

    private static String text(String key) {
        return Component.translatable("shapewright.editor." + key).getString();
    }

    /** Clicks the editor button whose label starts with the verb of {@code key}. */
    private static void press(String key) {
        String label = key.equals("air_only_toggle") ? text("everything") : text(key);
        Screen screen = screen();
        if (screen != null) {
            for (var child : screen.children()) {
                if (child instanceof AbstractWidget w && w.visible && w.getMessage().getString().split(" ")[0]
                        .equals(label.split(" ")[0])) {
                    double x = w.getX() + w.getWidth() / 2.0, y = w.getY() + w.getHeight() / 2.0;
                    if (!w.active) SelfTest.fail("world-editor", "button " + key + " is greyed out");
                    screen.mouseClicked(x, y, 0);
                    screen.mouseReleased(x, y, 0);
                    return;
                }
            }
        }
        SelfTest.fail("world-editor", "no button " + key);
    }

    private static List<String> hasButton(String key, String count) {
        String label = Component.translatable("shapewright.editor." + key, count).getString();
        for (var child : screen().children()) {
            if (child instanceof AbstractWidget w && w.getMessage().getString().equals(label)) return List.of();
        }
        return List.of("no button reads " + label);
    }

    private static List<String> expectBox(BlockBox box) {
        BlockBox got = EditorSession.selection();
        return box.equals(got) ? List.of() : List.of("selected " + got + ", not " + box);
    }

    private static int count(BlockBox box, Block block) {
        return SelfTest.onServer(p -> {
            int n = 0;
            for (BlockPos pos : BlockPos.betweenClosed(box.min(), box.max())) {
                if (p.serverLevel().getBlockState(pos).is(block)) n++;
            }
            return n;
        });
    }

    private static List<String> expectCount(BlockBox box, Block block, int expected) {
        int n = count(box, block);
        return n == expected ? List.of() : List.of(n + " " + block.getName().getString() + ", not " + expected);
    }
}
