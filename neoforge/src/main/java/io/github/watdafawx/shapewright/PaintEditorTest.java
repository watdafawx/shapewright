package io.github.watdafawx.shapewright;

import io.github.watdafawx.shapewright.editor.BlockBox;
import io.github.watdafawx.shapewright.editor.client.EditorSession;
import io.github.watdafawx.shapewright.editor.server.EditorServer;
import io.github.watdafawx.shapewright.utilities.KeyBindings;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static io.github.watdafawx.shapewright.WorldEditorTest.GROUND;
import static io.github.watdafawx.shapewright.WorldEditorTest.clickNamed;
import static io.github.watdafawx.shapewright.WorldEditorTest.count;
import static io.github.watdafawx.shapewright.WorldEditorTest.key;
import static io.github.watdafawx.shapewright.WorldEditorTest.mc;
import static io.github.watdafawx.shapewright.WorldEditorTest.point;
import static io.github.watdafawx.shapewright.WorldEditorTest.press;
import static io.github.watdafawx.shapewright.WorldEditorTest.screen;
import static io.github.watdafawx.shapewright.WorldEditorTest.slide;
import static io.github.watdafawx.shapewright.WorldEditorTest.text;
import static io.github.watdafawx.shapewright.WorldEditorTest.type;

/**
 * The Paint brush's other two modes, at the smallest GUI: a little tree with a full chest is copied and scattered
 * by dragging, then a desert is painted over the flat with the biome brush. One undo takes each stroke back.
 */
final class PaintEditorTest {

    /** The chest under the tree that gets copied; its crown is 3 by 3 with gold on the east side. */
    private static final BlockPos CHEST = new BlockPos(2373, GROUND + 1, 201);
    private static final BlockBox TREE = new BlockBox(new BlockPos(2372, GROUND + 1, 200), new BlockPos(2374, GROUND + 5, 202));
    /** Where copies can land, the source left outside. */
    private static final BlockBox FIELD = new BlockBox(new BlockPos(2380, GROUND + 1, 190), new BlockPos(2425, GROUND + 6, 235));
    private static final int SPACING = 3;
    private static final BlockPos PAINTED = new BlockPos(2396, GROUND, 270), PAINTED_END = new BlockPos(2412, GROUND, 270);
    private static final Vec3 OVER_FIELD = new Vec3(2402, GROUND + 34, 184), OVER_PAINT = new Vec3(2404, GROUND + 34, 244);

    private PaintEditorTest() {}

