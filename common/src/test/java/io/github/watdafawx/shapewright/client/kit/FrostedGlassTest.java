package io.github.watdafawx.shapewright.client.kit;

import io.github.watdafawx.foxui.GuiKitTheme;
import io.github.watdafawx.foxui.KitBackdrop;
import net.minecraft.client.gui.GuiGraphics;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

/**
 * The Frosted Glass look: AE2's own key and field shapes with see-through faces, text (the theme's and this mod's {@link KitText})
 * that stays readable over any world, opaque previews, one blur per frame.
 */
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

    /** The pixels a painter leaves on an empty canvas. A see-through fill on a drawn pixel fails: it would show as a darker strip. */
    private record Canvas(int[] px) {
        static final int W = 48, H = 28;

        static Canvas of(Consumer<GuiGraphics> painter) {
            Canvas c = new Canvas(new int[W * H]);
            GuiGraphics gg = mock(GuiGraphics.class);
            doAnswer(call -> {
                int color = call.getArgument(4);
                for (int y = call.getArgument(1); y < call.<Integer>getArgument(3); y++)
                    for (int x = call.getArgument(0); x < call.<Integer>getArgument(2); x++) {
                        assertTrue(color >>> 24 == 0xFF || c.at(x, y) == 0, "translucent overlap at " + x + ", " + y);
                        c.px[y * W + x] = color;
                    }
                return null;
            }).when(gg).fill(anyInt(), anyInt(), anyInt(), anyInt(), anyInt());
            painter.accept(gg);
            return c;
        }

        int at(int x, int y) {
            return px[y * W + x];
        }
    }

    private static int alpha(int color) {
        return color >>> 24;
    }

    private static double light(int color) {
        return GuiKitTheme.contrastRatio(color | 0xFF000000, 0xFF000000);
    }

    private static Canvas key(GuiKitTheme t, GuiKitTheme.KeyState state) {
        return Canvas.of(gg -> t.drawKey(gg, 0, 0, 40, 20, state));
    }

    /** AE2's key: a solid outline, a lit rim, a see-through face and a darker band along the bottom. Not a flat tinted plate. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void keysAreAe2KeysWithASeeThroughFace(boolean dark) {
        GuiKitTheme t = GuiKitTheme.frosted(dark);
        assertTrue(t.glass);
        assertEquals(dark, t.dark);
        Canvas c = key(t, GuiKitTheme.KeyState.REST);
        int outline = c.at(0, 10), rim = c.at(1, 1), face = c.at(5, 6), band = c.at(5, 18);
        assertEquals(0xFF, alpha(outline), "solid outline");
        assertEquals(outline, c.at(39, 10), "on both sides");
        assertEquals(t.btnFill, face);
        assertTrue(alpha(face) > 0x60 && alpha(face) < 0xD0, "see-through face");
        assertEquals(alpha(face), alpha(rim), "the rim is as clear as the face");
        assertEquals(alpha(face), alpha(band), "and so is the band");
        assertTrue(light(outline) < light(band) && light(band) < light(face) && light(face) < light(rim),
                String.format("outline %08X < band %08X < face %08X < rim %08X", outline, band, face, rim));
    }

    /** Fields and wells are sunken: another tone than the panel, and denser together with it than the panel alone. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void panelsFieldsAndWellsAreSeeThroughAndTellApart(boolean dark) {
        GuiKitTheme t = GuiKitTheme.frosted(dark);
        for (int fill : new int[]{t.panelFill, t.fieldFill, t.wellFill, t.rowFill})
            assertTrue(alpha(fill) > 0x40 && alpha(fill) < 0xF0, String.format("%08X is glass", fill));
        for (int world : WORLDS) {
            int panel = GuiKitTheme.over(t.panelFill, world);
            assertNotEquals(panel, GuiKitTheme.over(t.fieldFill, panel));
            assertNotEquals(panel, GuiKitTheme.over(t.wellFill, panel));
        }
        Canvas c = Canvas.of(gg -> t.drawFieldBg(gg, 0, 0, 40, 16, true, false));
        assertEquals(t.fieldFill, c.at(20, 10));
        assertNotEquals(c.at(20, 10), c.at(20, 0), "a field has a frame");
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void textReadsOverAnyWorld(boolean dark) {
        GuiKitTheme t = GuiKitTheme.frosted(dark);
        int panel = t.panelFill, well = t.wellFill;
        readable("text", t.text, 4.5, panel);
        readable("muted", t.muted, 4.5, panel);
        // The coloured inks count on the dim that KitUi.backdrop lays over the world behind every glass screen
        int dim = t.backdropFill;
        readable("error", t.error, 4.5, dim, panel);
        readable("gold", t.accentGold, 4.5, dim, panel);
        readable("green", t.accentGreen, 4.5, dim, panel);
        readable("blue", t.accentBlue, 4.5, dim, panel);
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
        // What the mod's screens write with
        for (int[] under : new int[][]{{panel}, {t.popoverFill}}) {
            readable("KitText primary", KitText.primary(t), 4.5, under);
            readable("KitText secondary", KitText.secondary(t), 4.5, under);
        }
        for (int row : new int[]{t.rowFill, t.rowHoverFill}) {
            readable("KitText row", KitText.rowText(t, false), 4.5, panel, well, row);
            readable("KitText muted row", KitText.rowMuted(t, false), 4.5, panel, well, row);
        }
        readable("KitText selected row", KitText.rowMuted(t, true), 4.5, panel, well, t.rowSelFill);
        readable("pill on", t.pillOnText, 4.5, t.pillOnBg);
        readable("pill off", t.pillOffText, 4.5, t.pillOffBg);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void selectionIsAe2sLightBlueWithDarkInk(boolean dark) {
        GuiKitTheme t = GuiKitTheme.frosted(dark);
        int face = key(t, GuiKitTheme.KeyState.SELECTED).at(5, 6), rest = key(t, GuiKitTheme.KeyState.REST).at(5, 6);
        for (int fill : new int[]{face, t.rowSelFill}) {
            int r = fill >> 16 & 0xFF, g = fill >> 8 & 0xFF, b = fill & 0xFF;
            assertTrue(alpha(fill) > 0x80 && alpha(fill) < 0xF0, "translucent");
            assertTrue(b > g && g > r && r > 0x80, String.format("light blue, not %08X", fill));
        }
        assertTrue(alpha(face) > alpha(rest), "a selected key is denser than one at rest");
        assertTrue(light(t.rowSelText) < light(t.rowSelBg) && light(t.btnHoverText) < light(t.btnHoverBg), "dark ink on it");
        readable("selected row", t.rowSelText, 4.5, t.panelFill, t.wellFill, t.rowSelFill);
        readable("selected button", t.btnHoverText, 4.5, t.panelFill, face);
        readable("hovered button", t.btnHoverText, 4.5, t.panelFill, t.btnHoverFill);
        readable("selected key on a popover", t.btnHoverText, 4.5, t.popoverFill, face);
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
