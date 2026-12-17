package io.github.watdafawx.shapewright.screen;

import io.github.watdafawx.shapewright.client.kit.KitEditBox;
import io.github.watdafawx.shapewright.client.kit.KitScaleBinding;
import io.github.watdafawx.shapewright.client.kit.KitScaled;
import io.github.watdafawx.shapewright.client.kit.KitSwitch;
import io.github.watdafawx.shapewright.client.kit.KitTheme;
import io.github.watdafawx.shapewright.client.kit.KitTrackSlider;
import io.github.watdafawx.shapewright.client.kit.KitUi;
import io.github.watdafawx.shapewright.client.kit.KitUi.Role;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import io.github.watdafawx.shapewright.config.ClientConfig;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

public class ClientConfigScreen extends Screen implements KitScaled {

    private static final int PANEL_W = 310;
    private static final int HEADER_H = 26;
    private static final int FOOTER_H = 32;
    private static final int PAD_X = 14;
    private static final int PAD_Y = 8;
    private static final int ROW_H = 24;
    private static final int FIELD_W = 104;
    private static final int FIELD_H = 18;

    /** Extra block under the rows: the read-only token box and the bridge status line. */
    private static final int TOKEN_BLOCK_H = 76;

    private static final int SIZE_STEP_PCT = 5;
    private static final int SIZE_MIN_PCT = Math.round(ClientConfig.MIN_PREVIEW_BLOCK_SIZE * 100);
    private static final int SIZE_MAX_PCT = Math.round(ClientConfig.MAX_PREVIEW_BLOCK_SIZE * 100);

    private static final KitScaleBinding SCALE = KitScaleBinding.forScreen("client-config", PANEL_W + 40, 294 + 30);

    private int cardH() { return HEADER_H + PAD_Y * 2 + LABEL_KEYS.length * ROW_H + TOKEN_BLOCK_H + FOOTER_H; }
    private int cardLeft() { return (width - PANEL_W) / 2; }
    private int cardTop() { return (height - cardH()) / 2; }

    /** Label keys in row order, used for both rendering and tooltip lookup. */
    private static final String[] LABEL_KEYS = {
        "shapewright.config.preview_block_size",
        "shapewright.config.preview_block_transparency",
        "shapewright.config.max_block_previews",
        "shapewright.config.protect_tile_entities",
        "shapewright.config.web_bridge",
        "shapewright.config.web_bridge_token",
    };

    private float sizeValue;
    private float transparencyValue;
    private int maxBlockPreviews;
    private boolean protectTileEntities;
    private boolean webBridgeEnabled;

    private String originsText;
    /** The values are read from the config once; a rebuild (window resize, a new GUI scale) keeps what was changed since. */
    private boolean loaded;

    private EditBox maxPreviewsField;
    private EditBox originsBox;

    public ClientConfigScreen() {
        super(Component.translatable("shapewright.screen.client_config"));
    }

    @Override
    public KitScaleBinding scaleBinding() {
        return SCALE;
    }

