package io.github.watdafawx.shapewright.screen;

import io.github.watdafawx.foxui.KitEditBox;
import io.github.watdafawx.foxui.KitIconButton;
import io.github.watdafawx.foxui.KitScaleBinding;
import io.github.watdafawx.foxui.KitScaled;
import io.github.watdafawx.foxui.KitSwitch;
import io.github.watdafawx.shapewright.client.kit.KitTheme;
import io.github.watdafawx.shapewright.client.kit.KitUi;
import io.github.watdafawx.shapewright.client.kit.KitUi.Role;
import io.github.watdafawx.shapewright.client.kit.ShapeKit;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import io.github.watdafawx.shapewright.config.ServerConfig;
import io.github.watdafawx.shapewright.network.PacketHandler;
import io.github.watdafawx.shapewright.network.UpdateServerConfigC2SPacket;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Server configuration screen with survival and creative sections.
 */
public class ServerConfigScreen extends Screen implements KitScaled {

    private static final int PANEL_W = 316;
    private static final int HEADER_H = 26;
    private static final int ROW_H = 24;
    private static final int SECTION_GAP = 12;
    private static final int BOTTOM_BAR_H = 32;
    private static final int CARD_MARGIN_Y = 12;
    private static final int FIELD_H = 16;

    private static final KitScaleBinding SCALE = KitScaleBinding.forScreen(ShapeKit.PREFS, "server-config", PANEL_W + 40, 340);

    /** Tooltip keys for survival rows (in order). */
    private static final String[] SURVIVAL_TOOLTIP_KEYS = {
        "shapewright.config.reach.tooltip",
        "shapewright.config.max_blocks_placed.tooltip",
        "shapewright.config.array_max_blocks.tooltip",
        "shapewright.config.survival_max_room_blocks.tooltip",
        "shapewright.config.max_blocks_per_axis.tooltip",
        "shapewright.config.max_mirror_size.tooltip",
        "shapewright.config.max_array_count.tooltip",
        "shapewright.config.max_array_offset.tooltip",
        "shapewright.config.allow_breaking.tooltip",
        "shapewright.config.only_placed_blocks.tooltip",
        "shapewright.config.max_hardness.tooltip",
        "shapewright.config.require_tools.tooltip",
        "shapewright.config.use_durability.tooltip",
    };

    /** Tooltip keys for creative rows (in order). */
    private static final String[] CREATIVE_TOOLTIP_KEYS = {
        "shapewright.config.reach.tooltip",
        "shapewright.config.max_blocks_placed.tooltip",
        "shapewright.config.max_room_blocks.tooltip",
        "shapewright.config.max_blocks_per_axis.tooltip",
        "shapewright.config.max_mirror_size.tooltip",
        "shapewright.config.max_array_count.tooltip",
        "shapewright.config.max_array_offset.tooltip",
    };

    private static final String[] GENERAL_TOOLTIP_KEYS = {
        "shapewright.config.show_welcome_message.tooltip",
        "shapewright.config.show_build_mode_hint.tooltip",
        "shapewright.config.blocks_per_tick.tooltip",
        "shapewright.config.animate_builds.tooltip",
        "shapewright.config.editor_enabled.tooltip",
        "shapewright.config.editor_max_blocks.tooltip",
        "shapewright.config.editor_blocks_per_tick.tooltip",
    };

    private final ServerConfig scratch;

    // Survival
    private EditBox blocksPerTickField;
    private EditBox survReachField;
    private EditBox survMaxPlacedField;
    private EditBox survMaxRoomField;
    private EditBox arrayMaxField;
    private EditBox survAxisField;
    private EditBox survMirrorSizeField;
    private EditBox survArrayCountField;
    private EditBox survArrayOffsetField;
    private boolean survAllowBreaking;
    private boolean survOnlyPlacedBlocks;
    private EditBox survMaxHardnessField;
    private boolean survRequireTools;
    private boolean survUseDurability;

    // Creative
    private EditBox creReachField;
    private EditBox creMaxPlacedField;
    private EditBox creMaxRoomField;
    private EditBox creAxisField;
    private EditBox creMirrorSizeField;
    private EditBox creArrayCountField;
    private EditBox creArrayOffsetField;

    private boolean showWelcomeMessage;
    private boolean showBuildModeHint;
    private boolean animateBuilds;

    // World editor
    private boolean editorEnabled;
    private EditBox editorMaxBlocksField;
    private EditBox editorBlocksPerTickField;

