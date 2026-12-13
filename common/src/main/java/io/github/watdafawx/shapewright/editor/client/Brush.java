package io.github.watdafawx.shapewright.editor.client;

import io.github.watdafawx.shapewright.config.ServerConfig;
import io.github.watdafawx.shapewright.editor.BiomeBrush;
import io.github.watdafawx.shapewright.editor.Scatter;
import io.github.watdafawx.shapewright.editor.StepMaterial;
import io.github.watdafawx.shapewright.editor.SurfaceSteps;
import io.github.watdafawx.shapewright.editor.brush.BrushSettings;
import io.github.watdafawx.shapewright.editor.brush.BrushTool;
import io.github.watdafawx.shapewright.editor.brush.Stroke;
import io.github.watdafawx.shapewright.editor.brush.Terrain;
import io.github.watdafawx.shapewright.hud.HudModel;
import io.github.watdafawx.shapewright.network.EditorBiomeStrokeC2SPacket;
import io.github.watdafawx.shapewright.network.EditorScatterC2SPacket;
import io.github.watdafawx.shapewright.network.EditorStrokeC2SPacket;
import io.github.watdafawx.shapewright.platform.Services;
import io.github.watdafawx.shapewright.render.EditorGhost;
import it.unimi.dsi.fastutil.longs.Long2FloatOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.Map;

/**
 * The client's side of the brushes: what the brush under the pointer would do, and the stroke being drawn.
 * The server does the work; this only says where the brush has been.
 */
final class Brush {

    /** A 3D brush's sphere outline: centre block, radius, and RGB colour. */
    record Sphere(int x, int y, int z, int radius, int colour) {}

    /** The surface plane locked when dragging a 3D sculpt stroke so it does not climb toward the camera. */
    record Plane(Vec3 point, Vec3 normal) {}

    /** The cubes a biome brush reaches, as columns of cubes, and the heights they cover. */
    record Cubes(LongOpenHashSet columns, int low, int high) {}

    /** Makes the packets of one stroke, going by what was set when it began. */
    private interface Sender {
        CustomPacketPayload packet(int id, long[] dabs, boolean end);
    }

    /** Maximum blocks shown in a stepped slope ghost preview. */
    private static final int GHOSTED = 60_000;

    /** What is drawn over the world: a ground grid for column brushes, or a sphere outline for 3D brushes. */
    static final class Preview {
        /** Height now, by column. */
        final Long2IntOpenHashMap now = new Long2IntOpenHashMap();
        /** Height after one click here. */
        final Long2IntOpenHashMap next = new Long2IntOpenHashMap();
        /** World Y offset for each column's preview grid vertex (half-height for slabs). */
        final Long2FloatOpenHashMap topY = new Long2FloatOpenHashMap();
        long added, removed;
        @Nullable Sphere sphere;
        @Nullable Cubes cubes;
        @Nullable EditorGhost ghost;
        BlockPos ghostAt = BlockPos.ZERO;

        Preview() {
            topY.defaultReturnValue(Float.NaN);
        }

        void close() {
            if (ghost != null) ghost.close();
            ghost = null;
        }
    }

    /** A stroke id no earlier session of this client has used. */
    private int id = (int) System.nanoTime();

    private @Nullable BrushSettings stroking;
    private @Nullable Sender sender;
    /** The stroke's dabs name blocks (3D, biome and scatter brushes), not columns. */
    private boolean blockDabs;
    private final LongArrayList queued = new LongArrayList();
    private int lastX, lastY, lastZ, ticks;
    private @Nullable Integer plane;
    private @Nullable Plane plane3d;

    private @Nullable Preview preview;
    private long previewKey, previewAt;
    private @Nullable BrushSettings previewSettings;

