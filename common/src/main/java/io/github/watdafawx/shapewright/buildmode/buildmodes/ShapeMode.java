package io.github.watdafawx.shapewright.buildmode.buildmodes;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import io.github.watdafawx.shapewright.compat.FramedCompat;
import io.github.watdafawx.shapewright.compat.ae2.CableCompat;
import io.github.watdafawx.shapewright.compat.create.CreateGlue;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.level.levelgen.Heightmap;
import io.github.watdafawx.shapewright.buildmode.BaseBuildMode;
import io.github.watdafawx.shapewright.config.ServerConfig;
import io.github.watdafawx.shapewright.shape.*;
import io.github.watdafawx.shapewright.shape.ShapeGenerator.Cell;
import io.github.watdafawx.shapewright.utilities.BlockEntry;
import io.github.watdafawx.shapewright.utilities.BlockStatus;
import io.github.watdafawx.shapewright.utilities.BlockSet;
import org.jetbrains.annotations.Nullable;

import java.util.*;

/**
 * Builds the shape chosen in the Shape Generator screen ({@link ShapeClientState}).
 * <ul>
 *   <li>Screen sizing: one click places the shape, standing on the clicked block.</li>
 *   <li>Click sizing: the first click sets the center, the second sets the radius
 *       (horizontal distance from the center); the design scales to it.</li>
 *   <li>Path: the first click sets the start, the second the end; copies repeat along the line,
 *       optionally turned to face along it.</li>
 * </ul>
 * With "follow ground", every column of the result is moved up or down to sit on the terrain below it.
 * The server regenerates everything from the packet's {@link ShapeParams} and click positions.
 */
public class ShapeMode extends BaseBuildMode {

    private BlockPos center;

    /** Last generated cells, reused while nothing changes (the preview asks every frame). */
    private ShapeParams cachedParams;
    private int cachedAxis;
    private List<Long> cachedVersions;
    private Built cachedBuilt = new Built(List.of(), Set.of(), Map.of(), Set.of(), null, null, null);

    /** Path sizing: the points clicked after the start (client side, while placing). */
    private final List<BlockPos> waypoints = new ArrayList<>();

    @Override
    public void initialize() {
        super.initialize();
        center = null;
        waypoints.clear();
    }

    @Override
    public boolean onClick(BlockSet blocks, BlockPos clickedPos, Player player) {
        super.onClick(blocks, clickedPos, player);
        if (clicks == 1) {
            center = clickedPos;
            return ShapeClientState.getActive().sizing() == ShapeParams.Sizing.SCREEN;
        }
        if (ShapeClientState.getActive().sizing() == ShapeParams.Sizing.PATH && center != null) {
            // Each click adds a point; sneak-click, or clicking the last point again, ends the path there
            BlockPos point = Floor.findFloor(player, center, true);
            if (point == null) point = clickedPos;
            boolean again = !waypoints.isEmpty() && waypoints.getLast().equals(point);
            if (player.isShiftKeyDown() || again || waypoints.size() >= ShapeParams.MAX_PATH_POINTS) {
                if (again) waypoints.removeLast(); // that point is the end
                return true;
            }
            waypoints.add(point);
            return false;
        }
        return true;
    }

    /** The clicked points as the path the packet carries (relative to the start). */
    public List<Cell> pathPoints() {
        List<Cell> out = new ArrayList<>(waypoints.size());
        if (center == null) return out;
        for (BlockPos p : waypoints) out.add(new Cell(p.getX() - center.getX(), p.getY() - center.getY(), p.getZ() - center.getZ()));
        return out;
    }

    @Override
    public void findCoordinates(BlockSet blocks, Player player) {
        if (clicks == 0 || center == null) return;
        ShapeParams params = ShapeClientState.getActive().withPath(pathPoints());
        BlockPos edge = params.sizing() != ShapeParams.Sizing.SCREEN ? Floor.findFloor(player, center, true) : center;
        if (edge == null) edge = center;
        fill(blocks, player, center, edge, params);
    }

