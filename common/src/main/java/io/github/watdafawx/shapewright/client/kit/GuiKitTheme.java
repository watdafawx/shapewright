package io.github.watdafawx.shapewright.client.kit;

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.platform.NativeImage;

import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.WidgetSprites;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;

/**
 * Shared AE2-style visual theme, surface sampler, WCAG AA contrast solver and drawing helpers.
 *
 * <p>Zero compile-time AE2 dependency: when AE2 is installed and the desired polarity matches the active resource pack,
 * it renders AE2's own {@code background.png}, {@code button*.png} sprites and {@code text_field.png} directly (so
 * default AE2 gives light silver and AE2 Darkmode skins it automatically). When the player forces the opposite polarity
 * or AE2 is absent, an original procedural beveled skin ({@link Skin#PROCEDURAL_DARK} / {@link Skin#PROCEDURAL_LIGHT})
 * is drawn instead.
 *
 * <p>Every text colour is verified against the actual background pixel it sits on and nudged to meet WCAG AA
 * (&ge; 4.5:1) when a resource pack's raw palette falls short.
 */
public final class GuiKitTheme {
    public enum Skin {
        AE2_TEXTURES,
        PROCEDURAL_LIGHT,
        PROCEDURAL_DARK
    }

    /** Backlit pill colour triplet (solid recessed background guarantees high contrast across every skin). */
    public record PillColors(int bg, int border, int text) {
        public static PillColors of(int bg, int border, int rawText, double minRatio) {
            return new PillColors(bg, border, ensureContrast(rawText, bg, minRatio));
        }
    }

    public static final ResourceLocation AE2_PANEL = ResourceLocation.fromNamespaceAndPath("ae2", "textures/guis/background.png");
    public static final ResourceLocation AE2_TEXT_FIELD = ResourceLocation.fromNamespaceAndPath("ae2", "textures/guis/text_field.png");
    public static final ResourceLocation AE2_PALETTE = ResourceLocation.fromNamespaceAndPath("ae2", "screens/common/palette.json");
    public static final ResourceLocation AE2_BTN_TEX = ResourceLocation.fromNamespaceAndPath("ae2", "textures/gui/sprites/button.png");
    public static final ResourceLocation AE2_BTN_HOVER_TEX = ResourceLocation.fromNamespaceAndPath("ae2", "textures/gui/sprites/button_highlighted.png");
    public static final ResourceLocation AE2_BTN_DISABLED_TEX = ResourceLocation.fromNamespaceAndPath("ae2", "textures/gui/sprites/button_disabled.png");
    public static final WidgetSprites AE2_BUTTON_SPRITES = new WidgetSprites(
            ResourceLocation.fromNamespaceAndPath("ae2", "button"),
            ResourceLocation.fromNamespaceAndPath("ae2", "button_disabled"),
            ResourceLocation.fromNamespaceAndPath("ae2", "button_highlighted"));

    // Reusable semantic pill palettes (all >= 6:1 contrast on their own recessed dark fill)
    public static final PillColors PILL_ON = PillColors.of(0xFF14341D, 0xFF0A1D10, 0xFF6EFF92, 7.0);
    public static final PillColors PILL_OFF = PillColors.of(0xFF3D1619, 0xFF220A0C, 0xFFFF9696, 6.5);
    public static final PillColors PILL_DIS_ON = PillColors.of(0xFF242731, 0xFF14161D, 0xFF8FD9A0, 6.0);
    public static final PillColors PILL_DIS_OFF = PillColors.of(0xFF242731, 0xFF14161D, 0xFFE6A2A2, 5.5);
    public static final PillColors PILL_DIS_NEUTRAL = PillColors.of(0xFF242731, 0xFF14161D, 0xFFB8C0D2, 5.5);
    public static final PillColors PILL_SAPPHIRE = PillColors.of(0xFF1C2947, 0xFF0D1528, 0xFFA2C8FF, 6.5);
    public static final PillColors PILL_TEAL = PillColors.of(0xFF12363A, 0xFF081C1F, 0xFF72F0F5, 6.5);
    public static final PillColors PILL_AMBER = PillColors.of(0xFF3E290D, 0xFF211506, 0xFFFFD26E, 6.5);
    public static final PillColors PILL_VIOLET = PillColors.of(0xFF2B1E42, 0xFF160E24, 0xFFD4B2FF, 6.5);
    public static final PillColors PILL_SLATE = PillColors.of(0xFF252A36, 0xFF13161E, 0xFFD0D7E6, 6.5);

