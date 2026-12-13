package io.github.watdafawx.shapewright.editor.client;

import io.github.watdafawx.shapewright.editor.Region;
import io.github.watdafawx.shapewright.hud.MenuSkin;
import net.minecraft.Util;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.EditBox;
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

/** Every biome of the world, to give one to the selection or the biome brush. One of them is marked. */
public final class BiomeScreen extends ListScreen {

    private record Row(ResourceLocation id, Component name, Biome biome) {}

    private final Consumer<ResourceLocation> picked;
    /** The selection whose middle biome is marked, or null when the brush asks. */
    private final @Nullable Region region;
    private final List<Row> all = new ArrayList<>();
    private List<Row> shown = all;
    private @Nullable ResourceLocation here;
    private @Nullable EditBox search;

    BiomeScreen(Screen back, Region region) {
        super(Component.translatable("shapewright.editor.biome.title"), back, 52);
        this.region = region;
        picked = biome -> EditorSession.setBiome(region, biome);
    }

    /** For the brush: picking only chooses, painting comes after. */
    BiomeScreen(Screen back, @Nullable ResourceLocation current, Consumer<ResourceLocation> picked) {
        super(Component.translatable("shapewright.editor.biome_brush.title"), back, 52);
        region = null;
        here = current;
        this.picked = picked;
    }

    @Override
    protected void init() {
        if (search == null) {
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
            search = new EditBox(font, 0, 0, W - 16, 14, Component.translatable("shapewright.editor.biome.search"));
            search.setHint(search.getMessage());
            search.setResponder(typed -> {
                String want = typed.toLowerCase(Locale.ROOT);
                shown = all.stream().filter(r -> r.id().toString().contains(want)
                        || r.name().getString().toLowerCase(Locale.ROOT).contains(want)).toList();
                scrollToTop();
                rebuildWidgets();
            });
        }
        search.setPosition(left() + 8, top() + 33);
        addRenderableWidget(search);
        super.init();
        setFocused(search);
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
            MenuSkin.button(g, getX(), getY(), getWidth(), getHeight(),
                    current ? MenuSkin.State.SELECTED : isHovered() ? MenuSkin.State.HOVER : MenuSkin.State.NORMAL);
            // Its grass and its water, which is what a change of biome shows
            g.fill(getX() + 4, getY() + 4, getX() + 13, getY() + 13, 0xFF000000 | row.biome().getGrassColor(0, 0));
            g.fill(getX() + 14, getY() + 4, getX() + 23, getY() + 13, 0xFF000000 | row.biome().getWaterColor());
            // Whose it is, for one a mod or data pack added
            String mod = row.id().getNamespace().equals("minecraft") ? "" : row.id().getNamespace();
            int right = getX() + getWidth() - 5 - font.width(mod);
            g.drawString(font, font.plainSubstrByWidth(row.name().getString(), right - getX() - 32),
                    getX() + 28, getY() + 5, 0xFFFFFF);
            g.drawString(font, mod, right, getY() + 5, 0xA8A8A8);
        }

        @Override
        protected void updateWidgetNarration(NarrationElementOutput output) {
            defaultButtonNarrationText(output);
        }
    }
}
