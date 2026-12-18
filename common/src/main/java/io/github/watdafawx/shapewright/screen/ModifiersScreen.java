package io.github.watdafawx.shapewright.screen;

import io.github.watdafawx.shapewright.client.kit.KitText;
import io.github.watdafawx.shapewright.client.kit.KitDisplayMenu;
import io.github.watdafawx.shapewright.client.kit.KitScaleBinding;
import io.github.watdafawx.shapewright.client.kit.KitScaled;
import io.github.watdafawx.shapewright.client.kit.KitUi;
import io.github.watdafawx.shapewright.client.kit.KitUi.Role;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import io.github.watdafawx.shapewright.modifier.*;
import io.github.watdafawx.shapewright.network.PacketHandler;
import io.github.watdafawx.shapewright.network.UpdateModifiersC2SPacket;

import java.util.ArrayList;
import java.util.List;

/**
 * Screen for managing the player's modifier list (mirror, array, radial).
 * Delegates field building to {@link ScreenWidgets} and per-modifier settings
 * to {@link ModifierSettingsPanel}.
 */
public class ModifiersScreen extends Screen implements KitScaled {

    // ---- layout ----
    private static final int PANEL_W = 408;
    private static final int PANEL_H = 214;
    private static final int HEADER_H = 24;
    private static final int FOOTER_H = 28;
    private static final int PAD = 10;
    private static final int LIST_W  = 176;
    private static final int DIV_OX  = PAD + LIST_W + 10;
    private static final int SET_OX  = DIV_OX + 10;
    private static final int ROW_H   = 22;

    // ---- state ----
    private int selectedIndex = -1;
    private List<IModifier> filteredModifiers = new ArrayList<>();
    private List<Integer> filteredToReal = new ArrayList<>();

    // ---- helpers ----
    private static final KitScaleBinding SCALE = KitScaleBinding.forScreen("modifiers", PANEL_W + 40, PANEL_H + 30);
    private KitDisplayMenu display;
    private ScreenWidgets widgets;
    private ModifierSettingsPanel settingsPanel;

    public ModifiersScreen() {
        super(Component.literal("Modifiers"));
    }

    @Override
    public KitScaleBinding scaleBinding() {
        return SCALE;
    }

    // =========================================================================
    // Init
    // =========================================================================

    @Override
    protected void init() {
        widgets = new ScreenWidgets(font, this::addRenderableWidget);
        settingsPanel = new ModifierSettingsPanel(widgets, this::rebuildWidgets);
        widgets.clear();
        rebuildFilteredList();

        int px = panelX(), py = panelY();
        display = KitUi.display(this, SCALE);
        addRenderableWidget(display.trigger(px + PANEL_W - PAD - 16, py + 4));
        buildListWidgets(px, py);

        // Right-side settings
        if (selectedIndex >= 0 && selectedIndex < filteredModifiers.size()) {
            int sx = px + SET_OX;
            int sy = py + HEADER_H + 10;
            settingsPanel.buildWidgets(filteredModifiers.get(selectedIndex), sx, sy);
        }

        addRenderableWidget(ScreenWidgets.primaryButton(
                px + PANEL_W - PAD - 66, py + PANEL_H - FOOTER_H + 6, 66, 16,
                Component.literal("Close"), btn -> onClose()));
    }

    // =========================================================================
    // Filtered list
    // =========================================================================

    private void rebuildFilteredList() {
        filteredModifiers.clear();
        filteredToReal.clear();
        String currentDim = currentDimension();
        List<IModifier> all = ModifierSystem.CLIENT.getModifiers();
        for (int i = 0; i < all.size(); i++) {
            IModifier m = all.get(i);
            String dim = m.getDimension();
            if (dim == null || dim.isEmpty() || dim.equals(currentDim)) {
                filteredModifiers.add(m);
                filteredToReal.add(i);
            }
        }
        if (selectedIndex >= filteredModifiers.size()) {
            selectedIndex = filteredModifiers.size() - 1;
        }
    }