    @Override
    protected void init() {
        super.init();
        ClientConfig cfg = ClientConfig.INSTANCE;

        if (!loaded) {
            loaded = true;
            sizeValue = cfg.getPreviewBlockSize();
            transparencyValue = cfg.getPreviewBlockTransparency();
            maxBlockPreviews = cfg.getMaxBlockPreviews();
            protectTileEntities = cfg.shouldProtectTileEntities();
            webBridgeEnabled = cfg.isWebBridgeEnabled();
            originsText = String.join(", ", cfg.getWebBridgeOrigins());
        }

        int left = cardLeft();
        int cTop = cardTop();
        int top = cTop + HEADER_H + PAD_Y;
        int fieldX = left + PANEL_W - FIELD_W - PAD_X;
        int rowY = top;

        addRenderableWidget(KitUi.display(this, SCALE).trigger(left + PANEL_W - 10 - 16, cTop + 5));

        // Row 1: Preview block size (stepped slider, 5% apart)
        int sizeSteps = (SIZE_MAX_PCT - SIZE_MIN_PCT) / SIZE_STEP_PCT;
        int sizeIdx = Math.clamp(Math.round((sizeValue * 100 - SIZE_MIN_PCT) / SIZE_STEP_PCT), 0, sizeSteps);
        addRenderableWidget(new KitTrackSlider(KitTheme::get, fieldX, rowY, FIELD_W, FIELD_H, Component.empty(), 0,
                0, sizeSteps, sizeIdx, "%", v -> sizeValue = sizeFromStep(v))
                .formatter(v -> (SIZE_MIN_PCT + v * SIZE_STEP_PCT) + "%"));

        // Row 2: Preview block transparency (stepped slider, 5% apart)
        rowY += ROW_H;
        addRenderableWidget(new KitTrackSlider(KitTheme::get, fieldX, rowY, FIELD_W, FIELD_H, Component.empty(), 0,
                0, 20, Math.clamp(Math.round(transparencyValue * 20f), 0, 20), "%", v -> transparencyValue = v / 20f)
                .formatter(v -> (v * 5) + "%"));

        // Row 3: Max block previews (int field with -/+ buttons)
        rowY += ROW_H;
        int btnW = 14;
        int editW = FIELD_W - btnW * 2;
        addRenderableWidget(ScreenWidgets.flatButton(fieldX, rowY, btnW, FIELD_H, Component.literal("−"),
                btn -> stepMaxPreviews(-50)));
        maxPreviewsField = new KitEditBox(KitTheme::get, font, fieldX + btnW, rowY + 1, editW, FIELD_H - 2);
        maxPreviewsField.setValue(String.valueOf(maxBlockPreviews));
        maxPreviewsField.setFilter(s -> s.isEmpty() || s.matches("\\d{0,5}"));
        maxPreviewsField.setResponder(s -> {
            try { maxBlockPreviews = Integer.parseInt(s); }
            catch (NumberFormatException ignored) {}
        });
        addRenderableWidget(maxPreviewsField);
        addRenderableWidget(ScreenWidgets.flatButton(fieldX + btnW + editW, rowY, btnW, FIELD_H, Component.literal("+"),
                btn -> stepMaxPreviews(50)));

        // Row 4: Protect tile entities (switch)
        rowY += ROW_H;
        addRenderableWidget(new KitSwitch(KitTheme::get, switchX(), rowY + (FIELD_H - KitSwitch.H) / 2, Component.empty(),
                protectTileEntities, on -> protectTileEntities = on));

        // Row 5: Web bridge (switch)
        rowY += ROW_H;
        addRenderableWidget(new KitSwitch(KitTheme::get, switchX(), rowY + (FIELD_H - KitSwitch.H) / 2, Component.empty(),
                webBridgeEnabled, on -> webBridgeEnabled = on));

        // Row 6: Copy the web bridge token
        rowY += ROW_H;
        addRenderableWidget(ScreenWidgets.flatBuilder(Component.translatable("shapewright.config.web_bridge_copy"),
                        btn -> {
                            net.minecraft.client.Minecraft.getInstance().keyboardHandler.setClipboard(cfg.getWebBridgeToken());
                            btn.setMessage(Component.translatable("shapewright.config.web_bridge_copied"));
                        })
                .bounds(fieldX, rowY, FIELD_W, FIELD_H).build());

        // Read-only token box, full width, under the rows
        rowY += ROW_H;
        EditBox tokenBox = new KitEditBox(KitTheme::get, font, left + PAD_X, rowY, PANEL_W - PAD_X * 2, FIELD_H);
        tokenBox.setMaxLength(128);
        tokenBox.setValue(cfg.getWebBridgeToken());
        tokenBox.setEditable(false);
        addRenderableWidget(tokenBox);

        // Allowed web pages for uploads. Read on every upload, so Save applies it while the game runs.
        originsBox = new KitEditBox(KitTheme::get, font, left + PAD_X, rowY + 46, PANEL_W - PAD_X * 2, FIELD_H);
        originsBox.setMaxLength(512);
        originsBox.setValue(originsText);
        originsBox.setResponder(text -> originsText = text);
        addRenderableWidget(originsBox);

        // Save / Cancel inside footer bar (right-aligned)
        int footerY = cTop + cardH() - FOOTER_H + 7;
        addRenderableWidget(ScreenWidgets.flatBuilder(Component.translatable("gui.cancel"), btn -> onClose())
                .bounds(left + PANEL_W - PAD_X - 126, footerY, 58, 18).build());
        addRenderableWidget(ScreenWidgets.primaryButton(left + PANEL_W - PAD_X - 62, footerY, 62, 18,
                Component.translatable("shapewright.button.save"), btn -> save()));
    }

    /** Switches line up with the right edge of the controls above and below. */
    private int switchX() {
        return cardLeft() + PANEL_W - PAD_X - KitSwitch.W;
    }

    private void stepMaxPreviews(int delta) {
        maxBlockPreviews = Math.clamp(maxBlockPreviews + delta,
                ClientConfig.MIN_MAX_BLOCK_PREVIEWS, ClientConfig.MAX_MAX_BLOCK_PREVIEWS);
        maxPreviewsField.setValue(String.valueOf(maxBlockPreviews));
    }

