package io.github.watdafawx.shapewright.editor.client;

import io.github.watdafawx.shapewright.editor.EditOp;
import io.github.watdafawx.shapewright.editor.EditRequest;
import io.github.watdafawx.shapewright.editor.Palette;
import io.github.watdafawx.shapewright.screen.BlockPickerScreen;
import io.github.watdafawx.shapewright.screen.ScreenWidgets;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;

import java.util.ArrayList;
import java.util.List;

/** One window for selection operations; a palette is applied in one request. */
public final class OperationsScreen extends ListScreen {
    private final List<Palette.Pair> pairs = new ArrayList<>();
    private Block from = Blocks.OAK_PLANKS, to = Blocks.SPRUCE_PLANKS;

    OperationsScreen(Screen back) {
        super(text("title"), back, 32);
    }

    private static Component text(String key, Object... args) {
        return Component.translatable("shapewright.editor.ops." + key, args);
    }

    @Override
    int rowCount() { return 14 + pairs.size(); }

    @Override
    Component subtitle() { return text("subtitle", pairs.size()); }

    @Override
    AbstractWidget row(int index, int x, int y, int w) {
        Component label;
        Runnable action;
        String tip = null;
        switch (index) {
            case 0, 1 -> {
                boolean source = index == 0;
                label = text(source ? "from" : "to", (source ? from : to).getName());
                action = () -> EditorSession.visit(BlockPickerScreen.everyBlock(this, label, "", item -> {
                    Block block = item == null ? Blocks.AIR : Block.byItem(item);
                    if (source) from = block; else to = block;
                }));
            }
            case 2 -> {
                label = text("add");
                action = () -> {
                    if (pairs.size() < Palette.MOST) {
                        var id = BuiltInRegistries.BLOCK.getKey(from);
                        pairs.removeIf(p -> p.from().equals(id));
                        pairs.add(new Palette.Pair(id, BuiltInRegistries.BLOCK.getKey(to)));
                        rebuildWidgets();
                    }
                };
            }
            case 3 -> { label = text("palette"); action = () -> apply(EditRequest.palette(EditorSession.region().box(), new Palette(pairs))); }
            case 4 -> { label = text("family"); tip = "family.tooltip";
                action = () -> apply(EditRequest.family(EditorSession.region().box(), from, to)); }
            case 5 -> { label = text("clear"); action = () -> { pairs.clear(); rebuildWidgets(); }; }
            case 6 -> { label = text("holes_block", EditorSession.fillWith.getBlock().getName());
                action = () -> EditorSession.visit(BlockPickerScreen.everyBlock(this, label, "", item ->
                        EditorSession.fillWith = (item == null ? Blocks.AIR : Block.byItem(item)).defaultBlockState())); }
            case 7, 8, 9, 10, 11, 12 -> {
                EditOp op = switch (index) {
                    case 7 -> EditOp.WATER;
                    case 8 -> EditOp.LAVA;
                    case 9 -> EditOp.HOLLOW;
                    case 10 -> EditOp.HOLES;
                    case 11 -> EditOp.GRAVITY;
                    default -> EditOp.SNOW;
                };
                String key = op.name().toLowerCase(java.util.Locale.ROOT);
                label = text(key); tip = key + ".tooltip";
                action = () -> apply(EditRequest.operation(EditorSession.region().box(), op, EditorSession.fillWith));
            }
            case 13 -> { label = text("pairs"); action = () -> {}; }
            default -> {
                Palette.Pair pair = pairs.get(index - 14);
                label = Component.literal(pair.from().getPath() + " > " + pair.to().getPath());
                action = () -> { pairs.remove(pair); rebuildWidgets(); };
                tip = "remove";
            }
        }
        var button = ScreenWidgets.flatButton(x, y, w, ROW_H - 1, label, b -> action.run());
        button.active = index != 13 && (index != 3 || !pairs.isEmpty()) && (index != 2 || pairs.size() < Palette.MOST);
        if (tip != null) button.setTooltip(Tooltip.create(text(tip)));
        return button;
    }

    private void apply(EditRequest request) {
        EditorSession.edit(request);
        onClose();
    }
}
