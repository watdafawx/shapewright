package io.github.watdafawx.shapewright.editor.client;

import io.github.watdafawx.shapewright.editor.brush.BrushSettings;
import io.github.watdafawx.shapewright.editor.brush.BrushTool;
import io.github.watdafawx.shapewright.editor.brush.Stroke;
import io.github.watdafawx.shapewright.editor.brush.Terrain;
import io.github.watdafawx.shapewright.hud.HudModel;
import io.github.watdafawx.shapewright.network.EditorStrokeC2SPacket;
import io.github.watdafawx.shapewright.platform.Services;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/**
 * The client's side of the brushes: what the brush under the pointer would do, and the stroke being drawn.
 * The server does the work; this only says where the brush has been.
 */
final class Brush {

    /** A 3D brush's sphere outline: centre block, radius, and RGB colour. */
    record Sphere(int x, int y, int z, int radius, int colour) {}

    /** The surface plane locked when dragging a 3D sculpt stroke so it does not climb toward the camera. */
    record Plane(Vec3 point, Vec3 normal) {}

    /** What is drawn over the world: a ground grid for column brushes, or a sphere outline for 3D brushes. */
    static final class Preview {
        /** Height now, by column. */
        final Long2IntOpenHashMap now = new Long2IntOpenHashMap();
        /** Height after one click here. */
        final Long2IntOpenHashMap next = new Long2IntOpenHashMap();
        long added, removed;
        @Nullable Sphere sphere;
    }

    /** A stroke id no earlier session of this client has used. */
    private int id = (int) System.nanoTime();

    private @Nullable BrushSettings stroking;
    private final LongArrayList queued = new LongArrayList();
    private int lastX, lastY, lastZ, ticks;
    private @Nullable Integer plane;
    private @Nullable Plane plane3d;

    private @Nullable Preview preview;
    private long previewKey, previewAt;
    private @Nullable BrushSettings previewSettings;

