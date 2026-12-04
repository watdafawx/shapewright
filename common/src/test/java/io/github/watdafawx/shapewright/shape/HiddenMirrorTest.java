package io.github.watdafawx.shapewright.shape;

import io.github.watdafawx.shapewright.network.ShapeParamsCodec;
import io.github.watdafawx.shapewright.shape.ShapeGenerator.Cell;
import io.github.watdafawx.shapewright.shape.ShapeParams.Mirror;
import io.github.watdafawx.shapewright.shape.ShapeParams.Operation;
import io.github.watdafawx.shapewright.shape.ShapeParams.Part;
import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class HiddenMirrorTest {

    private static Set<Cell> gen(ShapeParams p) {
        return new HashSet<>(ShapeGenerator.generate(p, 10_000));
    }

    private static ShapeParams box(int size) {
        return ShapeParams.defaults(ShapeType.BOX).withSize(size);
    }

    @Test
    void hiddenPartLeavesTheBuild() {
        ShapeParams main = box(3);
        Part part = new Part(box(2), Operation.UNITE, 8, 0, 0);
        Set<Cell> shown = gen(main.withParts(List.of(part)));
        Set<Cell> hidden = gen(main.withParts(List.of(part.withShape(part.shape().withHidden(true)))));
        assertTrue(shown.size() > hidden.size());
        assertEquals(gen(main), hidden);
    }

    @Test
    void hiddenMainKeepsOnlyParts() {
        ShapeParams main = box(3);
        Part part = new Part(box(2), Operation.UNITE, 8, 0, 0);
        Set<Cell> both = gen(main.withParts(List.of(part)));
        Set<Cell> partsOnly = gen(main.withHidden(true).withParts(List.of(part)));
        // The part keeps its offset from the main shape's own grid: anchoring may move all cells together
        assertEquals(gen(box(2)).size(), partsOnly.size());
        assertTrue(both.size() > partsOnly.size());
        // Nothing at all when the main is hidden and there are no parts
        assertTrue(gen(main.withHidden(true)).isEmpty());
    }

    @Test
    void hiddenIntersectIsSkippedNotClearing() {
        ShapeParams main = box(3);
        Part cut = new Part(box(1), Operation.INTERSECT, 40, 0, 0);
        assertTrue(gen(main.withParts(List.of(cut))).isEmpty());
        assertEquals(gen(main), gen(main.withParts(List.of(cut.withShape(cut.shape().withHidden(true))))));
        // Hidden subtract cuts nothing either
        Part sub = new Part(box(3), Operation.SUBTRACT, 0, 0, 0);
        assertEquals(gen(main), gen(main.withParts(List.of(sub.withShape(sub.shape().withHidden(true))))));
    }

    @Test
    void mirroredPartAddsItsReflection() {
        ShapeParams main = box(1);
        ShapeParams cube = box(1).withMirror(new Mirror(0, null, null));
        Part part = new Part(cube, Operation.UNITE, 6, 0, 0);
        Set<Cell> plain = gen(main.withParts(List.of(part.withShape(box(1)))));
        Set<Cell> mirrored = gen(main.withParts(List.of(part)));
        assertTrue(mirrored.size() > plain.size());
        // Reflection of the part's own cells across the plane x -> -1 - x, on top of the main shape
        Set<Cell> partOnly = gen(main.withHidden(true).withParts(List.of(part.withShape(box(1)))));
        Set<Cell> partMirroredOnly = gen(main.withHidden(true).withParts(List.of(part)));
        assertEquals(2 * partOnly.size(), partMirroredOnly.size());
        int lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE;
        for (Cell c : partMirroredOnly) { lo = Math.min(lo, c.x()); hi = Math.max(hi, c.x()); }
        for (Cell c : partMirroredOnly) {
            assertTrue(partMirroredOnly.contains(new Cell(lo + hi - c.x(), c.y(), c.z())), "symmetric in x: " + c);
        }
    }

    @Test
    void mainMirrorAddsReflectionAndAxesCompose() {
        Set<Cell> pairs = ShapeGenerator.reflect(List.of(new Cell(2, 3, 4)), new Mirror(0, 0, null));
        assertEquals(Set.of(new Cell(2, 3, 4), new Cell(-3, 3, 4), new Cell(2, -4, 4), new Cell(-3, -4, 4)), pairs);
        assertEquals(Set.of(new Cell(2, 3, 4), new Cell(2, 3, -5)), ShapeGenerator.reflect(List.of(new Cell(2, 3, 4)), new Mirror(null, null, 0)));
        // Plane values are clamped
        assertEquals(2048, new Mirror(99999, null, null).x());
        assertEquals(-2048, new Mirror(null, -99999, null).y());
        // An off-center box mirrors into a symmetric build
        ShapeParams m = box(2).withMirror(new Mirror(10, null, null));
        Set<Cell> cells = gen(m);
        assertEquals(2 * gen(box(2)).size(), cells.size());
    }

    @Test
    void scalingMovesMirrorPlanes() {
        ShapeParams p = box(4).withMirror(new Mirror(10, null, -4));
        ShapeParams scaled = p.scaledTo(8);
        assertEquals(new Mirror(20, null, -8), scaled.mirror());
        ShapeParams withPart = box(4).withParts(List.of(new Part(box(2).withMirror(new Mirror(null, 6, null)), Operation.UNITE, 1, 0, 0)));
        assertEquals(12, withPart.scaledTo(8).parts().get(0).shape().mirror().y());
    }

    @Test
    void codecRoundTrip() {
        ShapeParams main = box(3).withHidden(true).withMirror(new Mirror(-4, null, 7));
        Part part = new Part(box(2).withHidden(true).withMirror(new Mirror(null, 12, null)), Operation.SUBTRACT, 1, 2, 3);
        Part plain = new Part(box(1), Operation.UNITE, 0, 0, 0);
        ShapeParams in = main.withParts(List.of(part, plain));
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        ShapeParamsCodec.write(buf, in);
        ShapeParams out = ShapeParamsCodec.read(buf);
        assertEquals(in, out);
        assertEquals(0, buf.readableBytes());
        assertTrue(out.hidden());
        assertEquals(new Mirror(-4, null, 7), out.mirror());
        assertTrue(out.parts().get(0).shape().hidden());
        assertFalse(out.parts().get(1).shape().hidden());
        assertTrue(out.parts().get(1).shape().mirror().isEmpty());
    }

    @Test
    void jsonRoundTripAndWebKeys() {
        ShapeParams in = box(3).withHidden(true).withMirror(new Mirror(2, null, -6))
                .withParts(List.of(new Part(box(2).withMirror(new Mirror(null, 4, null)).withHidden(true), Operation.UNITE, 1, 2, 3)));
        var json = ShapeTemplateStorage.toJson(in);
        assertTrue(json.get("hidden").getAsBoolean());
        assertEquals(2, json.getAsJsonObject("mirror").get("x").getAsInt());
        assertFalse(json.getAsJsonObject("mirror").has("y"));
        assertEquals(in, ShapeTemplateStorage.fromJson(json));
        // A shape without the new keys loads as shown and unmirrored
        var plain = ShapeTemplateStorage.toJson(box(3));
        assertFalse(plain.has("hidden"));
        assertFalse(plain.has("mirror"));
        ShapeParams back = ShapeTemplateStorage.fromJson(plain);
        assertFalse(back.hidden());
        assertTrue(back.mirror().isEmpty());
    }
}
