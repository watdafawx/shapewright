package io.github.watdafawx.shapewright.render;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import io.github.watdafawx.shapewright.Constants;
import io.github.watdafawx.shapewright.buildmode.buildmodes.ShapeMode;
import io.github.watdafawx.shapewright.config.ClientConfig;
import io.github.watdafawx.shapewright.config.ServerConfig;
import io.github.watdafawx.shapewright.shape.SchematicLibrary;
import io.github.watdafawx.shapewright.shape.ShapeMaterials;
import io.github.watdafawx.shapewright.shape.ShapeParams;
import org.jetbrains.annotations.Nullable;

import java.util.*;
import java.util.concurrent.*;

/**
 * The ghost preview of a shape too big to work out every frame. It is prepared once on a background thread,
 * relative to the shape's anchor, so moving it costs nothing. It shows the shape as designed: no world checks,
 * which is why shapes that follow the ground or have modifiers keep the ordinary preview.
 */
public final class BigGhost {

    /** Shapes with more blocks than this use this preview. */
    public static final int THRESHOLD = 30_000;
    /** Past this many outer faces only the bounding box is drawn. */
    private static final int MAX_FACES = 1_500_000;
    /** The most outer blocks drawn as blocks; past this the farthest from the anchor are left to the outlined faces. */
    private static final int MAX_BLOCKS = 500_000;
    /** How long a new shape may hold up a frame before it is left to finish in the background. */
    private static final long WAIT_MILLIS = 25;

    /**
     * @param faces  x, y, z, side per outer face (sides as in {@link BlockPreviewRenderer}); empty when too many
     * @param ghosts the outer blocks nearest the anchor (all of them up to {@link #MAX_BLOCKS}), drawn as block
     *               models as far as the frame rate allows, relative like everything else
     * @param complete whether {@code ghosts} holds every outer block
     * @param missing  faces (as in {@code faces}) round the blocks this game doesn't have, drawn as missing
     * @param missingCount how many such blocks there are
     */
    public record Model(int count, BlockPos min, BlockPos max, int[] faces, List<BlockPos> ghosts, List<BlockState> ghostStates,
                        boolean complete, int[] missing, int missingCount) {}

    /** {@code small}: use the ordinary preview. Otherwise {@code model} is null while it is being prepared. */
    public record State(boolean small, @Nullable Model model) {}

    private record Key(ShapeParams params, int maxAxis, @Nullable Block held, List<Long> versions) {}

    private static final State SMALL = new State(true, null);
    private static final State LOADING = new State(false, null);

    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "Shapewright ghost preview");
        thread.setDaemon(true);
        return thread;
    });

    private static Key key;
    private static Future<State> pending;

    private BigGhost() {}

    /** The preview for this shape, starting the work when the shape is new. Call from the client thread. */
    public static State get(Player player, ShapeParams params) {
        int maxAxis = ServerConfig.INSTANCE.getMaxBlocksPerAxis(player, params);
        BlockState held = player.getMainHandItem().getItem() instanceof BlockItem item ? item.getBlock().defaultBlockState() : null;
        List<Long> versions = SchematicLibrary.namesIn(params).stream().map(SchematicLibrary::version).toList();
        Key wanted = new Key(params, maxAxis, held == null ? null : held.getBlock(), versions);
        if (!wanted.equals(key)) {
            if (pending != null) pending.cancel(false); // drops it if it has not started
            key = wanted;
            int previews = ClientConfig.INSTANCE.getMaxBlockPreviews();
            pending = WORKER.submit(() -> prepare(params, maxAxis, held, previews));
            try {
                pending.get(WAIT_MILLIS, TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (ExecutionException | TimeoutException e) {
                // Handled below, once done
            }
        }
        if (!pending.isDone()) return LOADING;
        try {
            return pending.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return LOADING;
        } catch (ExecutionException e) {
            Constants.LOG.error("[Shapewright] Could not prepare the ghost preview", e.getCause());
            pending = CompletableFuture.completedFuture(LOADING); // logged once; nothing is shown
            return LOADING;
        }
    }

    private static State prepare(ShapeParams params, int maxAxis, @Nullable BlockState held, int previews) {
        Map<BlockPos, BlockState> layout = new ShapeMode().ghostLayout(maxAxis, held, params);
        if (layout.size() <= THRESHOLD) return SMALL;

        int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
        int[] faces = new int[1 << 16];
        int n = 0;
        boolean tooManyFaces = false;
        List<BlockPos> outer = new ArrayList<>();
        List<BlockPos> absent = new ArrayList<>();
        BlockPos.MutableBlockPos next = new BlockPos.MutableBlockPos();
        for (BlockPos pos : layout.keySet()) {
            int x = pos.getX(), y = pos.getY(), z = pos.getZ();
            minX = Math.min(minX, x); maxX = Math.max(maxX, x);
            minY = Math.min(minY, y); maxY = Math.max(maxY, y);
            minZ = Math.min(minZ, z); maxZ = Math.max(maxZ, z);
            if (ShapeMaterials.isMissing(layout.get(pos))) {
                absent.add(pos);
                continue;
            }
            boolean visible = false;
            for (int side = 0; side < 6; side++) {
                switch (side) {
                    case 0 -> next.set(x, y - 1, z);
                    case 1 -> next.set(x, y + 1, z);
                    case 2 -> next.set(x, y, z - 1);
                    case 3 -> next.set(x, y, z + 1);
                    case 4 -> next.set(x - 1, y, z);
                    default -> next.set(x + 1, y, z);
                }
                if (layout.containsKey(next)) continue;
                visible = true;
                if (n / 4 >= MAX_FACES) {
                    tooManyFaces = true;
                    continue;
                }
                if (n + 4 > faces.length) faces = Arrays.copyOf(faces, faces.length * 2);
                faces[n++] = x; faces[n++] = y; faces[n++] = z; faces[n++] = side;
            }
            if (visible && (layout.get(pos) != null || held != null)) outer.add(pos);
        }
        outer.sort(Comparator.comparingDouble(p -> p.distSqr(BlockPos.ZERO)));
        List<BlockPos> ghosts = new ArrayList<>(outer.subList(0, Math.min(Math.max(previews, MAX_BLOCKS), outer.size())));
        List<BlockState> states = new ArrayList<>(ghosts.size());
        for (BlockPos pos : ghosts) {
            BlockState own = layout.get(pos);
            states.add(own != null ? own : held);
        }
        return new State(false, new Model(layout.size(), new BlockPos(minX, minY, minZ), new BlockPos(maxX, maxY, maxZ),
                tooManyFaces ? new int[0] : Arrays.copyOf(faces, n), ghosts, states, ghosts.size() == outer.size(),
                BlockPreviewRenderer.faceList(absent.subList(0, Math.min(absent.size(), MAX_BLOCKS))), absent.size()));
    }
}