    // Procedural light palette (original, AE2-inspired beveled geometry)
    private static final int PL_OUTER = 0xFF3C3E50;
    private static final int PL_HI = 0xFFF4F5F8;
    private static final int PL_SHADE = 0xFF858B9E;
    private static final int PL_PANEL = 0xFFC8CAD4;
    private static final int PL_BTN_HI = 0xFFB6BACD;
    private static final int PL_BTN_SHADE = 0xFF6B7088;
    private static final int PL_BTN = 0xFF9DA2B8;
    private static final int PL_HOV_HI = 0xFFE0FFFF;
    private static final int PL_HOV_SHADE = 0xFF688AB8;
    private static final int PL_HOV = 0xFF98D2FF;
    private static final int PL_DIS_HI = 0xFF8389A0;
    private static final int PL_DIS_SHADE = 0xFF5A5E76;
    private static final int PL_DIS = 0xFF6C718A;
    private static final int PL_FLD_OUTER = 0xFFF4F5F8;
    private static final int PL_FLD_IN = 0xFF686D86;
    private static final int PL_FLD = 0xFFA3A8BC;
    private static final int PL_FLD_DIS_IN = 0xFF3E4054;
    private static final int PL_FLD_DIS = 0xFF50536C;

    // Procedural dark palette (original cool charcoal slate, zero third-party assets)
    private static final int PD_OUTER = 0xFF0E1016;
    private static final int PD_HI = 0xFF5B6175;
    private static final int PD_SHADE = 0xFF1A1D27;
    private static final int PD_PANEL = 0xFF2B2F3B;
    private static final int PD_BTN_HI = 0xFF474D61;
    private static final int PD_BTN_SHADE = 0xFF181B24;
    private static final int PD_BTN = 0xFF323746;
    private static final int PD_HOV_HI = 0xFFC8ECFF;
    private static final int PD_HOV_SHADE = 0xFF5282B0;
    private static final int PD_HOV = 0xFF7CC0F5;
    private static final int PD_DIS_HI = 0xFF272B38;
    private static final int PD_DIS_SHADE = 0xFF151720;
    private static final int PD_DIS = 0xFF1E212B;
    private static final int PD_FLD_OUTER = 0xFF60677C;
    private static final int PD_FLD_IN = 0xFF12141C;
    private static final int PD_FLD = 0xFF1B1E28;
    private static final int PD_FLD_DIS_IN = 0xFF0B0D13;
    private static final int PD_FLD_DIS = 0xFF13161E;

    public final Skin skin;
    public final KitThemeMode mode;
    public final boolean hasAe2;
    public final boolean packIsDark;
    public final boolean dark;

    public final int panelBg;
    public final int text;
    public final int muted;
    public final int error;
    public final int dividerDark;
    public final int dividerLight;

    public final int btnBg;
    public final int btnHoverBg;
    public final int btnDisabledBg;
    public final int btnText;
    public final int btnHoverText;
    public final int btnDisabledText;
    public final boolean btnShadow;

    public final int fieldBg;
    public final int fieldDisabledBg;
    public final int fieldText;
    public final int fieldDisabledText;
    public final int fieldHint;
    public final int focusRing;

    // Backlit status pill colours (used inside ON/OFF toggle buttons; own solid bg guarantees >= 7:1 in every theme)
    public final int pillOnBg;
    public final int pillOnText;
    public final int pillOnBorder;
    public final int pillOffBg;
    public final int pillOffText;
    public final int pillOffBorder;
    public final int pillDisBg;
    public final int pillDisOnText;
    public final int pillDisOffText;
    public final int pillDisBorder;

    // Accent & list/well surface colours (all WCAG AA checked against their actual backgrounds)
    public final int accentGold;
    public final int accentGreen;
    public final int accentBlue;
    public final int wellBg;
    public final int rowBg;
    public final int rowHoverBg;
    public final int rowSelBg;
    public final int rowSelBorder;
    public final int rowText;
    public final int rowMuted;
    public final int rowAccentGold;
    public final int rowAccentGreen;
    public final int scrollTrack;
    public final int scrollThumb;

    // Compact tooltip-style overlay palette (for ToggleScreen)
    public final int overlayBg;
    public final int overlayOuter;
    public final int overlayInner;
    public final int overlayText;
    public final int overlayMuted;
    public final int overlayAccent;
    public final int overlayHover;

