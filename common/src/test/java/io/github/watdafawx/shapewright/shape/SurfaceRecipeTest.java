package io.github.watdafawx.shapewright.shape;

import com.google.gson.JsonParseException;
import io.github.watdafawx.shapewright.shape.SurfaceRecipe.Layout;
import io.github.watdafawx.shapewright.shape.SurfaceRecipe.Surface;
import io.github.watdafawx.shapewright.shape.SurfaceRecipe.Variant;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** The Surface Designer's editable design: paint through changes, independent rerolls, alternatives, saving and reloading. */
class SurfaceRecipeTest {

    private static final String[] BLOCKS = {"minecraft:deepslate_bricks", "minecraft:yellow_concrete", "minecraft:orange_terracotta",
            "minecraft:blackstone", "minecraft:sea_lantern"};

    private static SurfaceRecipe recipe(Surface surface) {
        SurfaceRecipe r = new SurfaceRecipe(BLOCKS);
        r.surface = surface;
        return r;
    }

    private static int[] total(SurfaceRecipe r) {
        return r.needs(r.generate());
    }

    @Test
    void paintSurvivesSizeStyleAndPaletteChanges() {
        SurfaceRecipe r = recipe(Surface.FLOOR);
        r.setSize(33, 33);
        Layout big = r.generate();
        int cx = big.width() / 2, cz = big.height() / 2;
        r.paint(big, cx + 1, cz + 2, FloorDesigner.PRIMARY); // near the middle
        r.paint(big, 0, 0, FloorDesigner.ACCENT);            // in the corner
        assertEquals(0, r.cropped(big));

        r.setSize(15, 15);
        Layout small = r.generate();
        assertEquals(FloorDesigner.PRIMARY, r.cellAt(small, small.width() / 2 + 1, small.height() / 2 + 2), "middle paint stays at its place");
        assertEquals(1, r.cropped(small), "the corner is outside now");
        assertEquals(2, r.paintedCount(), "and still kept");

        r.setSize(33, 33);
        r.slots[0] = "minecraft:stone";
        Layout back = r.generate();
        assertEquals(FloorDesigner.ACCENT, r.cellAt(back, 0, 0), "it comes back with the size");
        assertEquals(0, r.cropped(back));

        // A round medallion has no corner to paint on: flagged, and not built
        r.floor = r.floor.withStyle(FloorDesigner.Style.MANDALA).withOutline(FloorDesigner.Outline.CIRCLE);
        Layout round = r.generate();
        assertEquals(FloorDesigner.EMPTY, r.cellAt(round, 0, 0));
        assertEquals(1, r.cropped(round));
    }

    @Test
    void wallPaintIsMeasuredFromTheGround() {
        SurfaceRecipe r = recipe(Surface.WALL);
        r.setSize(13, 15);
        Layout l = r.generate();
        r.paint(l, l.width() / 2, l.height() - 2, WallDesigner.ACCENT); // one block up
        r.setSize(13, 21);
        Layout taller = r.generate();
        assertEquals(WallDesigner.ACCENT, r.cellAt(taller, taller.width() / 2, taller.height() - 2));
    }

    @Test
    void eachSurfaceKeepsItsOwnPaint() {
        SurfaceRecipe r = recipe(Surface.FLOOR);
        r.paint(r.generate(), 3, 3, FloorDesigner.ACCENT);
        r.surface = Surface.CEILING;
        assertEquals(0, r.paintedCount());
        r.surface = Surface.FLOOR;
        assertEquals(1, r.paintedCount());
        r.clearPaint();
        assertEquals(0, r.paintedCount());
    }

    @Test
    void layoutRerollChangesOnlyTheLayout() {
        for (Surface surface : Surface.values()) {
            for (Variant v : Variant.values()) {
                SurfaceRecipe r = recipe(surface);
                r.choose(v);
                r.paint(r.generate(), 4, 4, FloorDesigner.ACCENT);
                int[][] before = r.generate().grid();
                assertTrue(r.rerollLayout(new Random(7)), surface + " " + v);
                assertFalse(Arrays.deepEquals(before, r.generate().grid()), surface + " " + v + " looks the same");
                assertEquals(v, r.variant(), "still the same kind of design");
                assertArrayEquals(BLOCKS, r.slots);
                assertEquals(1, r.paintedCount());
                assertEquals(before.length, r.generate().height());

                SurfaceRecipe locked = r.copy();
                locked.layoutLocked = true;
                assertFalse(locked.rerollLayout(new Random(8)));
                locked.layoutLocked = false;
                assertEquals(r, locked);
            }
        }
    }