    // Scrollable widgets in order for repositioning
    private final List<AbstractWidget> widgetOrder = new ArrayList<>();

    /** What was typed so far, by field, so a rebuild (window resize, a new GUI scale) keeps it. */
    private final Map<String, String> typed = new HashMap<>();
    private boolean loaded;
    private final ScrollBar bar = new ScrollBar();
    private KitIconButton cog;

    // Fixed buttons (not scrolled)
    private Button saveBtn;
    private Button cancelBtn;

    // Scroll state
    private int contentHeight;
    private int scrollOffset;
    private int maxScroll;

    public ServerConfigScreen() {
        super(Component.translatable("shapewright.screen.server_config"));
        scratch = ServerConfig.fromJson(ServerConfig.INSTANCE.toJson());
    }

    @Override
    public KitScaleBinding scaleBinding() {
        return SCALE;
    }

    @Override
    protected void init() {
        super.init(); // (keeps scrollOffset: init runs again on resize)
        widgetOrder.clear();

        // First time only: later builds keep what was switched meanwhile
        if (!loaded) {
            loaded = true;
            survAllowBreaking = scratch.survivalAllowBreaking;
            survOnlyPlacedBlocks = scratch.survivalOnlyPlacedBlocks;
            survRequireTools = scratch.survivalRequireTools;
            survUseDurability = scratch.survivalUseDurability;
            showWelcomeMessage = scratch.showWelcomeMessage;
            showBuildModeHint = scratch.showBuildModeHint;
            animateBuilds = scratch.animateBuilds;
            editorEnabled = scratch.editorEnabled;
        }

        cog = addRenderableWidget(KitUi.display(this, SCALE).trigger((width - PANEL_W) / 2 + PANEL_W - 10 - 16, CARD_MARGIN_Y + 5));

        int left = (width - PANEL_W) / 2;
        int fieldX = left + 220;
        int fieldW = 60;

        int y = 0;
        y += 24; // title

        // -- Survival section header --
        y += ROW_H;

        survReachField = addIntField(fieldX, fieldW, scratch.survivalReach); y += ROW_H;
        survMaxPlacedField = addIntField(fieldX, fieldW, scratch.survivalMaxBlocksPlaced); y += ROW_H;
        arrayMaxField = addIntField(fieldX, fieldW, scratch.arrayMaxBlocks); y += ROW_H;
        survMaxRoomField = addIntField(fieldX, fieldW, scratch.survivalMaxRoomBlocks); y += ROW_H;
        survAxisField = addIntField(fieldX, fieldW, scratch.survivalMaxBlocksPerAxis); y += ROW_H;
        survMirrorSizeField = addIntField(fieldX, fieldW, scratch.survivalMaxMirrorSize); y += ROW_H;
        survArrayCountField = addIntField(fieldX, fieldW, scratch.survivalMaxArrayCount); y += ROW_H;
        survArrayOffsetField = addIntField(fieldX, fieldW, scratch.survivalMaxArrayOffset); y += ROW_H;

        // Booleans — same fieldX and fieldW as int fields
        addSwitch(survAllowBreaking, on -> survAllowBreaking = on);
        y += ROW_H;

        addSwitch(survOnlyPlacedBlocks, on -> survOnlyPlacedBlocks = on);
        y += ROW_H;

        survMaxHardnessField = new KitEditBox(KitTheme::get, font, fieldX, 0, fieldW, FIELD_H);
        String hardnessKey = "f" + widgetOrder.size();
        survMaxHardnessField.setValue(typed.getOrDefault(hardnessKey, formatFloat(scratch.survivalMaxHardness)));
        survMaxHardnessField.setFilter(s -> s.isEmpty() || s.matches("-?\\d{0,5}\\.?\\d{0,2}"));
        survMaxHardnessField.setResponder(text -> typed.put(hardnessKey, text));
        addRenderableWidget(survMaxHardnessField);
        widgetOrder.add(survMaxHardnessField);
        y += ROW_H;

        addSwitch(survRequireTools, on -> survRequireTools = on);
        y += ROW_H;

        addSwitch(survUseDurability, on -> survUseDurability = on);
        y += ROW_H;

        y += SECTION_GAP;

        // -- Creative section header --
        y += ROW_H;

        creReachField = addIntField(fieldX, fieldW, scratch.creativeReach); y += ROW_H;
        creMaxPlacedField = addIntField(fieldX, fieldW, scratch.creativeMaxBlocksPlaced); y += ROW_H;
        creMaxRoomField = addIntField(fieldX, fieldW, scratch.creativeMaxRoomBlocks); y += ROW_H;
        creAxisField = addIntField(fieldX, fieldW, scratch.creativeMaxBlocksPerAxis); y += ROW_H;
        creMirrorSizeField = addIntField(fieldX, fieldW, scratch.creativeMaxMirrorSize); y += ROW_H;
        creArrayCountField = addIntField(fieldX, fieldW, scratch.creativeMaxArrayCount); y += ROW_H;
        creArrayOffsetField = addIntField(fieldX, fieldW, scratch.creativeMaxArrayOffset); y += ROW_H;

        y += SECTION_GAP;

        addSwitch(showWelcomeMessage, on -> showWelcomeMessage = on);
        y += ROW_H;

        addSwitch(showBuildModeHint, on -> showBuildModeHint = on);
        y += ROW_H;

        blocksPerTickField = addIntField(fieldX, fieldW, scratch.blocksPerTick); y += ROW_H;

        addSwitch(animateBuilds, on -> animateBuilds = on);
        y += ROW_H;

        addSwitch(editorEnabled, on -> editorEnabled = on);
        y += ROW_H;

        editorMaxBlocksField = addIntField(fieldX, fieldW, scratch.editorMaxBlocks); y += ROW_H;
        editorBlocksPerTickField = addIntField(fieldX, fieldW, scratch.editorBlocksPerTick); y += ROW_H;

        y += SECTION_GAP;
        contentHeight = y;

        // Save / Cancel — fixed inside footer bar of card
        int cardBottom = height - CARD_MARGIN_Y;
        int bottomY = cardBottom - BOTTOM_BAR_H + 7;
        cancelBtn = addRenderableWidget(ScreenWidgets.flatBuilder(Component.translatable("gui.cancel"), btn -> onClose())
                .bounds(left + PANEL_W - 14 - 126, bottomY, 58, 18).build());
        saveBtn = addRenderableWidget(ScreenWidgets.primaryButton(left + PANEL_W - 14 - 62, bottomY, 62, 18,
                Component.translatable("shapewright.button.save"), btn -> save()));

        int scrollableArea = (cardBottom - BOTTOM_BAR_H) - (CARD_MARGIN_Y + HEADER_H + 8);
        maxScroll = Math.max(0, contentHeight - scrollableArea);
        scrollOffset = Math.min(scrollOffset, maxScroll);
        repositionWidgets();
    }