    private void save() {
        ClientConfig cfg = ClientConfig.INSTANCE;
        cfg.setPreviewBlockSize(sizeValue);
        cfg.setPreviewBlockTransparency(transparencyValue);
        cfg.setMaxBlockPreviews(maxBlockPreviews);
        cfg.setProtectTileEntities(protectTileEntities);
        cfg.setWebBridgeEnabled(webBridgeEnabled);
        java.util.List<String> origins = new java.util.ArrayList<>();
        for (String part : originsBox.getValue().split("[,\\s]+")) if (!part.isBlank()) origins.add(part.strip());
        cfg.setWebBridgeOrigins(origins);
        cfg.save();
        io.github.watdafawx.shapewright.webbridge.WebBridge.applyConfig();
        onClose();
    }

    // =========================================================================
    // Rendering
    // =========================================================================

    /** Everything that sits under the widgets: the panel and its dividers. */
    @Override
    public void renderBackground(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        KitUi.backdrop(graphics, 0, 0, this.width, this.height);
        int left = cardLeft(), cTop = cardTop();
        KitUi.panel(graphics, left, cTop, PANEL_W, cardH());
        KitUi.divider(graphics, left + PAD_X - 4, cTop + HEADER_H, PANEL_W - 2 * (PAD_X - 4));
        KitUi.divider(graphics, left + PAD_X - 4, cTop + cardH() - FOOTER_H, PANEL_W - 2 * (PAD_X - 4));
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);

        int left = cardLeft();
        int cTop = cardTop();
        int top = cTop + HEADER_H + PAD_Y;
        int labelX = left + PAD_X;

        // Header title, left-aligned: the cog sits at the right
        KitUi.drawText(graphics, font, title, left + 10, cTop + 8, Role.TEXT);

        // Labels, on the baseline of the 18 px controls
        int rowY = top;
        for (String key : LABEL_KEYS) {
            KitUi.drawText(graphics, font, Component.translatable(key), labelX, rowY + 5, Role.TEXT);
            rowY += ROW_H;
        }

        // Bridge status, under the token box
        int port = io.github.watdafawx.shapewright.webbridge.WebBridge.port();
        Component status = port > 0
                ? Component.translatable("shapewright.config.web_bridge_status_on", port)
                : Component.translatable("shapewright.config.web_bridge_status_off");
        KitUi.drawText(graphics, font, status, labelX, rowY + FIELD_H + 6, port > 0 ? Role.OK : Role.MUTED);
        KitUi.drawText(graphics, font, Component.translatable("shapewright.config.web_bridge_origins"), labelX, rowY + 34, Role.TEXT);

        // Tooltips — render last so they appear on top
        renderRowTooltips(graphics, mouseX, mouseY);
    }

    private void renderRowTooltips(GuiGraphics graphics, int mouseX, int mouseY) {
        int left = cardLeft();
        int top = cardTop() + HEADER_H + PAD_Y;
        int labelX = left + PAD_X;
        int labelMaxX = left + PANEL_W - FIELD_W - PAD_X - 8;

        if (mouseX < labelX || mouseX >= labelMaxX) return;

        int rowY = top;
        for (String key : LABEL_KEYS) {
            if (mouseY >= rowY && mouseY < rowY + ROW_H) {
                String tooltipKey = key + ".tooltip";
                String text = Component.translatable(tooltipKey).getString();
                if (!text.equals(tooltipKey)) {
                    String[] lines = text.split("\n");
                    List<Component> components = new ArrayList<>();
                    for (String line : lines) components.add(Component.literal(line));
                    graphics.renderTooltip(font, components, Optional.empty(), mouseX, mouseY);
                }
                return;
            }
            rowY += ROW_H;
        }
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontalAmount, double verticalAmount) {
        // Allow scrolling over the max previews field
        if (maxPreviewsField != null
                && mouseX >= maxPreviewsField.getX() && mouseX <= maxPreviewsField.getX() + maxPreviewsField.getWidth()
                && mouseY >= maxPreviewsField.getY() && mouseY <= maxPreviewsField.getY() + maxPreviewsField.getHeight()) {
            stepMaxPreviews(verticalAmount > 0 ? 50 : -50);
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, horizontalAmount, verticalAmount);
    }

    // =========================================================================
    // Value mapping
    // =========================================================================

    /** A slider step (5% apart, from the smallest size) as a size. */
    private static float sizeFromStep(int step) {
        return Math.round((SIZE_MIN_PCT + step * SIZE_STEP_PCT) * 0.2f) / 20f; // snap to 5%
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