    /** Preview before the first click: the shape at the targeted block, at the screen's size. */
    public void previewAt(BlockSet blocks, Player player, BlockPos target) {
        fill(blocks, player, target, target, ShapeClientState.getActive().withSizing(ShapeParams.Sizing.SCREEN));
    }

    private void fill(BlockSet blocks, Player player, BlockPos anchor, BlockPos edge, ShapeParams params) {
        blocks.clear();
        for (BlockPos pos : layout(player, anchor, edge, params).keySet()) {
            blocks.add(new BlockEntry(pos));
        }
        // firstPos is the anchor so the packet carries it; lastPos the radius point or path end
        blocks.firstPos = anchor;
        blocks.lastPos = edge;
        assignItems(blocks, player, anchor, edge, params);
    }

    /** Anchor goes out as firstPos, the radius point or path end as secondPos. */
    @Override
    public List<BlockPos> getServerBlocks(Player player, BlockPos firstPos, BlockPos secondPos,
                                         @Nullable BlockPos thirdPos, @Nullable ShapeParams shape) {
        if (shape == null) return List.of();
        Map<BlockPos, String> camos = new HashMap<>();
        Map<BlockPos, BlockState> layout = layout(player, firstPos, secondPos, shape, camos);
        if (!layout.isEmpty()) computed.set(new Computed(player, firstPos, secondPos, shape, layout, camos));
        return new ArrayList<>(layout.keySet());
    }

    /** The layout {@link #getServerBlocks} just worked out, so {@link #assignItems} need not do it again. */
    private record Computed(Player player, BlockPos first, BlockPos second, ShapeParams shape,
                            Map<BlockPos, BlockState> layout, Map<BlockPos, String> camos) {}

    private final ThreadLocal<Computed> computed = new ThreadLocal<>();

    /**
     * Gives positions their own block: a schematic's saved blocks (exact states, so stairs keep their
     * facing) and the center axle's block. Everything else keeps the held block or palette.
     */
    @Override
    public void assignItems(BlockSet blocks, Player player, BlockPos firstPos, BlockPos secondPos, @Nullable ShapeParams shape) {
        if (shape == null) return;
        Computed done = computed.get();
        computed.remove();
        boolean reuse = done != null && done.player() == player && done.shape() == shape
                && done.first().equals(firstPos) && done.second().equals(secondPos);
        Map<BlockPos, String> camos = reuse ? done.camos() : new HashMap<>();
        (reuse ? done.layout() : layout(player, firstPos, secondPos, shape, camos)).forEach((pos, own) -> {
            BlockEntry entry = blocks.get(pos);
            if (entry == null) return;
            entry.camo = camos.get(pos);
            if (own == null) return;
            if (ShapeMaterials.isMissing(own)) {
                entry.markRejected(BlockStatus.MISSING_BLOCK);
                return;
            }
            entry.item = own.getBlock().asItem();
            if (CableCompat.isBus(own)) {
                // All cables are one block; the item to pay with is the cable itself
                entry.item = CableCompat.item(entry.camo);
                if (entry.item == null) {
                    entry.markRejected(BlockStatus.MISSING_BLOCK);
                    return;
                }
            }
            entry.blockState = own;
            entry.exactState = true;
        });
    }

    // =========================================================================
    // Layout: where every block goes, and which have their own block state
    // =========================================================================

    /** One copy of the shape: where it stands and with which settings (a path turns each copy). */
    private record Placement(BlockPos anchor, ShapeParams params) {}

    /** World position → the block it must be (null: the held block or palette decides). */
    private Map<BlockPos, BlockState> layout(Player player, BlockPos first, BlockPos second, ShapeParams params) {
        return layout(player, first, second, params, null);
    }

