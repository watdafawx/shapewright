package io.github.watdafawx.shapewright.drones.construction;

import io.github.watdafawx.shapewright.drones.BlueprintParser.Blueprint;
import io.github.watdafawx.shapewright.drones.construction.BuildGeometry.Placement;
import io.github.watdafawx.shapewright.drones.security.DroneSecurity;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.neoforged.neoforge.common.Tags;

import java.util.BitSet;

/**
 * "Edges: Slope": the terrain round a cleared build is shaped into a natural-looking slope instead of the sheer wall
 * (or step) a box-shaped schematic leaves. Within {@code width} blocks of the build box, ground higher than the build's
 * own ground at the nearest edge is cut down, and ground lower than its floor is filled up with dirt (grass on top
 * where grass was), easing from the build's height at the edge to the land's own height at {@code width}.
 *
 * Only natural terrain is ever cut: a column is cut from the top and stops at the first block that isn't (a Drone
 * Station, ME cables, a chest, a house...), which stays with everything under it, and the columns next to it keep
 * their ground up to that block, so nothing is left standing on a pillar or undermined.
 */
public final class EdgeBlend {

    private EdgeBlend() {}

    /** Work out of the plan: cuts top-down per column, fills bottom-up per column; {@code grassFill} marks grass tops. */
    public record Plan(long[] cuts, long[] fills, BitSet grassFill) {
        public static final Plan EMPTY = new Plan(new long[0], new long[0], new BitSet());

        public boolean isEmpty() {
            return cuts.length == 0 && fills.length == 0;
        }
    }