    @Test
    void alternativesDifferAndKeepTheOptions() {
        for (Surface surface : Surface.values()) {
            for (int seed = 1; seed <= 40; seed++) {
                SurfaceRecipe r = recipe(surface);
                r.reseed(seed);
                r.wall = r.wall.withDoorway(true).withBays(3);
                int[][][] grids = new int[Variant.values().length][][];
                for (Variant v : Variant.values()) {
                    SurfaceRecipe alt = r.copy();
                    alt.choose(v);
                    assertEquals(v, alt.variant(), surface + " seed " + seed);
                    assertTrue(alt.wall.doorway());
                    assertEquals(3, alt.wall.bays());
                    assertEquals(r.width(), alt.width());
                    assertEquals(r.depth(), alt.depth());
                    grids[v.ordinal()] = alt.generate().grid();
                }
                for (int a = 0; a < grids.length; a++)
                    for (int b = a + 1; b < grids.length; b++)
                        assertFalse(Arrays.deepEquals(grids[a], grids[b]), surface + " seed " + seed + ": " + a + " and " + b + " are the same");
            }
        }
    }

    @Test
    void savedDesignReloadsTheSame() {
        SurfaceRecipe r = recipe(Surface.CEILING);
        r.floor = r.floor.withSize(5, 17).withSeed(1234).withComposer(new FloorDesigner.ComposerConfig(FloorDesigner.FieldStyle.OCTAGON_DOT,
                FloorDesigner.FrameStyle.GREEK_KEY, FloorDesigner.FocalStyle.COMPASS, true, 7));
        r.wall = r.wall.withDoorway(true).withStyle(WallDesigner.Style.TIMBER_FRAME);
        r.slotLocked[3] = true;
        r.paletteLocked = true;
        r.theme = "desert_sunburst";
        r.paint(r.generate(), 0, 0, CeilingDesigner.EMPTY);
        r.surface = Surface.WALL;
        Layout wall = r.generate();
        r.paint(wall, 2, 5, WallDesigner.ACCENT);

        SurfaceRecipe back = SurfaceRecipe.fromJson(r.toJson());
        assertEquals(r, back);
        assertEquals(r.toJson(), back.toJson());
        assertArrayEquals(total(r), total(back));
        assertEquals(WallDesigner.ACCENT, back.cellAt(back.generate(), 2, 5));
        assertEquals(1234, back.floor.seed());
        assertEquals(5, back.floor.width());
        assertEquals(17, back.floor.depth());
    }

    @Test
    void damagedDesignsAreRefusedAndUnknownValuesTolerated() {
        assertThrows(JsonParseException.class, () -> SurfaceRecipe.fromJson(""));
        assertThrows(JsonParseException.class, () -> SurfaceRecipe.fromJson("{}"));
        assertThrows(JsonParseException.class, () -> SurfaceRecipe.fromJson("{\"surface\":\"floor\",\"blocks\":3}"));
        assertThrows(JsonParseException.class, () -> SurfaceRecipe.fromJson("{\"surface\":\"floor\",\"format\":99}"));
        SurfaceRecipe r = SurfaceRecipe.fromJson("{\"surface\":\"wall\",\"wall\":{\"style\":\"from_the_future\"},\"paint\":{\"wall\":[[0,0,9],[0,0,2]]}}");
        assertEquals(WallDesigner.Style.MEDIEVAL_BAY, r.wall.style());
        assertEquals(1, r.paintedCount());
    }

    @Test
    void copiesAreIndependent() {
        SurfaceRecipe r = recipe(Surface.FLOOR);
        SurfaceRecipe before = r.copy();
        r.paint(r.generate(), 1, 1, FloorDesigner.ACCENT);
        r.slots[0] = "minecraft:dirt";
        r.setSize(21, 25);
        assertEquals(0, before.paintedCount());
        assertEquals(BLOCKS[0], before.slots[0]);
        assertEquals(33, before.width());
    }