    private static String currentDimension() {
        var player = Minecraft.getInstance().player;
        return player != null ? player.level().dimension().location().toString() : "";
    }

    // =========================================================================
    // Left panel: modifier list
    // =========================================================================

    private void buildListWidgets(int px, int py) {
        List<IModifier> modifiers = filteredModifiers;
        int lx = px + PAD;
        int rowBase = py + HEADER_H + 10;
        int count = modifiers.size();

        for (int i = 0; i < count; i++) {
            final int filteredIdx = i;
            final int realIdx = filteredToReal.get(i);
            IModifier modifier = modifiers.get(i);
            int ry = rowBase + i * ROW_H;

            widgets.addCheckbox(lx + 2, ry + 7, "", modifier.isEnabled(),
                    () -> { modifier.setEnabled(!modifier.isEnabled()); rebuildWidgets(); });

            Button upBtn = addRenderableWidget(ScreenWidgets.flatBuilder(Component.literal("↑"),
                            btn -> { ModifierSystem.CLIENT.moveModifier(realIdx, -1); selectedIndex = filteredIdx - 1; rebuildWidgets(); })
                    .bounds(lx + LIST_W - 44, ry + 4, 12, 14).build());
            if (filteredIdx == 0) upBtn.active = false;

            Button downBtn = addRenderableWidget(ScreenWidgets.flatBuilder(Component.literal("↓"),
                            btn -> { ModifierSystem.CLIENT.moveModifier(realIdx, +1); selectedIndex = filteredIdx + 1; rebuildWidgets(); })
                    .bounds(lx + LIST_W - 30, ry + 4, 12, 14).build());
            if (filteredIdx == count - 1) downBtn.active = false;

            addRenderableWidget(ScreenWidgets.flatBuilder(Component.literal("×"),
                            btn -> {
                                ModifierSystem.CLIENT.removeModifier(realIdx);
                                if (selectedIndex >= filteredModifiers.size() - 1) selectedIndex = filteredModifiers.size() - 2;
                                rebuildWidgets();
                            })
                    .bounds(lx + LIST_W - 16, ry + 4, 14, 14).build());
        }

        // Add buttons
        int addY = py + PANEL_H - FOOTER_H + 6;
        addRenderableWidget(ScreenWidgets.flatBuilder(Component.literal("+ Mirror"), btn -> {
            MirrorModifier mirror = new MirrorModifier();
            var pos = playerBlockPos();
            mirror.originX = pos.getX(); mirror.originY = pos.getY(); mirror.originZ = pos.getZ();
            mirror.setDimension(currentDimension());
            ModifierSystem.CLIENT.addModifier(mirror);
            rebuildFilteredList();
            selectedIndex = filteredModifiers.size() - 1;
            rebuildWidgets();
        }).bounds(px + 4, addY, 58, 16).build());

        addRenderableWidget(ScreenWidgets.flatBuilder(Component.literal("+ Array"), btn -> {
            ArrayModifier array = new ArrayModifier();
            array.setDimension(currentDimension());
            ModifierSystem.CLIENT.addModifier(array);
            rebuildFilteredList();
            selectedIndex = filteredModifiers.size() - 1;
            rebuildWidgets();
        }).bounds(px + 66, addY, 52, 16).build());

        addRenderableWidget(ScreenWidgets.flatBuilder(Component.literal("+ Radial"), btn -> {
            RadialMirrorModifier radial = new RadialMirrorModifier();
            var pos = playerBlockPos();
            radial.originX = pos.getX(); radial.originY = pos.getY(); radial.originZ = pos.getZ();
            radial.setDimension(currentDimension());
            ModifierSystem.CLIENT.addModifier(radial);
            rebuildFilteredList();
            selectedIndex = filteredModifiers.size() - 1;
            rebuildWidgets();
        }).bounds(px + 122, addY, 56, 16).build());


    }

    // =========================================================================
    // Input handling
    // =========================================================================

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (widgets.handleCheckboxClick(mouseX, mouseY)) return true;

