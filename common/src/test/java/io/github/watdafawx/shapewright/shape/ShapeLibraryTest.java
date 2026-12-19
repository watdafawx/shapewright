package io.github.watdafawx.shapewright.shape;

import io.github.watdafawx.shapewright.shape.ShapeGenerator.Cell;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The Shape Generator's library rules (no screen): categories and search, Basic settings, starters, resize handles,
 * variations, hover examples and what the player's favorites, recents and presets remember.
 */
class ShapeLibraryTest {

    @BeforeEach
    void keepThePlayersFileOut() {
        ShapeUserState.setPersist(false);
    }

    @AfterEach
    void restore() {
        ShapeUserState.setPersist(true);
        ShapeUserState.reset();
    }

    // ---- categories and search ----

    @Test
    void everyPickableShapeIsInExactlyOneCategory() {
        Set<ShapeType> seen = new HashSet<>();
        for (ShapeLibrary.Category category : ShapeLibrary.Category.values()) {
            for (ShapeType type : ShapeLibrary.inCategory(category)) {
                assertTrue(type.pickable());
                assertTrue(seen.add(type), type + " is listed twice");
            }
        }
        for (ShapeType type : ShapeType.values()) assertEquals(type.pickable(), seen.contains(type), type.name());
    }

    @Test
    void searchNeedsEveryWordInOneOfTheTexts() {
        assertTrue(ShapeLibrary.matches("", "Castle Tower"));
        assertTrue(ShapeLibrary.matches("tower", "Castle Tower", "Buildings", ""));
        assertTrue(ShapeLibrary.matches("castle keep", "Round Thing", "Buildings", "castle turret keep"));
        assertTrue(ShapeLibrary.matches("BUILD", "Round Thing", "Buildings", ""));
        assertFalse(ShapeLibrary.matches("castle moat", "Castle Tower", "Buildings", "keep"));
    }

    @Test
    void basicSettingsAreRealSettingsOfTheirShape() {
        for (ShapeType type : ShapeType.values()) {
            for (String key : ShapeLibrary.basicKeys(type)) {
                assertDoesNotThrow(() -> { type.param(key); }, type + " has no setting " + key);
                assertTrue(ShapeLibrary.isBasicParam(type, key));
            }
        }
        assertTrue(ShapeLibrary.isBasicParam(ShapeType.TOWER, "windows"));
        assertFalse(ShapeLibrary.isBasicParam(ShapeType.TOWER, ShapeModifiers.TWIST));
        assertFalse(ShapeLibrary.orientationMatters(ShapeType.SPHERE));
        assertTrue(ShapeLibrary.orientationMatters(ShapeType.ARCH));
    }

    // ---- starters ----

    private static List<Cell> cells(ShapeParams p) {
        return ShapeGenerator.generate(p, 256);
    }

    /** Groups of cells touching by face, edge or corner. */
    private static int groups(Set<Cell> cells) {
        Set<Cell> left = new HashSet<>(cells);
        int groups = 0;
        List<int[]> d = new ArrayList<>();
        for (int x = -1; x <= 1; x++)
            for (int y = -1; y <= 1; y++)
                for (int z = -1; z <= 1; z++) if (x != 0 || y != 0 || z != 0) d.add(new int[]{x, y, z});
        while (!left.isEmpty()) {
            groups++;
            ArrayDeque<Cell> todo = new ArrayDeque<>(List.of(left.iterator().next()));
            left.removeAll(todo);
            while (!todo.isEmpty()) {
                Cell c = todo.poll();
                for (int[] n : d) {
                    Cell next = new Cell(c.x() + n[0], c.y() + n[1], c.z() + n[2]);
                    if (left.remove(next)) todo.add(next);
                }
            }
        }
        return groups;
    }

    @Test
    void thereAreTheFiveStartersAndEachBuildsSomething() {
        List<String> ids = ShapeLibrary.starters().stream().map(ShapeLibrary.Starter::id).toList();
        assertEquals(List.of("tower", "arch", "dome", "bridge", "roof"), ids);
        for (ShapeLibrary.Starter starter : ShapeLibrary.starters()) {
            List<Cell> blocks = cells(starter.params());
            assertFalse(blocks.isEmpty(), starter.id());
            assertTrue(blocks.size() < 60_000, starter.id() + " is too big for a first look: " + blocks.size());
        }
        assertEquals(ShapeLibrary.starters().getFirst().params(), ShapeLibrary.initialDesign());
        assertTrue(ShapeLibrary.isFactoryDefault(ShapeParams.defaults(ShapeType.GEAR)));
        assertFalse(ShapeLibrary.isFactoryDefault(ShapeLibrary.initialDesign()));
    }

