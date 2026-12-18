package io.github.watdafawx.shapewright.editor.client;

import io.github.watdafawx.shapewright.editor.Region;
import io.github.watdafawx.shapewright.editor.Slices;
import io.github.watdafawx.shapewright.hud.HudModel;
import io.github.watdafawx.foxui.GuiKitTheme;
import io.github.watdafawx.shapewright.client.kit.KitText;
import io.github.watdafawx.shapewright.client.kit.KitUi;
import io.github.watdafawx.shapewright.screen.BlockSearch;
import io.github.watdafawx.shapewright.utilities.ItemQuery;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.objects.Object2LongOpenHashMap;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * What the selection is made of: each block with how many there are, most first. A click on a row sets that
 * block up as what Replace changes. Counted here, a bit each tick, so only what the client has loaded.
 */
public final class AnalyzeScreen extends ListScreen {

    private static final int PER_TICK = 200_000;

    private record Row(Block block, long count) {}

    private final Region region;
    /** A box is walked by chunk slices, any other shape by the list of its blocks. */
    private final Slices slices;
    private final LongArrayList blocks = new LongArrayList();
    private final Object2LongOpenHashMap<Block> counts = new Object2LongOpenHashMap<>();
    private final List<Row> rows = new ArrayList<>();
    /** The rows the search leaves. */
    private List<Row> shown = rows;
    private ItemQuery query = ItemQuery.parse("");
    private long next, walked, unloaded;
    private boolean done;

    AnalyzeScreen(Screen back, Region region) {
        super(Component.translatable("shapewright.editor.analyze.title"), back, 32);
        this.region = region;
        if (region.isBox()) {
            slices = new Slices(region.box(), false);
        } else {
            slices = null;
            region.forEach((x, y, z) -> blocks.add(BlockPos.asLong(x, y, z)));
        }
    }

    @Override
    public void tick() {
        if (done || minecraft.level == null) return;
        long parts = slices == null ? blocks.size() : slices.count();
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int spent = 0; next < parts && spent < PER_TICK; ) {
            if (slices == null) {
                pos.set(blocks.getLong((int) next++));
                count(pos, loaded(pos.getX(), pos.getZ()));
                spent++;
            } else {
                Slices.Slice slice = slices.get(next++);
                boolean loaded = loaded(slice.x0(), slice.z0());
                for (int z = slice.z0(); z <= slice.z1(); z++) {
                    for (int x = slice.x0(); x <= slice.x1(); x++) count(pos.set(x, slice.y(), z), loaded);
                }
                spent += slice.blocks();
            }
        }
        if (next >= parts) {
            done = true;
            counts.object2LongEntrySet().forEach(e -> rows.add(new Row(e.getKey(), e.getLongValue())));
            // Air last: it is usually most of a selection and seldom what is being looked for
            rows.sort(Comparator.<Row, Boolean>comparing(r -> r.block().defaultBlockState().isAir())
                    .thenComparing(Comparator.comparingLong(Row::count).reversed()));
            searched(query);
            rebuildWidgets();
        }
    }

    private boolean loaded(int x, int z) {
        return minecraft.level.getChunkSource().hasChunk(x >> 4, z >> 4);
    }

    private void count(BlockPos pos, boolean loaded) {
        walked++;
        if (!loaded) unloaded++;
        else if (!minecraft.level.isOutsideBuildHeight(pos)) counts.addTo(minecraft.level.getBlockState(pos).getBlock(), 1);
    }

    @Override
    int rowCount() {
        return shown.size();
    }

    @Override
    Component searchHint() {
        return Component.translatable("shapewright.screen.palette_search");
    }

    @Override
    void searched(ItemQuery typed) {
        query = typed;
        shown = rows.stream().filter(r -> BlockSearch.matches(typed, r.block())).toList();
    }

    @Override
    AbstractWidget row(int index, int x, int y, int w) {
        return new BlockRow(x, y, w, shown.get(index));
    }

    @Override
    Component subtitle() {
        if (!done) {
            return Component.translatable("shapewright.editor.analyze.counting", walked * 100 / Math.max(1, region.size()));
        }
        return unloaded > 0 ? Component.translatable("shapewright.editor.analyze.unloaded", number(unloaded))
                : Component.translatable("shapewright.editor.volume", number(region.size()));
    }

    @Override
    int subtitleColour() {
        return unloaded > 0 ? KitUi.theme().accentGold : super.subtitleColour();
    }

    private static String number(long value) {
        return String.format(Locale.ROOT, "%,d", value);
    }

    private final class BlockRow extends AbstractButton {

        private final Row row;
        private final ItemStack icon;

        BlockRow(int x, int y, int w, Row row) {
            super(x, y, w, ROW_H - 1, Component.empty().append(row.block().getName()).append(" " + number(row.count())));
            this.row = row;
            BlockState state = row.block().defaultBlockState();
            // Fluids have no item of their own: their bucket stands for them
            icon = new ItemStack(row.block() instanceof LiquidBlock ? state.getFluidState().getType().getBucket()
                    : row.block().asItem());
            active = !state.isAir();
        }

        @Override
        public void onPress() {
            EditorSession.replaceFrom = row.block();
            EditorSession.say(Component.translatable("shapewright.editor.analyze.picked", row.block().getName()),
                    HudModel.Tone.GOOD);
            AnalyzeScreen.this.onClose();
        }

        @Override
        protected void renderWidget(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
            GuiKitTheme theme = KitUi.theme();
            KitUi.row(g, getX(), getY(), getWidth(), getHeight(), active && isHovered(), false);
            if (!icon.isEmpty()) g.renderItem(icon, getX() + 2, getY());
            long loaded = region.size() - unloaded;
            String share = String.format(Locale.ROOT, "%.1f%%", row.count() * 100.0 / Math.max(1, loaded));
            String tally = number(row.count()) + "  " + share;
            int right = getX() + getWidth() - 5 - font.width(tally);
            // Air cannot be picked, so it reads as muted
            int text = active ? KitText.rowText() : KitText.rowMuted();
            g.drawString(font, font.plainSubstrByWidth(row.block().getName().getString(), right - getX() - 26),
                    getX() + 22, getY() + 5, text, false);
            g.drawString(font, tally, right, getY() + 5, text, false);
        }

        @Override
        protected void updateWidgetNarration(NarrationElementOutput output) {
            defaultButtonNarrationText(output);
        }
    }
}