    @Test
    void savingNeverReplacesOtherWork(@TempDir Path dir) throws IOException {
        SurfaceRecipe a = recipe(Surface.FLOOR), b = recipe(Surface.FLOOR);
        b.setSize(21, 21);
        assertEquals("hall", SurfaceDesigns.freeName(dir, "hall", null, a));
        SurfaceDesigns.save(dir, "hall", a);
        assertEquals(List.of("hall"), SurfaceDesigns.list(dir).stream().map(SurfaceDesigns.Saved::name).toList());
        assertEquals(a, SurfaceDesigns.load(dir, "hall"));
        assertEquals("hall", SurfaceDesigns.freeName(dir, "hall", null, a), "the same design goes to its own file");
        assertEquals("hall_2", SurfaceDesigns.freeName(dir, "hall", null, b));
        assertEquals("hall", SurfaceDesigns.freeName(dir, "hall", "hall", b), "the design being edited is saved over");

        // A schematic someone else put there
        Files.writeString(dir.resolve("castle.schem"), "x");
        assertEquals("castle_2", SurfaceDesigns.freeName(dir, "castle", null, a));
        Files.writeString(dir.resolve("broken" + SurfaceDesigns.EXT), "{");
        assertThrows(IOException.class, () -> SurfaceDesigns.load(dir, "broken"));
        assertEquals("broken_2", SurfaceDesigns.freeName(dir, "broken", null, a));
    }

    @Test
    void quietFloorsUseOneMaterial() {
        for (int seed = 1; seed <= 200; seed++) {
            SurfaceRecipe r = recipe(Surface.FLOOR);
            r.reseed(seed);
            for (int[] row : r.alternative(Variant.QUIET).generate().grid())
                for (int v : row) assertTrue(v != FloorDesigner.PRIMARY && v != FloorDesigner.SECONDARY, "seed " + seed + " has " + v);
        }
    }

    @Test
    void aChosenWornBlockIsSavedAndLastsUntilTheBaseChanges() {
        SurfaceRecipe r = recipe(Surface.FLOOR);
        r.setWear("minecraft:cracked_stone_bricks");
        assertEquals("minecraft:cracked_stone_bricks", SurfaceRecipe.fromJson(r.toJson()).wear());
        assertEquals(r, r.copy());
        r.slots[FloorDesigner.BASE] = "minecraft:mud_bricks";
        assertEquals(null, r.wear());
    }

    @Test
    void pinnedAlternativesStayWhileTheOthersAreRerolled() {
        for (Surface surface : Surface.values()) {
            SurfaceRecipe r = recipe(surface);
            r.togglePin(Variant.ORNATE);
            r.choose(Variant.ORNATE);
            int[][] pinned = r.generate().grid();
            int[][] quiet = r.alternative(Variant.QUIET).generate().grid(), framed = r.alternative(Variant.FRAMED).generate().grid();
            assertTrue(r.rerollLayout(new Random(3)), surface + "");
            assertTrue(Arrays.deepEquals(pinned, r.alternative(Variant.ORNATE).generate().grid()));
            assertTrue(Arrays.deepEquals(pinned, r.generate().grid()), "the design is the pinned one, so it stays too");
            assertEquals(Variant.ORNATE, r.variant());
            assertFalse(Arrays.deepEquals(quiet, r.alternative(Variant.QUIET).generate().grid())
                    && Arrays.deepEquals(framed, r.alternative(Variant.FRAMED).generate().grid()), "the others are new");

            SurfaceRecipe back = SurfaceRecipe.fromJson(r.toJson());
            assertTrue(back.pinned(Variant.ORNATE));
            assertTrue(Arrays.deepEquals(pinned, back.alternative(Variant.ORNATE).generate().grid()));
            assertEquals(r, back);

            for (Variant v : Variant.values()) if (!r.pinned(v)) r.togglePin(v);
            assertFalse(r.rerollLayout(new Random(4)), "everything is pinned");
            r.togglePin(Variant.ORNATE);
            assertFalse(r.pinned(Variant.ORNATE));
        }
    }