    private EditBox addIntField(int x, int w, int value) {
        EditBox field = new KitEditBox(KitTheme::get, font, x, 0, w, FIELD_H);
        String key = "f" + widgetOrder.size();
        field.setValue(typed.getOrDefault(key, String.valueOf(value)));
        field.setFilter(s -> s.isEmpty() || s.matches("\\d{0,7}"));
        field.setResponder(text -> typed.put(key, text));
        addRenderableWidget(field);
        widgetOrder.add(field);
        return field;
    }

    /** An on/off setting in its row's control column; {@code set} keeps the screen's copy of the value. */
    private void addSwitch(boolean value, java.util.function.Consumer<Boolean> set) {
        KitSwitch toggle = new KitSwitch(KitTheme::get, 0, 0, Component.empty(), value, set);
        addRenderableWidget(toggle);
        widgetOrder.add(toggle);
    }

    private void repositionWidgets() {
        int left = (width - PANEL_W) / 2;
        int fieldX = left + PANEL_W - 14 - 80;
        int top = CARD_MARGIN_Y + HEADER_H + 1 - 16 - scrollOffset;
        int y = top + 24;
        int i = 0;

        // Survival header
        y += ROW_H;

        // 8 int fields + 4 toggles + 1 float field = 13 widgets
        for (int n = 0; n < 13; n++) { setPos(i++, fieldX, y); y += ROW_H; }

        y += SECTION_GAP;

        // Creative header
        y += ROW_H;

        // 7 int fields
        for (int n = 0; n < 7; n++) { setPos(i++, fieldX, y); y += ROW_H; }

        y += SECTION_GAP;

        // 2 general toggles, blocks per tick, the animation toggle and the world editor's 3
        for (int n = 0; n < 7; n++) { setPos(i++, fieldX, y); y += ROW_H; }
    }