    static int ground(int x, int z, boolean naturalOnly) {
        var level = Minecraft.getInstance().level;
        if (level == null || !level.hasChunk(x >> 4, z >> 4)) return Stroke.NONE;
        return Terrain.ground(level, x, z, level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z) - 1, naturalOnly);
    }

    /** Whether Flatten is making ramps. */
    static boolean sloping() {
        return EditorSession.tool == BrushTool.FLATTEN && EditorSession.slope;
    }

    /** Takes the ground of a column as the end a ramp leads from. */
    static void slopeFrom(BlockPos at) {
        BlockPos end = new BlockPos(at.getX(), targetHeight(at), at.getZ());
        EditorSession.slopeFrom = end;
        EditorSession.say(Component.translatable("shapewright.editor.slope.set", end.getX(), end.getY(), end.getZ()),
                HudModel.Tone.GOOD);
    }

    /** What a stroke started at {@code at} would go by. */
    private static BrushSettings startingAt(BlockPos at) {
        int height = targetHeight(at);
        BlockPos from = EditorSession.slopeFrom;
        return EditorSession.settings(height, !sloping() || from == null ? null : new BrushSettings.Slope(
                from.getX(), from.getY(), from.getZ(), at.getX(), height, at.getZ()));
    }

    /** The height FLATTEN would level to for a stroke started at {@code at}. */
    static int targetHeight(BlockPos at) {
        // A ramp ends on the ground as it is
        if (!sloping() && EditorSession.lockedHeight != null) return EditorSession.lockedHeight;
        int ground = ground(at.getX(), at.getZ(), EditorSession.naturalOnly);
        return ground == Stroke.NONE ? at.getY() : ground;
    }

    private static int sphereColour(BrushSettings settings) {
        return switch (settings.mode()) {
            case SCULPT -> settings.tool() == BrushTool.RAISE ? 0x55FF77 : 0xFF9933;
            case MELT -> 0xFF9933;
            default -> 0x66CCFF;
        };
    }

    // -------------------------------------------------------------------------
    // Preview
    // -------------------------------------------------------------------------

    /** Works out what the brush would do at {@code at}, or forgets it when null. */
    void hover(@Nullable BlockPos at) {
        if (at == null || EditorSession.tool == null) {
            preview = null;
            return;
        }
        // During a stroke only the outline: the ground under it is already changing
        BrushSettings settings = stroking != null ? stroking : startingAt(at);
        if (settings.is3D()) {
            long key = at.asLong();
            if (preview != null && preview.sphere != null && key == previewKey && settings.equals(previewSettings)) return;
            previewKey = key;
            previewSettings = settings;
            previewAt = System.currentTimeMillis();
            Preview result = new Preview();
            result.sphere = new Sphere(at.getX(), at.getY(), at.getZ(), settings.radius(), sphereColour(settings));
            preview = result;
            return;
        }
        long column = Stroke.column(at.getX(), at.getZ());
        long time = System.currentTimeMillis();
        if (preview != null && preview.sphere == null && column == previewKey
                && settings.equals(previewSettings) && time - previewAt < 250) return;
        previewKey = column;
        previewSettings = settings;
        previewAt = time;

        Level level = Minecraft.getInstance().level;
        Stroke stroke = new Stroke(settings, new Stroke.Ground() {
            @Override
            public int height(int x, int z) {
                return ground(x, z, settings.naturalOnly());
            }

            @Override
            public BlockState state(int x, int y, int z) {
                return level == null || !level.hasChunk(x >> 4, z >> 4) ? Blocks.AIR.defaultBlockState()
                        : level.getBlockState(new BlockPos(x, y, z));
            }
        });
        LongOpenHashSet columns = new LongOpenHashSet();
        stroke.dab(at.getX(), at.getZ(), columns);
        Preview result = new Preview();
        // With no far end yet there is no ramp to show
        boolean reshapes = stroking == null && !(sloping() && settings.slope() == null)
                && (settings.tool() == BrushTool.FLATTEN || settings.tool() == BrushTool.SMOOTH);
        for (long key : columns) {
            int x = Stroke.x(key), z = Stroke.z(key);
            int now = stroke.original(x, z);
            if (now == Stroke.NONE || settings.tool() == BrushTool.PAINT && !stroke.passes(x, now, z)) continue;
            int next = reshapes ? stroke.target(x, z) : now;
            result.now.put(key, now);
            result.next.put(key, next);
            if (next > now) result.added += next - now;
            else result.removed += now - next;
        }
        preview = result;
    }

    @Nullable Preview preview() {
        return preview;
    }

    // -------------------------------------------------------------------------
    // Stroke
    // -------------------------------------------------------------------------

    boolean stroking() {
        return stroking != null;
    }

    void start(BlockHitResult hit) {
        if (EditorSession.tool == null) return;
        BlockPos at = hit.getBlockPos();
        // The first click of a ramp only marks its far end
        if (sloping() && EditorSession.slopeFrom == null) {
            slopeFrom(at);
            return;
        }
        stroking = startingAt(at);
        id++;
        ticks = 0;
        lastX = at.getX();
        lastY = at.getY();
        lastZ = at.getZ();
        queued.clear();
        if (stroking.is3D()) {
            plane = null;
            // Lock dragging to the clicked face's plane for Sculpt so raised/carved blocks do not pull the aim
            plane3d = stroking.mode() == BrushSettings.Mode.SCULPT
                    ? new Plane(hit.getLocation(), Vec3.atLowerCornerOf(hit.getDirection().getNormal()))
                    : null;
            queued.add(BlockPos.asLong(lastX, lastY, lastZ));
        } else {
            plane3d = null;
            int ground = ground(lastX, lastZ, stroking.naturalOnly());
            plane = switch (stroking.tool()) {
                case FLATTEN -> stroking.targetY();
                case RAISE, LOWER -> ground == Stroke.NONE ? at.getY() : ground;
                case SMOOTH, PAINT -> null;
            };
            queued.add(Stroke.column(lastX, lastZ));
        }
        send(false);
    }

    /**
     * The height the pointer is read at while drawing, for the ground brushes that move the ground: picking the
     * changing ground itself would walk the brush toward or away from the camera. Null to pick blocks.
     */
    @Nullable Integer plane() {
        return plane;
    }

    /** The 3D plane locked while dragging a Sculpt stroke, or null to pick blocks. */
    @Nullable Plane plane3d() {
        return plane3d;
    }

    /** The pointer is over {@code at} now: dabs along the way there, so a quick drag leaves no gaps. */
    void moveTo(BlockPos at) {
        if (stroking == null) return;
        int step = Math.max(1, stroking.radius() / 3);
        if (stroking.is3D()) {
            int dx = at.getX() - lastX, dy = at.getY() - lastY, dz = at.getZ() - lastZ;
            double distance = Math.sqrt((double) dx * dx + (double) dy * dy + (double) dz * dz);
            if (distance < step) return;
            int parts = (int) Math.min(EditorStrokeC2SPacket.MAX_DABS / 2, distance / step);
            for (int i = 1; i <= parts; i++) {
                queued.add(BlockPos.asLong(lastX + dx * i / parts, lastY + dy * i / parts, lastZ + dz * i / parts));
            }
            lastX = at.getX();
            lastY = at.getY();
            lastZ = at.getZ();
            return;
        }
        int dx = at.getX() - lastX, dz = at.getZ() - lastZ;
        double distance = Math.sqrt((double) dx * dx + (double) dz * dz);
        if (distance < step) return;
        int parts = (int) Math.min(EditorStrokeC2SPacket.MAX_DABS / 2, distance / step);
        for (int i = 1; i <= parts; i++) {
            queued.add(Stroke.column(lastX + dx * i / parts, lastZ + dz * i / parts));
        }
        lastX = at.getX();
        lastZ = at.getZ();
    }

    /** Every client tick while the button is held. */
    void tick() {
        if (stroking == null) return;
        ticks++;
        // Raising, lowering and melting keep working while the pointer stays put
        boolean repeats = stroking.tool() == BrushTool.RAISE || stroking.tool() == BrushTool.LOWER
                || stroking.mode() == BrushSettings.Mode.MELT;
        if (repeats && queued.isEmpty() && ticks % 2 == 0) {
            queued.add(stroking.is3D() ? BlockPos.asLong(lastX, lastY, lastZ) : Stroke.column(lastX, lastZ));
        }
        // A quiet packet now and then keeps a held, still stroke from being given up on
        if (!queued.isEmpty() || ticks % 20 == 0) send(false);
    }

    void finish() {
        if (stroking == null) return;
        send(true);
        stroking = null;
        plane = null;
        plane3d = null;
        preview = null;
    }

    private void send(boolean end) {
        if (Minecraft.getInstance().getConnection() == null) return; // the world was left mid-stroke
        int count = Math.min(queued.size(), EditorStrokeC2SPacket.MAX_DABS);
        long[] dabs = new long[count];
        queued.getElements(0, dabs, 0, count);
        queued.removeElements(0, count);
        Services.NETWORK.sendPayloadToServer(new EditorStrokeC2SPacket(id, stroking, dabs, end));
    }
}
