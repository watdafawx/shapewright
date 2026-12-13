package io.github.watdafawx.shapewright;

import io.github.watdafawx.shapewright.editor.BlockBox;
import io.github.watdafawx.shapewright.editor.Symmetry;
import io.github.watdafawx.shapewright.editor.client.EditorSession;
import io.github.watdafawx.shapewright.editor.client.HiddenBlocks;
import io.github.watdafawx.shapewright.editor.client.ViewAids;
import io.github.watdafawx.shapewright.editor.client.ViewPanel;
import io.github.watdafawx.shapewright.utilities.KeyBindings;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;

import static io.github.watdafawx.shapewright.WorldEditorTest.GROUND;
import static io.github.watdafawx.shapewright.WorldEditorTest.clickNamed;
import static io.github.watdafawx.shapewright.WorldEditorTest.count;
import static io.github.watdafawx.shapewright.WorldEditorTest.expectBox;
import static io.github.watdafawx.shapewright.WorldEditorTest.gui;
import static io.github.watdafawx.shapewright.WorldEditorTest.key;
import static io.github.watdafawx.shapewright.WorldEditorTest.mc;
import static io.github.watdafawx.shapewright.WorldEditorTest.point;
import static io.github.watdafawx.shapewright.WorldEditorTest.press;
import static io.github.watdafawx.shapewright.WorldEditorTest.screen;
import static io.github.watdafawx.shapewright.WorldEditorTest.text;
import static io.github.watdafawx.shapewright.WorldEditorTest.top;

/**
 * The editor's View button, at the smallest GUI: the ruler measures without selecting or painting, unseen blocks are
 * marked and read out, a dark room lights up, and all of it is gone when the editor closes.
 */
final class ViewEditorTest {

    private static final BlockPos A = new BlockPos(1797, GROUND, 200), B = new BlockPos(1803, GROUND, 208),
            C = new BlockPos(1806, GROUND + 3, 204);
    private static final BlockPos BARRIER = new BlockPos(1796, GROUND + 1, 204), LIGHT = new BlockPos(1797, GROUND + 1, 204),
            VOID = new BlockPos(1798, GROUND + 1, 204);
    private static final BlockBox SELECTED = new BlockBox(new BlockPos(1797, GROUND, 209), new BlockPos(1799, GROUND, 211));
    /** A sealed stone room, no light in it. */
    private static final BlockPos ROOM = new BlockPos(1812, GROUND + 1, 196), ROOM_END = new BlockPos(1818, GROUND + 5, 202);
    private static final Vec3 VIEW = new Vec3(1794.5, GROUND + 14, 188), IN_ROOM = new Vec3(1815.5, GROUND + 3.3, 197.2);

    private ViewEditorTest() {}

