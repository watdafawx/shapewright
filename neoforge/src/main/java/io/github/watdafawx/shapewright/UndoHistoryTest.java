package io.github.watdafawx.shapewright;

import io.github.watdafawx.foxui.layout.LayoutView;
import io.github.watdafawx.foxui.layout.Node;
import io.github.watdafawx.foxui.layout.Scroll;
import io.github.watdafawx.shapewright.screen.UndoHistoryScreen;
import io.github.watdafawx.shapewright.utilities.UndoManager;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static io.github.watdafawx.shapewright.WorldEditorTest.mc;
import static io.github.watdafawx.shapewright.WorldEditorTest.screen;

/**
 * The Undo History screen in a real world: rows are hovered, pressed, scrolled and dragged with real mouse events, and what the
 * server world then holds is compared. {@code -Pebonly=undo-history} runs it.
 */
final class UndoHistoryTest {
    private static final int FILLERS = 25;
    private static BlockPos base;

    private UndoHistoryTest() {}

    static SelfTest.Seq scenario() {
        SelfTest.Seq seq = new SelfTest.Seq("undo-history");
        int[] gameScale = {0};
        double[] offset = {0};

        seq.run(() -> {
            gameScale[0] = mc().options.guiScale().get();
            mc().getWindow().setWindowed(1920, 1080);
            mc().options.guiScale().set(3);
            mc().resizeDisplay();
            mc().getToasts().clear();
        }).onServerRun(p -> {
            UndoManager.clearPlayer(p.getUUID());
            base = p.blockPosition().above(6);
            // Oldest first: fillers to scroll over, then the three builds the test undoes and redoes
            for (int i = 0; i < FILLERS; i++) place(p, base.offset(i, 0, 3), 1, Blocks.COBBLESTONE);
            place(p, base, 3, Blocks.STONE);
            place(p, base.offset(0, 1, 0), 4, Blocks.OAK_PLANKS);
            place(p, base.offset(0, 2, 0), 5, Blocks.GLASS);
        }).run(() -> mc().setScreen(new UndoHistoryScreen()))
          .waitUntil(() -> rows().size() == FILLERS + 3, 100, "the history never arrived").waitTicks(4);

        seq.run(() -> over(rows().get(1))).waitTicks(4)
           .check("undo-hover", () -> {
               List<String> f = new ArrayList<>(world(3, 4, 5));
               if (!rows().get(1).hovered()) f.add("the row under the mouse is not the hovered one");
               return f;
           });

        // The second row is the planks: it and the newer glass are undone, the stone stays
        seq.run(() -> press(rows().get(1))).waitTicks(20)
           .check("undo-click", () -> {
               List<String> f = new ArrayList<>(world(3, 0, 0));
               if (list().children().size() != FILLERS + 4) f.add("no line between undone and done: " + list().children().size());
               return f;
           });

        // Now the second row is the planks again, as the next thing to redo
        seq.run(() -> press(rows().get(1))).waitTicks(20)
           .check("undo-redo-click", () -> world(3, 4, 0));

        seq.run(() -> {
            Scroll s = scroll();
            KitInputTest.scroll(s.x() + 20, s.y() + 20, -4);
        }).waitTicks(4).check("undo-wheel", () -> scroll().offset() > 0 ? List.of() : List.of("the wheel did not scroll"));

        seq.run(() -> {
            Scroll s = scroll();
            double x = s.x() + s.width() - 3;
            KitInputTest.button(x, s.y() + 3, 0, 1);
            KitInputTest.move(x, s.y() + s.height() + 40);
            KitInputTest.button(x, s.y() + s.height() + 40, 0, 0);
        }).waitTicks(4).check("undo-scrollbar-drag", () -> {
            List<String> f = new ArrayList<>(world(3, 4, 0));
            if (scroll().offset() != scroll().maxOffset() || scroll().maxOffset() == 0)
                f.add("dragged to " + scroll().offset() + " of " + scroll().maxOffset());
            return f;
        });

        // A row pressed after scrolling is the one under the mouse, and the list keeps its place while it refreshes
        seq.run(() -> {
            scroll().scrollTo(scroll().maxOffset() / 2.0);
        }).waitTicks(4).run(() -> {
            offset[0] = scroll().offset();
            over(rows().get(rows().size() / 2));
        }).waitTicks(4).check("undo-hover-scrolled",
                () -> rows().get(rows().size() / 2).hovered() ? List.of() : List.of("the scrolled row under the mouse is not hovered"));
        seq.run(() -> press(rows().get(rows().size() / 2))).waitTicks(30).check("undo-click-scrolled", () -> {
            List<String> f = new ArrayList<>(world(0, 0, 0));
            if (Math.abs(scroll().offset() - offset[0]) > 1) f.add("the list moved from " + offset[0] + " to " + scroll().offset());
            return f;
        });

        seq.run(() -> {
            // Done is the last widget of the layout
            var widgets = view().children();
            KitInputTest.click((net.minecraft.client.gui.components.AbstractWidget) widgets.get(widgets.size() - 1));
        }).waitTicks(4).check("undo-done", () -> screen() == null ? List.of() : List.of("Done did not close the screen"));

        seq.onServerRun(p -> {
            UndoManager.clearPlayer(p.getUUID());
            for (BlockPos pos : BlockPos.betweenClosed(base, base.offset(FILLERS, 2, 3)))
                p.serverLevel().setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState());
        }).run(() -> {
            mc().options.guiScale().set(gameScale[0]);
            mc().resizeDisplay();
        }).waitTicks(4);
        return seq;
    }

    /** A recorded build: {@code count} blocks in a line. */
    private static void place(ServerPlayer p, BlockPos from, int count, Block block) {
        Map<BlockPos, UndoManager.BlockChange> changes = new LinkedHashMap<>();
        for (int i = 0; i < count; i++) {
            BlockPos pos = from.east(i).immutable();
            var before = p.serverLevel().getBlockState(pos);
            p.serverLevel().setBlockAndUpdate(pos, block.defaultBlockState());
            changes.put(pos, new UndoManager.BlockChange(before, block.defaultBlockState(), null, null));
        }
        UndoManager.recordFreeOperation(p, p.serverLevel().dimension(), changes);
    }

    /** How many of the three test builds' blocks the server world holds. */
    private static List<String> world(int stone, int planks, int glass) {
        String found = SelfTest.onServer(p -> {
            Block[] kinds = {Blocks.STONE, Blocks.OAK_PLANKS, Blocks.GLASS};
            int[] counts = new int[3];
            for (int y = 0; y < 3; y++)
                for (int x = 0; x < 5; x++)
                    if (p.serverLevel().getBlockState(base.offset(x, y, 0)).is(kinds[y])) counts[y]++;
            return counts[0] + " stone, " + counts[1] + " planks, " + counts[2] + " glass";
        });
        String want = stone + " stone, " + planks + " planks, " + glass + " glass";
        return found.equals(want) ? List.of() : List.of("the world has " + found + ", not " + want);
    }

    private static LayoutView view() {
        return screen().children().stream().filter(c -> c instanceof LayoutView).map(c -> (LayoutView) c).findFirst().orElseThrow();
    }

    private static Scroll scroll() {
        return find(view().root());
    }

    private static Scroll find(Node node) {
        if (node instanceof Scroll s) return s;
        for (Node child : node.children()) {
            Scroll found = find(child);
            if (found != null) return found;
        }
        return null;
    }

    private static Node list() {
        return scroll().children().getFirst();
    }

    /** The history rows, without the line between undone and done. */
    private static List<Node> rows() {
        if (!(screen() instanceof UndoHistoryScreen)) return List.of();
        return list().children().stream().filter(n -> n.height() > 2 && !n.children().isEmpty()).toList();
    }

    private static void over(Node row) {
        KitInputTest.move(row.x() + row.width() / 2.0, row.y() + row.height() / 2.0);
    }

    private static void press(Node row) {
        double x = row.x() + row.width() / 2.0, y = row.y() + row.height() / 2.0;
        KitInputTest.button(x, y, 0, 1);
        KitInputTest.button(x, y, 0, 0);
    }
}