    private void setPos(int index, int x, int y) {
        if (index >= widgetOrder.size()) return;
        AbstractWidget w = widgetOrder.get(index);
        if (w instanceof KitSwitch sw) sw.setPosition(x + 60 - KitSwitch.W, y + (18 - KitSwitch.H) / 2); // right edge of the fields
        else w.setPosition(x, y + (18 - w.getHeight()) / 2);
    }

    private void save() {
        scratch.survivalReach = parseOrDefault(survReachField.getValue(), 20);
        scratch.survivalMaxBlocksPlaced = parseOrDefault(survMaxPlacedField.getValue(), 200);
        scratch.arrayMaxBlocks = parseOrDefault(arrayMaxField.getValue(), 1_048_576);
        scratch.survivalMaxRoomBlocks = parseOrDefault(survMaxRoomField.getValue(), ServerConfig.DEFAULT_ROOM_BLOCKS);
        scratch.survivalMaxBlocksPerAxis = parseOrDefault(survAxisField.getValue(), 12);
        scratch.survivalMaxMirrorSize = parseOrDefault(survMirrorSizeField.getValue(), 32);
        scratch.survivalMaxArrayCount = parseOrDefault(survArrayCountField.getValue(), 10);
        scratch.survivalMaxArrayOffset = parseOrDefault(survArrayOffsetField.getValue(), 32);
        scratch.survivalAllowBreaking = survAllowBreaking;
        scratch.survivalOnlyPlacedBlocks = survOnlyPlacedBlocks;
        scratch.survivalMaxHardness = parseFloatOrDefault(survMaxHardnessField.getValue(), -1f);
        scratch.survivalRequireTools = survRequireTools;
        scratch.survivalUseDurability = survUseDurability;

        scratch.creativeReach = parseOrDefault(creReachField.getValue(), 64);
        scratch.creativeMaxBlocksPlaced = parseOrDefault(creMaxPlacedField.getValue(), 10000);
        scratch.creativeMaxRoomBlocks = parseOrDefault(creMaxRoomField.getValue(), ServerConfig.DEFAULT_ROOM_BLOCKS);
        scratch.creativeMaxBlocksPerAxis = parseOrDefault(creAxisField.getValue(), 64);
        scratch.creativeMaxMirrorSize = parseOrDefault(creMirrorSizeField.getValue(), 128);
        scratch.creativeMaxArrayCount = parseOrDefault(creArrayCountField.getValue(), 64);
        scratch.creativeMaxArrayOffset = parseOrDefault(creArrayOffsetField.getValue(), 128);

        scratch.showWelcomeMessage = showWelcomeMessage;
        scratch.showBuildModeHint = showBuildModeHint;
        scratch.blocksPerTick = parseOrDefault(blocksPerTickField.getValue(), 1000);
        scratch.animateBuilds = animateBuilds;
        scratch.editorEnabled = editorEnabled;
        scratch.editorMaxBlocks = parseOrDefault(editorMaxBlocksField.getValue(), 2_000_000);
        scratch.editorBlocksPerTick = parseOrDefault(editorBlocksPerTickField.getValue(), 32_768);

        scratch.clampAll();
        PacketHandler.sendToServer(new UpdateServerConfigC2SPacket(scratch.toJson()));
        onClose();
    }

    private int parseOrDefault(String s, int def) {
        try { return Integer.parseInt(s); } catch (NumberFormatException e) { return def; }
    }

    private float parseFloatOrDefault(String s, float def) {
        try { return Float.parseFloat(s); } catch (NumberFormatException e) { return def; }
    }