    static SelfTest.Seq scenario() {
        SelfTest.Seq seq = new SelfTest.Seq("editor-view");
        int[] window = {0, 0, 0};
        double[] gamma = {0};
        seq.onServerRun(p -> {
                    p.setGameMode(GameType.CREATIVE);
                    build(p.serverLevel());
                    p.teleportTo(p.serverLevel(), 1800.5, GROUND + 8, 190.5, 0, 45);
                    p.getAbilities().flying = true;
                    p.onUpdateAbilities();
                })
                .waitTicks(SelfTest.SETTLE)
                .run(() -> {
                    window[0] = mc().getWindow().getScreenWidth();
                    window[1] = mc().getWindow().getScreenHeight();
                    window[2] = mc().options.guiScale().get();
                    mc().getWindow().setWindowed(854, 480);
                    mc().options.guiScale().set(2);
                    mc().resizeDisplay();
                    gamma[0] = mc().options.gamma().get();
                    mc().player.getAbilities().flying = true;
                    mc().getToasts().clear();
                    mc().gui.getChat().clearMessages(false);
                    key(KeyBindings.openWorldEditor.getKey().getValue());
                })
                .waitTicks(10)
                .run(() -> {
                    EditorSession.camera().place(VIEW, 0, 45);
                    EditorSession.select(SELECTED);
                })
                // Clicks go by the client's blocks, which follow the teleport at their own pace
                .waitUntil(() -> !mc().level.getBlockState(A).isAir() && !mc().level.getBlockState(B).isAir()
                        && !mc().level.getBlockState(C).isAir(), 400, "the ground to measure never reached the client")
                .waitTicks(10)
                .run(() -> press("view"))
                .waitTicks(5)
                .check("view-panel-opens", () -> {
                    List<String> f = new ArrayList<>(layout());
                    if (screen().width != 427 || screen().height != 240) f.add("GUI is " + screen().width + "x" + screen().height);
                    if (ViewAids.measuring()) f.add("the ruler is on by itself");
                    if (has("fill")) f.add("the tool's panel is still up");
                    return f;
                })
                // The ruler: three points, and not a block or the selection touched
                .run(() -> press("view.ruler"))
                .waitTicks(3)
                .run(() -> {
                    click(top(A));
                    click(top(B));
                    click(top(C));
                })
                .waitTicks(3)
                .run(() -> point(new Vec3(1800.5, GROUND + 1, 206.5)))
                .waitTicks(5)
                .check("ruler-measures", () -> {
                    List<String> f = new ArrayList<>(expectPoints(A, B, C));
                    f.addAll(expectBox(SELECTED));
                    return f;
                })
                .run(() -> key(GLFW.GLFW_KEY_DELETE))
                .waitTicks(20)
                .check("delete-takes-back-a-point-not-blocks", () -> {
                    List<String> f = new ArrayList<>(expectPoints(A, B));
                    if (count(SELECTED, Blocks.GRASS_BLOCK) != 9) f.add("the selection was deleted");
                    return f;
                })
                .run(() -> clickNamed(text("view.back")))
                .waitTicks(2)
                .check("take-back-button", () -> expectPoints(A))
                .run(() -> clickNamed(text("view.clear")))
                .waitTicks(2)
                .check("clear-button", ViewEditorTest::expectPoints)
                // A drag neither draws a box
                .run(() -> drag(top(A), top(B)))
                .waitTicks(3)
                .check("a-drag-selects-nothing", () -> expectBox(SELECTED))
                .run(() -> key(GLFW.GLFW_KEY_ESCAPE))
                .waitTicks(2)
                .check("escape-clears-first", () -> {
                    List<String> f = new ArrayList<>(expectPoints());
                    if (!ViewAids.measuring()) f.add("the ruler went off");
                    return f;
                })
                .run(() -> key(GLFW.GLFW_KEY_ESCAPE))
                .waitTicks(2)
                .check("escape-closes-the-panel", () -> {
                    List<String> f = new ArrayList<>(expectBox(SELECTED));
                    if (ViewAids.measuring() || !has("fill")) f.add("the View panel is still up");
                    if (!EditorSession.isOpen()) f.add("the editor closed");
                    return f;
                })
                // With a brush in hand, a click and a drag must not raise the ground
                .run(() -> key(GLFW.GLFW_KEY_3))
                .run(() -> press("view"))
                .run(() -> press("view.ruler"))
                .waitTicks(3)
                .run(() -> {
                    click(top(A));
                    drag(top(B), top(A));
                })
                .waitTicks(20)
                .check("measuring-does-not-paint", () -> {
                    List<String> f = new ArrayList<>(expectPoints(A, B));
                    BlockBox above = new BlockBox(new BlockPos(1790, GROUND + 1, 196), new BlockPos(1803, GROUND + 1, 202));
                    int air = count(above, Blocks.AIR);
                    if (air != above.volume()) f.add((above.volume() - air) + " blocks were raised");
                    return f;
                })
                .run(() -> key(GLFW.GLFW_KEY_1))
                .waitTicks(3)
                .check("a-tool-ends-the-ruler-and-keeps-the-line", () -> {
                    List<String> f = new ArrayList<>(expectPoints(A, B));
                    if (ViewAids.measuring() || !has("fill")) f.add("still measuring");
                    return f;
                })
                // Many legs: the panel must still fit
                .run(() -> {
                    press("view");
                    press("view.ruler");
                    clickNamed(text("view.clear"));
                })
                .waitTicks(3)
                .run(() -> {
                    for (int i = 0; i < 9; i++) click(top(new BlockPos(1797 + i, GROUND, 197 + i % 2 * 4)));
                })
                .waitTicks(5)
                .check("many-legs-fit", () -> {
                    List<String> f = new ArrayList<>(layout());
                    if (ViewAids.points().size() != 9) f.add(ViewAids.points().size() + " points, not 9");
                    return f;
                })
                .run(() -> clickNamed(text("view.clear")))
                // Markers
                .run(() -> press("view.hidden"))
                .waitTicks(15)
                .check("unseen-blocks-are-marked", () -> {
                    List<BlockPos> found = HiddenBlocks.found().stream().map(HiddenBlocks.Found::pos).toList();
                    return found.size() == 3 && found.containsAll(List.of(BARRIER, LIGHT, VOID)) ? List.of()
                            : List.of("marked " + found);
                })
                // A light block has no outline to hit, but its marker can be measured to
                .run(() -> {
                    click(top(A));
                    click(gui(Vec3.atCenterOf(LIGHT)));
                })
                .waitTicks(3)
                .check("ruler-reaches-a-light-block", () -> expectPoints(A, LIGHT))
                .run(() -> {
                    clickNamed(text("view.clear"));
                    press("view.ruler");
                    press("view.info");
                })
                .waitTicks(3)
                .run(() -> point(Vec3.atCenterOf(LIGHT)))
                .waitTicks(5)
                .check("readout-names-a-light-block", () -> expectSaid(Blocks.LIGHT.getName().getString(), LIGHT))
                .run(() -> point(new Vec3(C.getX() + 0.5, C.getY() + 1, C.getZ() + 0.5)))
                .waitTicks(5)
                .check("readout-names-a-block", () -> expectSaid(Blocks.GOLD_BLOCK.getName().getString(), C))
                // The dark room
                .run(() -> EditorSession.camera().place(IN_ROOM, 0, 20))
                .waitTicks(20)
                .run(() -> SelfTest.screenshot("dark-room-before"))
                .waitTicks(3)
                .run(() -> press("view.bright"))
                .waitTicks(20)
                .check("dark-room-lit", () -> {
                    List<String> f = new ArrayList<>(unchanged(gamma[0]));
                    if (!mc().player.hasEffect(MobEffects.NIGHT_VISION)) f.add("not lit");
                    if (SelfTest.onServer(p -> p.hasEffect(MobEffects.NIGHT_VISION))) f.add("the server's player has it too");
                    return f;
                })
                // The smallest screen with the symmetry buttons at their widest
                .run(() -> {
                    EditorSession.camera().place(VIEW, 0, 45);
                    clickNamed(text("symmetry.none"));
                })
                .waitTicks(5)
                .check("top-bar-fits", ViewEditorTest::layout)
                .run(() -> {
                    Symmetry.Mode[] modes = Symmetry.Mode.values();
                    for (int i = 1; i < modes.length; i++) {
                        clickNamed(text("symmetry." + modes[i].name().toLowerCase(java.util.Locale.ROOT)));
                        screen().render(new net.minecraft.client.gui.GuiGraphics(mc(), mc().renderBuffers().bufferSource()),
                                0, 0, 0);
                    }
                })
                .waitTicks(3)
                // Closing puts it all back
                .run(() -> press("close"))
                .waitTicks(10)
                .check("closing-puts-it-back", () -> {
                    List<String> f = new ArrayList<>(unchanged(gamma[0]));
                    if (EditorSession.isOpen()) f.add("the editor is still up");
                    if (mc().player.hasEffect(MobEffects.NIGHT_VISION)) f.add("still lit");
                    if (mc().options.hideGui) f.add("the HUD is still hidden");
                    if (!ViewAids.points().isEmpty()) f.add("the ruler kept its points");
                    return f;
                })
                .run(() -> key(KeyBindings.openWorldEditor.getKey().getValue()))
                .waitTicks(10)
                .check("brightness-is-remembered", () -> {
                    List<String> f = new ArrayList<>();
                    if (!mc().player.hasEffect(MobEffects.NIGHT_VISION)) f.add("not lit on opening again");
                    if (ViewAids.measuring() || !has("fill")) f.add("the View panel opened by itself");
                    return f;
                })
                // Switch everything off again for the next run of the editor
                .run(() -> {
                    press("view");
                    press("view.bright");
                    press("view.hidden");
                    press("view.info");
                })
                .waitTicks(5)
                .check("switched-off", () -> mc().player.hasEffect(MobEffects.NIGHT_VISION) ? List.of("still lit") : List.of())
                .run(() -> {
                    EditorSession.select(null);
                    key(KeyBindings.openWorldEditor.getKey().getValue());
                    mc().getWindow().setWindowed(window[0], window[1]);
                    mc().options.guiScale().set(window[2]);
                    mc().resizeDisplay();
                })
                .waitTicks(10);
        return seq;
    }

