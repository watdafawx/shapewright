package io.github.watdafawx.shapewright.living;

import io.github.watdafawx.shapewright.living.gen.Bridges;
import io.github.watdafawx.shapewright.living.gen.Fences;
import io.github.watdafawx.shapewright.living.gen.Stairs;
import io.github.watdafawx.shapewright.living.gen.Walls;

/**
 * Turns a {@link Spec} into cells. Pure and deterministic: the client preview and the server must get the
 * same answer, and tests run it without starting Minecraft. The per-kind generators live in {@code gen}.
 */
public final class Generator {

    private Generator() {}

    public static Plan generate(Spec spec) {
        if (spec.points().size() < 2) return Plan.EMPTY;
        return switch (spec.kind()) {
            case WALL -> Walls.generate(spec);
            case FENCE -> Fences.generate(spec);
            case STAIRS -> Stairs.generate(spec);
            case BRIDGE -> Bridges.generate(spec);
        };
    }
}