    @Override
    public void renderBackground(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick) {
        KitUi.backdrop(guiGraphics, 0, 0, this.width, this.height);
        int left = (width - PANEL_W) / 2;
        int cardH = height - CARD_MARGIN_Y * 2;
        KitUi.panel(guiGraphics, left, CARD_MARGIN_Y, PANEL_W, cardH);
        KitUi.divider(guiGraphics, left + 10, CARD_MARGIN_Y + HEADER_H, PANEL_W - 20);
        KitUi.divider(guiGraphics, left + 10, CARD_MARGIN_Y + cardH - BOTTOM_BAR_H, PANEL_W - 20);
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        int left = (width - PANEL_W) / 2;
        int cardTop = CARD_MARGIN_Y;
        int cardBottom = height - CARD_MARGIN_Y;
        int scrollTop = cardTop + HEADER_H + 2;
        int scrollBottom = cardBottom - BOTTOM_BAR_H;

        renderBackground(graphics, mouseX, mouseY, partialTick);

        // Fixed header title (never scrolls), left-aligned: the cog sits at the right
        KitUi.drawText(graphics, font, title, left + 10, cardTop + 8, Role.TEXT);

        int top = scrollTop - 16 - scrollOffset;
        int labelX = left + 14;

        // Scissor strictly inside card body between header and footer (both labels & scrolled widgets)
        graphics.enableScissor(left + 1, scrollTop, left + PANEL_W - 1, scrollBottom);
        for (AbstractWidget w : widgetOrder) {
            w.render(graphics, mouseX, mouseY, partialTick);
        }

        int y = top + 24;

        // --- Survival ---
        KitUi.drawText(graphics, font, Component.translatable("shapewright.config.section_survival"), labelX, y + 5, Role.ACCENT);
        y += ROW_H;
        drawLabel(graphics, labelX + 8, y, "shapewright.config.reach"); y += ROW_H;
        drawLabel(graphics, labelX + 8, y, "shapewright.config.max_blocks_placed"); y += ROW_H;
        drawLabel(graphics, labelX + 8, y, "shapewright.config.array_max_blocks"); y += ROW_H;
        drawLabel(graphics, labelX + 8, y, "shapewright.config.max_room_blocks"); y += ROW_H;
        drawLabel(graphics, labelX + 8, y, "shapewright.config.max_blocks_per_axis"); y += ROW_H;
        drawLabel(graphics, labelX + 8, y, "shapewright.config.max_mirror_size"); y += ROW_H;
        drawLabel(graphics, labelX + 8, y, "shapewright.config.max_array_count"); y += ROW_H;
        drawLabel(graphics, labelX + 8, y, "shapewright.config.max_array_offset"); y += ROW_H;
        drawLabel(graphics, labelX + 8, y, "shapewright.config.allow_breaking"); y += ROW_H;
        drawLabel(graphics, labelX + 8, y, "shapewright.config.only_placed_blocks"); y += ROW_H;
        drawLabel(graphics, labelX + 8, y, "shapewright.config.max_hardness"); y += ROW_H;
        drawLabel(graphics, labelX + 8, y, "shapewright.config.require_tools"); y += ROW_H;
        drawLabel(graphics, labelX + 8, y, "shapewright.config.use_durability"); y += ROW_H;

        y += SECTION_GAP;

        // --- Creative ---
        KitUi.drawText(graphics, font, Component.translatable("shapewright.config.section_creative"), labelX, y + 5, Role.ACCENT);
        y += ROW_H;
        drawLabel(graphics, labelX + 8, y, "shapewright.config.reach"); y += ROW_H;
        drawLabel(graphics, labelX + 8, y, "shapewright.config.max_blocks_placed"); y += ROW_H;
        drawLabel(graphics, labelX + 8, y, "shapewright.config.max_room_blocks"); y += ROW_H;
        drawLabel(graphics, labelX + 8, y, "shapewright.config.max_blocks_per_axis"); y += ROW_H;
        drawLabel(graphics, labelX + 8, y, "shapewright.config.max_mirror_size"); y += ROW_H;
        drawLabel(graphics, labelX + 8, y, "shapewright.config.max_array_count"); y += ROW_H;
        drawLabel(graphics, labelX + 8, y, "shapewright.config.max_array_offset"); y += ROW_H;

        y += SECTION_GAP;

        drawLabel(graphics, labelX + 8, y, "shapewright.config.show_welcome_message"); y += ROW_H;
        drawLabel(graphics, labelX + 8, y, "shapewright.config.show_build_mode_hint"); y += ROW_H;
        drawLabel(graphics, labelX + 8, y, "shapewright.config.blocks_per_tick"); y += ROW_H;
        drawLabel(graphics, labelX + 8, y, "shapewright.config.animate_builds"); y += ROW_H;
        drawLabel(graphics, labelX + 8, y, "shapewright.config.editor_enabled"); y += ROW_H;
        drawLabel(graphics, labelX + 8, y, "shapewright.config.editor_max_blocks"); y += ROW_H;
        drawLabel(graphics, labelX + 8, y, "shapewright.config.editor_blocks_per_tick"); y += ROW_H;

        graphics.disableScissor();

        // The scrollbar, then the cog and footer buttons after the scissor so they are never clipped
        bar.render(graphics, left + PANEL_W - 12, scrollTop, scrollBottom - scrollTop, contentHeight, visibleHeight(),
                scrollOffset, mouseX, mouseY);
        if (cog != null) cog.render(graphics, mouseX, mouseY, partialTick);
        if (cancelBtn != null) cancelBtn.render(graphics, mouseX, mouseY, partialTick);
        if (saveBtn != null) saveBtn.render(graphics, mouseX, mouseY, partialTick);

        // Tooltips — render last so they appear on top of everything
        renderRowTooltips(graphics, mouseX, mouseY);
    }