    private static void build(ServerLevel level) {
        for (int y = 1; y <= 3; y++) level.setBlockAndUpdate(new BlockPos(1806, GROUND + y, 204), Blocks.GOLD_BLOCK.defaultBlockState());
        level.setBlockAndUpdate(BARRIER, Blocks.BARRIER.defaultBlockState());
        level.setBlockAndUpdate(LIGHT, Blocks.LIGHT.defaultBlockState());
        level.setBlockAndUpdate(VOID, Blocks.STRUCTURE_VOID.defaultBlockState());
        for (BlockPos pos : BlockPos.betweenClosed(ROOM, ROOM_END)) {
            boolean wall = pos.getX() == ROOM.getX() || pos.getX() == ROOM_END.getX() || pos.getY() == ROOM.getY()
                    || pos.getY() == ROOM_END.getY() || pos.getZ() == ROOM.getZ() || pos.getZ() == ROOM_END.getZ();
            level.setBlockAndUpdate(pos, (wall ? Blocks.STONE_BRICKS : Blocks.AIR).defaultBlockState());
        }
        level.setBlockAndUpdate(new BlockPos(1814, GROUND + 2, 201), Blocks.CRAFTING_TABLE.defaultBlockState());
        level.setBlockAndUpdate(new BlockPos(1816, GROUND + 2, 201), Blocks.BOOKSHELF.defaultBlockState());
    }

