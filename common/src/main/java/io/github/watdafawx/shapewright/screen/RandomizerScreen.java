package io.github.watdafawx.shapewright.screen;

import io.github.watdafawx.foxui.KitScaleBinding;
import io.github.watdafawx.foxui.KitScaled;
import io.github.watdafawx.foxui.KitSprites;
import io.github.watdafawx.shapewright.client.kit.KitUi;
import io.github.watdafawx.shapewright.client.kit.KitUi.Role;
import io.github.watdafawx.shapewright.client.kit.ShapeKit;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.Slot;
import io.github.watdafawx.shapewright.item.RandomizerToolData;
import io.github.watdafawx.shapewright.menu.RandomizerMenu;

/** Dispenser-style randomizer palette backed by a normal player inventory menu. */
public class RandomizerScreen extends AbstractContainerScreen<RandomizerMenu> implements KitScaled {
    private static final int RATIO_Y = 19;
    private static final int RATIO_WIDTH = 16;
    private static final int RATIO_HEIGHT = 14;
    /** The slot positions are fixed by the menu in vanilla GUI pixels, so this screen keeps the game's scale (the default). */
    private static final KitScaleBinding SCALE = KitScaleBinding.forScreen(ShapeKit.PREFS, "randomizer", 176 + 40, 150 + 30);
    /** The little up/down arrows that say a ratio can be scrolled. */
    private static final String[] ARROW_UP = {".#.", "###"};
    private static final String[] ARROW_DOWN = {"###", ".#."};

    public RandomizerScreen(RandomizerMenu menu, Inventory playerInventory, Component title) {
        super(menu, playerInventory, title);
        imageWidth = 176;
        imageHeight = 150;
        inventoryLabelY = 56;
    }

    @Override
    public KitScaleBinding scaleBinding() {
        return SCALE;
    }

    @Override
    protected void init() {
        super.init();
        // In the title row, over the right end of the panel; the ratio cells start right under it
        addRenderableWidget(KitUi.display(this, SCALE).trigger(leftPos + imageWidth - 5 - 16, topPos + 3));
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);
        renderRatios(graphics, mouseX, mouseY);
        renderTooltip(graphics, mouseX, mouseY);
        int hoveredRatio = getHoveredRatio(mouseX, mouseY);
        if (hoveredRatio >= 0) {
            graphics.renderTooltip(font,
                    Component.translatable("shapewright.screen.randomizer.ratio.tooltip"), mouseX, mouseY);
        }
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontalAmount, double verticalAmount) {
        int slot = getHoveredRatio(mouseX, mouseY);
        if (slot < 0 || verticalAmount == 0) {
            return super.mouseScrolled(mouseX, mouseY, horizontalAmount, verticalAmount);
        }

        int delta = verticalAmount > 0 ? 1 : -1;
        if (menu.adjustRatioClient(slot, delta)) {
            Minecraft minecraft = Minecraft.getInstance();
            if (minecraft.gameMode != null) {
                minecraft.gameMode.handleInventoryButtonClick(menu.containerId,
                        slot + (delta > 0 ? 0 : RandomizerToolData.SLOT_COUNT));
            }
        }
        return true;
    }

    /** The kit's dim instead of vanilla's dark gradient, which would hide the blurred world. */
    @Override
    public void renderTransparentBackground(GuiGraphics graphics) {
        if (KitUi.theme().glass) KitUi.backdrop(graphics, 0, 0, width, height);
        else super.renderTransparentBackground(graphics);
    }

    /** The panel, the ratio cells and every slot of the menu; the widgets (the cog) are drawn over it. */
    @Override
    protected void renderBg(GuiGraphics graphics, float partialTick, int mouseX, int mouseY) {
        KitUi.panel(graphics, leftPos, topPos, imageWidth, imageHeight);
        int hoveredRatio = getHoveredRatio(mouseX, mouseY);
        for (int i = 0; i < RandomizerToolData.SLOT_COUNT; i++) {
            KitUi.button(graphics, leftPos + 8 + i * 18, topPos + RATIO_Y, RATIO_WIDTH, RATIO_HEIGHT,
                    i == hoveredRatio ? KitUi.State.HOVER : KitUi.State.NORMAL);
        }
        // Slots keep the menu's positions: the 18 px cell starts one pixel up and left of the item
        for (Slot slot : menu.slots) {
            KitSprites.drawSlot(graphics, KitUi.theme(), leftPos + slot.x - 1, topPos + slot.y - 1);
        }
    }

    /** Title and inventory label in the kit's text colour (the vanilla ones are a fixed dark grey, no theme). */
    @Override
    protected void renderLabels(GuiGraphics graphics, int mouseX, int mouseY) {
        KitUi.drawText(graphics, font, font.plainSubstrByWidth(title.getString(), imageWidth - titleLabelX - 28),
                titleLabelX, titleLabelY, Role.TEXT);
        KitUi.drawText(graphics, font, playerInventoryTitle, inventoryLabelX, inventoryLabelY, Role.TEXT);
    }

    /** The ratio numbers, on the cells {@link #renderBg} drew. */
    private void renderRatios(GuiGraphics graphics, int mouseX, int mouseY) {
        int hoveredRatio = getHoveredRatio(mouseX, mouseY);
        for (int i = 0; i < RandomizerToolData.SLOT_COUNT; i++) {
            int x = leftPos + 8 + i * 18;
            int y = topPos + RATIO_Y;
            boolean hovered = i == hoveredRatio;
            KitUi.State state = hovered ? KitUi.State.HOVER : KitUi.State.NORMAL;
            int color = KitUi.buttonText(state);
            String text = Integer.toString(menu.getRatio(i));
            graphics.drawString(font, text, x + RATIO_WIDTH / 2 - font.width(text) / 2 - 3,
                    KitUi.theme().buttonTextY(y, RATIO_HEIGHT, true, hovered), color, false);
            KitSprites.drawMask(graphics, ARROW_UP, x + 11, y + 3, color);
            KitSprites.drawMask(graphics, ARROW_DOWN, x + 11, y + 8, color);
        }
    }

    private int getHoveredRatio(double mouseX, double mouseY) {
        if (mouseY < topPos + RATIO_Y || mouseY >= topPos + RATIO_Y + RATIO_HEIGHT) return -1;
        int slot = (int) ((mouseX - leftPos - 8) / 18);
        if (slot < 0 || slot >= RandomizerToolData.SLOT_COUNT) return -1;
        int x = leftPos + 8 + slot * 18;
        return mouseX >= x && mouseX < x + RATIO_WIDTH ? slot : -1;
    }
}