        int px = panelX(), py = panelY();
        int lx = px + PAD;
        int rowBase = py + HEADER_H + 10;

        for (int i = 0; i < filteredModifiers.size(); i++) {
            int ry = rowBase + i * ROW_H;
            if (mouseX >= lx + 18 && mouseX < lx + LIST_W - 47
                    && mouseY >= ry && mouseY < ry + ROW_H) {
                if (selectedIndex != i) {
                    selectedIndex = i;
                    rebuildWidgets();
                    return true;
                }
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (widgets.handleScroll(mouseX, mouseY, scrollY)) return true;
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    // =========================================================================
    // Rendering
    // =========================================================================

    /** Everything that sits under the widgets: the panel, the list rows, the headings. */
    @Override
    public void renderBackground(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        KitUi.backdrop(graphics, 0, 0, this.width, this.height);
        int px = panelX(), py = panelY();
        int divX = px + DIV_OX;
        KitUi.panel(graphics, px, py, PANEL_W, PANEL_H);
        KitUi.divider(graphics, px + PAD, py + HEADER_H, PANEL_W - 2 * PAD);
        KitUi.divider(graphics, px + PAD, py + PANEL_H - FOOTER_H, PANEL_W - 2 * PAD);

        // Vertical divider between list and settings
        KitUi.verticalDivider(graphics, divX, py + HEADER_H + 4, PANEL_H - HEADER_H - FOOTER_H - 8);

        // Header titles
        KitUi.drawText(graphics, font, "Modifiers", px + PAD, py + 8, Role.TEXT);
        String settingsHeader = (selectedIndex >= 0 && selectedIndex < filteredModifiers.size())
                ? filteredModifiers.get(selectedIndex).getDisplayName().getString() + " Settings"
                : "Settings";
        KitUi.drawText(graphics, font, font.plainSubstrByWidth(settingsHeader, px + PANEL_W - PAD - 22 - (divX + 10)),
                divX + 10, py + 8, Role.MUTED);

        // List rows
        int lx = px + PAD;
        int rowBase = py + HEADER_H + 10;
        if (filteredModifiers.isEmpty()) {
            KitUi.drawText(graphics, font, "Add a modifier below.", lx + 2, rowBase + 7, Role.MUTED);
        } else {
            for (int i = 0; i < filteredModifiers.size(); i++) {
                int ry = rowBase + i * ROW_H;
                boolean hovered = mouseX >= lx + 18 && mouseX < lx + LIST_W - 47 && mouseY >= ry && mouseY < ry + ROW_H - 1;
                KitUi.row(graphics, lx, ry, LIST_W, ROW_H - 1, hovered, i == selectedIndex);
                graphics.drawString(font, filteredModifiers.get(i).getDisplayName().getString(),
                        lx + 20, ry + 7, KitText.rowText(i == selectedIndex), false);
            }
        }
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);

        int px = panelX(), py = panelY();
        // Settings labels
        if (selectedIndex >= 0 && selectedIndex < filteredModifiers.size()) {
            int sx = px + SET_OX;
            int sy = py + 24;
            settingsPanel.renderLabels(graphics, filteredModifiers.get(selectedIndex), sx, sy);
        } else if (!filteredModifiers.isEmpty()) {
            KitUi.drawText(graphics, font, "Select a modifier", px + DIV_OX + 6, py + 32, Role.MUTED);
        }
    }

    // =========================================================================
    // Helpers
    // =========================================================================

    private int panelX() { return (width - PANEL_W) / 2; }
    private int panelY() { return (height - PANEL_H) / 2; }

    private static BlockPos playerBlockPos() {
        var player = Minecraft.getInstance().player;
        return player != null ? player.blockPosition() : BlockPos.ZERO;
    }

    @Override
    public void onClose() {
        String json = ModifierSerializer.serialize(ModifierSystem.CLIENT.getModifiers());
        PacketHandler.sendToServer(new UpdateModifiersC2SPacket(json));
        super.onClose();
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
