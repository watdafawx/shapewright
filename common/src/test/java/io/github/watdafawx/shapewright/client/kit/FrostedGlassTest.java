package io.github.watdafawx.shapewright.client.kit;

import io.github.watdafawx.foxui.GuiKitTheme;
import io.github.watdafawx.foxui.KitBackdrop;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The Frosted Glass look: its fixed colours, text that stays readable over any world, opaque previews, one blur per frame. */
class FrostedGlassTest {

    private static final int[] WORLDS = {0xFFFFFFFF, 0xFF000000, 0xFF808080, 0xFF7BA4FF, 0xFF4C7A2E};

    /** {@code text} reads at {@code ratio} or better on the stacked surfaces, over every world. */
    private static void readable(String what, int text, double ratio, int... layers) {
        for (int world : WORLDS) {
            int bg = world;
            for (int layer : layers) bg = GuiKitTheme.over(layer, bg);
            double got = GuiKitTheme.contrastRatio(text, bg);
            assertTrue(got >= ratio - 0.05, String.format("%s %06X on %06X over %06X: %.2f", what, text & 0xFFFFFF, bg & 0xFFFFFF, world & 0xFFFFFF, got));
        }
    }

    @Test
    void darkGlassIsSmokedBlueGrey() {
        GuiKitTheme t = GuiKitTheme.frosted(true);
        assertTrue(t.glass && t.dark);
        assertEquals(0x18202E, t.panelFill & 0xFFFFFF);
        assertEquals(0.80, (t.panelFill >>> 24) / 255.0, 0.01);
        assertEquals(0xFFFFFF, t.edge & 0xFFFFFF);
        assertTrue((t.edge >>> 24) <= 0x60, "the edge is subtle");
        assertEquals(0, t.rimDark >>> 24, "no dark bevel");
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void textReadsOverAnyWorld(boolean dark) {
        GuiKitTheme t = GuiKitTheme.frosted(dark);
        int panel = t.panelFill, well = t.wellFill;
        readable("text", t.text, 4.5, panel);
        readable("muted", t.muted, 4.5, panel);
        readable("error", t.error, 4.5, panel);
        readable("gold", t.accentGold, 4.5, panel);
        readable("green", t.accentGreen, 4.5, panel);
        readable("blue", t.accentBlue, 4.5, panel);
        readable("button", t.btnText, 4.5, panel, t.btnFill);
        readable("disabled button", t.btnDisabledText, 4.5, panel, t.btnDisabledFill);
        readable("field", t.fieldText, 4.5, panel, t.fieldFill);
        readable("disabled field", t.fieldDisabledText, 4.5, panel, t.fieldDisabledFill);
        readable("hint", t.fieldHint, 4.4, panel, t.fieldFill);
        for (int row : new int[]{t.rowFill, t.rowHoverFill}) {
            readable("row", t.rowText, 4.5, panel, well, row);
            readable("muted row", t.rowMuted, 4.5, panel, well, row);
            readable("gold row", t.rowAccentGold, 4.5, panel, well, row);
            readable("green row", t.rowAccentGreen, 4.5, panel, well, row);
        }
        readable("overlay", t.overlayText, 4.5, t.overlayFill);
        readable("muted overlay", t.overlayMuted, 4.5, t.overlayFill);
        readable("popover", t.text, 4.5, t.popoverFill);
        readable("pill on", t.pillOnText, 4.5, t.pillOnBg);
        readable("pill off", t.pillOffText, 4.5, t.pillOffBg);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void selectionIsTranslucentBlueWithWhiteTextAndAnAccentEdge(boolean dark) {
        GuiKitTheme t = GuiKitTheme.frosted(dark);
        int alpha = t.rowSelFill >>> 24, r = t.rowSelFill >> 16 & 0xFF, g = t.rowSelFill >> 8 & 0xFF, b = t.rowSelFill & 0xFF;
        assertTrue(alpha > 0x80 && alpha < 0xF0, "translucent");
        assertTrue(b > g && g > r, "blue");
        assertEquals(0xFFFFFFFF, t.rowSelText);
        assertEquals(0xFFFFFFFF, t.btnHoverText);
        assertEquals(0xFF, t.rowSelBorder >>> 24, "the accent edge is solid");
        readable("selected row", t.rowSelText, 4.5, t.panelFill, t.wellFill, t.rowSelFill);
        readable("selected button", t.btnHoverText, 4.5, t.panelFill, t.rowSelFill);
        readable("hovered button", t.btnHoverText, 4.5, t.panelFill, t.btnHoverFill);
        readable("selected key on a popover", t.btnHoverText, 4.5, t.popoverFill, t.rowSelFill);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void previewsStayOpaqueAndMenusHideWhatIsUnderThem(boolean dark) {
        GuiKitTheme t = GuiKitTheme.frosted(dark);
        // KitUi.cutout's backing colour goes through fillFor: it must not be taken for one of the theme's own surfaces
        assertEquals(0xFF151822, t.fillFor(0xFF151822));
        assertTrue((t.popoverFill >>> 24) >= 0xF0);
        assertEquals(t.panelFill, t.fillFor(t.panelBg));
        assertEquals(t.rowSelFill, t.fillFor(t.rowSelBg));
    }

    @Test
    void theWorldIsBlurredOncePerFrame() {
        KitBackdrop.beginFrame();
        assertFalse(KitBackdrop.isBlurred());
        assertTrue(KitBackdrop.claim());
        assertFalse(KitBackdrop.claim());
        assertTrue(KitBackdrop.isBlurred());
        KitBackdrop.beginFrame();
        assertTrue(KitBackdrop.claim());
        KitBackdrop.beginFrame();
    }

    @Test
    void blurGrowsWithTheWindow() {
        assertEquals(8, KitBackdrop.radius(1080, 0));
        assertEquals(16, KitBackdrop.radius(2160, 5));
        assertEquals(10, KitBackdrop.radius(1080, 10));
        assertTrue(KitBackdrop.radius(240, 0) >= 3);
    }
}