    /** As above; {@code camoOut} also receives, per position, the camo item id of the part that block belongs to. */
    private Map<BlockPos, BlockState> layout(Player player, BlockPos first, BlockPos second, ShapeParams params,
                                             @Nullable Map<BlockPos, String> camoOut) {
        BlockState held = player.getMainHandItem().getItem() instanceof BlockItem item ? item.getBlock().defaultBlockState() : null;
        return layout(ServerConfig.INSTANCE.getMaxBlocksPerAxis(player, params), held, player.level(), first, second, params, camoOut);
    }

    /**
     * The shape standing on the origin at the screen's size, without looking at any world (so ground is not
     * followed). Safe off the main thread on an instance of its own.
     */
    public Map<BlockPos, BlockState> ghostLayout(int maxAxis, @Nullable BlockState held, ShapeParams params) {
        return layout(maxAxis, held, null, BlockPos.ZERO, BlockPos.ZERO, params.withSizing(ShapeParams.Sizing.SCREEN), null);
    }

    private Map<BlockPos, BlockState> layout(int maxAxis, @Nullable BlockState held, @Nullable Level level,
                                             BlockPos first, BlockPos second, ShapeParams params,
                                             @Nullable Map<BlockPos, String> camoOut) {
        BlockState centerState = null;
        ResourceLocation centerId = params.centerBlock().isEmpty() ? null : ResourceLocation.tryParse(params.centerBlock());
        if (centerId != null && BuiltInRegistries.ITEM.get(centerId) instanceof BlockItem item) centerState = item.getBlock().defaultBlockState();

        Map<BlockPos, BlockState> out = new LinkedHashMap<>();
        boolean fitted = false;
        for (Placement placement : placements(first, second, params)) {
            Built built = cells(placement.params(), maxAxis);
            Map<Cell, BlockState> saved = ShapeMaterials.of(placement.params());
            Map<Cell, String> covers = camoOut == null ? Map.of() : ShapeMaterials.covers(placement.params());
            List<BlockState> partBlocks = partBlocks(placement.params());
            List<Cell> all = new ArrayList<>(built.cells());
            for (Cell c : built.axle()) if (!built.cellSet().contains(c)) all.add(c); // the axle fills even open middles
            if (built.bearing() != null) {
                BlockState bearing = CreateGlue.bearing(built.bearingFacing());
                Cell b = built.bearing();
                if (bearing != null) out.put(placement.anchor().offset(b.x(), b.y(), b.z()), bearing);
            }
            for (Cell c : all) {
                BlockPos pos = placement.anchor().offset(c.x(), c.y(), c.z());
                BlockState own = null;
                if (centerState != null && built.axle().contains(c)) {
                    own = centerState;
                } else if (partBlock(partBlocks, built.labels().get(c)) != null) {
                    own = partBlock(partBlocks, built.labels().get(c));
                } else if (saved.containsKey(c)) {
                    own = saved.get(c);
                    // A missing block stays in the layout, so the previews can show where it would have been
                    if (!ShapeMaterials.isMissing(own) && !(own.getBlock().asItem() instanceof BlockItem)) continue; // water, portals: left out
                }
                if (built.pieces() != null) {
                    fitted = true;
                    BlockState piece = pieceState(built.pieces().get(c), own != null ? own : held);
                    if (piece != null) own = piece;
                }
                out.put(pos, own);
                if (camoOut != null && covers.containsKey(c) && own == saved.get(c)) camoOut.put(pos, covers.get(c));
                Integer label = built.labels().get(c);
                if (camoOut != null && label != null && label >= 0 && label < placement.params().parts().size()) {
                    String camo = placement.params().parts().get(label).camo();
                    if (!camo.isEmpty()) camoOut.put(pos, camo);
                }
            }
        }
        if (params.getInt(ShapeType.FOLLOW_GROUND) == 1 && level != null) out = followGround(level, out, camoOut);
        if (params.getInt(ShapeType.SMOOTH) != 0 && !fitted) smooth(held, out, params.getInt(ShapeType.SMOOTH), camoOut);
        return out;
    }