    /** Whether the brush in hand is Paint set to {@code mode}. */
    static boolean painting(EditorSession.PaintMode mode) {
        return EditorSession.tool == BrushTool.PAINT && EditorSession.paintMode == mode;
    }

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
            setPreview(null);
            return;
        }
        // During a stroke only the outline: the ground under it is already changing
        BrushSettings settings = stroking != null ? stroking : startingAt(at);
        if (painting(EditorSession.PaintMode.BIOME)) {
            hoverBiome(at, settings);
            return;
        }
        if (settings.is3D()) {
            long key = at.asLong();
            if (preview != null && preview.sphere != null && key == previewKey && settings.equals(previewSettings)) return;
            previewKey = key;
            previewSettings = settings;
            previewAt = System.currentTimeMillis();
            Preview result = new Preview();
            result.sphere = new Sphere(at.getX(), at.getY(), at.getZ(), settings.radius(), sphereColour(settings));
            setPreview(result);
            return;
        }
        long column = Stroke.column(at.getX(), at.getZ());
        long time = System.currentTimeMillis();
        if (preview != null && preview.sphere == null && preview.cubes == null && column == previewKey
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
        boolean stepped = reshapes && settings.steps() && level instanceof ClientLevel;
        StepMaterial stepMaterial = stepped ? StepMaterial.of(settings.stepMaterial()) : null;
        SurfaceSteps.HeightField stepField = stepped
                ? stroke.stepField(level.getMinBuildHeight(), level.getMaxBuildHeight() - 1) : null;
        Map<BlockPos, BlockState> ghostBlocks = stepped && stepMaterial != null ? new HashMap<>() : null;
        BlockPos.MutableBlockPos scratch = new BlockPos.MutableBlockPos();
        for (long key : columns) {
            int x = Stroke.x(key), z = Stroke.z(key);
            int now = stroke.original(x, z);
            if (now == Stroke.NONE || settings.tool() == BrushTool.PAINT && !stroke.passes(x, now, z)) continue;
            if (stepped && stepMaterial != null) {
                SurfaceSteps.Step step = SurfaceSteps.step(stepField, x, z, stepMaterial.hasSlab(), stepMaterial.hasStairs());
                if (step == null) continue;
                int next = Math.clamp(step.y(), level.getMinBuildHeight(), level.getMaxBuildHeight() - 1);
                result.now.put(key, now);
                result.next.put(key, next);
                result.topY.put(key, next + (step.kind() == SurfaceSteps.Kind.SLAB ? 0.55f : 1.05f));
                if (next > now) result.added += next - now;
                else if (next < now) result.removed += now - next;
                else result.added++;
                if (ghostBlocks.size() < GHOSTED) {
                    ghostBlocks.put(new BlockPos(x, next, z), stepMaterial.state(step));
                    if (next > now) {
                        BlockState sub = subsoil(level, scratch, x, now, z);
                        for (int y = now; y < next && ghostBlocks.size() < GHOSTED; y++) {
                            ghostBlocks.put(new BlockPos(x, y, z), sub);
                        }
                    }
                }
            } else {
                int next = reshapes ? stroke.target(x, z) : now;
                result.now.put(key, now);
                result.next.put(key, next);
                if (next > now) result.added += next - now;
                else result.removed += now - next;
            }
        }
        if (ghostBlocks != null && !ghostBlocks.isEmpty() && level instanceof ClientLevel clientLevel) {
            result.ghostAt = at.immutable();
            result.ghost = EditorGhost.build(clientLevel, result.ghostAt, ghostBlocks);
        }
        setPreview(result);
    }

    private static BlockState subsoil(Level level, BlockPos.MutableBlockPos pos, int x, int original, int z) {
        BlockState top = level.getBlockState(pos.set(x, original, z));
        BlockState below = level.getBlockState(pos.set(x, original - 1, z));
        if (top.is(Blocks.GRASS_BLOCK) || top.is(Blocks.MYCELIUM) || top.is(Blocks.PODZOL)) {
            return below.isAir() || below.is(top.getBlock()) || Terrain.isVegetation(below)
                    ? Blocks.DIRT.defaultBlockState() : below;
        }
        return Terrain.isNatural(below) ? below : top;
    }

    private void setPreview(@Nullable Preview next) {
        if (preview != null) preview.close();
        preview = next;
    }

    void close() {
        setPreview(null);
    }

    /** The ground under every cube the biome brush would reach, and how far up and down it goes. */
    private void hoverBiome(BlockPos at, BrushSettings settings) {
        Level level = Minecraft.getInstance().level;
        if (level == null) return;
        int radius = settings.radius(), height = EditorSession.biomeColumn ? 0 : EditorSession.biomeHeight;
        long time = System.currentTimeMillis();
        long key = at.asLong() * 31 + radius * 131L + height;
        if (preview != null && preview.cubes != null && key == previewKey && settings.equals(previewSettings)
                && time - previewAt < 250) return;
        previewKey = key;
        previewSettings = settings;
        previewAt = time;

        int min = level.getMinBuildHeight(), max = level.getMaxBuildHeight() - 1;
        int low = height == 0 ? min : Math.max(min, at.getY() - height) & ~3;
        int high = height == 0 ? max : Math.min(max, at.getY() + height) | 3;
        var box = settings.within();
        LongOpenHashSet columns = new LongOpenHashSet();
        Preview result = new Preview();
        BiomeBrush.cubes(at.getX(), at.getY(), at.getZ(), radius, height, min, max, (cx, cy, cz) -> {
            if (box != null && (cx * 4 + 3 < box.min().getX() || cx * 4 > box.max().getX()
                    || cz * 4 + 3 < box.min().getZ() || cz * 4 > box.max().getZ())) return;
            if (!columns.add(Stroke.column(cx, cz))) return;
            for (int x = cx * 4; x < cx * 4 + 4; x++) {
                for (int z = cz * 4; z < cz * 4 + 4; z++) {
                    int ground = ground(x, z, false);
                    if (ground == Stroke.NONE) ground = at.getY();
                    result.now.put(Stroke.column(x, z), ground);
                    result.next.put(Stroke.column(x, z), ground);
                }
            }
        });
        result.cubes = new Cubes(columns, low, high);
        setPreview(result);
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

    /** Whether the stroke follows the ground under the pointer, looking through what stands on it. */
    boolean followsGround() {
        return stroking != null && painting(EditorSession.PaintMode.SCATTER);
    }

    void start(BlockHitResult hit) {
        if (EditorSession.tool == null) return;
        BlockPos at = hit.getBlockPos();
        // The first click of a ramp only marks its far end
        if (sloping() && EditorSession.slopeFrom == null) {
            slopeFrom(at);
            return;
        }
        BrushSettings settings = startingAt(at);
        Sender packets = sender(settings);
        if (packets == null) return;
        stroking = settings;
        sender = packets;
        blockDabs = settings.is3D() || settings.tool() == BrushTool.PAINT
                && EditorSession.paintMode != EditorSession.PaintMode.BLOCKS;
        id++;
        ticks = 0;
        lastX = at.getX();
        lastY = at.getY();
        lastZ = at.getZ();
        queued.clear();
        if (blockDabs) {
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

    /** How a stroke that begins now is sent, or null when it cannot begin, which is said. */
    private static @Nullable Sender sender(BrushSettings settings) {
        if (painting(EditorSession.PaintMode.BIOME)) {
            var biome = EditorSession.brushBiome;
            if (biome == null) {
                refuse("biome_brush.pick_first");
                return null;
            }
            int radius = settings.radius(), height = EditorSession.biomeColumn ? 0 : EditorSession.biomeHeight;
            var within = settings.within();
            return (stroke, dabs, end) -> new EditorBiomeStrokeC2SPacket(stroke, biome, radius, height, within, dabs, end);
        }
        if (painting(EditorSession.PaintMode.SCATTER)) {
            Scatter.Shape copy = EditorSession.copyShape();
            if (copy == null || copy.isEmpty()) {
                refuse("scatter_nothing");
                return null;
            }
            int most = Math.min(Scatter.MOST_BLOCKS, ServerConfig.INSTANCE.editorMaxBlocks);
            if (copy.blocks().size() > most) {
                refuse("scatter_too_big", most);
                return null;
            }
            int spacing = EditorSession.spacing;
            boolean turn = EditorSession.randomTurns, mirror = EditorSession.randomMirror;
            return (stroke, dabs, end) -> new EditorScatterC2SPacket(stroke, settings.radius(), spacing, turn, mirror,
                    settings.naturalOnly(), settings.within(), settings.mask(), dabs, end);
        }
        return (stroke, dabs, end) -> new EditorStrokeC2SPacket(stroke, settings, dabs, end);
    }

    private static void refuse(String key, Object... args) {
        EditorSession.say(Component.translatable("shapewright.editor." + key, args), HudModel.Tone.BAD);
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
        if (blockDabs) {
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
            queued.add(blockDabs ? BlockPos.asLong(lastX, lastY, lastZ) : Stroke.column(lastX, lastZ));
        }
        // A quiet packet now and then keeps a held, still stroke from being given up on
        if (!queued.isEmpty() || ticks % 20 == 0) send(false);
    }

    void finish() {
        if (stroking == null) return;
        send(true);
        stroking = null;
        sender = null;
        plane = null;
        plane3d = null;
        setPreview(null);
    }

    private void send(boolean end) {
        if (Minecraft.getInstance().getConnection() == null) return; // the world was left mid-stroke
        int count = Math.min(queued.size(), EditorStrokeC2SPacket.MAX_DABS);
        long[] dabs = new long[count];
        queued.getElements(0, dabs, 0, count);
        queued.removeElements(0, count);
        Services.NETWORK.sendPayloadToServer(sender.packet(id, dabs, end));
    }
}
