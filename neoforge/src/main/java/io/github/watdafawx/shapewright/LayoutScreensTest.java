package io.github.watdafawx.shapewright;

import io.github.watdafawx.foxui.KitTrackSlider;
import io.github.watdafawx.foxui.layout.LayoutView;
import io.github.watdafawx.foxui.layout.Node;
import io.github.watdafawx.foxui.layout.Scroll;
import io.github.watdafawx.foxui.layout.Widget;
import io.github.watdafawx.shapewright.buildmode.BuildModeEnum;
import io.github.watdafawx.shapewright.buildmode.BuildModes;
import io.github.watdafawx.shapewright.modifier.ModifierSystem;
import io.github.watdafawx.shapewright.buildpipeline.BuildPipelineClient;
import io.github.watdafawx.shapewright.screen.AnchorViewScreen;
import io.github.watdafawx.shapewright.screen.EquationStudioScreen;
import io.github.watdafawx.shapewright.shape.EquationPresets;
import io.github.watdafawx.shapewright.shape.ShapeClientState;
import io.github.watdafawx.shapewright.shape.ShapeParams;
import io.github.watdafawx.shapewright.shape.ShapeType;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;

import java.util.ArrayList;
import java.util.List;

import static io.github.watdafawx.shapewright.WorldEditorTest.mc;
import static io.github.watdafawx.shapewright.WorldEditorTest.screen;

/**
 * The Equation Studio and the Anchor View on Fox UI's layout, under real mouse input: what a press, a drag or the wheel changes.
 * {@code -Pebonly=layout-equation,layout-anchor} runs them.
 */
final class LayoutScreensTest {
    private LayoutScreensTest() {}

    // ---- Equation Studio ----

    static SelfTest.Seq equation() {
        SelfTest.Seq seq = new SelfTest.Seq("layout-equation");
        int[] gameScale = {0};
        ShapeParams[] applied = {null};
        String[] text = {""};

        open(seq, gameScale);
        seq.run(() -> mc().setScreen(new EquationStudioScreen(null, ShapeParams.defaults(ShapeType.EQUATION), p -> applied[0] = p)))
           .waitTicks(10);

        seq.run(() -> press(cards().get(1))).waitTicks(6).check("equation-card", () -> {
            EquationPresets.Preset second = EquationPresets.ALL.get(1);
            return expect(formula().getValue().equals(second.formula(second.defaultA(), second.defaultB())),
                    "the field holds " + formula().getValue() + " after picking " + second.id());
        });

        seq.run(() -> {
            KitTrackSlider slider = widgets(KitTrackSlider.class).getFirst();
            double y = slider.getY() + slider.getHeight() / 2.0;
            text[0] = formula().getValue();
            KitInputTest.button(slider.getX() + slider.getWidth() / 2.0, y, 0, 1);
            KitInputTest.move(slider.getX() + slider.getWidth() - 4, y);
            KitInputTest.button(slider.getX() + slider.getWidth() - 4, y, 0, 0);
        }).waitTicks(6).check("equation-slider", () -> expect(!formula().getValue().equals(text[0]), "dragging did not change " + text[0]));

        // A chip types into the field and leaves the caret there
        seq.run(() -> {
            text[0] = formula().getValue();
            KitInputTest.click(button("pi"));
        }).waitTicks(4).run(() -> screen().charTyped('7', 0)).waitTicks(4).check("equation-chip", () -> {
            String got = formula().getValue();
            return expect(got.contains("pi7") && got.length() == text[0].length() + 3 && formula().isFocused(),
                    "the field went from " + text[0] + " to " + got + ", focused " + formula().isFocused());
        });

        seq.run(() -> {
            AbstractWidget plus = button("+");
            KitInputTest.scroll(plus.getX() + 2, plus.getY() + 2, 1);
        }).waitTicks(4);

        seq.run(() -> KitInputTest.click(button(tr("shapewright.shape.param.eq_mode.below")))).waitTicks(6);

        seq.run(() -> {
            Scroll gallery = scroll();
            KitInputTest.scroll(gallery.x() + 20, gallery.y() + 20, -3);
        }).waitTicks(4).check("equation-gallery-wheel", () -> expect(scroll().offset() > 0, "the gallery did not scroll"));

        seq.run(() -> KitInputTest.click(button(tr("shapewright.equation.studio.filter.3d")))).waitTicks(6).check("equation-filter", () -> {
            long surfaces = EquationPresets.ALL.stream().filter(EquationPresets.Preset::isSurface).count();
            return expect(cards().size() == surfaces && scroll().offset() == 0,
                    cards().size() + " cards for " + surfaces + " surfaces, scrolled " + scroll().offset());
        });

        seq.run(() -> {
            text[0] = formula().getValue();
            KitInputTest.click(button(tr("shapewright.equation.studio.apply")));
        }).waitTicks(4).check("equation-apply", () -> {
            List<String> f = new ArrayList<>();
            ShapeParams p = applied[0];
            if (p == null) return List.of("Use did not hand the shape back");
            if (!p.text().equals(text[0])) f.add("applied " + p.text() + ", the field had " + text[0]);
            if (p.getInt("eq_mode") != 1) f.add("applied mode " + p.getInt("eq_mode"));
            if (p.size() != ShapeParams.defaults(ShapeType.EQUATION).size() + 1) f.add("applied size " + p.size());
            if (screen() != null) f.add("the screen stayed open");
            return f;
        });

        close(seq, gameScale);
        return seq;
    }

    // ---- Anchor View ----