    @Test
    void favoritesComeFirstAndHistoryIsShort(@TempDir Path dir) throws IOException {
        SurfaceRecipe a = recipe(Surface.FLOOR), b = recipe(Surface.WALL);
        b.favorite = true;
        SurfaceDesigns.save(dir, "wall", b);
        SurfaceDesigns.save(dir, "floor", a);
        assertEquals(List.of("wall", "floor"), SurfaceDesigns.list(dir).stream().map(SurfaceDesigns.Saved::name).toList());

        Path history = dir.resolve("history");
        for (int i = 0; i < 5; i++) {
            SurfaceRecipe r = recipe(Surface.FLOOR);
            r.setSize(21 + 2 * i, 21);
            SurfaceDesigns.remember(history, "floor", r, 3);
            SurfaceDesigns.remember(history, "floor", r, 3); // the same design is kept once
        }
        List<String> kept = SurfaceDesigns.history(history);
        assertEquals(3, kept.size());
        assertTrue(kept.contains(kept.getFirst()) && SurfaceDesigns.load(history, kept.getFirst()).width() >= 25);
    }

    /** The sizes asked for, to the block. Runs once the generator takes even and small sizes. */
    @Test
    void floorSizesAreExact() {
        assumeTrue(SurfaceRecipe.limits(Surface.FLOOR).minWidth() <= 5, "this FloorDesigner still rounds sizes to odd numbers from 11");
        for (int[] size : new int[][]{{5, 17}, {12, 16}, {39, 39}}) {
            SurfaceRecipe r = recipe(Surface.FLOOR);
            r.floor = r.floor.withSize(size[0], size[1]);
            Layout l = r.generate();
            assertEquals(size[0], l.width());
            assertEquals(size[1], l.height());
            assertEquals(size[0] * size[1], Arrays.stream(r.needs(l)).sum());
        }
    }

    /** A frame that cannot be drawn at a size is reported, so the screen can say so. */
    @Test
    void tellsWhichFrameIsReallyDrawn() {
        SurfaceRecipe r = recipe(Surface.FLOOR);
        FloorDesigner.ComposerConfig layers = new FloorDesigner.ComposerConfig(FloorDesigner.FieldStyle.PLAIN,
                FloorDesigner.FrameStyle.GREEK_KEY, FloorDesigner.FocalStyle.NONE, false);
        r.floor = r.floor.withStyle(FloorDesigner.Style.COMPOSED).withComposer(layers).withSize(33, 33);
        assertEquals(FloorDesigner.FrameStyle.GREEK_KEY, r.frameDrawn());
        r.setSize(21, 33);
        assertEquals(FloorDesigner.FrameStyle.INSET_BORDER, r.frameDrawn());
        r.floor = r.floor.withComposer(layers.withFrame(FloorDesigner.FrameStyle.NONE));
        assertEquals(FloorDesigner.FrameStyle.NONE, r.frameDrawn());

        assumeTrue(SurfaceRecipe.limits(Surface.FLOOR).minWidth() <= 5, "this FloorDesigner has no floors narrow enough to drop a frame");
        r.floor = r.floor.withComposer(layers.withFrame(FloorDesigner.FrameStyle.INSET_BORDER)).withSize(5, 17);
        assertEquals(FloorDesigner.FrameStyle.NONE, r.frameDrawn());
        r.floor = r.floor.withComposer(layers).withSize(24, 30);
        assertEquals(FloorDesigner.FrameStyle.GREEK_KEY, r.frameDrawn());
    }

    @Test
    void limitsComeFromTheGenerators() {
        for (Surface s : Surface.values()) {
            SurfaceRecipe.Limits l = SurfaceRecipe.limits(s);
            assertTrue(l.minWidth() >= 1 && l.minWidth() < l.maxWidth() && l.maxWidth() < 1000, s + " " + l);
            assertTrue(l.minDepth() >= 1 && l.minDepth() < l.maxDepth() && l.maxDepth() < 1000, s + " " + l);
        }
    }
}