    /**
     * Turns top blocks that sit one step above a neighbor into stairs (low side toward the drop) or
     * bottom slabs, using the stair/slab version of the block that would be placed there. Blocks
     * without such a version stay full.
     */
    private static void smooth(@Nullable BlockState held, Map<BlockPos, BlockState> layout, int mode, @Nullable Map<BlockPos, String> camos) {
        boolean stairs = mode == 1;
        Map<BlockPos, String> newCamos = new HashMap<>();
        Map<BlockPos, BlockState> changes = new HashMap<>();
        for (var e : layout.entrySet()) {
            BlockPos pos = e.getKey();
            if (layout.containsKey(pos.above())) continue; // only the top surface
            List<Direction> drops = new ArrayList<>();
            for (Direction d : Direction.Plane.HORIZONTAL) {
                BlockPos side = pos.relative(d);
                if (!layout.containsKey(side) && layout.containsKey(side.below())) drops.add(d);
            }
            if (drops.isEmpty()) continue;
            BlockState base = e.getValue() != null ? e.getValue() : held;
            if (base == null || ShapeMaterials.isMissing(base)) continue;
            BlockState smoothed = null;
            if (mode == SMOOTH_FRAMED_SLOPES) {
                // A framed slope (framed slab at corners) camouflaged as the block it replaces
                String camo = camos != null ? camos.get(pos) : null;
                if (camo == null) camo = FramedCompat.camoIdFor(base);
                BlockState framed = drops.size() == 1 ? FramedCompat.slopeState(drops.get(0)) : FramedCompat.slabState();
                if (camo != null && framed != null) {
                    changes.put(pos, framed);
                    newCamos.put(pos, camo);
                }
                continue;
            }
            if (stairs && drops.size() == 1) {
                Block stair = variant(base.getBlock(), "_stairs");
                if (stair instanceof StairBlock) {
                    smoothed = stair.defaultBlockState().setValue(StairBlock.FACING, drops.get(0).getOpposite());
                }
            }
            if (smoothed == null) {
                Block slab = variant(base.getBlock(), "_slab");
                if (slab instanceof SlabBlock) smoothed = slab.defaultBlockState();
            }
            if (smoothed != null) changes.put(pos, smoothed);
        }
        layout.putAll(changes);
        if (camos != null) camos.putAll(newCamos);
    }

    private static final Direction[] FIT_FACINGS = {Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST};

    /**
     * The slab or stair made from {@code base} for a fitted piece, or null to keep the block as it is: full
     * pieces, and blocks that have no slab or stair version (those stay whole).
     */
    private static @Nullable BlockState pieceState(@Nullable ShapeFit.Piece piece, @Nullable BlockState base) {
        if (piece == null || base == null || piece.kind() == ShapeFit.Kind.FULL) return null;
        if (piece.kind() == ShapeFit.Kind.STAIR) {
            Block stair = variant(base.getBlock(), "_stairs");
            return stair instanceof StairBlock
                    ? stair.defaultBlockState().setValue(StairBlock.FACING, FIT_FACINGS[piece.facing()])
                            .setValue(StairBlock.HALF, piece.top() ? Half.TOP : Half.BOTTOM)
                    : null;
        }
        Block slab = variant(base.getBlock(), "_slab");
        return slab instanceof SlabBlock
                ? slab.defaultBlockState().setValue(SlabBlock.TYPE, piece.kind() == ShapeFit.Kind.SLAB_TOP ? SlabType.TOP : SlabType.BOTTOM)
                : null;
    }

    /** {@link ShapeType#SMOOTH} choice index for Framed Blocks slopes. */
    private static final int SMOOTH_FRAMED_SLOPES = 3;