    private GuiKitTheme(Skin skin, KitThemeMode mode, boolean hasAe2, boolean packIsDark, boolean dark,
                        int panelBg, int rawText, int rawMuted, int rawError,
                        int btnBg, int btnHoverBg, int btnDisabledBg, boolean btnShadow,
                        int fieldBg, int fieldDisabledBg, int rawFieldText, int focusRing) {
        this.skin = skin;
        this.mode = mode;
        this.hasAe2 = hasAe2;
        this.packIsDark = packIsDark;
        this.dark = dark;
        this.panelBg = panelBg;
        this.btnBg = btnBg;
        this.btnHoverBg = btnHoverBg;
        this.btnDisabledBg = btnDisabledBg;
        this.btnShadow = btnShadow;
        this.fieldBg = fieldBg;
        this.fieldDisabledBg = fieldDisabledBg;
        this.focusRing = focusRing;

        this.text = ensureContrast(rawText, panelBg, 5.5);
        this.muted = ensureContrast(rawMuted, panelBg, 4.7);
        this.error = ensureContrast(rawError, panelBg, 4.8);
        this.dividerDark = dark ? 0xFF191B24 : 0xFF8A90A6;
        this.dividerLight = dark ? 0xFF4F5466 : 0xFFE9EBF2;

        boolean btnIsDark = relativeLuminance(btnBg) < 0.25;
        boolean hoverIsDark = relativeLuminance(btnHoverBg) < 0.25;
        boolean disIsDark = relativeLuminance(btnDisabledBg) < 0.25;
        this.btnText = ensureContrast(btnIsDark ? 0xFFF2F2F2 : 0xFF1D1E2A, btnBg, 5.0);
        this.btnHoverText = ensureContrast(hoverIsDark ? 0xFFF5F8FF : 0xFF14263C, btnHoverBg, 5.0);
        this.btnDisabledText = ensureContrast(disIsDark ? 0xFFAAB0C4 : 0xFF232534, btnDisabledBg, 4.6);

        boolean fldIsDark = relativeLuminance(fieldBg) < 0.25;
        boolean fldDisIsDark = relativeLuminance(fieldDisabledBg) < 0.25;
        this.fieldText = ensureContrast(fldIsDark ? rawFieldText : 0xFF1A1C28, fieldBg, 5.5);
        this.fieldDisabledText = ensureContrast(fldDisIsDark ? 0xFFC2C7D6 : 0xFF232534, fieldDisabledBg, 4.8);
        this.fieldHint = ensureContrast(fldIsDark ? 0xFF8D95AA : 0xFF474C60, fieldBg, 4.5);

        this.pillOnBg = PILL_ON.bg();
        this.pillOnBorder = PILL_ON.border();
        this.pillOnText = PILL_ON.text();
        this.pillOffBg = PILL_OFF.bg();
        this.pillOffBorder = PILL_OFF.border();
        this.pillOffText = PILL_OFF.text();
        this.pillDisBg = PILL_DIS_ON.bg();
        this.pillDisBorder = PILL_DIS_ON.border();
        this.pillDisOnText = PILL_DIS_ON.text();
        this.pillDisOffText = PILL_DIS_OFF.text();

        this.accentGold = ensureContrast(dark ? 0xFFFFC94D : 0xFF8F5200, panelBg, 4.7);
        this.accentGreen = ensureContrast(dark ? 0xFF66EE88 : 0xFF116B2D, panelBg, 4.7);
        this.accentBlue = ensureContrast(dark ? 0xFF7CC8FF : 0xFF16569C, panelBg, 4.7);

        // Recessed list well (ME monitor charcoal in dark mode; crisp cool silver well in light mode)
        this.wellBg = dark ? 0xFF151822 : 0xFFB2B6C6;
        this.rowBg = dark ? 0xFF1E2230 : 0xFFC2C6D4;
        this.rowHoverBg = dark ? 0xFF2A3145 : 0xFFD4DDF0;
        this.rowSelBg = dark ? 0xFF2C3B54 : 0xFFA2CDF4;
        this.rowSelBorder = dark ? 0xFF7CC0F5 : 0xFF2366A8;
        this.rowText = ensureContrast(dark ? 0xFFEDF0F7 : 0xFF1D1F2C, rowBg, 5.5);
        this.rowMuted = ensureContrast(dark ? 0xFF9EA6BC : 0xFF42475B, rowBg, 4.7);
        this.rowAccentGold = ensureContrast(dark ? 0xFFFFCA4F : 0xFF7C4400, rowSelBg, 4.7);
        this.rowAccentGreen = ensureContrast(dark ? 0xFF6AFF90 : 0xFF0E6028, rowBg, 4.7);
        this.scrollTrack = dark ? 0xFF0F121A : 0xFF8C91A6;
        this.scrollThumb = dark ? 0xFF5D6680 : 0xFF4F556B;

        // Compact overlay box (for ToggleScreen — stays tight and tooltip-like, never a bulky modal panel)
        this.overlayBg = dark ? 0xF2171A23 : 0xF4D4D7E2;
        this.overlayOuter = dark ? 0xFF0B0D13 : 0xFF3C3E50;
        this.overlayInner = dark ? 0xFF474E66 : 0xFFF4F5F8;
        this.overlayText = ensureContrast(dark ? 0xFFF0F3FA : 0xFF1E202E, overlayBg, 6.0);
        this.overlayMuted = ensureContrast(dark ? 0xFFA2AAC0 : 0xFF494E64, overlayBg, 4.8);
        this.overlayAccent = ensureContrast(dark ? 0xFFFFC94D : 0xFF8E4D00, overlayBg, 4.8);
        this.overlayHover = dark ? 0x3888C4FF : 0x44357EC7;
    }