    public static Plan plan(ServerLevel level, Blueprint blueprint, Placement placement, BlockPos station, int width) {
        if (width <= 0) return Plan.EMPTY;
        int sx = blueprint.sizeX(), sy = blueprint.sizeY(), sz = blueprint.sizeZ();
        if (sx <= 0 || sy <= 0 || sz <= 0) return Plan.EMPTY;

        int baseY = station.getY() + placement.relY(0);
        // The floor: the most solid layer (the lowest of equals). Not "counted up from the bottom": a schematic whose
        // bottom layers are air, or hold only a cellar, would put the floor at the bottom of the box and the slope
        // would dig a trench below the real floor.
        int floorY = baseY - 1, most = 0;
        for (int ly = 0; ly < sy; ly++) {
            int count = 0;
            for (int lx = 0; lx < sx; lx++) for (int lz = 0; lz < sz; lz++) if (solid(blueprint, lx, ly, lz)) count++;
            if (count > most) {
                most = count;
                floorY = baseY + ly;
            }
        }
        // The box in the world and the height of the build's ground along its edge
        int minX = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE, minZ = Integer.MAX_VALUE, maxZ = Integer.MIN_VALUE;
        Long2IntOpenHashMap edgeTop = new Long2IntOpenHashMap();
        for (int lx = 0; lx < sx; lx++) {
            for (int lz = 0; lz < sz; lz++) {
                if (lx != 0 && lz != 0 && lx != sx - 1 && lz != sz - 1) continue;
                int x = station.getX() + placement.relX(lx, lz), z = station.getZ() + placement.relZ(lx, lz);
                minX = Math.min(minX, x); maxX = Math.max(maxX, x);
                minZ = Math.min(minZ, z); maxZ = Math.max(maxZ, z);
                // The top of the first solid stack, after any air at the bottom (the schematic's border, or a floor
                // standing a few layers up); an empty column (an air border) meets the land at the floor
                int floorLayer = floorY - baseY;
                int ly = floorLayer >= 0 && solid(blueprint, lx, floorLayer, lz) ? floorLayer : 0; // the stack with the floor in it
                while (ly < sy && !solid(blueprint, lx, ly, lz)) ly++;
                if (ly >= sy) {
                    edgeTop.put(column(x, z), floorY);
                    continue;
                }
                while (ly < sy && solid(blueprint, lx, ly, lz)) ly++;
                edgeTop.put(column(x, z), baseY + ly - 1);
            }
        }

        // Pass 1: what each column would lose or gain, and where a block that must stay stops a cut
        int span = width;
        int w = maxX - minX + 1 + 2 * span, d = maxZ - minZ + 1 + 2 * span;
        int[] cutFrom = new int[w * d], cutTo = new int[w * d], stopAt = new int[w * d];
        java.util.Arrays.fill(stopAt, Integer.MIN_VALUE);
        int[] fillFrom = new int[w * d], fillTo = new int[w * d];
        boolean[] grass = new boolean[w * d];
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int x = minX - span; x <= maxX + span; x++) {
            for (int z = minZ - span; z <= maxZ + span; z++) {
                int i = (x - minX + span) * d + (z - minZ + span);
                cutFrom[i] = Integer.MIN_VALUE;
                fillFrom[i] = Integer.MIN_VALUE;
                int dx = Math.max(0, Math.max(minX - x, x - maxX)), dz = Math.max(0, Math.max(minZ - z, z - maxZ));
                if (dx == 0 && dz == 0) continue; // inside the box: the schematic decides
                double dist = Math.sqrt(dx * dx + dz * dz);
                if (dist > width) continue;
                pos.set(x, station.getY(), z);
                if (!level.isLoaded(pos)) continue;
                int ground = edgeTop.getOrDefault(column(Math.clamp(x, minX, maxX), Math.clamp(z, minZ, maxZ)), floorY);
                int fillGround = Math.min(ground, floorY);
                int terrain = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z) - 1;
                int surface = level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z) - 1;
                double s = smooth(dist / (width + 1.0));
                double wobble = noise(x, z) * 1.5 * 4 * s * (1 - s); // none at the edge or at the far end
                if (terrain > ground) {
                    int keep = (int) Math.floor(ground + (terrain - ground) * s + wobble);
                    keep = Math.max(keep, ground);
                    if (surface > keep) {
                        cutFrom[i] = surface;
                        cutTo[i] = keep + 1;
                        // Where a block that must stay sits in the cut, stop there
                        for (int y = surface; y > keep; y--) {
                            pos.set(x, y, z);
                            BlockState state = level.getBlockState(pos);
                            if (state.isAir() || natural(level, pos, state)) continue;
                            stopAt[i] = y;
                            cutTo[i] = y + 1;
                            break;
                        }
                    }
                } else if (terrain < fillGround) {
                    int top = (int) Math.floor(terrain + (fillGround - terrain) * (1 - s) + wobble);
                    top = Math.min(top, fillGround);
                    if (top > terrain) {
                        fillFrom[i] = terrain + 1;
                        fillTo[i] = top;
                        pos.set(x, terrain, z);
                        grass[i] = level.getBlockState(pos).is(Blocks.GRASS_BLOCK);
                    }
                }
            }
        }

        // Pass 2: the cuts, keeping ground under (and next to) whatever stopped a cut
        LongArrayList cuts = new LongArrayList();
        LongArrayList fills = new LongArrayList();
        BitSet grassFill = new BitSet();
        for (int x = minX - span; x <= maxX + span; x++) {
            for (int z = minZ - span; z <= maxZ + span; z++) {
                int i = (x - minX + span) * d + (z - minZ + span);
                if (cutFrom[i] != Integer.MIN_VALUE) {
                    int floor = cutTo[i];
                    for (int ox = -1; ox <= 1; ox++) {
                        for (int oz = -1; oz <= 1; oz++) {
                            int nx = x - minX + span + ox, nz = z - minZ + span + oz;
                            if (nx < 0 || nz < 0 || nx >= w || nz >= d) continue;
                            int stop = stopAt[nx * d + nz];
                            if (stop != Integer.MIN_VALUE) floor = Math.max(floor, stop); // keeps the ground it stands on
                        }
                    }
                    for (int y = cutFrom[i]; y >= floor; y--) {
                        pos.set(x, y, z);
                        BlockState state = level.getBlockState(pos);
                        if (state.isAir()) continue;
                        if (!natural(level, pos, state)) break;
                        cuts.add(pos.asLong());
                    }
                }
                if (fillFrom[i] != Integer.MIN_VALUE) {
                    for (int y = fillFrom[i]; y <= fillTo[i]; y++) {
                        pos.set(x, y, z);
                        BlockState state = level.getBlockState(pos);
                        if (!state.isAir() && !(state.canBeReplaced() && state.getFluidState().isEmpty())) break;
                        if (y == fillTo[i] && grass[i]) grassFill.set(fills.size());
                        fills.add(pos.asLong());
                    }
                }
            }
        }
        return new Plan(cuts.toLongArray(), fills.toLongArray(), grassFill);
    }

    /** Ground, stone, sand, snow, ores, plants and trees: what the slope may cut. */
    public static boolean natural(ServerLevel level, BlockPos pos, BlockState state) {
        if (state.hasBlockEntity() || !state.getFluidState().isEmpty()) return false;
        if (DroneSecurity.isProtectedBlock(level, pos, state)) return false;
        return state.is(BlockTags.DIRT) || state.is(BlockTags.SAND) || state.is(BlockTags.BASE_STONE_OVERWORLD)
            || state.is(BlockTags.BASE_STONE_NETHER) || state.is(BlockTags.TERRACOTTA) || state.is(BlockTags.SNOW)
            || state.is(BlockTags.ICE) || state.is(BlockTags.LOGS) || state.is(BlockTags.LEAVES)
            || state.is(BlockTags.REPLACEABLE) || state.is(BlockTags.REPLACEABLE_BY_TREES) || state.is(BlockTags.FLOWERS)
            || state.is(BlockTags.SAPLINGS) || state.is(Tags.Blocks.ORES) || state.is(Tags.Blocks.GRAVELS)
            || state.is(Tags.Blocks.SANDSTONE_BLOCKS) || state.is(Blocks.CLAY) || state.is(Blocks.CALCITE)
            || state.is(Blocks.DRIPSTONE_BLOCK) || state.is(Blocks.POINTED_DRIPSTONE) || state.is(Blocks.AMETHYST_BLOCK)
            || state.is(Blocks.SMOOTH_BASALT) || state.is(Blocks.OBSIDIAN) || state.is(Blocks.MAGMA_BLOCK);
    }

    private static boolean solid(Blueprint blueprint, int lx, int ly, int lz) {
        short p = blueprint.cells().get(lx, ly, lz);
        return p >= 0 && !blueprint.palette()[p].isAir();
    }

    private static long column(int x, int z) {
        return ((long) x << 32) | (z & 0xFFFFFFFFL);
    }

    private static double smooth(double t) {
        t = Math.clamp(t, 0.0, 1.0);
        return t * t * (3 - 2 * t);
    }

    /** Smooth value noise in [-1, 1], 4-block cells: gentle bumps along the slope. */
    private static double noise(int x, int z) {
        int cx = Math.floorDiv(x, 4), cz = Math.floorDiv(z, 4);
        double fx = (x - cx * 4) / 4.0, fz = (z - cz * 4) / 4.0;
        fx = fx * fx * (3 - 2 * fx);
        fz = fz * fz * (3 - 2 * fz);
        double a = hash(cx, cz), b = hash(cx + 1, cz), c = hash(cx, cz + 1), e = hash(cx + 1, cz + 1);
        double top = a + (b - a) * fx, bottom = c + (e - c) * fx;
        return top + (bottom - top) * fz;
    }

    private static double hash(int x, int z) {
        long h = x * 0x9E3779B97F4A7C15L ^ z * 0xC2B2AE3D27D4EB4FL;
        h ^= h >>> 31;
        h *= 0xBF58476D1CE4E5B9L;
        h ^= h >>> 29;
        return ((h & 0xFFFF) / 32767.5) - 1.0;
    }
}