    /**
     * The stairs or slab made from a block, found by name: stone → stone_stairs, stone_bricks →
     * stone_brick_stairs, oak_planks → oak_stairs, quartz_block → quartz_stairs. Null when there is none.
     */
    private static @Nullable Block variant(Block block, String suffix) {
        if (block instanceof StairBlock || block instanceof SlabBlock) return null;
        ResourceLocation id = BuiltInRegistries.BLOCK.getKey(block);
        String name = id.getPath();
        List<String> bases = new ArrayList<>(List.of(name));
        for (String end : List.of("_planks", "_block", "s")) {
            if (name.endsWith(end)) bases.add(name.substring(0, name.length() - end.length()));
        }
        for (String b : bases) {
            ResourceLocation candidate = ResourceLocation.fromNamespaceAndPath(id.getNamespace(), b + suffix);
            var found = BuiltInRegistries.BLOCK.getOptional(candidate);
            if (found.isPresent()) return found.get();
        }
        return null;
    }

    /** Per part, the block its blocks use (null: the held block or palette). */
    private static List<BlockState> partBlocks(ShapeParams params) {
        List<BlockState> out = new ArrayList<>();
        for (ShapeParams.Part part : params.parts()) {
            ResourceLocation id = part.block().isEmpty() ? null : ResourceLocation.tryParse(part.block());
            out.add(id != null && BuiltInRegistries.ITEM.get(id) instanceof BlockItem item ? item.getBlock().defaultBlockState() : null);
        }
        return out;
    }

    private static @Nullable BlockState partBlock(List<BlockState> partBlocks, @Nullable Integer label) {
        return label != null && label >= 0 && label < partBlocks.size() ? partBlocks.get(label) : null;
    }

    private List<Placement> placements(BlockPos first, BlockPos second, ShapeParams params) {
        return switch (params.sizing()) {
            case SCREEN -> List.of(new Placement(first, params));
            case CLICKS -> {
                int radius = (int) Math.round(Math.hypot(second.getX() - first.getX(), second.getZ() - first.getZ()));
                yield List.of(new Placement(first, params.scaledTo(Math.max(1, radius))));
            }
            case PATH -> {
                // Start, the clicked points, then the end; copies every few blocks along a smooth curve through them
                List<double[]> points = new ArrayList<>();
                points.add(new double[]{first.getX(), first.getY(), first.getZ()});
                for (Cell c : params.path()) points.add(new double[]{first.getX() + c.x(), first.getY() + c.y(), first.getZ() + c.z()});
                points.add(new double[]{second.getX(), first.getY() + (params.path().isEmpty() ? 0 : second.getY() - first.getY()), second.getZ()});
                int spacing = Math.max(1, params.getInt(ShapeType.PATH_SPACING));
                boolean align = params.getInt(ShapeType.PATH_ALIGN) == 1;
                ShapeParams plain = params.withPath(List.of());
                List<Placement> list = new ArrayList<>();
                for (double[] stop : PathCurve.stops(points, spacing)) {
                    BlockPos at = new BlockPos((int) Math.round(stop[0]), (int) Math.round(stop[1]), (int) Math.round(stop[2]));
                    ShapeParams copy = plain;
                    if (align && (stop[3] != 0 || stop[4] != 0)) {
                        // Turn so the shape's front (+z) points along the path here
                        double turn = Math.toDegrees(Math.atan2(stop[3], stop[4]));
                        copy = plain.with(ShapeType.ROTATE_Y, Math.round(plain.get(ShapeType.ROTATE_Y) + turn));
                    }
                    list.add(new Placement(at, copy));
                }
                yield list;
            }
        };
    }

