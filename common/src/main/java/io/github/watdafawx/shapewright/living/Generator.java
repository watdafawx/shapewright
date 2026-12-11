package io.github.watdafawx.shapewright.living;

import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * Turns a {@link Spec} into cells. Pure and deterministic: the client preview and the server must get the
 * same answer, and tests run it without starting Minecraft.
 */
public final class Generator {

    private Generator() {}

    public static Plan generate(Spec spec) {
        if (spec.points().size() < 2) return Plan.EMPTY;
        // Placeholder: a plain wall along the path. Replaced by the per-kind, per-style generators.
        LivingPath path = LivingPath.of(spec.points());
        Map<BlockPos, Piece> pieces = new LinkedHashMap<>();
        for (Vec3 p : path.samples()) {
            for (int y = 0; y < spec.height(); y++) {
                pieces.putIfAbsent(BlockPos.containing(p.x, p.y + y, p.z), Piece.BASE);
            }
        }
        return new Plan(pieces, Set.of());
    }
}
