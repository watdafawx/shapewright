package io.github.watdafawx.shapewright.living.client;

import io.github.watdafawx.shapewright.living.Blueprint;
import io.github.watdafawx.shapewright.living.Spec;
import io.github.watdafawx.shapewright.living.net.LivingSyncS2C;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** The living builds the server told us about, with their blocks and a cell index for aiming at them. */
final class Builds {

    record Build(UUID id, Spec spec, boolean editable, Blueprint blueprint, AABB box) {}

    private static final Map<UUID, Build> BUILDS = new LinkedHashMap<>();
    private static final Map<UUID, Spec> SPECS = new LinkedHashMap<>();
    private static final Map<UUID, Spec> SPECS_VIEW = Collections.unmodifiableMap(SPECS);
    /** Cell -> build standing in it. */
    private static final Long2ObjectOpenHashMap<UUID> CELLS = new Long2ObjectOpenHashMap<>();
    /** Bumped on every sync, so caches keyed on builds know to look again. */
    private static int revision;

    private Builds() {}

    static void replace(LivingSyncS2C packet) {
        Map<UUID, Build> old = new LinkedHashMap<>(BUILDS);
        BUILDS.clear();
        SPECS.clear();
        CELLS.clear();
        for (LivingSyncS2C.Entry e : packet.builds()) {
            Spec spec;
            try {
                spec = Spec.load(e.spec());
            } catch (RuntimeException ex) {
                continue;
            }
            Build prev = old.get(e.id());
            Blueprint bp = prev != null && prev.spec().equals(spec) ? prev.blueprint() : Plans.blueprint(spec);
            Build b = new Build(e.id(), spec, e.editable(), bp, box(bp, spec));
            BUILDS.put(e.id(), b);
            SPECS.put(e.id(), spec);
            for (BlockPos p : bp.blocks().keySet()) CELLS.put(p.asLong(), e.id());
        }
        revision++;
    }

    static void clear() {
        BUILDS.clear();
        SPECS.clear();
        CELLS.clear();
        revision++;
    }

    static int revision() {
        return revision;
    }

    static Map<UUID, Spec> specs() {
        return SPECS_VIEW;
    }

    static Iterable<Build> all() {
        return BUILDS.values();
    }

    static @Nullable Build get(@Nullable UUID id) {
        return id == null ? null : BUILDS.get(id);
    }

    static @Nullable UUID at(BlockPos pos) {
        return CELLS.get(pos.asLong());
    }

    static boolean isEmpty() {
        return BUILDS.isEmpty();
    }

    private static AABB box(Blueprint bp, Spec spec) {
        Set<BlockPos> cells = bp.blocks().keySet();
        if (cells.isEmpty()) {
            Vec3 a = spec.points().isEmpty() ? Vec3.ZERO : Vec3.atLowerCornerOf(spec.points().getFirst());
            return new AABB(a, a.add(1, 1, 1));
        }
        int x0 = Integer.MAX_VALUE, y0 = Integer.MAX_VALUE, z0 = Integer.MAX_VALUE;
        int x1 = Integer.MIN_VALUE, y1 = Integer.MIN_VALUE, z1 = Integer.MIN_VALUE;
        for (BlockPos p : cells) {
            x0 = Math.min(x0, p.getX()); y0 = Math.min(y0, p.getY()); z0 = Math.min(z0, p.getZ());
            x1 = Math.max(x1, p.getX()); y1 = Math.max(y1, p.getY()); z1 = Math.max(z1, p.getZ());
        }
        return new AABB(x0, y0, z0, x1 + 1, y1 + 1, z1 + 1);
    }
}
