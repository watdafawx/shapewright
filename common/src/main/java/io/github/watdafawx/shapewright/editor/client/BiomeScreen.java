package io.github.watdafawx.shapewright.editor.client;

import io.github.watdafawx.shapewright.editor.Region;
import io.github.watdafawx.foxui.GuiKitTheme;
import io.github.watdafawx.shapewright.client.kit.KitText;
import io.github.watdafawx.shapewright.client.kit.KitUi;
import io.github.watdafawx.shapewright.screen.BlockSearch;
import io.github.watdafawx.shapewright.utilities.ItemQuery;
import net.minecraft.Util;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.biome.Biome;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.stream.Collectors;

/** Every biome of the world, to give one to the selection or the biome brush. One of them is marked. */
public final class BiomeScreen extends ListScreen {

    private record Row(ResourceLocation id, Component name, Biome biome) {}

    private final Consumer<ResourceLocation> picked;
    /** The selection whose middle biome is marked, or null when the brush asks. */
    private final @Nullable Region region;
    private final List<Row> all = new ArrayList<>();
    private List<Row> shown = all;
    private @Nullable ResourceLocation here;
    private boolean read;

    BiomeScreen(Screen back, Region region) {
        super(Component.translatable("shapewright.editor.biome.title"), back, 32);
        this.region = region;
        picked = biome -> EditorSession.setBiome(region, biome);
    }

    /** For the brush: picking only chooses, painting comes after. */
    BiomeScreen(Screen back, @Nullable ResourceLocation current, Consumer<ResourceLocation> picked) {
        super(Component.translatable("shapewright.editor.biome_brush.title"), back, 32);
        region = null;
        here = current;
        this.picked = picked;
    }

    @Override
    protected void init() {
        if (!read) {
            read = true;
            var registry = minecraft.level.registryAccess().registryOrThrow(Registries.BIOME);
            registry.entrySet().forEach(e -> {
                ResourceLocation id = e.getKey().location();
                all.add(new Row(id, Component.translatable(Util.makeDescriptionId("biome", id)), e.getValue()));
            });
            all.sort(Comparator.comparing(r -> r.name().getString()));
            if (region != null) {
                BlockPos middle = new BlockPos((region.box().min().getX() + region.box().max().getX()) / 2,
                        (region.box().min().getY() + region.box().max().getY()) / 2,
                        (region.box().min().getZ() + region.box().max().getZ()) / 2);
                here = minecraft.level.getBiome(middle).unwrapKey().map(k -> k.location()).orElse(null);
            }
        }
        super.init();
    }

    @Override
    Component searchHint() {
        return Component.translatable("shapewright.editor.biome.search");
    }

    @Override
    void searched(ItemQuery query) {
        shown = all.stream().filter(r -> matches(query, r)).toList();
    }

    private boolean matches(ItemQuery query, Row r) {
        return query.isEmpty() || query.matches(field -> (switch (field) {
            case NAME -> r.name().getString() + "\n" + r.id();
            case ID -> r.id().toString();
            case MOD -> BlockSearch.mod(r.id().getNamespace());
            case TAG -> minecraft.level.registryAccess().registryOrThrow(Registries.BIOME).wrapAsHolder(r.biome())
                    .tags().map(tag -> tag.location().toString()).collect(Collectors.joining("\n"));
            case TOOLTIP, TAB -> "";
        }).toLowerCase(Locale.ROOT));
    }

    @Override
    int rowCount() {
        return shown.size();
    }

    @Override
    AbstractWidget row(int index, int x, int y, int w) {
        return new BiomeRow(x, y, w, shown.get(index));
    }

    @Override
    Component subtitle() {
        return Component.translatable("shapewright.editor.biome.hint");
    }

    private final class BiomeRow extends AbstractButton {

        private final Row row;

        BiomeRow(int x, int y, int w, Row row) {
            super(x, y, w, ROW_H - 1, row.name());
            this.row = row;
        }

        @Override
        public void onPress() {
            picked.accept(row.id());
            BiomeScreen.this.onClose();
        }

        @Override
        protected void renderWidget(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
            boolean current = row.id().equals(here);
            GuiKitTheme theme = KitUi.theme();
            KitUi.row(g, getX(), getY(), getWidth(), getHeight(), isHovered(), current);
            // Its grass and its water, which is what a change of biome shows: the biome's own colours, edged to stand out
            g.fill(getX() + 4, getY() + 4, getX() + 13, getY() + 13, 0xFF000000 | row.biome().getGrassColor(0, 0));
            g.fill(getX() + 14, getY() + 4, getX() + 23, getY() + 13, 0xFF000000 | row.biome().getWaterColor());
            g.renderOutline(getX() + 3, getY() + 3, 21, 11, theme.dividerDark);
            // Whose it is, for one a mod or data pack added
            String mod = row.id().getNamespace().equals("minecraft") ? "" : row.id().getNamespace();
            int right = getX() + getWidth() - 5 - font.width(mod);
            g.drawString(font, font.plainSubstrByWidth(row.name().getString(), right - getX() - 32),
                    getX() + 28, getY() + 5, KitText.rowText(current), false);
            g.drawString(font, mod, right, getY() + 5, KitText.rowMuted(current), false);
        }

        @Override
        protected void updateWidgetNarration(NarrationElementOutput output) {
            defaultButtonNarrationText(output);
        }
    }
}