    public static KitThemeMode savedMode() {
        return io.github.watdafawx.shapewright.config.ClientConfig.INSTANCE.getGuiTheme();
    }

    public static void saveMode(KitThemeMode mode) {
        var cfg = io.github.watdafawx.shapewright.config.ClientConfig.INSTANCE;
        cfg.setGuiTheme(mode);
        cfg.save();
    }

    /** Cycles AUTO -> opposite of active pack -> same as active pack -> AUTO, so the first click always flips visually. */
    public KitThemeMode nextMode() {
        KitThemeMode opposite = packIsDark ? KitThemeMode.LIGHT : KitThemeMode.DARK;
        KitThemeMode same = packIsDark ? KitThemeMode.DARK : KitThemeMode.LIGHT;
        if (mode == KitThemeMode.AUTO)
            return opposite;
        if (mode == opposite)
            return same;
        return KitThemeMode.AUTO;
    }

    public static GuiKitTheme load() {
        return load(savedMode());
    }

    public static GuiKitTheme load(KitThemeMode mode) {
        ResourceManager rm = Minecraft.getInstance().getResourceManager();
        boolean hasAe2 = rm.getResource(AE2_PANEL).isPresent() && rm.getResource(AE2_PALETTE).isPresent();

        int ae2PanelBg = 0xFFCBCCD4;
        int ae2BtnBg = 0xFF9A9FB4;
        int ae2BtnHovBg = 0xFF9CD3FF;
        int ae2BtnDisBg = 0xFF696D88;
        int ae2FldBg = 0xFF9A9FB4;
        int ae2FldDisBg = 0xFF4D4D67;
        int ae2Text = 0xFF413F54;
        int ae2Muted = 0xFF878FA5;
        int ae2Error = 0xFFCE2401;
        int ae2FldText = 0xFFF2F2F2;
        int ae2Focus = 0xFF49A8FF;

        boolean packIsDark = true;
        if (hasAe2) {
            ae2PanelBg = sampleCenter(rm, AE2_PANEL, 128, 128, ae2PanelBg);
            ae2BtnBg = sampleCenter(rm, AE2_BTN_TEX, 100, 10, ae2BtnBg);
            ae2BtnHovBg = sampleCenter(rm, AE2_BTN_HOVER_TEX, 100, 10, ae2BtnHovBg);
            ae2BtnDisBg = sampleCenter(rm, AE2_BTN_DISABLED_TEX, 100, 10, ae2BtnDisBg);
            ae2FldBg = sampleCenter(rm, AE2_TEXT_FIELD, 64, 6, ae2FldBg);
            ae2FldDisBg = sampleCenter(rm, AE2_TEXT_FIELD, 64, 18, ae2FldDisBg);

            JsonObject palette = readPalette(rm);
            if (palette != null) {
                ae2Text = parseColor(palette, "DEFAULT_TEXT_COLOR", ae2Text);
                ae2Muted = parseColor(palette, "MUTED_TEXT_COLOR", ae2Muted);
                ae2Error = parseColor(palette, "ERROR", ae2Error);
                ae2FldText = parseColor(palette, "TEXTFIELD_TEXT", ae2FldText);
                ae2Focus = parseColor(palette, "SELECTION_COLOR", ae2Focus);
            }
            packIsDark = relativeLuminance(ae2PanelBg) < 0.25;
        }

        Skin skin;
        if (mode == KitThemeMode.AUTO) {
            skin = hasAe2 ? Skin.AE2_TEXTURES : Skin.PROCEDURAL_DARK;
        } else if (mode == KitThemeMode.LIGHT) {
            skin = (hasAe2 && !packIsDark) ? Skin.AE2_TEXTURES : Skin.PROCEDURAL_LIGHT;
        } else {
            skin = (hasAe2 && packIsDark) ? Skin.AE2_TEXTURES : Skin.PROCEDURAL_DARK;
        }

        return switch (skin) {
            case AE2_TEXTURES -> new GuiKitTheme(
                    Skin.AE2_TEXTURES, mode, true, packIsDark, packIsDark,
                    ae2PanelBg, ae2Text, ae2Muted, ae2Error,
                    ae2BtnBg, ae2BtnHovBg, ae2BtnDisBg, false,
                    ae2FldBg, ae2FldDisBg, ae2FldText,
                    packIsDark ? 0xFF7EC8FF : 0xFF2878C8);
            case PROCEDURAL_LIGHT -> new GuiKitTheme(
                    Skin.PROCEDURAL_LIGHT, mode, hasAe2, packIsDark, false,
                    PL_PANEL, 0xFF383A4E, 0xFF4F5368, 0xFFA21C00,
                    PL_BTN, PL_HOV, PL_DIS, false,
                    PL_FLD, PL_FLD_DIS, 0xFF1A1C28, 0xFF2878C8);
            case PROCEDURAL_DARK -> new GuiKitTheme(
                    Skin.PROCEDURAL_DARK, mode, hasAe2, packIsDark, true,
                    PD_PANEL, 0xFFECEFF6, 0xFFB8BECD, 0xFFFF9090,
                    PD_BTN, PD_HOV, PD_DIS, false,
                    PD_FLD, PD_FLD_DIS, 0xFFF2F4FA, 0xFF7CC0F5);
        };
    }

