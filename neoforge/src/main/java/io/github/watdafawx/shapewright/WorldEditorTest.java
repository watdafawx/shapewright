package io.github.watdafawx.shapewright;

import io.github.watdafawx.shapewright.editor.BlockBox;
import io.github.watdafawx.shapewright.editor.client.EditorSession;
import io.github.watdafawx.shapewright.utilities.KeyBindings;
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