    private static void click(double[] at) {
        screen().mouseClicked(at[0], at[1], 0);
        screen().mouseReleased(at[0], at[1], 0);
    }

    private static void drag(double[] from, double[] to) {
        screen().mouseClicked(from[0], from[1], 0);
        screen().mouseDragged(to[0], to[1], 0, to[0] - from[0], to[1] - from[1]);
        screen().mouseReleased(to[0], to[1], 0);
    }

    private static List<String> expectPoints(BlockPos... points) {
        return ViewAids.points().equals(List.of(points)) ? List.of()
                : List.of("points " + ViewAids.points() + ", not " + List.of(points));
    }

    private static List<String> expectSaid(String name, BlockPos at) {
        List<String> want = List.of(name, at.getX() + ", " + at.getY() + ", " + at.getZ(), "Plains");
        return ViewPanel.said().equals(want) ? List.of() : List.of("read out " + ViewPanel.said() + ", not " + want);
    }

    private static List<String> unchanged(double gamma) {
        return mc().options.gamma().get() == gamma ? List.of()
                : List.of("brightness setting went from " + gamma + " to " + mc().options.gamma().get());
    }

    private static boolean has(String key) {
        String label = text(key);
        return screen().children().stream().anyMatch(child -> child instanceof AbstractWidget w && w.visible
                && w.getMessage().getString().split(" ")[0].equals(label));
    }

    /** No widget lies on another or off the screen. */
    private static List<String> layout() {
        List<AbstractWidget> widgets = screen().children().stream()
                .filter(child -> child instanceof AbstractWidget w && w.visible).map(child -> (AbstractWidget) child).toList();
        List<String> f = new ArrayList<>();
        for (int i = 0; i < widgets.size(); i++) {
            AbstractWidget a = widgets.get(i);
            if (a.getX() < 0 || a.getY() < 0 || a.getRight() > screen().width || a.getBottom() > screen().height) {
                f.add(a.getMessage().getString() + " is off the screen");
            }
            for (AbstractWidget b : widgets.subList(i + 1, widgets.size())) {
                if (a.getX() < b.getRight() && b.getX() < a.getRight() && a.getY() < b.getBottom() && b.getY() < a.getBottom()) {
                    f.add(a.getMessage().getString() + " lies on " + b.getMessage().getString());
                }
            }
        }
        return f;
    }
}