    @Test
    void theBridgeDeckRestsOnTheArchSoItIsOnePiece() {
        ShapeParams bridge = ShapeLibrary.starters().stream().filter(s -> s.id().equals("bridge")).findFirst().orElseThrow().params();
        assertEquals(3, bridge.parts().size());
        assertEquals(1, groups(new HashSet<>(cells(bridge))));
    }

    // ---- resize handles ----

    @Test
    void aBoxHasHandlesOnItsThreeLengths() {
        List<ShapeLibrary.Handle> handles = ShapeLibrary.handles(ShapeParams.defaults(ShapeType.BOX));
        // Width and length from both sides, height from the top
        assertEquals(5, handles.size());
        assertEquals(1, handles.stream().filter(h -> h.axis() == 1).count());
        assertTrue(handles.stream().filter(h -> h.axis() == 1).allMatch(ShapeLibrary.Handle::high));
    }

    @Test
    void draggingAHandleMovesItsFaceByTheBlocksTheLengthChanges() {
        for (ShapeType type : List.of(ShapeType.BOX, ShapeType.CYLINDER, ShapeType.SPHERE, ShapeType.PYRAMID, ShapeType.CONE,
                ShapeType.DOME, ShapeType.ARCH)) {
            ShapeParams shape = ShapeParams.defaults(type);
            List<ShapeLibrary.Handle> handles = ShapeLibrary.handles(shape);
            assertFalse(handles.isEmpty(), type.name());
            for (ShapeLibrary.Handle h : handles) {
                ShapeParams bigger = ShapeLibrary.resized(shape, h, ShapeLibrary.valueOf(shape, h) + 1);
                assertNotEquals(shape, bigger, type + " " + h);
                int[] before = ShapeLibrary.bounds(shape), after = ShapeLibrary.bounds(bigger);
                int moved = h.high() ? after[3 + h.axis()] - before[3 + h.axis()] : before[h.axis()] - after[h.axis()];
                // One more unit of the length moves the handle's own face 1 / perBlock blocks (a ratio of the size: that many sizes)
                assertEquals(Math.round(1 / h.perBlock()), moved, type + " " + h);
            }
        }
    }

    @Test
    void handlesGoAwayWhenTheBlocksAreNotInTheirPlainPlaces() {
        ShapeParams box = ShapeParams.defaults(ShapeType.BOX);
        assertTrue(ShapeLibrary.canResizeByHandles(box));
        assertFalse(ShapeLibrary.canResizeByHandles(box.with(ShapeModifiers.TWIST, 45)));
        assertFalse(ShapeLibrary.canResizeByHandles(box.with(ShapeType.ROTATE_Y, 30)));
        assertFalse(ShapeLibrary.canResizeByHandles(box.withMirror(box.mirror().with(0, 0))));
        assertFalse(ShapeLibrary.canResizeByHandles(ShapeLibrary.starters().stream().filter(s -> s.id().equals("bridge")).findFirst()
                .orElseThrow().params()));
        assertTrue(ShapeLibrary.handles(ShapeParams.defaults(ShapeType.SCHEMATIC)).isEmpty());
        assertTrue(ShapeLibrary.handles(ShapeParams.defaults(ShapeType.GEAR)).isEmpty());
    }

    @Test
    void resizingStaysWithinTheLimits() {
        ShapeParams box = ShapeParams.defaults(ShapeType.BOX);
        for (ShapeLibrary.Handle h : ShapeLibrary.handles(box)) {
            ShapeParams tiny = ShapeLibrary.resized(box, h, -50);
            ShapeParams huge = ShapeLibrary.resized(box, h, 100_000);
            if (h.key().equals("size")) {
                assertEquals(1, tiny.size());
                assertEquals(ShapeParams.MAX_SIZE, huge.size());
            } else {
                ShapeType.ParamSpec spec = ShapeType.BOX.param(h.key());
                assertEquals(spec.min(), tiny.get(h.key()), 1e-9);
                assertEquals(spec.max(), huge.get(h.key()), 1e-9);
            }
        }
    }

    // ---- variations ----

    @Test
    void variationsAreRepeatableDifferentAndInRange() {
        ShapeParams tower = ShapeLibrary.initialDesign();
        List<ShapeParams> a = ShapeLibrary.variations(tower, 4, 5), b = ShapeLibrary.variations(tower, 4, 5);
        assertEquals(a, b);
        assertFalse(a.isEmpty());
        assertTrue(a.size() <= 4);
        assertNotEquals(a, ShapeLibrary.variations(tower, 4, 6));
        for (ShapeParams v : a) {
            assertNotEquals(tower, v);
            assertEquals(ShapeType.TOWER, v.type());
            assertTrue(v.size() >= 1 && v.size() <= ShapeParams.MAX_SIZE);
            for (ShapeType.ParamSpec spec : ShapeType.TOWER.params) assertEquals(spec.clamp(v.get(spec.key())), v.get(spec.key()), 1e-9);
            // Modifiers and rotation are the player's own business
            assertEquals(0, v.get(ShapeModifiers.TWIST), 1e-9);
            assertEquals(0, v.get(ShapeType.ROTATE_Y), 1e-9);
            assertFalse(cells(v).isEmpty());
        }
    }