    // ---- Drawing helpers -------------------------------------------------------------------------------------------

    public void drawPanel(GuiGraphics gg, int x, int y, int w, int h) {
        switch (skin) {
            case AE2_TEXTURES -> nineSlice(gg, AE2_PANEL, x, y, w, h, 256, 4);
            case PROCEDURAL_LIGHT -> drawBevelPanel(gg, x, y, w, h, PL_OUTER, PL_HI, PL_SHADE, PL_PANEL);
            case PROCEDURAL_DARK -> drawBevelPanel(gg, x, y, w, h, PD_OUTER, PD_HI, PD_SHADE, PD_PANEL);
        }
    }

    /** Tight tooltip-proportioned floating overlay frame (outer 1px dark line + inner 1px bevel + translucent fill). */
    public void drawOverlayBox(GuiGraphics gg, int x, int y, int w, int h) {
        gg.fill(x, y, x + w, y + h, overlayBg);
        gg.renderOutline(x, y, w, h, overlayOuter);
        gg.renderOutline(x + 1, y + 1, w - 2, h - 2, overlayInner);
    }

    public void drawButtonBg(GuiGraphics gg, int x, int y, int w, int h, boolean active, boolean hovered) {
        switch (skin) {
            case AE2_TEXTURES -> gg.blitSprite(AE2_BUTTON_SPRITES.get(active, hovered), x, y, w, h);
            case PROCEDURAL_LIGHT -> drawBevelButton(gg, x, y, w, h, active, hovered,
                    PL_OUTER, PL_BTN_HI, PL_BTN_SHADE, PL_BTN,
                    PL_HOV_HI, PL_HOV_SHADE, PL_HOV,
                    PL_DIS_HI, PL_DIS_SHADE, PL_DIS);
            case PROCEDURAL_DARK -> drawBevelButton(gg, x, y, w, h, active, hovered,
                    PD_OUTER, PD_BTN_HI, PD_BTN_SHADE, PD_BTN,
                    PD_HOV_HI, PD_HOV_SHADE, PD_HOV,
                    PD_DIS_HI, PD_DIS_SHADE, PD_DIS);
        }
    }

    /** Vertical text offset from the centred baseline: resting -1, hovered 0, disabled +1, following AE2's lowered button surface. */
    public int buttonTextYOffset(boolean active, boolean hovered) {
        // Measured on AE2's own 20 px button sprites: the lit top surface is rows 1-15 resting, 2-16 hovered, 3-17 disabled, so text
        // (centred at (h-7)/2) sits 1 px low resting and 1 px high disabled. It follows the lit surface, not the whole sprite.
        return !active ? 1 : (hovered ? 0 : -1);
    }

    /** Top y of a 7 px text line in a button of height {@code h} at {@code y}, centred on the lit surface of AE2's button for that state. */
    public int buttonTextY(int y, int h, boolean active, boolean hovered) {
        return y + (h - 7) / 2 + buttonTextYOffset(active, hovered);
    }

    /** Top y of a 7 px text line centred in a flat (unbevelled) box. */
    public int centredTextY(int y, int h) {
        return y + (h - 7) / 2;
    }

    public void drawFieldBg(GuiGraphics gg, int x, int y, int w, int h, boolean editable, boolean focused) {
        switch (skin) {
            case AE2_TEXTURES -> {
                int stripY = !editable ? 12 : (focused ? 24 : 0);
                nineSliceStrip(gg, AE2_TEXT_FIELD, x, y, w, h, 0, stripY, 128, 12, 128, 128);
                if (editable && focused)
                    gg.renderOutline(x, y, w, h, focusRing);
            }
            case PROCEDURAL_LIGHT -> drawBevelField(gg, x, y, w, h, editable, focused,
                    PL_FLD_OUTER, PL_FLD_IN, PL_FLD, PL_FLD_DIS_IN, PL_FLD_DIS, focusRing);
            case PROCEDURAL_DARK -> drawBevelField(gg, x, y, w, h, editable, focused,
                    PD_FLD_OUTER, PD_FLD_IN, PD_FLD, PD_FLD_DIS_IN, PD_FLD_DIS, focusRing);
        }
    }

    public void drawDivider(GuiGraphics gg, int x, int y, int w) {
        gg.fill(x, y, x + w, y + 1, dividerDark);
        gg.fill(x, y + 1, x + w, y + 2, dividerLight);
    }

