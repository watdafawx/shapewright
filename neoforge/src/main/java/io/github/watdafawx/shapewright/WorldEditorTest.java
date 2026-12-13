package io.github.watdafawx.shapewright;

import io.github.watdafawx.shapewright.editor.BlockBox;
import io.github.watdafawx.shapewright.editor.client.EditorSession;
import io.github.watdafawx.shapewright.utilities.KeyBindings;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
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