    static SelfTest.Seq scenario() {
        SelfTest.Seq seq = new SelfTest.Seq("editor-paint");
        int[] window = {0, 0, 0};
        List<BlockPos> turned = new ArrayList<>();
        seq.onServerRun(p -> {
                    p.server.getGameRules().getRule(GameRules.RULE_RANDOMTICKING).set(0, p.server);
                    p.setGameMode(GameType.CREATIVE);
                    build(p.serverLevel());
                    p.teleportTo(p.serverLevel(), 2400.5, GROUND + 12, 230.5, 180, 45);
                    p.getAbilities().flying = true;
                    p.onUpdateAbilities();
                    // Whatever an earlier scenario copied
                    EditorServer.forget(p.getUUID());
                })
                .waitTicks(SelfTest.SETTLE)
                .run(() -> {
                    window[0] = mc().getWindow().getScreenWidth();
                    window[1] = mc().getWindow().getScreenHeight();
                    window[2] = mc().options.guiScale().get();
                    mc().getWindow().setWindowed(854, 480);
                    mc().options.guiScale().set(2);
                    mc().resizeDisplay();
                    mc().player.getAbilities().flying = true;
                    mc().getToasts().clear();
                    mc().gui.getChat().clearMessages(false);
                    forgetCopy();
                    EditorSession.select(null);
                    key(KeyBindings.openWorldEditor.getKey().getValue());
                })
                .waitTicks(10)
                .run(() -> {
                    EditorSession.camera().place(OVER_FIELD, 0, 52);
                    key(GLFW.GLFW_KEY_6);
                })
                .waitTicks(5)
                .check("blocks-panel-fits", PaintEditorTest::layout)
                .screenshotStep("paint-blocks")
                // --- scatter, with nothing copied -----------------------------------------------------------
                .run(() -> press("paint_mode.blocks"))
                .waitTicks(2)
                .run(() -> press("paint_mode.biome"))
                .waitTicks(5)
                .run(() -> point(new Vec3(2402.5, GROUND + 1, 212.5)))
                .waitTicks(5)
                .run(() -> click(new Vec3(2402.5, GROUND + 1, 212.5)))
                .waitTicks(20)
                .screenshotStep("scatter-nothing-copied")
                .check("scatter-says-nothing-is-copied", () -> {
                    List<String> f = new ArrayList<>(layout());
                    if (!text("scatter_nothing").equals(said())) f.add("the bar says " + said());
                    if (!chests().isEmpty()) f.add("something was scattered");
                    return f;
                })
                // --- copy the tree and scatter it -----------------------------------------------------------
                .run(() -> {
                    key(GLFW.GLFW_KEY_1);
                    EditorSession.select(TREE);
                })
                .waitTicks(5)
                .run(() -> press("clip.copy"))
                .waitTicks(10)
                .run(() -> key(GLFW.GLFW_KEY_6))
                .waitTicks(5)
                .run(() -> slide("radius", 16, 1, 48))
                .run(() -> slide("spacing", SPACING, 0, 32))
                .waitTicks(3)
                .run(() -> point(new Vec3(2400.5, GROUND + 1, 212.5)))
                .waitTicks(10)
                .screenshotStep("scatter-preview")
                .run(() -> {
                    double[] at = point(new Vec3(2400.5, GROUND + 1, 212.5));
                    screen().mouseClicked(at[0], at[1], 0);
                });
        drag(seq, new Vec3(2400.5, GROUND + 1, 212.5), new Vec3(2405.5, GROUND + 1, 212.5));
        seq.waitTicks(40)
                .screenshotStep("scattered")
                .check("copies-stand-apart-on-the-ground-and-empty", () -> {
                    List<String> f = new ArrayList<>(layout());
                    List<BlockPos> chests = chests();
                    if (chests.size() < 8) f.add("only " + chests.size() + " copies");
                    for (BlockPos a : chests) {
                        if (a.getY() != GROUND + 1) f.add("a copy off the ground at " + a);
                        for (BlockPos b : chests) {
                            // Crowns 3 wide with 3 empty blocks between
                            if (!a.equals(b) && Math.max(Math.abs(a.getX() - b.getX()), Math.abs(a.getZ() - b.getZ()))
                                    < 3 + SPACING) f.add("too close: " + a + " and " + b);
                        }
                        if (SelfTest.onServer(p -> !(p.serverLevel().getBlockEntity(a) instanceof ChestBlockEntity chest)
                                || !chest.isEmpty())) f.add("the chest at " + a + " is not empty");
                    }
                    turned.addAll(sides(chests));
                    if (new HashSet<>(turned).size() < 2) f.add("every copy is turned the same way: " + turned);
                    return f;
                })
                .run(() -> press("undo"))
                .waitTicks(30)
                .check("one-undo-takes-the-stroke-back", () -> {
                    List<String> f = new ArrayList<>();
                    for (var block : List.of(Blocks.CHEST, Blocks.OAK_LOG, Blocks.OAK_LEAVES, Blocks.GOLD_BLOCK)) {
                        int left = count(FIELD, block);
                        if (left != 0) f.add(left + " " + block.getName().getString() + " left");
                    }
                    if (count(TREE, Blocks.CHEST) != 1) f.add("the source went too");
                    return f;
                })
                // Turns and mirroring off: every copy as it was copied
                .run(() -> clickNamed(Component.translatable("shapewright.editor.random_turns",
                        Component.translatable("options.on")).getString()))
                .run(() -> clickNamed(Component.translatable("shapewright.editor.random_mirror",
                        Component.translatable("options.on")).getString()))
                .waitTicks(3)
                .run(() -> click(new Vec3(2402.5, GROUND + 1, 212.5)))
                .waitTicks(40)
                .check("unturned-copies-face-as-the-source", () -> {
                    List<BlockPos> sides = sides(chests());
                    return !sides.isEmpty() && sides.stream().allMatch(s -> s.equals(new BlockPos(1, 0, 0))) ? List.of()
                            : List.of("gold sits at " + new HashSet<>(sides));
                })
                .run(() -> press("undo"))
                .waitTicks(30)
                // --- the biome brush ------------------------------------------------------------------------
                .run(() -> EditorSession.camera().place(OVER_PAINT, 0, 52))
                .run(() -> press("paint_mode.scatter"))
                .waitTicks(2)
                .run(() -> press("paint_mode.blocks"))
                .waitTicks(2)
                .check("biome-panel-fits", PaintEditorTest::layout)
                .run(() -> click(new Vec3(2396.5, GROUND + 1, 270.5)))
                .waitTicks(10)
                .check("painting-waits-for-a-biome", () -> {
                    List<String> f = new ArrayList<>(expectDesert(false, PAINTED));
                    if (!text("biome_brush.pick_first").equals(said())) f.add("the bar says " + said());
                    return f;
                })
                .run(() -> clickNamed(text("biome_brush.choose")))
                .waitTicks(5)
                .run(() -> type("biome.search", "desert"))
                .waitTicks(5)
                .screenshotStep("biome-brush-list")
                .run(() -> clickNamed(Component.translatable("biome.minecraft.desert").getString()))
                .waitTicks(5)
                .run(() -> slide("radius", 8, 1, 48))
                .waitTicks(3)
                .run(() -> point(new Vec3(2396.5, GROUND + 1, 270.5)))
                .waitTicks(10)
                .screenshotStep("biome-brush-preview")
                .check("choosing-paints-nothing-yet", () -> expectDesert(false, PAINTED))
                .run(() -> {
                    double[] at = point(new Vec3(2396.5, GROUND + 1, 270.5));
                    screen().mouseClicked(at[0], at[1], 0);
                });
        drag(seq, new Vec3(2396.5, GROUND + 1, 270.5), new Vec3(2412.5, GROUND + 1, 270.5));
        seq.waitTicks(30)
                .screenshotStep("biome-painted")
                .check("the-drag-paints-a-desert", () -> {
                    List<String> f = new ArrayList<>(expectDesert(true, PAINTED, new BlockPos(2404, GROUND, 270), PAINTED_END,
                            PAINTED.above(12)));
                    f.addAll(expectDesert(false, new BlockPos(2396, GROUND, 290), new BlockPos(2428, GROUND, 270),
                            PAINTED.above(32)));
                    return f;
                })
                .run(() -> press("undo"))
                .waitTicks(30)
                .check("one-undo-gives-the-plains-back", () -> expectDesert(false, PAINTED,
                        new BlockPos(2404, GROUND, 270), PAINTED_END))
                // Leave the brush as the next run of the editor expects it
                .run(() -> press("paint_mode.biome"))
                .waitTicks(2)
                .run(() -> press("paint_mode.scatter"))
                .waitTicks(2)
                .check("back-to-blocks", () -> {
                    for (var child : screen().children()) {
                        if (child instanceof AbstractWidget w
                                && w.getMessage().getString().equals(text("paint_mode.blocks"))) return List.of();
                    }
                    return List.of("not painting blocks again");
                })
                .run(() -> slide("radius", 6, 1, 48))
                .run(() -> {
                    key(GLFW.GLFW_KEY_1);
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
        level.setBlockAndUpdate(CHEST, Blocks.CHEST.defaultBlockState());
        ((ChestBlockEntity) level.getBlockEntity(CHEST)).setItem(0, new ItemStack(Items.DIAMOND, 5));
        level.setBlockAndUpdate(CHEST.above(), Blocks.OAK_LOG.defaultBlockState());
        for (BlockPos pos : BlockPos.betweenClosed(2372, GROUND + 3, 200, 2374, GROUND + 3, 202)) {
            level.setBlockAndUpdate(pos, Blocks.OAK_LEAVES.defaultBlockState().setValue(LeavesBlock.PERSISTENT, true));
        }
        level.setBlockAndUpdate(new BlockPos(2374, GROUND + 4, 201), Blocks.GOLD_BLOCK.defaultBlockState());
    }

    private static void click(Vec3 at) {
        double[] gui = point(at);
        screen().mouseClicked(gui[0], gui[1], 0);
        screen().mouseReleased(gui[0], gui[1], 0);
    }

    /** Moves the held pointer from one spot to another a step at a time, then lets go. */
    private static void drag(SelfTest.Seq seq, Vec3 from, Vec3 to) {
        for (int i = 1; i <= 8; i++) {
            Vec3 at = from.lerp(to, i / 8.0);
            seq.run(() -> point(at)).waitTicks(3);
        }
        seq.run(() -> {
            double[] gui = point(to);
            screen().mouseReleased(gui[0], gui[1], 0);
        });
    }

    /** The chests of the copies in the field. */
    private static List<BlockPos> chests() {
        return SelfTest.onServer(p -> {
            List<BlockPos> found = new ArrayList<>();
            for (BlockPos pos : BlockPos.betweenClosed(FIELD.min(), FIELD.max())) {
                if (p.serverLevel().getBlockState(pos).is(Blocks.CHEST)) found.add(pos.immutable());
            }
            return found;
        });
    }

    /** On which side of its chest each copy has the gold. */
    private static List<BlockPos> sides(List<BlockPos> chests) {
        return SelfTest.onServer(p -> {
            List<BlockPos> sides = new ArrayList<>();
            for (BlockPos chest : chests) {
                for (Vec3i side : new Vec3i[]{new Vec3i(1, 0, 0), new Vec3i(-1, 0, 0), new Vec3i(0, 0, 1), new Vec3i(0, 0, -1)}) {
                    if (p.serverLevel().getBlockState(chest.above(3).offset(side)).is(Blocks.GOLD_BLOCK)) {
                        sides.add(new BlockPos(side));
                    }
                }
            }
            return sides;
        });
    }

    /** Whether the client, which draws the grass, sees desert at each place or not. */
    private static List<String> expectDesert(boolean desert, BlockPos... places) {
        List<String> f = new ArrayList<>();
        for (BlockPos pos : places) {
            if (mc().level.getBiome(pos).is(Biomes.DESERT) != desert) f.add((desert ? "no desert at " : "desert at ") + pos);
        }
        return f;
    }

    /** What the bar at the bottom says, which has no other way out. */
    private static String said() {
        try {
            var field = EditorSession.class.getDeclaredField("status");
            field.setAccessible(true);
            Component status = (Component) field.get(null);
            return status == null ? null : status.getString();
        } catch (ReflectiveOperationException e) {
            return e.toString();
        }
    }

    /** As if nothing had been copied since joining: earlier scenarios leave a copy behind. */
    private static void forgetCopy() {
        try {
            var field = EditorSession.class.getDeclaredField("clip");
            field.setAccessible(true);
            field.set(null, null);
        } catch (ReflectiveOperationException e) {
            SelfTest.fail("editor-paint", "cannot forget the copy: " + e);
        }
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
        if (screen().width != 427 || screen().height != 240) f.add("GUI is " + screen().width + "x" + screen().height);
        // The bottom bar starts at y 221: whatever is above it, and not the speed slider in it, ends before
        for (AbstractWidget w : widgets) {
            if (w.getY() < screen().height - 20 && w.getBottom() > screen().height - 22) {
                f.add(w.getMessage().getString() + " reaches the bottom bar");
            }
        }
        return f;
    }
}