    public void drawVerticalDivider(GuiGraphics gg, int x, int y, int h) {
        gg.fill(x, y, x + 1, y + h, dividerDark);
        gg.fill(x + 1, y, x + 2, y + h, dividerLight);
    }

    /** Draws a recessed frame (like an AE2 slot / monitor cutout) for previews, lists and inset readouts. */
    public void drawInsetFrame(GuiGraphics gg, int x, int y, int w, int h, int innerBg) {
        int topLeft = dark ? 0xFF10121A : 0xFF696D88;
        int bottomRight = dark ? 0xFF565C70 : 0xFFF2F2F2;
        gg.fill(x - 1, y - 1, x + w + 1, y, topLeft);
        gg.fill(x - 1, y, x, y + h + 1, topLeft);
        gg.fill(x, y + h, x + w + 1, y + h + 1, bottomRight);
        gg.fill(x + w, y, x + w + 1, y + h, bottomRight);
        gg.fill(x, y, x + w, y + h, innerBg);
    }

    /** Draws a backlit recessed pill badge (12 px tall leaves room for lowercase descenders). */
    public void drawPill(GuiGraphics gg, Font font, int x, int y, int w, int h, Component label, PillColors colors) {
        gg.fill(x, y, x + w, y + h, colors.border());
        gg.fill(x + 1, y + 1, x + w - 1, y + h - 1, colors.bg());
        int lw = font.width(label);
        int ty = y + (h - 7) / 2;
        drawClippedText(gg, font, label, x + Math.max(2, (w - lw) / 2), x + w - 2, ty, colors.text(), false);
    }

    /** Draws a compact vertical scrollbar track + thumb. */
    public void drawScrollbar(GuiGraphics gg, int x, int y, int w, int h, int scroll, int maxScroll, int visible, int total) {
        if (maxScroll <= 0 || total <= 0)
            return;
        int knobH = Math.max(12, h * visible / total);
        int knobY = y + (h - knobH) * scroll / maxScroll;
        gg.fill(x, y, x + w, y + h, scrollTrack);
        gg.fill(x, knobY, x + w, knobY + knobH, scrollThumb);
        if (w >= 3) {
            // AE2's scroller reads as a raised key: lit top and left edge, dark bottom edge.
            gg.fill(x, knobY, x + w, knobY + 1, dark ? 0xFF8F98B4 : 0xFFF2F2F2);
            gg.fill(x, knobY, x + 1, knobY + knobH, dark ? 0xFF8F98B4 : 0xFFF2F2F2);
            gg.fill(x, knobY + knobH - 1, x + w, knobY + knobH, dark ? 0xFF2A3042 : 0xFF2E3246);
        }
    }

    /** Draws text clipped to {@code [minX, maxX]}, smoothly panning horizontally if it overflows. */
    public static void drawClippedText(GuiGraphics gg, Font font, Component text, int minX, int maxX, int y, int color, boolean shadow) {
        int avail = maxX - minX;
        if (avail <= 0)
            return;
        int w = font.width(text);
        if (w <= avail) {
            gg.drawString(font, text, minX, y, color, shadow);
            return;
        }
        gg.enableScissor(minX, y - 1, maxX, y + 10);
        int overflow = w - avail;
        double t = (Math.sin(Util.getMillis() / 1000.0 * 1.4) + 1.0) * 0.5;
        gg.drawString(font, text, minX - (int) Math.round(overflow * t), y, color, shadow);
        gg.disableScissor();
    }

    private static void drawBevelPanel(GuiGraphics gg, int x, int y, int w, int h, int outer, int hi, int shade, int fill) {
        gg.fill(x, y, x + w, y + h, outer);
        gg.fill(x + 1, y + 1, x + w - 1, y + h - 1, fill);
        // 1px bright top/left bevel, 2px bottom/right shadow bevel matching AE2's background.png geometry
        gg.fill(x + 1, y + 1, x + w - 1, y + 2, hi);
        gg.fill(x + 1, y + 1, x + 2, y + h - 1, hi);
        gg.fill(x + 1, y + h - 3, x + w - 1, y + h - 1, shade);
        gg.fill(x + w - 3, y + 1, x + w - 1, y + h - 1, shade);
        gg.fill(x + w - 2, y + 1, x + w - 1, y + 2, fill);
        gg.fill(x + 1, y + h - 2, x + 2, y + h - 1, fill);
    }