    private void renderRowTooltips(GuiGraphics graphics, int mouseX, int mouseY) {
        // Don't show tooltips if hovering over the bottom bar
        if (mouseY >= height - BOTTOM_BAR_H) return;

        int left = (width - PANEL_W) / 2;
        int labelX = left + 10 + 8;
        int labelMaxX = left + 215; // label area ends before the field column
        int top = 20 - scrollOffset;
        int y = top + 24;

        // Only show tooltip if mouse is over the label text area
        if (mouseX < labelX || mouseX >= labelMaxX) return;

        // Survival header row (no tooltip)
        y += ROW_H;

        // Survival data rows
        for (String key : SURVIVAL_TOOLTIP_KEYS) {
            if (mouseY >= y && mouseY < y + ROW_H) {
                renderMultiLineTooltip(graphics, key, mouseX, mouseY);
                return;
            }
            y += ROW_H;
        }

        y += SECTION_GAP;

        // Creative header row (no tooltip)
        y += ROW_H;

        // Creative data rows
        for (String key : CREATIVE_TOOLTIP_KEYS) {
            if (mouseY >= y && mouseY < y + ROW_H) {
                renderMultiLineTooltip(graphics, key, mouseX, mouseY);
                return;
            }
            y += ROW_H;
        }

        y += SECTION_GAP;

        // General data rows
        for (String key : GENERAL_TOOLTIP_KEYS) {
            if (mouseY >= y && mouseY < y + ROW_H) {
                renderMultiLineTooltip(graphics, key, mouseX, mouseY);
                return;
            }
            y += ROW_H;
        }
    }

    /** Renders a tooltip, splitting the translated text on newlines for multi-line support. */
    private void renderMultiLineTooltip(GuiGraphics graphics, String key, int mouseX, int mouseY) {
        String text = Component.translatable(key).getString();
        String[] lines = text.split("\n");
        List<Component> components = new ArrayList<>();
        for (String line : lines) {
            components.add(Component.literal(line));
        }
        graphics.renderTooltip(font, components, java.util.Optional.empty(), mouseX, mouseY);
    }

    private boolean isInRow(int mouseX, int mouseY, int left, int rowY) {
        return mouseX >= left && mouseX < left + PANEL_W && mouseY >= rowY && mouseY < rowY + ROW_H;
    }

    private void drawLabel(GuiGraphics graphics, int x, int y, String key) {
        KitUi.drawText(graphics, font, Component.translatable(key), x, y + 5, Role.TEXT);
    }

    private int bodyTop() { return CARD_MARGIN_Y + HEADER_H + 2; }
    private int bodyHeight() { return height - CARD_MARGIN_Y - BOTTOM_BAR_H - bodyTop(); }
    /** The height {@link #maxScroll} was worked out from, so the bar's thumb reaches its end exactly when the list does. */
    private int visibleHeight() { return (height - CARD_MARGIN_Y - BOTTOM_BAR_H) - (CARD_MARGIN_Y + HEADER_H + 8); }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button == 0 && bar.press(mouseX, mouseY, (width - PANEL_W) / 2 + PANEL_W - 12, bodyTop(), bodyHeight(),
                contentHeight, visibleHeight(), scrollOffset, v -> { scrollOffset = Math.clamp(v, 0, maxScroll); repositionWidgets(); })) {
            return true;
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dx, double dy) {
        if (bar.drag(mouseY, bodyTop(), bodyHeight(), contentHeight, visibleHeight(),
                v -> { scrollOffset = Math.clamp(v, 0, maxScroll); repositionWidgets(); })) {
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, dx, dy);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        bar.release();
        return super.mouseReleased(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontalAmount, double verticalAmount) {
        scrollOffset = Math.clamp((int) (scrollOffset - verticalAmount * 10), 0, maxScroll);
        repositionWidgets();
        return true;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    private static String formatFloat(float v) {
        return v == (int) v ? String.valueOf((int) v) : String.valueOf(v);
    }
}