    static SelfTest.Seq anchor() {
        SelfTest.Seq seq = new SelfTest.Seq("layout-anchor");
        int[] gameScale = {0};
        BlockPos[] corner = {null};
        float[] turned = {0, 0};

        open(seq, gameScale);
        seq.onServerRun(p -> {
            SelfTest.clearPlayer(p);
            p.setGameMode(GameType.CREATIVE);
            p.getAbilities().flying = true;
            p.onUpdateAbilities();
            p.getInventory().setItem(0, new ItemStack(Items.STONE_BRICKS, 64));
            p.teleportTo(p.serverLevel(), 750.5, -57, 596.5, 0, 35);
        }).waitTicks(30).run(() -> {
            mc().player.getInventory().selected = 0;
            mc().player.setYRot(0);
            mc().player.setXRot(35);
            ModifierSystem.CLIENT.clearModifiers();
            BuildModes.CLIENT.setBuildMode(BuildModeEnum.SHAPE);
            ShapeClientState.setActive(ShapeParams.defaults(ShapeType.PYRAMID).withSize(4));
        }).waitTicks(SelfTest.SETTLE).run(BuildPipelineClient::togglePreviewLock).waitTicks(SelfTest.SETTLE)
          .run(() -> mc().setScreen(new AnchorViewScreen())).waitTicks(10);

        seq.check("anchor-open", () -> expect(BuildPipelineClient.previewLocked && corner() != null, "nothing is anchored"));
        seq.run(() -> {
            corner[0] = corner();
            KitInputTest.click(button("East"));
        }).waitTicks(6).run(() -> KitInputTest.click(button("Up"))).waitTicks(6).check("anchor-move",
                () -> expect(corner().equals(corner[0].offset(1, 1, 0)), "moved from " + corner[0] + " to " + corner()));

        seq.run(() -> {
            turned[0] = view().yaw;
            turned[1] = view().zoom;
            int x = screen().width / 2, y = screen().height / 2;
            KitInputTest.button(x, y, 0, 1);
            KitInputTest.move(x + 60, y);
            KitInputTest.button(x + 60, y, 0, 0);
            KitInputTest.scroll(x, y, 2);
        }).waitTicks(6).check("anchor-turn-and-zoom", () -> expect(view().yaw != turned[0] && view().zoom != turned[1],
                "yaw " + turned[0] + " -> " + view().yaw + ", zoom " + turned[1] + " -> " + view().zoom));

        seq.run(() -> KitInputTest.click(button(tr("shapewright.screen.anchor_terrain_on")))).waitTicks(6)
           .check("anchor-terrain-off", () -> expect(button(tr("shapewright.screen.anchor_terrain_off")) != null, "the label stayed"));

        seq.run(() -> KitInputTest.click(button(tr("shapewright.screen.anchor_release")))).waitTicks(6).check("anchor-release",
                () -> expect(!BuildPipelineClient.previewLocked && screen() == null, "still anchored or still open"));

        close(seq, gameScale);
        return seq;
    }

    private static BlockPos corner() {
        var set = BuildPipelineClient.getAnchorBlocks();
        if (set == null || set.isEmpty()) return null;
        return set.keySet().stream().reduce(BlockPos::min).orElseThrow();
    }

    private static io.github.watdafawx.shapewright.screen.VoxelView view() {
        try {
            var field = AnchorViewScreen.class.getDeclaredField("view");
            field.setAccessible(true);
            return (io.github.watdafawx.shapewright.screen.VoxelView) field.get(screen());
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    // ---- shared ----

    private static void open(SelfTest.Seq seq, int[] gameScale) {
        seq.run(() -> {
            gameScale[0] = mc().options.guiScale().get();
            mc().getTutorial().setStep(net.minecraft.client.tutorial.TutorialSteps.NONE);
            mc().getWindow().setWindowed(1920, 1080);
            mc().options.guiScale().set(3);
            mc().resizeDisplay();
            mc().getToasts().clear();
        });
    }

    private static void close(SelfTest.Seq seq, int[] gameScale) {
        seq.run(() -> {
            mc().setScreen(null);
            mc().options.guiScale().set(gameScale[0]);
            mc().resizeDisplay();
        }).onServerRun(SelfTest::clearPlayer).waitTicks(4);
    }

    private static List<String> expect(boolean ok, String otherwise) {
        return ok ? List.of() : List.of(otherwise);
    }

    private static String tr(String key) {
        return Component.translatable(key).getString();
    }

    private static List<Node> nodes() {
        LayoutView view = screen().children().stream().filter(c -> c instanceof LayoutView).map(c -> (LayoutView) c)
                .findFirst().orElseThrow();
        List<Node> out = new ArrayList<>();
        walk(view.root(), out);
        return out;
    }

    private static void walk(Node node, List<Node> out) {
        out.add(node);
        node.children().forEach(c -> walk(c, out));
    }

    private static <T> List<T> widgets(Class<T> type) {
        return nodes().stream().filter(n -> n instanceof Widget<?> w && type.isInstance(w.widget()))
                .map(n -> type.cast(((Widget<?>) n).widget())).toList();
    }

    private static AbstractWidget button(String label) {
        return widgets(AbstractButton.class).stream().filter(b -> b.getMessage().getString().equals(label)).findFirst().orElse(null);
    }

    private static EditBox formula() {
        return widgets(EditBox.class).getFirst();
    }

    /** The preset gallery's scroll is the first on the screen. */
    private static Scroll scroll() {
        return (Scroll) nodes().stream().filter(n -> n instanceof Scroll).findFirst().orElseThrow();
    }

    /** The gallery's cards: the rows of the grid inside its scroll. */
    private static List<Node> cards() {
        return scroll().children().getFirst().children().stream().flatMap(row -> row.children().stream()).toList();
    }

    private static void press(Node node) {
        double x = node.x() + node.width() / 2.0, y = node.y() + node.height() / 2.0;
        KitInputTest.button(x, y, 0, 1);
        KitInputTest.button(x, y, 0, 0);
    }
}