    private static void drawBevelButton(GuiGraphics gg, int x, int y, int w, int h, boolean active, boolean hovered,
                                        int outer, int nHi, int nSh, int nFill,
                                        int hHi, int hSh, int hFill,
                                        int dHi, int dSh, int dFill) {
        int topDrop = !active ? 2 : (hovered ? 1 : 0);
        int hi = !active ? dHi : (hovered ? hHi : nHi);
        int sh = !active ? dSh : (hovered ? hSh : nSh);
        int fill = !active ? dFill : (hovered ? hFill : nFill);
        int by = y + topDrop;
        int bh = Math.max(4, h - topDrop);
        gg.fill(x, by, x + w, by + bh, outer);
        gg.fill(x + 1, by + 1, x + w - 1, by + bh - 1, fill);
        gg.fill(x + 1, by + 1, x + w - 1, by + 2, hi);
        gg.fill(x + 1, by + 1, x + 2, by + bh - 1, hi);
        // 2px bottom shadow bevel matching AE2's button.png geometry so text centering is identical across skins.
        // AE2's resting button has a 3 px shadow edge, the pressed (hovered) and disabled ones 2 px.
        int shadeH = topDrop == 0 ? 3 : 2;
        gg.fill(x + 1, by + bh - 1 - shadeH, x + w - 1, by + bh - 1, sh);
        gg.fill(x + w - 2, by + 1, x + w - 1, by + bh - 1, sh);
    }

    private static void drawBevelField(GuiGraphics gg, int x, int y, int w, int h, boolean editable, boolean focused,
                                       int outer, int inSh, int fill, int disSh, int disFill, int focus) {
        gg.fill(x, y, x + w, y + h, editable && focused ? focus : outer);
        int inner = editable ? fill : disFill;
        int sh = editable ? inSh : disSh;
        gg.fill(x + 1, y + 1, x + w - 1, y + h - 1, inner);
        gg.fill(x + 1, y + 1, x + w - 1, y + 3, sh);
        gg.fill(x + 1, y + 1, x + 2, y + h - 1, sh);
    }

    /** Nine-slices a full square texture with a {@code b}-pixel border (AE2's {@code background.png}). */
    private static void nineSlice(GuiGraphics gg, ResourceLocation tex, int x, int y, int w, int h, int size, int b) {
        int mid = size - 2 * b;
        int iw = w - 2 * b;
        int ih = h - 2 * b;
        gg.blit(tex, x, y, b, b, 0, 0, b, b, size, size);
        gg.blit(tex, x + w - b, y, b, b, size - b, 0, b, b, size, size);
        gg.blit(tex, x, y + h - b, b, b, 0, size - b, b, b, size, size);
        gg.blit(tex, x + w - b, y + h - b, b, b, size - b, size - b, b, b, size, size);
        gg.blit(tex, x + b, y, iw, b, b, 0, mid, b, size, size);
        gg.blit(tex, x + b, y + h - b, iw, b, b, size - b, mid, b, size, size);
        gg.blit(tex, x, y + b, b, ih, 0, b, b, mid, size, size);
        gg.blit(tex, x + w - b, y + b, b, ih, size - b, b, b, mid, size, size);
        gg.blit(tex, x + b, y + b, iw, ih, b, b, mid, mid, size, size);
    }

    /** Nine-slices a sub-rectangle strip from AE2's {@code text_field.png} (2px left/right, 3px top, 1px bottom). */
    private static void nineSliceStrip(GuiGraphics gg, ResourceLocation tex, int x, int y, int w, int h,
                                       int u, int v, int sw, int sh, int texW, int texH) {
        int bL = 2, bR = 2, bT = 3, bB = 1;
        int midW = sw - bL - bR;
        int midH = sh - bT - bB;
        int iw = Math.max(0, w - bL - bR);
        int ih = Math.max(0, h - bT - bB);
        gg.blit(tex, x, y, bL, bT, u, v, bL, bT, texW, texH);
        gg.blit(tex, x + w - bR, y, bR, bT, u + sw - bR, v, bR, bT, texW, texH);
        gg.blit(tex, x, y + h - bB, bL, bB, u, v + sh - bB, bL, bB, texW, texH);
        gg.blit(tex, x + w - bR, y + h - bB, bR, bB, u + sw - bR, v + sh - bB, bR, bB, texW, texH);
        gg.blit(tex, x + bL, y, iw, bT, u + bL, v, midW, bT, texW, texH);
        gg.blit(tex, x + bL, y + h - bB, iw, bB, u + bL, v + sh - bB, midW, bB, texW, texH);
        gg.blit(tex, x, y + bT, bL, ih, u, v + bT, bL, midH, texW, texH);
        gg.blit(tex, x + w - bR, y + bT, bR, ih, u + sw - bR, v + bT, bR, midH, texW, texH);
        gg.blit(tex, x + bL, y + bT, iw, ih, u + bL, v + bT, midW, midH, texW, texH);
    }

    // ---- Resource sampling & WCAG contrast math --------------------------------------------------------------------