    @Test
    void shapesThatNumbersCannotReshapeHaveNoVariations() {
        assertTrue(ShapeLibrary.variations(ShapeParams.defaults(ShapeType.SCHEMATIC), 4, 1).isEmpty());
        assertTrue(ShapeLibrary.variations(ShapeParams.defaults(ShapeType.TEXT), 4, 1).isEmpty());
        assertTrue(ShapeLibrary.variations(ShapeParams.defaults(ShapeType.EQUATION), 4, 1).isEmpty());
    }

    // ---- hover examples ----

    @Test
    void examplesShowASettingAtSeveralValues() {
        ShapeParams box = ShapeParams.defaults(ShapeType.BOX);
        List<ShapeLibrary.Example> heights = ShapeLibrary.examples(box, "height");
        assertTrue(heights.size() >= 2);
        assertEquals(heights.size(), heights.stream().map(e -> e.shape().get("height")).distinct().count());
        assertTrue(heights.stream().anyMatch(e -> e.shape().equals(box)));

        List<ShapeLibrary.Example> styles = ShapeLibrary.examples(ShapeParams.defaults(ShapeType.ARCH), "style");
        assertEquals(List.of("option:0", "option:1"), styles.stream().map(ShapeLibrary.Example::tag).toList());
        assertEquals(2, ShapeLibrary.examples(box, "hollow").size());
        assertEquals(3, ShapeLibrary.examples(box, "orientation").size());
        assertEquals(3, ShapeLibrary.examples(box, "size").size());
        assertTrue(ShapeLibrary.examples(box, "no_such_setting").isEmpty());
        assertTrue(ShapeLibrary.examples(ShapeParams.defaults(ShapeType.SCHEMATIC), "size").isEmpty());
    }

    // ---- what the player's library remembers ----

    @Test
    void favoritesRecentsAndPresetsAreRemembered() {
        String tower = ShapeUserState.typeKey(ShapeType.TOWER), dome = ShapeUserState.starterKey("dome");
        assertFalse(ShapeUserState.isFavourite(tower));
        assertTrue(ShapeUserState.toggleFavourite(tower));
        assertTrue(ShapeUserState.toggleFavourite(dome));
        assertEquals(List.of(tower, dome), ShapeUserState.favourites());
        assertFalse(ShapeUserState.toggleFavourite(tower));
        assertEquals(List.of(dome), ShapeUserState.favourites());

        for (int i = 0; i < ShapeUserState.MAX_RECENT + 5; i++) ShapeUserState.noteRecent(ShapeUserState.templateKey("t" + i));
        assertEquals(ShapeUserState.MAX_RECENT, ShapeUserState.recents().size());
        ShapeUserState.noteRecent(ShapeUserState.templateKey("t7"));
        assertEquals(ShapeUserState.templateKey("t7"), ShapeUserState.recents().getFirst());
        assertEquals(1, ShapeUserState.recents().stream().filter(k -> k.equals(ShapeUserState.templateKey("t7"))).count());

        ShapeParams tall = ShapeParams.defaults(ShapeType.BOX).with("height", 20);
        ShapeUserState.savePreset("Tall", tall.withParts(List.of(new ShapeParams.Part(ShapeParams.defaults(ShapeType.SPHERE),
                ShapeParams.Operation.UNITE, 0, 0, 0))));
        assertEquals(1, ShapeUserState.presets(ShapeType.BOX).size());
        assertTrue(ShapeUserState.presets(ShapeType.BOX).getFirst().shape().parts().isEmpty(), "a preset has no parts");
        assertTrue(ShapeUserState.presets(ShapeType.SPHERE).isEmpty());
        ShapeUserState.savePreset("tall", tall.with("height", 25));
        assertEquals(1, ShapeUserState.presets(ShapeType.BOX).size(), "same name replaces");
        assertEquals(25, ShapeUserState.presets(ShapeType.BOX).getFirst().shape().get("height"), 1e-9);
        ShapeUserState.deletePreset("tall", ShapeType.BOX);
        assertTrue(ShapeUserState.presets(ShapeType.BOX).isEmpty());

        assertFalse(ShapeUserState.advanced());
        ShapeUserState.setAdvanced(true);
        assertTrue(ShapeUserState.advanced());
    }
}
