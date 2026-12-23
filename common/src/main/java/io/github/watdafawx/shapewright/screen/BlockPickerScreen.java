package io.github.watdafawx.shapewright.screen;

import io.github.watdafawx.foxui.KitScaleBinding;
import io.github.watdafawx.foxui.KitScaled;
import io.github.watdafawx.foxui.KitSwitch;
import io.github.watdafawx.shapewright.client.kit.KitTheme;
import io.github.watdafawx.shapewright.client.kit.KitUi;
import io.github.watdafawx.shapewright.client.kit.KitUi.Role;
import io.github.watdafawx.shapewright.client.kit.ShapeKit;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import io.github.watdafawx.shapewright.palette.BlockColorCache;
import org.jetbrains.annotations.Nullable;

import java.util.function.Consumer;

/**
 * Pick one block from every scanned block (sorted by color, searchable), the held block, or none.
 * Returns to the parent screen with the choice. {@link #everyBlock} offers all blocks, not just full cubes.
 */
public class BlockPickerScreen extends Screen implements KitScaled {

    private static final KitScaleBinding SCALE = KitScaleBinding.forScreen(ShapeKit.PREFS, "block-picker", 480, 300);

    private final Screen parent;
    private final Consumer<@Nullable Item> onPick;
    private final BlockGrid grid;
    private int panelW, panelH;
    private @Nullable Runnable openPalette;

    public BlockPickerScreen(Screen parent, Component title, Consumer<@Nullable Item> onPick) {
        this(parent, title, new BlockGrid(), onPick);
    }

    private BlockPickerScreen(Screen parent, Component title, BlockGrid grid, Consumer<@Nullable Item> onPick) {
        super(title);
        this.parent = parent;
        this.onPick = onPick;
        this.grid = grid;
    }

    /** Offers all blocks, with {@code search} already typed in. */
    public static BlockPickerScreen everyBlock(Screen parent, Component title, String search, Consumer<@Nullable Item> onPick) {
        BlockGrid grid = BlockGrid.everyBlock();
        grid.setSearch(search);
        return new BlockPickerScreen(parent, title, grid, onPick);
    }

    /** Adds a button to fill from a palette in place of one block. */
    public BlockPickerScreen offerPalette(Runnable open) {
        this.openPalette = open;
        return this;
    }

    @Override
    public KitScaleBinding scaleBinding() {
        return SCALE;
    }

    @Override
    protected void init() {
        BlockColorCache.ensureReady();
        panelW = Math.min(width - 16, 700);
        panelH = Math.min(height - 16, 460);
        int px = panelX(), py = panelY();

        addRenderableWidget(KitUi.display(this, SCALE).trigger(px + panelW - 10 - 16, py + 4));

        SearchBox search = new SearchBox(font, px + 10, py + 23, 160, 16,
                Component.translatable("shapewright.screen.palette_search")).explainSyntax();
        search.setValue(grid.search());
        search.setResponder(grid::setSearch);
        addRenderableWidget(search);
        setInitialFocus(search);
        int bx = px + 176;
        // Copies are told apart by their texture, which only the color scan knows
        if (!grid.showsEveryBlock()) {
            KitSwitch hideCopies = new KitSwitch(KitTheme::get, bx, py + 22 + 3,
                    Component.translatable("shapewright.screen.palette_hide_copies"), grid.hideCopies(),
                    on -> { grid.toggleHideCopies(); rebuildWidgets(); });
            addRenderableWidget(hideCopies);
            bx += hideCopies.getWidth() + 8;
        }
        addRenderableWidget(ScreenWidgets.flatButton(bx, py + 22, 90, 18, Component.translatable("shapewright.screen.picker_held"), b -> {
                    if (minecraft != null && minecraft.player != null
                            && minecraft.player.getMainHandItem().getItem() instanceof BlockItem held) pick(held);
                }));
        bx += 94;
        addRenderableWidget(ScreenWidgets.flatButton(bx, py + 22, 50, 18, Component.translatable("shapewright.screen.picker_none"),
                b -> pick(null)));
        bx += 54;
        if (openPalette != null) {
            addRenderableWidget(ScreenWidgets.flatButton(bx, py + 22, 70, 18, Component.translatable("shapewright.screen.picker_palette"),
                    b -> openPalette.run()));
        }
        addRenderableWidget(ScreenWidgets.flatButton(px + panelW - 86, py + panelH - 24, 80, 18, Component.translatable("gui.cancel"),
                b -> onClose()));
    }

    private void pick(@Nullable Item item) {
        onPick.accept(item);
        onClose();
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (super.mouseClicked(mouseX, mouseY, button)) return true;
        if (button == 0 && grid.pressBar(mouseX, mouseY, gridX(), gridY(), gridW(), gridH())) return true;
        Item item = grid.itemAt(mouseX, mouseY, gridX(), gridY(), gridW(), gridH());
        if (item != null) {
            pick(item);
            return true;
        }
        return false;
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dx, double dy) {
        if (grid.dragBar(mouseY, gridY(), gridW(), gridH())) return true;
        return super.mouseDragged(mouseX, mouseY, button, dx, dy);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        grid.releaseBar();
        return super.mouseReleased(mouseX, mouseY, button);
    }

    @Override
    public void tick() {
        grid.warm();
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        grid.scroll(scrollY, gridW(), gridH());
        return true;
    }

    /** Everything that sits under the widgets: the panel, its divider and the well the blocks lie in. */
    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        KitUi.backdrop(g, 0, 0, width, height);
        KitUi.panel(g, panelX(), panelY(), panelW, panelH);
        KitUi.divider(g, panelX() + 6, panelY() + 17, panelW - 12);
        KitUi.inset(g, gridX(), gridY(), gridW(), gridH());
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        super.render(g, mouseX, mouseY, partialTick);
        KitUi.drawText(g, font, font.plainSubstrByWidth(title.getString(), panelW - 40), panelX() + 10, panelY() + 8, Role.TEXT);
        KitUi.drawText(g, font, font.plainSubstrByWidth(I18n.get("shapewright.screen.picker_hint"), panelW - 110),
                panelX() + 10, panelY() + panelH - 19, Role.MUTED);
        Item hovered = grid.render(g, font, gridX(), gridY(), gridW(), gridH(), mouseX, mouseY,
                I18n.get(BlockColorCache.isScanning() ? "shapewright.screen.palette_scanning"
                        : "shapewright.screen.palette_no_match"));
        if (hovered != null) g.renderTooltip(font, new ItemStack(hovered), mouseX, mouseY);
    }

    private int panelX() { return (width - panelW) / 2; }
    private int panelY() { return (height - panelH) / 2; }
    private int gridX() { return panelX() + 10; }
    private int gridY() { return panelY() + 46; }
    private int gridW() { return panelW - 20; }
    private int gridH() { return panelH - 46 - 30; }

    @Override
    public void onClose() {
        if (minecraft != null) minecraft.setScreen(parent);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