    private static JsonObject readPalette(ResourceManager rm) {
        var res = rm.getResource(AE2_PALETTE);
        if (res.isEmpty())
            return null;
        try (var in = new InputStreamReader(res.get().open(), StandardCharsets.UTF_8)) {
            JsonObject root = JsonParser.parseReader(in).getAsJsonObject();
            return root.has("palette") ? root.getAsJsonObject("palette") : null;
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    /** Reads one opaque ARGB pixel from a loaded resource texture so contrast calculations use the real surface colour. */
    private static int sampleCenter(ResourceManager rm, ResourceLocation tex, int sx, int sy, int fallback) {
        var res = rm.getResource(tex);
        if (res.isEmpty())
            return fallback;
        try (var stream = res.get().open(); NativeImage img = NativeImage.read(stream)) {
            int px = Math.max(0, Math.min(img.getWidth() - 1, sx));
            int py = Math.max(0, Math.min(img.getHeight() - 1, sy));
            // NativeImage#getPixelRGBA returns ABGR in memory on little-endian systems.
            int abgr = img.getPixelRGBA(px, py);
            int a = (abgr >>> 24) & 0xFF;
            if (a < 128)
                return fallback;
            int r = abgr & 0xFF;
            int g = (abgr >>> 8) & 0xFF;
            int b = (abgr >>> 16) & 0xFF;
            return 0xFF000000 | (r << 16) | (g << 8) | b;
        } catch (IOException | RuntimeException e) {
            return fallback;
        }
    }

    private static int parseColor(JsonObject palette, String key, int fallback) {
        if (!palette.has(key))
            return fallback;
        String s = palette.get(key).getAsString().trim();
        if (s.startsWith("#"))
            s = s.substring(1);
        try {
            long v = Long.parseLong(s, 16);
            return (int) (s.length() <= 6 ? 0xFF000000L | v : v);
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    public static double relativeLuminance(int argb) {
        double r = linearize(((argb >> 16) & 0xFF) / 255.0);
        double g = linearize(((argb >> 8) & 0xFF) / 255.0);
        double b = linearize((argb & 0xFF) / 255.0);
        return 0.2126 * r + 0.7152 * g + 0.0722 * b;
    }

    private static double linearize(double c) {
        return c <= 0.03928 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4);
    }

    public static double contrastRatio(int fg, int bg) {
        double l1 = relativeLuminance(fg);
        double l2 = relativeLuminance(bg);
        double hi = Math.max(l1, l2);
        double lo = Math.min(l1, l2);
        return (hi + 0.05) / (lo + 0.05);
    }

    /** Nudges {@code fg} toward white or black (whichever has higher contrast against {@code bg}) until >= {@code minRatio}. */
    public static int ensureContrast(int fg, int bg, double minRatio) {
        int base = 0xFF000000 | (fg & 0xFFFFFF);
        if (contrastRatio(base, bg) >= minRatio)
            return base;
        int pole = contrastRatio(0xFFFFFFFF, bg) >= contrastRatio(0xFF000000, bg) ? 0xFFFFFFFF : 0xFF000000;
        if (contrastRatio(pole, bg) < minRatio)
            return pole;
        double lo = 0.0;
        double hi = 1.0;
        for (int i = 0; i < 16; i++) {
            double mid = (lo + hi) * 0.5;
            if (contrastRatio(blend(base, pole, mid), bg) >= minRatio)
                hi = mid;
            else
                lo = mid;
        }
        return blend(base, pole, hi);
    }

    private static int blend(int a, int b, double t) {
        int ar = (a >> 16) & 0xFF, ag = (a >> 8) & 0xFF, ab = a & 0xFF;
        int br = (b >> 16) & 0xFF, bg = (b >> 8) & 0xFF, bb = b & 0xFF;
        int r = (int) Math.round(ar + (br - ar) * t);
        int g = (int) Math.round(ag + (bg - ag) * t);
        int bl = (int) Math.round(ab + (bb - ab) * t);
        return 0xFF000000 | (r << 16) | (g << 8) | bl;
    }

    /** Diagnostic summary of every foreground/background contrast pair for dev check reports. */
    public String contrastSummary() {
        return String.format(Locale.ROOT,
                "skin=%s mode=%s dark=%s | text=%.2f muted=%.2f error=%.2f | btn=%.2f hover=%.2f dis=%.2f | field=%.2f fieldDis=%.2f | pillOn=%.2f pillOff=%.2f",
                skin, mode, dark,
                contrastRatio(text, panelBg), contrastRatio(muted, panelBg), contrastRatio(error, panelBg),
                contrastRatio(btnText, btnBg), contrastRatio(btnHoverText, btnHoverBg), contrastRatio(btnDisabledText, btnDisabledBg),
                contrastRatio(fieldText, fieldBg), contrastRatio(fieldDisabledText, fieldDisabledBg),
                contrastRatio(pillOnText, pillOnBg), contrastRatio(pillOffText, pillOffBg));
    }
}