    /**
     * Moves every column up or down so its lowest block sits on the ground right below it
     * (the first free block above the terrain, ignoring leaves). Columns in unloaded chunks stay put.
     */
    private static Map<BlockPos, BlockState> followGround(Level level, Map<BlockPos, BlockState> layout,
                                                         @Nullable Map<BlockPos, String> camos) {
        Map<Long, Integer> lowest = new HashMap<>();
        for (BlockPos p : layout.keySet()) lowest.merge(column(p), p.getY(), Math::min);
        Map<Long, Integer> shift = new HashMap<>();
        for (var e : lowest.entrySet()) {
            int x = (int) (e.getKey() >> 32), z = (int) (long) e.getKey();
            if (!level.hasChunkAt(new BlockPos(x, 0, z))) { shift.put(e.getKey(), 0); continue; }
            shift.put(e.getKey(), level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z) - e.getValue());
        }
        Map<BlockPos, BlockState> out = new LinkedHashMap<>();
        layout.forEach((p, own) -> out.put(p.above(shift.get(column(p))), own));
        if (camos != null) {
            Map<BlockPos, String> moved = new HashMap<>();
            camos.forEach((p, camo) -> moved.put(p.above(shift.getOrDefault(column(p), 0)), camo));
            camos.clear();
            camos.putAll(moved);
        }
        return out;
    }

    private static long column(BlockPos p) {
        return ((long) p.getX() << 32) | (p.getZ() & 0xFFFFFFFFL);
    }

    /**
     * The shape's cells (as a list and a set), its center axle (empty without a center block or bearing)
     * and where a Create bearing goes, facing the shape (null without one).
     */
    private record Built(List<Cell> cells, Set<Cell> cellSet, Map<Cell, Integer> labels, Set<Cell> axle,
                         @Nullable Cell bearing, @Nullable Direction bearingFacing,
                         @Nullable Map<Cell, ShapeFit.Piece> pieces) {}

    private synchronized Built cells(ShapeParams params, int maxAxis) {
        // Schematic versions: a re-uploaded or edited schematic with the same name must not reuse old cells
        List<Long> versions = SchematicLibrary.namesIn(params).stream().map(SchematicLibrary::version).toList();
        if (!Objects.equals(params, cachedParams) || maxAxis != cachedAxis || !versions.equals(cachedVersions)) {
            int fit = params.getInt(ShapeType.FIT);
            Map<Cell, ShapeFit.Piece> pieces = fit == 0 ? null : ShapeGenerator.generateFitted(params, maxAxis, fit == 2);
            Map<Cell, Integer> labels;
            if (pieces != null) {
                labels = new LinkedHashMap<>();
                for (Cell c : pieces.keySet()) labels.put(c, ShapeGenerator.MAIN);
            } else {
                labels = ShapeGenerator.generateLabeled(params, maxAxis, SchematicLibrary::cells);
            }
            List<Cell> cells = new ArrayList<>(labels.keySet());
            int bearingEnd = CreateGlue.isAvailable() && params.getInt(ShapeType.SUPER_GLUE) == 1
                    ? params.getInt(ShapeType.BEARING) : 0;
            // A bearing needs something to hold in the middle, so it brings the axle with it
            Set<Cell> axle = params.centerBlock().isEmpty() && bearingEnd == 0 ? Set.of()
                    : new LinkedHashSet<>(ShapeGenerator.centerAxis(params.orientation(), cells));
            Cell bearing = null;
            Direction facing = null;
            if (bearingEnd != 0 && !axle.isEmpty()) {
                Direction.Axis axis = switch (params.orientation()) {
                    case FLAT -> Direction.Axis.Y;
                    case UPRIGHT_NS -> Direction.Axis.Z;
                    case UPRIGHT_EW -> Direction.Axis.X;
                };
                boolean atStart = bearingEnd == 1;
                // The axle's end block (the first of a 2x2 axle), then one step outside the shape
                Cell end = null;
                for (Cell c : axle) {
                    int t = axis.choose(c.x(), c.y(), c.z()), best = end == null ? 0 : axis.choose(end.x(), end.y(), end.z());
                    if (end == null || (atStart ? t < best : t > best)) end = c;
                }
                facing = Direction.fromAxisAndDirection(axis, atStart ? Direction.AxisDirection.POSITIVE : Direction.AxisDirection.NEGATIVE);
                bearing = new Cell(end.x() - facing.getStepX(), end.y() - facing.getStepY(), end.z() - facing.getStepZ());
            }
            cachedBuilt = new Built(cells, new HashSet<>(cells), labels, axle, bearing, facing, pieces);
            cachedParams = params;
            cachedAxis = maxAxis;
            cachedVersions = versions;
        }
        return cachedBuilt;
    }
}
